package com.redonecollective.sitr.linux

import com.redonecollective.sitr.data.RtlTcpClient
import com.redonecollective.sitr.data.SdrLocator
import com.redonecollective.sitr.data.SdrSource
import com.redonecollective.sitr.domain.ReceiverSource
import com.redonecollective.sitr.domain.TscmFrequencyPlan
import com.redonecollective.sitr.domain.sdr.Fft
import com.redonecollective.sitr.domain.sdr.HackRfGain
import com.redonecollective.sitr.domain.sdr.LocateTarget
import com.redonecollective.sitr.domain.sdr.LocateView
import com.redonecollective.sitr.domain.sdr.SdrReceiverResults
import com.redonecollective.sitr.domain.sdr.SdrResults
import com.redonecollective.sitr.domain.sdr.SdrSweep
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.log10
import kotlin.math.pow

data class SdrState(val running: Boolean = false, val progress: Float = 0f, val sweeps: Int = 0, val message: String = "", val paused: Boolean = false)

/** The one signal being walked down, if any. */
data class LocateState(val running: Boolean = false, val receiver: ReceiverSource = ReceiverSource.SDR_24M_1_7G, val message: String = "")

/**
 * Scans the spectrum with an RTL-SDR (through `rtl_tcp`) or a HackRF (through `hackrf_sweep`), and stays on one signal
 * to locate it. The tools are the standard Fedora packages. Receive only. Peak finding, ranking and the strength
 * reading are the Android app's own code.
 */
class SdrScanner(private val survey: () -> Survey) {
    private class Sweep(val receiver: ReceiverSource, val preset: SdrSweep.Preset, val snrDb: Float)

    @Volatile var state = SdrState()
        private set
    @Volatile var locating = LocateState()
        private set
    @Volatile private var finder: SdrLocator? = null
    val view: LocateView? get() = finder?.view
    /** The scan the capture asked for. It waits while a signal is being located. */
    @Volatile private var sweep: Sweep? = null
    private var worker: Thread? = null
    @Volatile private var process: Process? = null
    @Volatile private var stop = false

    @Synchronized
    fun start(receiver: ReceiverSource, preset: SdrSweep.Preset, snrDb: Float = 10f) {
        if (sweep != null) return
        val s = Sweep(receiver, preset, snrDb)
        sweep = s
        state = SdrState(running = true, message = CONNECTING, paused = locating.running)
        if (!locating.running) launch { scan(s) }
    }

    /** Stays on one signal. A scan in progress is paused and carries on afterwards. [demo] uses a made-up receiver. */
    @Synchronized
    fun locate(receiver: ReceiverSource, target: LocateTarget, demo: Boolean) {
        halt()
        locating = LocateState(running = true, receiver = receiver, message = CONNECTING)
        state = state.copy(paused = sweep != null)
        launch {
            val problem = attempt {
                val wide = receiver == ReceiverSource.SDR_1M_6G
                val radio = if (demo) DemoReceiver() else if (wide) HackRfTransfer({ stop }) { process = it } else openRtl()
                try {
                    if (radio != null) SdrLocator(radio, wide, target).also { finder = it }.run({ !stop }) { if (locating.message.isNotEmpty()) locating = locating.copy(message = "") }
                } finally {
                    radio?.close()
                }
            }
            finder = null
            locating = LocateState(receiver = receiver, message = problem)
            // The receiver failed, or the signal was given up on. Either way the capture's scan still has to be done.
            sweep?.let { if (!stop) scan(it) }
        }
    }

    /** Follows another signal in the live view. */
    fun follow(target: LocateTarget) = finder?.follow(target)

    @Synchronized
    fun stopLocating() {
        if (!locating.running) { locating = locating.copy(message = ""); return }
        halt()
        sweep?.let { launch { scan(it) } }
    }

    /** Ends the capture's scan. A signal being located stays on. */
    @Synchronized
    fun stopScan() {
        val was = sweep
        sweep = null
        if (was != null && !locating.running) halt()
        state = SdrState(sweeps = state.sweeps, message = if (was == null) state.message else "")
    }

