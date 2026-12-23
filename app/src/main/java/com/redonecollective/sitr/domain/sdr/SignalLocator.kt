package com.redonecollective.sitr.domain.sdr

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** The signal to walk toward. The real one may sit up to [tolHz] away, since a full scan only places it roughly. */
data class LocateTarget(val hz: Long, val widthHz: Long, val tolHz: Long)

enum class LocateTrend(val label: String) {
    LISTENING("Listening\u2026"),
    STRONGER("Getting stronger"),
    WEAKER("Getting weaker"),
    SAME("About the same"),
    LOST("Not heard right now"),
}

/** One live reading. Levels are dB over the receiver's own noise and stay comparable when its gain changes. */
class LocateView(
    val hz: Long,
    val widthHz: Long,
    /** False until a signal was found at the chosen place. */
    val found: Boolean,
    val overDb: Int,
    val best: Int,
    val trend: LocateTrend,
    /** Too strong even at the lowest gain, so the number can no longer rise. */
    val overloaded: Boolean,
    /** The live spectrum around the signal, dB. */
    val columns: FloatArray,
    val lowHz: Long,
    val highHz: Long,
    /** Two values a second, oldest first. 0 when nothing was heard. */
    val history: List<Int>,
) {
    val heard: Boolean get() = overDb > 0
    val mhz: String get() = Locate.mhz(hz)

    /** Time between clicks, faster when stronger. Null is silence. */
    val tickMs: Long? get() = if (heard) (1_400 - (1_400 - 90) * (overDb / Locate.FULL_DB.toDouble()).coerceIn(0.0, 1.0)).toLong() else null
}

/** The HackRF has no automatic gain. A total is split between its two receive stages; the RF amplifier stays off. */
object HackRfGain {
    /** LNA in 8 dB steps (0 to 40), VGA in 2 dB steps (0 to 62). */
    fun split(tenthDb: Int): Pair<Int, Int> {
        val db = (tenthDb / 10).coerceIn(0, 102)
        val lna = ((db * 4 / 10) / 8 * 8).coerceIn(0, 40)
        val vga = ((db - lna) / 2 * 2).coerceIn(0, 62)
        return lna to vga
    }
}

object Locate {
    /** The meter, the graph and the clicks reach their top here. */
    const val FULL_DB = 80
    /** One minute at two values a second. */
    const val HISTORY = 120
    const val COLUMNS = 480
    const val HINT = "Walk the way the number rises. To find the side it comes from, turn slowly with the antenna close to your body: it drops when you stand between the two."

    /** How one receiver watches one signal. [gains] are real steps of its amplifier in tenths of a dB, highest first. */
    class Setup(val cfg: SdrSweep.Config, val gains: List<Int>, val every: Int = 1) {
        /** Always leaves half of the view for judging the noise. */
        val maxWidthHz: Long get() = cfg.keepHalfHz
        /** A tenth of a second, in whole frames. */
        val frames: Int get() = cfg.sampleRate / 10 / cfg.fftSize
        val blockBytes: Int get() = frames * cfg.fftSize * 2
    }

    private val RTL = Setup(SdrSweep.RTL, listOf(402, 297, 197, 87, 0))
    private val HACKRF_GAINS = listOf(600, 440, 280, 120, 0)
    private val HACKRF = Setup(SdrSweep.Config(8_000_000, 4096, 3_000_000L, 5, signedSamples = true, spurHz = null, dropImages = true), HACKRF_GAINS)
    /** For video and other wide signals. Skips frames, because a phone cannot work through all of 20 MS/s. */
    private val HACKRF_WIDE = Setup(SdrSweep.Config(20_000_000, 8192, 7_000_000L, 5, signedSamples = true, spurHz = null, dropImages = true), HACKRF_GAINS, every = 4)

    fun setup(hackRf: Boolean, t: LocateTarget): Setup = when {
        !hackRf -> RTL
        t.widthHz > HACKRF.maxWidthHz || t.tolHz > HACKRF.maxWidthHz / 2 -> HACKRF_WIDE
        else -> HACKRF
    }

