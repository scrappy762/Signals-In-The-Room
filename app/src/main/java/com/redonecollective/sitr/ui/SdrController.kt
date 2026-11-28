package com.redonecollective.sitr.ui

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import com.redonecollective.sitr.data.HackRfUsb
import com.redonecollective.sitr.data.RtlTcpClient
import com.redonecollective.sitr.data.SdrSource
import com.redonecollective.sitr.domain.ReceiverSource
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
    val receiver: ReceiverSource = ReceiverSource.SDR_24M_1_7G,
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
 * External SDR sweep. Drives either the 24 MHz – 1.7 GHz receiver (through the Rtl-sdr driver app)
 * or the 1 MHz – 6 GHz receiver (HackRF over USB). Receive-only: neither is ever set to transmit.
 */
class SdrController(private val scope: CoroutineScope, private val context: Context) {
    companion object {
        const val LOCKED_MESSAGE = "External receivers need an active subscription. Open Settings \u2192 Activation."
        const val COLUMNS = 720
        private const val FRAMES = 8
        /** Samples captured before the tuner settles, plus anything still buffered, are dropped. */
        private const val SETTLE_BYTES = 192 * 1024
    }

    private val rtl = RtlTcpClient()
    private var hackrf: HackRfUsb? = null
    private var source: SdrSource? = null
    private var job: Job? = null
    /** Each receiver keeps its own results, so switching receivers mid-sweep loses nothing. */
    private class Store {
        var raw: List<SdrSweep.Detection> = emptyList()
        var baseline: List<SdrSweep.Detection>? = null
        var sweeps: Int = 0
        var preset: SdrSweep.Preset = SdrSweep.Preset.FULL
        /** Last complete pass, for the report chart. */
        var spectrum: FloatArray? = null
        var lowHz: Long = 0L
        var highHz: Long = 0L
        /** Hardware name reported when it connected, for the operator summary. */
        var tuner: String = ""
    }

    /** Same signal across scans: wider for the 20 MS/s receiver's coarser bins. */
    private fun mergeHzFor(c: SdrSweep.Config): Long = maxOf(SdrSweep.MERGE_HZ, (2 * c.binHz).toLong())

    private fun baselineTolFor(c: SdrSweep.Config): Long = maxOf(SdrSweep.MERGE_HZ, (3 * c.binHz).toLong())

    private val stores = HashMap<ReceiverSource, Store>()

    private fun storeFor(r: ReceiverSource): Store = synchronized(stores) { stores.getOrPut(r) { Store() } }

    private var raw: List<SdrSweep.Detection>
        get() = storeFor(_ui.value.receiver).raw
        set(v) { storeFor(_ui.value.receiver).raw = v }

    private var baseline: List<SdrSweep.Detection>?
        get() = storeFor(_ui.value.receiver).baseline
        set(v) { storeFor(_ui.value.receiver).baseline = v }

    private val _ui = MutableStateFlow(SdrUi())
    val ui: StateFlow<SdrUi> = _ui.asStateFlow()

    val isWide: Boolean get() = _ui.value.receiver == ReceiverSource.SDR_1M_6G
    private val cfg: SdrSweep.Config get() = if (isWide) SdrSweep.HACKRF else SdrSweep.RTL
    private val range: TscmFrequencyPlan.Sdr
        get() = _ui.value.receiver.range() ?: TscmFrequencyPlan.Sdr.RANGE_24M_1_7G
    private val rangeLabel: String
        get() = if (isWide) "1 MHz \u2013 6 GHz" else "24 MHz \u2013 1.7 GHz"

    /** Follows the receiver picked in Settings. Switching drops any open connection. */
    fun setReceiver(receiver: ReceiverSource) {
        if (receiver == _ui.value.receiver || !receiver.isSdr) return
        disconnect()
        val st = storeFor(receiver)
        _ui.update {
            SdrUi(
                receiver = receiver,
                gainAuto = it.gainAuto,
                gainTenthDb = it.gainTenthDb,
                // The 20 MS/s receiver needs a higher threshold to keep noise out.
                snrDb = if (receiver == ReceiverSource.SDR_1M_6G) 14f else 10f,
                preset = st.preset,
                sweeps = st.sweeps,
                baselineSet = st.baseline != null,
                detections = SdrSweep.compare(st.raw, st.baseline, baselineTolFor(cfgFor(receiver))),
            )
        }
    }