    @Synchronized
    fun stop() {
        sweep = null
        halt()
        state = SdrState(sweeps = state.sweeps, message = state.message)
    }

    private fun halt() {
        stop = true
        process?.destroy()
        worker?.join(5_000)
        worker = null
        stop = false
        finder = null
        locating = LocateState(receiver = locating.receiver)
    }

    private fun launch(work: () -> Unit) {
        worker = Thread(work, "sdr").apply { isDaemon = true; start() }
    }

    /** Runs [work] and returns what went wrong, or nothing after a normal stop. */
    private fun attempt(work: () -> Unit): String = try {
        work()
        ""
    } catch (e: Exception) {
        if (stop) "" else e.message ?: "The receiver stopped."
    } finally {
        // The next program can only open the receiver once this one has let go of it.
        process?.let { it.destroy(); if (!it.waitFor(3, TimeUnit.SECONDS)) it.destroyForcibly() }
        process = null
    }

    private fun scan(s: Sweep) {
        state = state.copy(running = true, paused = false, message = CONNECTING)
        val problem = attempt { if (s.receiver == ReceiverSource.SDR_1M_6G) hackrf(s.preset, s.snrDb) else rtl(s.preset, s.snrDb) }
        if (stop) return
        sweep = null
        state = SdrState(sweeps = state.sweeps, message = problem)
    }

    /** Starts `rtl_tcp` and connects to it. Null when told to stop meanwhile. */
    private fun openRtl(): RtlTcpClient? {
        val exe = Hardware.onPath("rtl_tcp") ?: throw IOException("rtl_tcp is not installed. Run: sudo dnf install rtl-sdr")
        val p = ProcessBuilder(exe, "-a", "127.0.0.1", "-p", RtlTcpClient.PORT.toString()).redirectErrorStream(true).start()
        process = p
        val said = drain(p)
        val radio = RtlTcpClient()
        val until = System.currentTimeMillis() + 8_000
        while (true) {
            try {
                radio.connect(1_000)
                return radio
            } catch (e: IOException) {
                if (stop) return null
                if (!p.isAlive || System.currentTimeMillis() > until) throw IOException(rtlProblem(said()))
                Thread.sleep(200)
            }
        }
    }

    private fun rtl(preset: SdrSweep.Preset, snrDb: Float) {
        val radio = openRtl() ?: return
        try {
            val cfg = SdrSweep.RTL
            radio.setSampleRate(cfg.sampleRate)
            radio.setGain(auto = true, tenthDb = 0)
            val steps = SdrSweep.steps(preset.spans(TscmFrequencyPlan.Sdr.RANGE_24M_1_7G), cfg)
            val (low, high) = ends(preset, TscmFrequencyPlan.Sdr.RANGE_24M_1_7G)
            val fft = Fft(cfg.fftSize)
            val frame = cfg.fftSize * 2
            val buf = ByteArray(frame * FRAMES)
            val scratch = ByteArray(64 * 1024)
            val acc = DoubleArray(cfg.fftSize)
            begin(ReceiverSource.SDR_24M_1_7G, preset, radio.name)
            while (!stop) {
                val chart = Chart(low, high)
                for ((i, center) in steps.withIndex()) {
                    if (stop) return
                    radio.setFrequency(center)
                    radio.skip(SETTLE_BYTES, scratch)
                    radio.readFully(buf)
                    acc.fill(0.0)
                    for (f in 0 until FRAMES) fft.accumulate(buf, f * frame, acc, cfg.signedSamples)
                    val db = fft.toDb(acc, FRAMES)
                    for (bin in SdrSweep.keptBins(cfg)) if (!SdrSweep.isDc(bin, cfg)) chart.add(SdrSweep.binHz(center, bin, cfg), db[bin])
                    found(ReceiverSource.SDR_24M_1_7G, SdrSweep.peaks(center, db, snrDb, cfg).filter { it.hz in low..high })
                    state = state.copy(progress = (i + 1f) / steps.size, message = "")
                }
                finish(ReceiverSource.SDR_24M_1_7G, chart)
            }
        } finally {
            radio.close()
        }
    }