    fun of(d: SdrSweep.Detection, sweepBinHz: Double) = LocateTarget(d.hz, d.widthHz, maxOf(d.widthHz / 2, (2 * sweepBinHz).toLong(), 25_000L))

    /** The signal meant by a click at [hz] on the full spectrum: a strong one near it, or else the place itself. */
    fun pick(heard: List<SdrSweep.Detection>, hz: Long, reachHz: Long, columnHz: Long, sweepBinHz: Double): LocateTarget {
        val d = heard.filter { abs(it.hz - hz) <= reachHz }.maxByOrNull { it.peakDb - 20.0 * abs(it.hz - hz) / reachHz.coerceAtLeast(1) }
        return if (d != null) of(d, sweepBinHz) else LocateTarget(hz, 0, columnHz.coerceIn(25_000L, 7_000_000L))
    }

    /** The signal meant by a click on the live view, which is already close up. */
    fun near(hz: Long, viewHz: Long) = LocateTarget(hz, 0, viewHz / 60)

    fun mhz(hz: Long): String = String.format(java.util.Locale.US, "%.3f", hz / 1e6)
}

/**
 * Watches one signal and says how strong it is, ten times a second, so its source can be walked down. One receiver
 * with a plain antenna hears strength, not direction. Pure Kotlin: whoever owns the radio keeps it on [centerHz] and
 * [gainTenthDb] and hands over the samples.
 */
class SignalLocator(val setup: Locate.Setup, first: LocateTarget) {
    private val cfg = setup.cfg
    private val n = cfg.fftSize
    private val fft = Fft(n)
    private val kept = SdrSweep.keptBins(cfg)
    private val group = DoubleArray(n)
    private val sum = DoubleArray(n)
    private val top = DoubleArray(n)
    private val sorted = DoubleArray(kept.count())
    private val amplitude = IntArray(129)
    private val columns = FloatArray(Locate.COLUMNS) { NONE }

    var centerHz = 0L
        private set
    private var gainAt = 0
    val gainTenthDb: Int get() = setup.gains[gainAt]

    private var target = first
    private var widthHz = 0L
    private var found = false
    private var quietBlocks = 0
    /** Lowest noise seen in the channel, with the gain taken off: the zero of the reading. */
    private var zero = Double.MAX_VALUE
    /** Levels of the last half second with the gain taken off. NaN when not heard. */
    private val recent = ArrayDeque<Double>()
    private val history = ArrayDeque<Double>()
    private var best = Double.NaN
    private var blocks = 0

    init { aim(first) }

    @Volatile var view: LocateView = publish(overloaded = false)
        private set

    /** Follows another signal. Tunes away only when the present view does not cover it. */
    fun aim(t: LocateTarget) {
        target = t
        found = false
        widthHz = t.widthHz.coerceIn(MIN_WIDTH_HZ, setup.maxWidthHz)
        zero = Double.MAX_VALUE
        recent.clear()
        history.clear()
        best = Double.NaN
        blocks = 0
        val half = max(widthHz / 2, min(t.tolHz, cfg.keepHalfHz / 2))
        val dc = ((cfg.dcBins + 1) * cfg.binHz).toLong()
        val off = abs(t.hz - centerHz)
        if (off + half <= cfg.keepHalfHz && off - half > dc) return
        // Beside the middle, where the receiver makes a false signal of its own.
        val beside = min(half + dc + 100_000L, cfg.keepHalfHz - half).coerceAtLeast(0)
        centerHz = if (t.hz - beside > LOWEST_HZ) t.hz - beside else t.hz + beside
        columns.fill(NONE)
    }

