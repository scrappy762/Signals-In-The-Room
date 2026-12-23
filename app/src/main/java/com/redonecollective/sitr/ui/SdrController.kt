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
import com.redonecollective.sitr.data.SdrLocator
import com.redonecollective.sitr.data.SdrSource
import com.redonecollective.sitr.data.SdrStore
import com.redonecollective.sitr.domain.ReceiverSource
import com.redonecollective.sitr.domain.TscmFrequencyPlan
import com.redonecollective.sitr.domain.sdr.Fft
import com.redonecollective.sitr.domain.sdr.Locate
import com.redonecollective.sitr.domain.sdr.LocateTarget
import com.redonecollective.sitr.domain.sdr.LocateView
import com.redonecollective.sitr.domain.sdr.SdrResults
import com.redonecollective.sitr.domain.sdr.SdrSweep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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
    /** Staying on one signal to walk it down. A scan in progress waits. */
    val locating: Boolean = false,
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
class SdrController(
    private val scope: CoroutineScope,
    private val context: Context,
    private val store: SdrStore,
    private val openSitId: () -> String?,
) {
    companion object {
        const val COLUMNS = 720
        private const val FRAMES = 8
        /** Samples captured before the tuner settles, plus anything still buffered, are dropped. */
        private const val SETTLE_BYTES = 192 * 1024
    }

    private val rtl = RtlTcpClient()
    private var hackrf: HackRfUsb? = null
    private var source: SdrSource? = null
    private var job: Job? = null
    @Volatile private var finder: SdrLocator? = null
    /** The scan was running when locating began, so it carries on afterwards. */
    private var scanWaits = false
    private val r: ReceiverSource get() = _ui.value.receiver

    private val _ui = MutableStateFlow(SdrUi())
    val ui: StateFlow<SdrUi> = _ui.asStateFlow()

    private val _located = MutableStateFlow<LocateView?>(null)
    /** The live reading of the signal being located. Null when not locating, or before the first reading. */
    val located: StateFlow<LocateView?> = _located.asStateFlow()

    val isWide: Boolean get() = _ui.value.receiver == ReceiverSource.SDR_1M_6G
    private val cfg: SdrSweep.Config get() = if (isWide) SdrSweep.HACKRF else SdrSweep.RTL
    private val range: TscmFrequencyPlan.Sdr
        get() = _ui.value.receiver.range() ?: TscmFrequencyPlan.Sdr.RANGE_24M_1_7G
    private val rangeLabel: String
        get() = if (isWide) "1 MHz \u2013 6 GHz" else "24 MHz \u2013 1.7 GHz"

    val saved: StateFlow<SdrStore.Status> get() = store.status

    /** Follows the receiver picked in Settings. Switching drops any open connection. */
    fun setReceiver(receiver: ReceiverSource) {
        if (receiver == _ui.value.receiver || !receiver.isSdr) return
        disconnect()
        _ui.update {
            SdrUi(
                receiver = receiver,
                gainAuto = it.gainAuto,
                gainTenthDb = it.gainTenthDb,
                // The 20 MS/s receiver needs a higher threshold to keep noise out.
                snrDb = if (receiver == ReceiverSource.SDR_1M_6G) 14f else 10f,
            )
        }
        showStored()
    }

    init {
        // Saved results arriving at launch, and a new or deleted sweep, replace what is on screen.
        scope.launch { store.status.map { it.resets }.distinctUntilChanged().collect { showStored() } }
    }

    private fun showStored() {
        val st = store.results().of(r)
        val shown = store.results().compared(r)
        _ui.update {
            val base = it.copy(detections = shown, sweeps = st.sweeps, baselineSet = st.baseline != null)
            // A scan in progress keeps its own chart and range.
            if (it.sweeping) base else base.copy(
                preset = st.preset,
                spectrum = st.spectrum.toFloatArray(),
                spanLowHz = st.lowHz,
                spanHighHz = st.highHz,
            )
        }
    }

    fun driverUri(): String = RtlTcpClient.driverUri(SdrSweep.SAMPLE_RATE)

    /**
     * 1 MHz – 6 GHz receiver: find it on USB, ask Android for access if needed, then open it.
     * No separate driver app.
     */
    fun connectHackRf() {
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
                store.update(r) { it.copy(tuner = radio.name) }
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
                store.update(r) { it.copy(tuner = rtl.tuner) }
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
        store.update(r) { it.copy(preset = preset) }
        _ui.update { it.copy(preset = preset) }
        if (_ui.value.sweeping) { stop(); start() }
    }

    fun setGain(auto: Boolean, tenthDb: Int) {
        _ui.update { it.copy(gainAuto = auto, gainTenthDb = tenthDb) }
        val radio = source
        // Locating sets the gain itself. The next scan takes this one up.
        if (_ui.value.connected && !_ui.value.locating && radio != null) scope.launch(Dispatchers.IO) { runCatching { radio.setGain(auto, tenthDb) } }
    }

    fun setThreshold(snrDb: Float) = _ui.update { it.copy(snrDb = snrDb) }

    fun start() {
        if (_ui.value.sweeping || !_ui.value.connected) return
        val radio = source ?: return
        val before = job
        scanWaits = false
        val c = cfg
        val spans = _ui.value.preset.spans(range)
        val steps = SdrSweep.steps(spans, c)
        if (steps.isEmpty()) return
        val low = spans.minOf { it.first }
        val high = spans.maxOf { it.second }
        _ui.update { it.copy(sweeping = true, locating = false, spanLowHz = low, spanHighHz = high, spectrum = FloatArray(COLUMNS) { -120f }, message = null) }
        // Fixed for this scan, so a receiver picked mid-capture can't be given these signals.
        val scanned = r
        job = scope.launch(Dispatchers.Default) {
            // Two readers would each get half of the samples.
            before?.cancelAndJoin()
            _located.value = null
            withContext(Dispatchers.IO) { store.beginScan(System.currentTimeMillis(), openSitId()) }
            val fft = Fft(c.fftSize)
            val frameBytes = c.fftSize * 2
            val buf = ByteArray(frameBytes * FRAMES)
            val scratch = ByteArray(64 * 1024)
            val acc = DoubleArray(c.fftSize)
            val kept = SdrSweep.keptBins(c)
            // At 20 MS/s the HackRF fills buffers ten times faster, so more is dropped after each retune.
            val settle = if (c.signedSamples) SETTLE_BYTES * 4 else SETTLE_BYTES
            try {
                // Locating may have left the receiver at another rate and gain.
                withContext(Dispatchers.IO) {
                    val s = _ui.value
                    radio.setSampleRate(c.sampleRate)
                    radio.setGain(s.gainAuto, s.gainTenthDb)
                }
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
                        val peaks = SdrSweep.peaks(center, db, threshold, c)
                        val now = System.currentTimeMillis()
                        if (peaks.isNotEmpty()) {
                            store.update(scanned) { it.copy(raw = SdrSweep.merge(it.raw, peaks, now, SdrResults.mergeHzFor(c))) }
                        }
                        if (i % 8 == 0 || i == steps.lastIndex) {
                            val shown = store.results().compared(scanned)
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
                    if (!isActive) break
                    store.update(scanned) {
                        it.copy(sweeps = it.sweeps + 1, spectrum = columns.toList(), lowHz = low, highHz = high)
                    }
                    store.saveSoon()
                    _ui.update { it.copy(sweeps = it.sweeps + 1) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                store.saveSoon()
                _ui.update { it.copy(sweeping = false, message = "Sweep stopped: ${e.message ?: "receiver disconnected"}", connected = radio.connected) }
            }
        }
    }

    fun stop() {
        // Kept, so that whatever comes next can wait until this one has let go of the receiver.
        job?.cancel()
        scanWaits = false
        store.saveSoon()
        _located.value = null
        _ui.update { it.copy(sweeping = false, locating = false) }
    }

    /** Locates the signal at a tap on the chart, or watches the place itself when none was heard there. */
    fun locateAt(hz: Long, reachHz: Long) {
        val s = _ui.value
        val column = (s.spanHighHz - s.spanLowHz) / COLUMNS
        locate(Locate.pick(s.detections, hz, reachHz, column, cfg.binHz))
    }

    fun locate(d: SdrSweep.Detection) = locate(Locate.of(d, cfg.binHz))

    /** Switches to another signal in the live view. */
    fun follow(hz: Long) {
        val v = _located.value ?: return
        finder?.follow(Locate.near(hz.coerceIn(v.lowHz, v.highHz), v.highHz - v.lowHz))
    }

    private fun locate(target: LocateTarget) {
        val radio = source
        if (!_ui.value.connected || radio == null) {
            _ui.update { it.copy(message = "Connect the receiver first, then tap the signal again.") }
            return
        }
        val before = job
        val wide = isWide
        scanWaits = scanWaits || _ui.value.sweeping
        _located.value = null
        _ui.update { it.copy(sweeping = false, locating = true, message = null) }
        store.saveSoon()
        job = scope.launch(Dispatchers.IO) {
            before?.cancelAndJoin()
            val mine = coroutineContext[Job]
            try {
                val f = SdrLocator(radio, wide, target)
                finder = f
                f.run({ isActive }) { if (isActive && job === mine) _located.value = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isActive) {
                    scanWaits = false
                    _located.value = null
                    _ui.update { it.copy(locating = false, message = "Locating stopped: ${e.message ?: "receiver disconnected"}", connected = radio.connected) }
                }
            }
        }
    }

    fun stopLocating() {
        if (!_ui.value.locating) return
        val scan = scanWaits
        stop()
        if (scan) start()
    }

    /** Current signals become the baseline (outside or hallway); later sweeps mark new or stronger ones. */
    fun setBaseline() {
        store.update(r) { it.copy(baseline = it.raw, raw = emptyList(), sweeps = 0) }
        store.saveSoon()
        _ui.update { it.copy(baselineSet = true, detections = emptyList(), sweeps = 0, message = "Baseline saved. Now scan the room.") }
    }

    fun clearBaseline() {
        val left = store.update(r) { it.copy(baseline = null) }
        store.saveSoon()
        _ui.update { it.copy(baselineSet = false, detections = left.compared(r)) }
    }

    fun clearResults() {
        store.update(r) { it.copy(raw = emptyList(), sweeps = 0) }
        store.saveSoon()
        _ui.update { it.copy(detections = emptyList(), sweeps = 0) }
    }

    fun suggestedCsvName(): String {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
        val tag = if (isWide) "1M-6G" else "24M-1.7G"
        return "TSCM-Sweep-sdr-$tag-$stamp.csv"
    }

    fun writeCsv(uri: Uri) {
        val held = store.results()
        val text = SdrSweep.csv(held.compared(r), held.of(r).baseline != null, cfg.spurHz)
        scope.launch(Dispatchers.IO) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) } != null
            }.getOrDefault(false)
            _ui.update { it.copy(message = if (ok) "Signal list saved." else "Could not save the signal list.") }
        }
    }
}
