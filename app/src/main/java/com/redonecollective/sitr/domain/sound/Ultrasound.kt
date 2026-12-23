package com.redonecollective.sitr.domain.sound

import com.redonecollective.sitr.domain.sdr.Fft
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt

/** What the screen shows while listening. */
class SoundView(
    val rate: Int,
    val seconds: Float,
    /** Highest frequency the microphone seems to pick up. 0 until worked out. */
    val topHz: Int,
    /** Nothing but zeros is arriving: the microphone is muted or blocked. */
    val silent: Boolean,
    /** Too loud for the microphone, which makes false tones, so those moments are skipped. */
    val clipped: Boolean,
    /** Recent level per column from [Ultrasound.LOW_HZ] to half of [rate], dB. */
    val columns: FloatArray,
    val track: SoundTrack?,
)

/** The tone being followed. Levels are dB over the noise around it, 0 when it is not heard. */
class SoundTrack(val hz: Int, val wide: Boolean, val overDb: Int, val best: Int, val history: List<Int>)

/**
 * Finds sound above hearing in a live microphone stream. Each block is turned into levels per frequency and
 * then overwritten. Everything below [LOW_HZ], where speech is, is used only to judge the microphone itself.
 */
class Ultrasound(val rate: Int, private val channels: Int) {
    private val size = Integer.highestOneBit((rate / MAX_BIN_HZ).toInt().coerceAtLeast(16)).let { if (it * MAX_BIN_HZ < rate) it * 2 else it }
    private val binHz = rate.toDouble() / size
    val blockSec: Float = size.toFloat() / rate
    private val fft = Fft(size)
    private val pending = FloatArray(size * channels)
    private var filled = 0
    private val one = FloatArray(size / 2)
    private val power = FloatArray(size / 2)

    private val segBins = (SEG_HZ / binHz).roundToInt()
    private val firstBin = (REF_LOW_HZ / binHz).roundToInt()
    private val segs = ((size / 2 - firstBin) / segBins).coerceAtLeast(0)
    private val med = FloatArray(segs)
    private val quietest = FloatArray(segs) { Float.MAX_VALUE }
    private val sorted = FloatArray(segBins)
    private fun segHz(i: Int) = ((firstBin + i * segBins) * binHz).toInt()

    private class Candidate(val hz: Int, val wide: Boolean, val times: ArrayDeque<Int>)
    private val candidates = ArrayList<Candidate>()

    private val columns = FloatArray(COLUMNS) { FLOOR_DB }
    private var blocks = 0
    private var zeroBlocks = 0
    private var clippedAt = -1000
    private var topHz = 0

    private class Follow(val hz: Int, val wide: Boolean) {
        val recent = ArrayDeque<Int>()
        val history = ArrayDeque<Int>()
        var best = 0
        var sinceSample = 0f
    }
    @Volatile private var follow: Follow? = null

    @Volatile var view: SoundView = SoundView(rate, 0f, 0, silent = false, clipped = false, columns.copyOf(), null)
        private set

    /** Follows the level at one frequency. Null stops. */
    fun track(hz: Int?, wide: Boolean = false) {
        follow = hz?.let { Follow(it, wide) }
    }

    /**
     * Takes [n] interleaved samples between -1 and 1. Calls [onBlock] with the tones confirmed in each finished
     * block, empty when there were none.
     */
    fun feed(samples: FloatArray, n: Int = samples.size, onBlock: (List<SoundPeak>) -> Unit) {
        var at = 0
        while (at < n) {
            val take = minOf(n - at, pending.size - filled)
            samples.copyInto(pending, filled, at, at + take)
            filled += take
            at += take
            if (filled == pending.size) {
                filled = 0
                onBlock(block())
            }
        }
    }