    private fun rtlProblem(said: String): String = when {
        "No supported devices" in said -> "No RTL-SDR was found. Plug it in and try again."
        "usb_claim_interface" in said -> "Another program is using the RTL-SDR, or its TV driver is loaded. Unplug it, plug it back in and try again."
        "usb_open error -3" in said -> "This user may not open the RTL-SDR. Unplug it and plug it back in, or log out and in after installing."
        else -> "The RTL-SDR did not start. ${said.lines().lastOrNull { it.isNotBlank() }.orEmpty()}".trim()
    }

    private fun hackrf(preset: SdrSweep.Preset, snrDb: Float) {
        val exe = Hardware.onPath("hackrf_sweep") ?: throw IOException("hackrf_sweep is not installed. Run: sudo dnf install hackrf")
        val range = TscmFrequencyPlan.Sdr.RANGE_1M_6G
        val (low, high) = ends(preset, range)
        val args = preset.spans(range).flatMap { (a, b) -> listOf("-f", "${a / 1_000_000}:${(b + 999_999) / 1_000_000}") }
        val p = ProcessBuilder(listOf(exe) + args + listOf("-w", HACKRF_BIN_HZ.toString(), "-l", "24", "-g", "20", "-a", "0")).start()
        process = p
        val said = drain(p, p.errorStream)
        begin(ReceiverSource.SDR_1M_6G, preset, "HackRF")
        val sum = HashMap<Long, Segment>()
        var passes = 0
        p.inputStream.bufferedReader().useLines { lines ->
            for (line in lines) {
                if (stop) return
                val seg = HackRfSweepLine.parse(line) ?: continue
                val have = sum[seg.lowHz]
                // The first segment coming round again starts another pass.
                if (have != null && have.count > passes) {
                    passes++
                    state = state.copy(progress = passes / PASSES.toFloat(), message = "")
                    if (passes >= PASSES) {
                        report(sum.values, low, high, snrDb)
                        sum.clear()
                        passes = 0
                    }
                }
                sum.getOrPut(seg.lowHz) { Segment(seg.lowHz, seg.binHz, DoubleArray(seg.db.size)) }.add(seg.db)
            }
        }
        if (!stop) {
            p.waitFor()
            val text = said()
            throw IOException(
                if ("not found" in text.lowercase()) "No HackRF was found. Plug it in and try again."
                else "The HackRF stopped. ${text.lines().lastOrNull { it.isNotBlank() }.orEmpty()}".trim(),
            )
        }
    }

    private fun report(segments: Collection<Segment>, low: Long, high: Long, snrDb: Float) {
        val chart = Chart(low, high)
        for (s in Segment.joined(segments)) {
            val db = s.db()
            db.forEachIndexed { i, v -> chart.add(s.lowHz + ((i + 0.5) * s.binHz).toLong(), v) }
            found(ReceiverSource.SDR_1M_6G, SdrSweep.peaks(s.centerHz, db, snrDb, s.config()).filter { it.hz in low..high })
        }
        finish(ReceiverSource.SDR_1M_6G, chart)
    }

    /** Power from several passes over one slice of spectrum. */
    class Segment(val lowHz: Long, val binHz: Double, private val power: DoubleArray) {
        var count = 0
            private set
        val centerHz: Long get() = lowHz + (binHz * power.size / 2).toLong() + (binHz / 2).toLong()

        fun add(db: FloatArray) {
            if (db.size != power.size) return
            for (i in db.indices) power[i] += 10.0.pow(db[i] / 10.0)
            count++
        }

        fun db() = FloatArray(power.size) { (10 * log10(power[it] / count.coerceAtLeast(1) + 1e-20)).toFloat() }

