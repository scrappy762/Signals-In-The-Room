package com.redonecollective.sitr.ui

import android.content.Context
import android.net.Uri
import com.redonecollective.sitr.data.RtlTcpClient
import com.redonecollective.sitr.domain.TscmFrequencyPlan
import com.redonecollective.sitr.domain.sdr.Fft
import com.redonecollective.sitr.domain.sdr.SdrSweep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SdrUi(
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val tuner: String = "",
    val sweeping: Boolean = false,
    val preset: SdrSweep.Preset = SdrSweep.Preset.FULL,
    val gainAuto: Boolean = true,
    /** Manual gain in tenths of a dB. */
    val gainTenthDb: Int = 296,
    val snrDb: Float = 10f,
    val currentHz: Long = 0L,
    val progress: Float = 0f,
    val sweeps: Int = 0,
    val spanLowHz: Long = 0L,
    val spanHighHz: Long = 0L,
    /** Max-hold power across the sweep span, one value per display column (dBFS). */
    val spectrum: FloatArray = FloatArray(0),
    val detections: List<SdrSweep.Detection> = emptyList(),
    val baselineSet: Boolean = false,
    val message: String? = null,
)

/**
 * External SDR sweep (24 MHz – 1.7 GHz receiver). Owns the rtl_tcp connection and the sweep loop.
 * Receive-only: the driver never transmits.
 */
class SdrController(private val scope: CoroutineScope, private val context: Context) {
    companion object {
        const val COLUMNS = 720
        private const val FRAMES = 8
        /** Samples captured before the tuner settles, plus anything still buffered, are dropped. */
        private const val SETTLE_BYTES = 192 * 1024
    }

    private val range = TscmFrequencyPlan.Sdr.RANGE_24M_1_7G
    private val client = RtlTcpClient()
    private var job: Job? = null
    private var baseline: List<SdrSweep.Detection>? = null
    private var raw: List<SdrSweep.Detection> = emptyList()

    private val _ui = MutableStateFlow(SdrUi())
    val ui: StateFlow<SdrUi> = _ui.asStateFlow()

    fun driverUri(): String = RtlTcpClient.driverUri(SdrSweep.SAMPLE_RATE)

    fun noteDriverMissing() {
        _ui.update {
            it.copy(
                connecting = false,
                message = "The “Rtl-sdr driver” app (marto.rtl_tcp_andro) is not installed. " +
                    "Install its APK on this phone, plug in the receiver, then try again.",
            )
        }
    }

    fun noteDriverFailed(detail: String?) {
        _ui.update {
            it.copy(
                connecting = false,
                message = "The receiver driver did not start" + (detail?.let { d -> ": $d" } ?: ". Check the USB cable and allow USB access."),
            )
        }
    }

    fun noteConnecting() = _ui.update { it.copy(connecting = true, message = null) }