    private fun block(): List<SoundPeak> {
        blocks++
        var loudest = 0f
        for (v in pending) if (abs(v) > loudest) loudest = abs(v)
        zeroBlocks = if (loudest == 0f) zeroBlocks + 1 else 0
        if (loudest >= CLIP) clippedAt = blocks
        power.fill(0f)
        // Of two microphones the one that hears a tone better counts. Mixing them could cancel it.
        for (c in 0 until minOf(channels, 2)) {
            fft.real(pending, c, channels, one)
            for (i in power.indices) if (one[i] > power[i]) power[i] = one[i]
        }
        for (i in power.indices) power[i] = (10 * log10(power[i].coerceAtLeast(1e-18f)))
        for (s in 0 until segs) {
            power.copyInto(sorted, 0, firstBin + s * segBins, firstBin + (s + 1) * segBins)
            sorted.sort()
            med[s] = sorted[segBins / 2]
            if (zeroBlocks == 0 && med[s] < quietest[s]) quietest[s] = med[s]
        }
        if (blocks * blockSec >= SETTLE_SEC && zeroBlocks == 0) topHz = maxOf(reach(), heardTop)
        draw()
        val usable = loudest > 0f && loudest < CLIP
        val found = if (usable) confirm(tones() + broad()) else emptyList()
        for (p in found) if (p.hz > heardTop) heardTop = p.hz
        follow?.let { if (usable) follow(it) }
        publish()
        return found
    }

    private var heardTop = 0

    /** Noise near a bin: the highest of its own stretch and both neighbors, so a filter edge is not taken for a tone. */
    private fun noise(seg: Int): Float {
        var v = med[seg]
        if (seg > 0) v = maxOf(v, med[seg - 1])
        if (seg < segs - 1) v = maxOf(v, med[seg + 1])
        return v
    }

    private fun tones(): List<SoundPeak> {
        val out = ArrayList<SoundPeak>()
        val from = (LOW_HZ / binHz).roundToInt()
        val apart = (PEAK_APART_HZ / binHz).roundToInt()
        for (i in from until firstBin + segs * segBins) {
            val v = power[i]
            val over = v - noise((i - firstBin) / segBins)
            if (over < TONE_DB) continue
            var top = true
            for (j in maxOf(from, i - apart)..minOf(power.lastIndex, i + apart)) if (power[j] > v || power[j] == v && j < i) { top = false; break }
            if (top) out += SoundPeak((i * binHz).roundToInt(), v, over)
        }
        return out
    }

    /** A hump of noise at least 1 kHz wide with quiet on both sides. */
    private fun broad(): List<SoundPeak> {
        if (topHz == 0) return emptyList()
        val lo = (0 until segs).firstOrNull { segHz(it) >= LOW_HZ } ?: return emptyList()
        val hi = (lo until segs).lastOrNull { segHz(it) + SEG_HZ <= topHz } ?: return emptyList()
        if (hi - lo < 5) return emptyList()
        val base = med.copyOfRange(lo, hi + 1).also { it.sort() }.let { it[it.size / 2] }
        val out = ArrayList<SoundPeak>()
        var i = lo
        while (i <= hi) {
            if (med[i] - base < BROAD_DB) { i++; continue }
            var j = i
            while (j < hi && med[j + 1] - base >= BROAD_DB) j++
            if (i > lo && j < hi && j > i) {
                val level = (i..j).maxOf { med[it] }
                out += SoundPeak((segHz(i) + segHz(j + 1)) / 2, level, level - base, wide = true)
            }
            i = j + 1
        }
        return out
    }

    /** Lets through a tone also heard at least twice in the last two seconds, and broad noise that lasted most of them. */
    private fun confirm(peaks: List<SoundPeak>): List<SoundPeak> {
        val window = (CONFIRM_SEC / blockSec).roundToInt()
        candidates.removeAll { c -> c.times.last() < blocks - window }
        return peaks.filter { p ->
            val near = if (p.wide) 1_500 else MATCH_HZ
            val c = candidates.filter { it.wide == p.wide && abs(it.hz - p.hz) <= near }.minByOrNull { abs(it.hz - p.hz) }
                ?: Candidate(p.hz, p.wide, ArrayDeque()).also { candidates += it }
            if (c.times.lastOrNull() != blocks) c.times.addLast(blocks)
            while (c.times.first() < blocks - window) c.times.removeFirst()
            // A beacon switching tones splashes noise for a moment. Real broad noise stays.
            c.times.size >= if (p.wide) (window * 0.7f).roundToInt() else CONFIRM_HITS
        }
    }