    /**
     * A new recorded sweep (session) started: earlier signal lists are cleared on every receiver so the
     * report only holds this sweep. Baselines are kept, so one taken outside still applies to the room.
     */
    fun newSession() {
        synchronized(stores) {
            for (st in stores.values) {
                st.raw = emptyList()
                st.sweeps = 0
            }
        }
        _ui.update { it.copy(detections = emptyList(), sweeps = 0) }
    }

    fun driverUri(): String = RtlTcpClient.driverUri(SdrSweep.SAMPLE_RATE)

    /**
     * 1 MHz – 6 GHz receiver: find it on USB, ask Android for access if needed, then open it.
     * No separate driver app.
     */
    /** Whether the subscription allows the external receivers. Set by the view model. */
    var allowed: () -> Boolean = { true }

    private fun locked(): Boolean {
        if (allowed()) return false
        _ui.update { it.copy(connecting = false, message = LOCKED_MESSAGE) }
        return true
    }

    fun connectHackRf() {
        if (locked()) return
        val usb = context.getSystemService(Context.USB_SERVICE) as? UsbManager
        val device = usb?.let { HackRfUsb.find(it) }
        if (usb == null || device == null) {
            _ui.update { it.copy(connecting = false, message = usbDiagnosis(usb)) }
            return
        }
        _ui.update { it.copy(connecting = true, message = null) }
        if (usb.hasPermission(device)) {
            openHackRf(usb, device)
            return
        }
        val action = "${context.packageName}.USB_PERMISSION"
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                runCatching { context.unregisterReceiver(this) }
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                if (granted) {
                    openHackRf(usb, device)
                } else {
                    _ui.update { it.copy(connecting = false, message = "USB access was not allowed.") }
                }
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val pending = PendingIntent.getBroadcast(context, 0, Intent(action).setPackage(context.packageName), flags)
        usb.requestPermission(device, pending)
    }

    /** Plain-language reason no receiver was found, listing what the tablet does see on USB. */
    private fun usbDiagnosis(usb: UsbManager?): String {
        if (usb == null) return "This device has no USB host support, so it cannot use an external receiver."
        val seen = usb.deviceList.values.toList()
        if (seen.isEmpty()) {
            return "The tablet sees no USB devices at all, so the problem is the connection, not the app. " +
                "Check: OTG is switched on in Settings (search \u201cOTG\u201d); the cable carries data, not " +
                "just charge; the OTG adapter is on the tablet end; the PortaPack is in HackRF mode. " +
                "Try another cable or a powered OTG hub."
        }
        val list = seen.joinToString("; ") { d ->
            val name = runCatching { listOfNotNull(d.manufacturerName, d.productName).joinToString(" ") }.getOrDefault("").ifBlank { "unnamed device" }
            String.format(java.util.Locale.US, "%s (%04x:%04x)", name, d.vendorId, d.productId)
        }
        val family = seen.firstOrNull { it.vendorId == HackRfUsb.VENDOR_ID }
        return if (family != null) {
            "A HackRF-family device is connected, but not in receiver mode " +
                String.format(java.util.Locale.US, "(%04x:%04x). ", family.vendorId, family.productId) +
                "On a PortaPack choose HackRF mode, then unplug and replug. If it was started holding the DFU " +
                "button, restart it normally. USB devices seen: $list"
        } else {
            "No 1 MHz \u2013 6 GHz receiver found. USB devices the tablet sees: $list. " +
                "If your receiver is listed with a different ID, send this message to support."
        }
    }