    /** Called after the driver app reports it is serving. */
    fun connect() {
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    client.connect()
                    client.setSampleRate(SdrSweep.SAMPLE_RATE)
                    val s = _ui.value
                    client.setGain(s.gainAuto, s.gainTenthDb)
                }.isSuccess
            }
            _ui.update {
                if (ok) it.copy(connected = true, connecting = false, tuner = client.tuner, message = null)
                else it.copy(connected = false, connecting = false, message = "Could not connect to the receiver driver.")
            }
        }
    }

    fun disconnect() {
        stop()
        scope.launch(Dispatchers.IO) { client.close() }
        _ui.update { it.copy(connected = false, sweeping = false, tuner = "") }
    }

    fun setPreset(preset: SdrSweep.Preset) {
        _ui.update { it.copy(preset = preset) }
        if (_ui.value.sweeping) { stop(); start() }
    }

    fun setGain(auto: Boolean, tenthDb: Int) {
        _ui.update { it.copy(gainAuto = auto, gainTenthDb = tenthDb) }
        if (_ui.value.connected) scope.launch(Dispatchers.IO) { runCatching { client.setGain(auto, tenthDb) } }
    }

    fun setThreshold(snrDb: Float) = _ui.update { it.copy(snrDb = snrDb) }

    fun start() {
        if (job?.isActive == true || !_ui.value.connected) return
        val spans = _ui.value.preset.spans(range)
        val steps = SdrSweep.steps(spans)
        if (steps.isEmpty()) return
        val low = spans.minOf { it.first }
        val high = spans.maxOf { it.second }
        _ui.update { it.copy(sweeping = true, spanLowHz = low, spanHighHz = high, spectrum = FloatArray(COLUMNS) { -120f }, message = null) }
        job = scope.launch(Dispatchers.Default) {
            val fft = Fft(SdrSweep.FFT_SIZE)
            val frameBytes = SdrSweep.FFT_SIZE * 2
            val buf = ByteArray(frameBytes * FRAMES)
            val scratch = ByteArray(32 * 1024)
            val acc = DoubleArray(SdrSweep.FFT_SIZE)
            val kept = SdrSweep.keptBins()
            try {
                while (isActive) {
                    val columns = FloatArray(COLUMNS) { -120f }
                    for ((i, center) in steps.withIndex()) {
                        if (!isActive) break
                        withContext(Dispatchers.IO) {
                            client.setFrequency(center)
                            client.skip(SETTLE_BYTES, scratch)
                            client.readFully(buf)
                        }
                        acc.fill(0.0)
                        for (f in 0 until FRAMES) fft.accumulate(buf, f * frameBytes, acc)
                        val db = fft.toDb(acc, FRAMES)
                        for (bin in kept) {
                            if (SdrSweep.isDc(bin)) continue
                            val hz = SdrSweep.binHz(center, bin)
                            if (hz < low || hz > high) continue
                            val col = (((hz - low).toDouble() / (high - low)) * (COLUMNS - 1)).toInt().coerceIn(0, COLUMNS - 1)
                            if (db[bin] > columns[col]) columns[col] = db[bin]
                        }
                        val threshold = _ui.value.snrDb
                        raw = SdrSweep.merge(raw, SdrSweep.peaks(center, db, threshold), System.currentTimeMillis())
                        if (i % 8 == 0 || i == steps.lastIndex) {
                            val shown = SdrSweep.compare(raw, baseline)
                            _ui.update {
                                it.copy(
                                    currentHz = center,
                                    progress = (i + 1).toFloat() / steps.size,
                                    spectrum = columns.copyOf(),
                                    detections = shown,
                                )
                            }
                        }
                    }
                    _ui.update { it.copy(sweeps = it.sweeps + 1) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(sweeping = false, connected = client.connected, message = "Sweep stopped: ${e.message ?: "receiver disconnected"}") }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        _ui.update { it.copy(sweeping = false) }
    }

    /** Current signals become the baseline (outside or hallway); later sweeps mark new or stronger ones. */
    fun setBaseline() {
        baseline = raw
        raw = emptyList()
        _ui.update { it.copy(baselineSet = true, detections = emptyList(), sweeps = 0, message = "Baseline saved. Now sweep the room.") }
    }

    fun clearBaseline() {
        baseline = null
        _ui.update { it.copy(baselineSet = false, detections = SdrSweep.compare(raw, null)) }
    }

    fun clearResults() {
        raw = emptyList()
        _ui.update { it.copy(detections = emptyList(), sweeps = 0) }
    }

    /** Report section text, or null when no SDR sweep has results. */
    fun reportSummary(): String? = SdrSweep.reportSummary(
        SdrSweep.compare(raw, baseline),
        baseline != null,
        _ui.value.preset.label,
        _ui.value.sweeps.coerceAtLeast(if (raw.isEmpty()) 0 else 1),
    )

    /** Signal list for email, or null when there is nothing yet. */
    fun csvText(): String? =
        if (raw.isEmpty()) null else SdrSweep.csv(SdrSweep.compare(raw, baseline), baseline != null)

    fun suggestedCsvName(): String {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
        return "TSCM-Sweep-sdr-$stamp.csv"
    }

    fun writeCsv(uri: Uri) {
        val text = SdrSweep.csv(SdrSweep.compare(raw, baseline), baseline != null)
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } != null
            }.getOrDefault(false)
            _ui.update { it.copy(message = if (ok) "Signal list saved." else "Could not save the signal list.") }
        }
    }
}