    /** Takes one block of [Locate.Setup.blockBytes]. Afterwards [centerHz] or [gainTenthDb] may ask for a change. */
    fun feed(iq: ByteArray) {
        sum.fill(0.0)
        top.fill(0.0)
        val frame = 2 * n
        val used = setup.frames / setup.every
        val powers = DoubleArray(used / GROUP)
        val groups = ArrayList<DoubleArray>(if (found) 0 else powers.size)
        for (g in powers.indices) {
            group.fill(0.0)
            for (f in 0 until GROUP) fft.accumulate(iq, (g * GROUP + f) * setup.every * frame, group, cfg.signedSamples)
            for (i in kept) {
                sum[i] += group[i]
                if (group[i] > top[i]) top[i] = group[i]
            }
            if (found) powers[g] = channel(group) else groups += group.copyOf()
        }
        for (i in kept) {
            sum[i] = sum[i] / (GROUP * powers.size)
            top[i] = top[i] / GROUP
        }
        if (!found) seek()
        if (groups.isNotEmpty()) for (g in powers.indices) powers[g] = channel(groups[g])

        val loud = loudness(iq)
        val bins = bins()
        val noise = db(noise(bins) * bins.count { !SdrSweep.isDc(it, cfg) })
        // The strongest moment counts, so short bursts are not averaged away.
        val level = db(powers.max() / GROUP)
        val gain = gainTenthDb / 10.0
        if (loud < TOO_LOUD) zero = min(zero, noise - gain)
        val heard = level - noise >= HEARD_DB
        recent.addLast(if (heard) level - gain else Double.NaN)
        if (recent.size > HALF_SEC) recent.removeFirst()
        blocks++
        if (blocks % HALF_SEC == 0) {
            history.addLast(strongest(recent))
            if (history.size > Locate.HISTORY) history.removeFirst()
        }
        strongest(recent).let { if (!it.isNaN() && (best.isNaN() || it > best)) best = it }
        draw()
        view = publish(overloaded = loud >= TOO_LOUD && gainAt == setup.gains.lastIndex)
        adjust(loud)
    }

    /** Channel power of one group of frames, away from the receiver's own false signal in the middle. */
    private fun channel(p: DoubleArray): Double {
        var s = 0.0
        for (i in bins()) if (!SdrSweep.isDc(i, cfg)) s += p[i]
        return s
    }

    private fun binOf(hz: Long): Int = ((hz - centerHz) / cfg.binHz).roundToInt() + n / 2

    private fun bins(): IntRange {
        val lo = binOf(target.hz - widthHz / 2).coerceIn(kept.first, kept.last)
        return lo..binOf(target.hz + widthHz / 2).coerceIn(lo, kept.last)
    }

    /** Usual power of a bin outside the channel. */
    private fun noise(skip: IntRange?): Double {
        var k = 0
        for (i in kept) if ((skip == null || i !in skip) && !SdrSweep.isDc(i, cfg)) sorted[k++] = sum[i]
        if (k == 0) return 1e-20
        java.util.Arrays.sort(sorted, 0, k)
        return sorted[k / 2]
    }

    /** Finds the signal near the chosen place, then centers and sizes the channel on it. */
    private fun seek() {
        val floor = noise(null)
        val range = max(binOf(target.hz - target.tolHz), kept.first)..min(binOf(target.hz + target.tolHz), kept.last)
        fun peak(p: DoubleArray, over: Double): Int? = range.filter { !SdrSweep.isDc(it, cfg) }.maxByOrNull { p[it] }?.takeIf { db(p[it]) - db(floor) >= over }
        val steady = peak(sum, STEADY_DB)
        val at = steady ?: peak(top, BURST_DB) ?: return
        val p = if (steady != null) sum else top
        val limit = max(floor * 10.0.pow(if (steady != null) 0.5 else 0.8), p[at] / 100)
        val gap = ceil(GAP_HZ / cfg.binHz).toInt()
        fun edge(step: Int): Int {
            var last = at
            var i = at + step
            while (i in kept && abs(i - last) <= gap && abs(i - at) * cfg.binHz <= setup.maxWidthHz / 2) {
                if (p[i] >= limit && !SdrSweep.isDc(i, cfg)) last = i
                i += step
            }
            return last
        }
        val lo = edge(-1)
        val hi = edge(1)
        val hz = (SdrSweep.binHz(centerHz, lo, cfg) + SdrSweep.binHz(centerHz, hi, cfg)) / 2
        val measured = ((hi - lo + 1) * cfg.binHz * 1.2).toLong()
        target = target.copy(hz = hz)
        widthHz = maxOf(measured, target.widthHz, MIN_WIDTH_HZ).coerceAtMost(setup.maxWidthHz)
        found = true
        zero = Double.MAX_VALUE
    }