        /** hackrf_sweep has already dropped the filter edges and centre spike, so every bin counts. */
        fun config() = SdrSweep.Config(
            sampleRate = (binHz * power.size).toInt(), fftSize = power.size, keepHalfHz = (binHz * power.size / 2).toLong() + 1, dcBins = -1,
            signedSamples = true, spurHz = null, dropImages = false,
        )

        companion object {
            private const val JOIN = 4

            /** Lines cover 5 MHz each. Joined to 20 MHz, the noise floor is not hidden by one wide signal. */
            fun joined(parts: Collection<Segment>): List<Segment> {
                val out = ArrayList<Segment>()
                var run = ArrayList<Segment>()
                fun close() {
                    if (run.isEmpty()) return
                    val first = run.first()
                    out += Segment(first.lowHz, first.binHz, DoubleArray(run.sumOf { it.power.size })).also { it.add(run.flatMap { r -> r.db().asList() }.toFloatArray()) }
                    run = ArrayList()
                }
                for (s in parts.sortedBy { it.lowHz }) {
                    val last = run.lastOrNull()
                    if (last != null && (run.size == JOIN || kotlin.math.abs(last.lowHz + last.binHz * last.power.size - s.lowHz) > s.binHz)) close()
                    run += s
                }
                close()
                return out
            }
        }
    }

    private class Chart(val low: Long, val high: Long) {
        val columns = FloatArray(COLUMNS) { -120f }

        fun add(hz: Long, db: Float) {
            if (hz !in low..high) return
            val c = ((hz - low).toDouble() / (high - low) * (COLUMNS - 1)).toInt()
            if (db > columns[c]) columns[c] = db
        }
    }

    private fun ends(preset: SdrSweep.Preset, range: TscmFrequencyPlan.Sdr): Pair<Long, Long> =
        preset.spans(range).let { s -> s.minOf { it.first } to s.maxOf { it.second } }

    private fun begin(r: ReceiverSource, preset: SdrSweep.Preset, tuner: String) = change(r) { it.copy(preset = preset, tuner = tuner) }

    /** Signals heard outside become the reference the room is compared with. */
    private fun found(r: ReceiverSource, peaks: List<SdrSweep.Peak>) {
        if (peaks.isEmpty()) return
        val now = System.currentTimeMillis()
        val near = SdrResults.mergeHzFor(SdrResults.cfgFor(r)).let { if (r == ReceiverSource.SDR_1M_6G) maxOf(it, 2 * HACKRF_BIN_HZ) else it }
        change(r) {
            if (survey().phase == Phase.BASELINE) it.copy(baseline = SdrSweep.merge(it.baseline.orEmpty(), peaks, now, near))
            else it.copy(raw = SdrSweep.merge(it.raw, peaks, now, near))
        }
    }

    private fun finish(r: ReceiverSource, chart: Chart) {
        state = state.copy(sweeps = state.sweeps + 1)
        change(r) {
            if (survey().phase == Phase.BASELINE) it.copy(baseline = it.baseline.orEmpty())
            else it.copy(sweeps = it.sweeps + 1, spectrum = chart.columns.toList(), lowHz = chart.low, highHz = chart.high)
        }
    }

    private fun change(r: ReceiverSource, f: (SdrReceiverResults) -> SdrReceiverResults) = survey().editSdr { it.with(r, f(it.of(r))) }

    private fun drain(p: Process, from: java.io.InputStream = p.inputStream): () -> String {
        val said = StringBuilder()
        Thread({ runCatching { from.bufferedReader().forEachLine { synchronized(said) { if (said.length < 4000) said.appendLine(it) } } } }, "sdr-log").apply { isDaemon = true; start() }
        return { Thread.sleep(150); synchronized(said) { said.toString() } }
    }

    private companion object {
        const val CONNECTING = "Connecting to the receiver\u2026"
        const val FRAMES = 8
        const val SETTLE_BYTES = 192 * 1024
        const val COLUMNS = 720
        /** hackrf_sweep reports single snapshots. Averaging this many keeps noise from looking like signals. */
        const val PASSES = 16
    }
}