    private fun openHackRf(usb: UsbManager, device: UsbDevice) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val radio = HackRfUsb(usb, device)
                    radio.open()
                    radio.setSampleRate(SdrSweep.HACKRF.sampleRate)
                    radio.setFrequency(100_000_000L)
                    val s = _ui.value
                    radio.setGain(s.gainAuto, s.gainTenthDb)
                    radio.startReceive()
                    radio
                }
            }
            result.onSuccess { radio ->
                hackrf = radio
                source = radio
                storeFor(_ui.value.receiver).tuner = radio.name
                _ui.update { it.copy(connected = true, connecting = false, tuner = radio.name, message = null) }
            }.onFailure { e ->
                _ui.update { it.copy(connected = false, connecting = false, message = e.message ?: "Could not open the receiver.") }
            }
        }
    }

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
        if (locked()) return
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    rtl.connect()
                    rtl.setSampleRate(SdrSweep.SAMPLE_RATE)
                    val s = _ui.value
                    rtl.setGain(s.gainAuto, s.gainTenthDb)
                }.isSuccess
            }
            if (ok) {
                source = rtl
                storeFor(_ui.value.receiver).tuner = rtl.tuner
            }
            _ui.update {
                if (ok) it.copy(connected = true, connecting = false, tuner = rtl.tuner, message = null)
                else it.copy(connected = false, connecting = false, message = "Could not connect to the receiver driver.")
            }
        }
    }

    fun disconnect() {
        stop()
        val closing = source
        source = null
        hackrf = null
        scope.launch(Dispatchers.IO) { closing?.close() }
        _ui.update { it.copy(connected = false, sweeping = false, tuner = "") }
    }

    fun setPreset(preset: SdrSweep.Preset) {
        storeFor(_ui.value.receiver).preset = preset
        _ui.update { it.copy(preset = preset) }
        if (_ui.value.sweeping) { stop(); start() }
    }

    fun setGain(auto: Boolean, tenthDb: Int) {
        _ui.update { it.copy(gainAuto = auto, gainTenthDb = tenthDb) }
        val radio = source
        if (_ui.value.connected && radio != null) scope.launch(Dispatchers.IO) { runCatching { radio.setGain(auto, tenthDb) } }
    }

    fun setThreshold(snrDb: Float) = _ui.update { it.copy(snrDb = snrDb) }

    fun start() {
        if (job?.isActive == true || !_ui.value.connected) return
        if (locked()) return
        val radio = source ?: return
        val c = cfg
        val spans = _ui.value.preset.spans(range)
        val steps = SdrSweep.steps(spans, c)
        if (steps.isEmpty()) return
        val low = spans.minOf { it.first }
        val high = spans.maxOf { it.second }
        _ui.update { it.copy(sweeping = true, spanLowHz = low, spanHighHz = high, spectrum = FloatArray(COLUMNS) { -120f }, message = null) }
        job = scope.launch(Dispatchers.Default) {
            val fft = Fft(c.fftSize)
            val frameBytes = c.fftSize * 2
            val buf = ByteArray(frameBytes * FRAMES)
            val scratch = ByteArray(64 * 1024)
            val acc = DoubleArray(c.fftSize)
            val kept = SdrSweep.keptBins(c)
            // At 20 MS/s the HackRF fills buffers ten times faster, so more is dropped after each retune.
            val settle = if (c.signedSamples) SETTLE_BYTES * 4 else SETTLE_BYTES
            try {
                while (isActive) {
                    val columns = FloatArray(COLUMNS) { -120f }
                    for ((i, center) in steps.withIndex()) {
                        if (!isActive) break
                        withContext(Dispatchers.IO) {
                            radio.setFrequency(center)
                            radio.skip(settle, scratch)
                            radio.readFully(buf)
                        }
                        acc.fill(0.0)
                        for (f in 0 until FRAMES) fft.accumulate(buf, f * frameBytes, acc, c.signedSamples)
                        val db = fft.toDb(acc, FRAMES)
                        for (bin in kept) {
                            if (SdrSweep.isDc(bin, c)) continue
                            val hz = SdrSweep.binHz(center, bin, c)
                            if (hz < low || hz > high) continue
                            val col = (((hz - low).toDouble() / (high - low)) * (COLUMNS - 1)).toInt().coerceIn(0, COLUMNS - 1)
                            if (db[bin] > columns[col]) columns[col] = db[bin]
                        }
                        val threshold = _ui.value.snrDb
                        raw = SdrSweep.merge(raw, SdrSweep.peaks(center, db, threshold, c), System.currentTimeMillis(), mergeHzFor(c))
                        if (i % 8 == 0 || i == steps.lastIndex) {
                            val shown = SdrSweep.compare(raw, baseline, baselineTolFor(c))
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
                    storeFor(_ui.value.receiver).apply {
                        sweeps += 1
                        spectrum = columns.copyOf()
                        lowHz = low
                        highHz = high
                    }
                    _ui.update { it.copy(sweeps = it.sweeps + 1) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(sweeping = false, message = "Sweep stopped: ${e.message ?: "receiver disconnected"}", connected = radio.connected) }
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
        storeFor(_ui.value.receiver).sweeps = 0
        _ui.update { it.copy(baselineSet = true, detections = emptyList(), sweeps = 0, message = "Baseline saved. Now scan the room.") }
    }

    fun clearBaseline() {
        baseline = null
        _ui.update { it.copy(baselineSet = false, detections = SdrSweep.compare(raw, null)) }
    }

    fun clearResults() {
        raw = emptyList()
        storeFor(_ui.value.receiver).sweeps = 0
        _ui.update { it.copy(detections = emptyList(), sweeps = 0) }
    }

    private fun cfgFor(r: ReceiverSource) = if (r == ReceiverSource.SDR_1M_6G) SdrSweep.HACKRF else SdrSweep.RTL

    private fun rangeFor(r: ReceiverSource) = if (r == ReceiverSource.SDR_1M_6G) "1 MHz \u2013 6 GHz" else "24 MHz \u2013 1.7 GHz"

    private val sdrReceivers = listOf(ReceiverSource.SDR_24M_1_7G, ReceiverSource.SDR_1M_6G)

    /** One report section per receiver that has results this sweep: title, text copy, PDF layout. */
    fun reportSections(): List<Triple<String, String, com.redonecollective.sitr.domain.RfReport>> = sdrReceivers.mapNotNull { r ->
        val st = storeFor(r)
        if (st.raw.isEmpty()) return@mapNotNull null
        val c = cfgFor(r)
        val (body, rf) = SdrSweep.reportModel(
            SdrSweep.compare(st.raw, st.baseline, baselineTolFor(c)),
            st.baseline != null,
            st.preset.label,
            st.sweeps.coerceAtLeast(1),
            receiverLabel = "External SDR, ${rangeFor(r)}",
            spurHz = c.spurHz,
            rangeLabel = rangeFor(r),
            spectrum = st.spectrum,
            lowHz = st.lowHz,
            highHz = st.highHz,
        ) ?: return@mapNotNull null
        Triple("RF spectrum sweep \u2014 ${rangeFor(r)}", body, rf)
    }

    /** What each receiver used in this Sweep contributes to the operator summary. */
    fun operatorInputs(): List<com.redonecollective.sitr.domain.OperatorSummary.SdrInput> = sdrReceivers.mapNotNull { r ->
        val st = storeFor(r)
        if (st.sweeps <= 0 && st.raw.isEmpty()) return@mapNotNull null
        val rows = reportSections().firstOrNull { it.first.endsWith(rangeFor(r)) }?.third?.rows.orEmpty()
        com.redonecollective.sitr.domain.OperatorSummary.SdrInput(
            rangeLabel = rangeFor(r),
            tuner = st.tuner,
            sweeps = st.sweeps.coerceAtLeast(if (st.raw.isEmpty()) 0 else 1),
            baselineUsed = st.baseline != null,
            rows = rows,
        )
    }

    /** Range labels of the receivers not used in this Sweep. */
    fun unusedLabels(): List<String> = sdrReceivers.filter { r ->
        val st = storeFor(r)
        st.sweeps <= 0 && st.raw.isEmpty()
    }.map { "External SDR ${rangeFor(it)}" }

    /** One signal list per receiver with results, for email: file tag to CSV text. */
    fun csvFiles(): List<Pair<String, String>> = sdrReceivers.mapNotNull { r ->
        val st = storeFor(r)
        if (st.raw.isEmpty()) return@mapNotNull null
        val tag = if (r == ReceiverSource.SDR_1M_6G) "1M-6G" else "24M-1.7G"
        tag to SdrSweep.csv(SdrSweep.compare(st.raw, st.baseline, baselineTolFor(cfgFor(r))), st.baseline != null, cfgFor(r).spurHz)
    }

    fun suggestedCsvName(): String {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
        val tag = if (isWide) "1M-6G" else "24M-1.7G"
        return "TSCM-Sweep-sdr-$tag-$stamp.csv"
    }

    fun writeCsv(uri: Uri) {
        val text = SdrSweep.csv(SdrSweep.compare(raw, baseline), baseline != null, cfg.spurHz)
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } != null
            }.getOrDefault(false)
            _ui.update { it.copy(message = if (ok) "Signal list saved." else "Could not save the signal list.") }
        }
    }
}