    /** Size of the strongest samples, 1 being the most the receiver can report. */
    private fun loudness(iq: ByteArray): Double {
        amplitude.fill(0)
        var count = 0
        var i = 0
        while (i < iq.size) {
            val v = if (cfg.signedSamples) abs(iq[i].toInt()) else abs((iq[i].toInt() and 0xFF) * 2 - 255) / 2
            amplitude[min(v, 128)]++
            count++
            i += 7
        }
        var left = count / 1000
        var a = 128
        while (a > 0 && left >= amplitude[a]) left -= amplitude[a--]
        return a / 127.0
    }

    /** Keeps the samples inside what the receiver can measure, so the number goes on rising close to the source. */
    private fun adjust(loud: Double) {
        if (loud >= TOO_LOUD) {
            quietBlocks = 0
            if (gainAt < setup.gains.lastIndex) gainAt++
            return
        }
        if (gainAt == 0) return
        val step = (setup.gains[gainAt - 1] - setup.gains[gainAt]) / 200.0
        quietBlocks = if (loud * 10.0.pow(step) < ROOM_TO_RISE) quietBlocks + 1 else 0
        if (quietBlocks >= RISE_BLOCKS) {
            quietBlocks = 0
            gainAt--
        }
    }

    private fun draw() {
        val now = FloatArray(columns.size) { NONE }
        for (i in kept) {
            if (SdrSweep.isDc(i, cfg)) continue
            val c = (i - kept.first) * (columns.size - 1) / (kept.count() - 1)
            now[c] = max(now[c], db(sum[i]).toFloat() - gainTenthDb / 10f)
        }
        // Quick to rise and slow to fall, so a short burst can still be seen and clicked.
        for (c in now.indices) if (now[c] > NONE) columns[c] = if (columns[c] <= NONE || now[c] > columns[c]) now[c] else max(now[c], columns[c] - FALL_DB)
    }

    private fun strongest(v: Collection<Double>): Double = v.filter { !it.isNaN() }.maxOrNull() ?: Double.NaN

    private fun over(v: Double): Int = if (v.isNaN() || zero == Double.MAX_VALUE) 0 else (v - zero).roundToInt().coerceAtLeast(1)

    private fun trend(): LocateTrend {
        if (history.size < 2) return LocateTrend.LISTENING
        if (history.takeLast(6).all { it.isNaN() }) return LocateTrend.LOST
        val late = history.takeLast(4).filter { !it.isNaN() }
        val early = history.dropLast(7).takeLast(9).filter { !it.isNaN() }
        if (late.size < 2 || early.size < 2) return LocateTrend.LISTENING
        val d = late.average() - early.average()
        return if (d >= STEP_DB) LocateTrend.STRONGER else if (d <= -STEP_DB) LocateTrend.WEAKER else LocateTrend.SAME
    }

    private fun publish(overloaded: Boolean) = LocateView(
        target.hz, widthHz, found, over(strongest(recent)), over(best), trend(), overloaded, columns.copyOf(),
        SdrSweep.binHz(centerHz, kept.first, cfg), SdrSweep.binHz(centerHz, kept.last, cfg), history.map(::over),
    )

    private fun db(p: Double) = 10 * log10(p.coerceAtLeast(1e-20))

    companion object {
        const val NONE = -300f
        private const val GROUP = 8
        private const val HALF_SEC = 5
        private const val MIN_WIDTH_HZ = 15_000L
        private const val GAP_HZ = 10_000.0
        private const val LOWEST_HZ = 1_000_000L
        private const val HEARD_DB = 4.0
        private const val STEADY_DB = 7.0
        private const val BURST_DB = 12.0
        private const val STEP_DB = 3.0
        private const val FALL_DB = 1.5f
        private const val TOO_LOUD = 0.85
        private const val ROOM_TO_RISE = 0.55
        private const val RISE_BLOCKS = 15
    }
}