/** Width of the bins asked of `hackrf_sweep`. */
const val HACKRF_BIN_HZ = 50_000L

/** A HackRF staying on one frequency, through `hackrf_transfer`. The tool starts again for every change. */
class HackRfTransfer(private val stopped: () -> Boolean, private val onProcess: (Process) -> Unit) : SdrSource {
    override val name = "HackRF"
    override val connected: Boolean get() = process?.isAlive == true
    private var process: Process? = null
    private var log: StringBuffer = StringBuffer()
    private var wanted = Triple(0L, 0, 0)
    private var running = Triple(0L, 0, 0)

    override fun setFrequency(hz: Long) { wanted = wanted.copy(first = hz) }
    override fun setSampleRate(rate: Int) { wanted = wanted.copy(second = rate) }
    override fun setGain(auto: Boolean, tenthDb: Int) { wanted = wanted.copy(third = if (auto) 440 else tenthDb) }

    override fun readFully(buf: ByteArray, len: Int) {
        // Just after another program closed it, the HackRF can be missing for a moment.
        val until = System.currentTimeMillis() + 4_000
        while (true) {
            if (process == null || running != wanted) open()
            val p = process ?: return
            if (p.inputStream.readNBytes(buf, 0, len) == len) return
            if (stopped()) return
            p.waitFor(1, TimeUnit.SECONDS)
            process = null
            if (System.currentTimeMillis() > until) throw IOException(problem(log.toString()))
            Thread.sleep(300)
        }
    }

    private fun open() {
        close()
        val exe = Hardware.onPath("hackrf_transfer") ?: throw IOException("hackrf_transfer is not installed. Run: sudo dnf install hackrf")
        val p = ProcessBuilder(listOf(exe) + arguments(wanted.first, wanted.second, wanted.third)).start()
        process = p
        onProcess(p)
        running = wanted
        val said = StringBuffer().also { log = it }
        Thread({ runCatching { p.errorStream.bufferedReader().forEachLine { if (said.length < 8_000) said.appendLine(it) } } }, "sdr-log").apply { isDaemon = true; start() }
        if (stopped()) p.destroy()
    }

    override fun close() {
        process?.let {
            it.destroy()
            // It waits for its output to be taken before it stops, so a full pipe is closed first.
            runCatching { it.inputStream.close() }
            if (!it.waitFor(3, TimeUnit.SECONDS)) it.destroyForcibly().waitFor(1, TimeUnit.SECONDS)
        }
        process = null
    }

    companion object {
        /** Receive to standard output, with the RF amplifier and antenna power off. */
        fun arguments(hz: Long, rate: Int, tenthDb: Int): List<String> {
            val (lna, vga) = HackRfGain.split(tenthDb)
            return listOf("-r", "-", "-f", "$hz", "-s", "$rate", "-l", "$lna", "-g", "$vga", "-a", "0", "-p", "0")
        }

        fun problem(said: String): String = when {
            "not found" in said.lowercase() -> "No HackRF was found. Plug it in and try again."
            "busy" in said.lowercase() -> "Another program is using the HackRF. Close it and try again."
            else -> "The HackRF stopped. ${said.lines().lastOrNull { "failed" in it }.orEmpty()}".trim()
        }
    }
}

/** One line of `hackrf_sweep` output: date, time, low Hz, high Hz, bin width, samples, then a dB value per bin. */
object HackRfSweepLine {
    class Row(val lowHz: Long, val binHz: Double, val db: FloatArray)

    fun parse(line: String): Row? {
        val c = line.split(',')
        if (c.size < 8) return null
        val low = c[2].trim().toLongOrNull() ?: return null
        val bin = c[4].trim().toDoubleOrNull()?.takeIf { it > 0 } ?: return null
        val db = FloatArray(c.size - 6)
        for (i in db.indices) db[i] = c[i + 6].trim().toFloatOrNull()?.takeIf { it.isFinite() } ?: -120f
        return Row(low, bin, db)
    }
}