    /**
     * Where the microphone, or the sound system behind it, stops. Judged by the quietest noise heard at each
     * frequency: past a cut-off it falls away. An estimate, since a faint microphone's noise can hide the fall.
     */
    private fun reach(): Int {
        val refs = (0 until segs).filter { segHz(it) + SEG_HZ <= LOW_HZ }.map { quietest[it] }.sorted()
        if (refs.isEmpty()) return rate / 2
        val ref = refs[refs.size / 2]
        var top = 0
        var low = 0
        for (s in 0 until segs) {
            if (quietest[s] >= ref - CUTOFF_DB) { top = s + 1; low = 0 } else if (++low == 2) break
        }
        return minOf(segHz(top), rate / 2)
    }

    private fun draw() {
        val high = rate / 2
        for (c in columns.indices) columns[c] = maxOf(columns[c] - FADE_DB_PER_SEC * blockSec, FLOOR_DB)
        for (i in (LOW_HZ / binHz).roundToInt() until power.size) {
            val c = ((i * binHz - LOW_HZ) / (high - LOW_HZ) * (COLUMNS - 1)).toInt().coerceIn(0, COLUMNS - 1)
            if (power[i] > columns[c]) columns[c] = power[i]
        }
    }

    private fun follow(f: Follow) {
        val seg = (((f.hz / binHz).roundToInt() - firstBin) / segBins).coerceIn(0, segs - 1)
        val over = if (f.wide) {
            broad().filter { abs(it.hz - f.hz) <= 1_500 }.maxOfOrNull { it.overDb } ?: 0f
        } else {
            val from = ((f.hz - MATCH_HZ) / binHz).roundToInt().coerceAtLeast(0)
            val to = ((f.hz + MATCH_HZ) / binHz).roundToInt().coerceAtMost(power.lastIndex)
            (from..to).maxOf { power[it] } - noise(seg)
        }
        // Noise alone peaks several dB over its own average, so low readings count as not heard.
        f.recent.addLast(if (over >= SHOWN_DB) over.roundToInt() else 0)
        while (f.recent.size * blockSec > HOLD_SEC && f.recent.size > 1) f.recent.removeFirst()
        val now = f.recent.max()
        f.best = maxOf(f.best, now)
        f.sinceSample += blockSec
        if (f.sinceSample >= SAMPLE_SEC) {
            f.sinceSample = 0f
            f.history.addLast(now)
            while (f.history.size > HISTORY) f.history.removeFirst()
        }
    }

    private fun publish() {
        val f = follow
        view = SoundView(
            rate, blocks * blockSec, topHz, silent = zeroBlocks * blockSec >= 1f, clipped = (blocks - clippedAt) * blockSec < 1f, columns.copyOf(),
            f?.let { SoundTrack(it.hz, it.wide, it.recent.maxOrNull() ?: 0, it.best, it.history.toList()) },
        )
    }

    companion object {
        /** Speech and almost everything people hear is below this. */
        const val LOW_HZ = 17_000
        const val COLUMNS = 360
        const val FLOOR_DB = -160f
        /** Samples in [SoundTrack.history] and the time between them. */
        const val HISTORY = 240
        const val SAMPLE_SEC = 0.25f

        private const val REF_LOW_HZ = 14_000
        private const val MAX_BIN_HZ = 12.0
        private const val SEG_HZ = 500
        private const val TONE_DB = 13f
        private const val BROAD_DB = 18f
        private const val SHOWN_DB = 10f
        private const val PEAK_APART_HZ = 100
        private const val MATCH_HZ = 100
        private const val CONFIRM_HITS = 3
        private const val CONFIRM_SEC = 2f
        private const val SETTLE_SEC = 2f
        private const val CUTOFF_DB = 12f
        private const val CLIP = 0.99f
        private const val HOLD_SEC = 0.4f
        private const val FADE_DB_PER_SEC = 25f
    }
}
