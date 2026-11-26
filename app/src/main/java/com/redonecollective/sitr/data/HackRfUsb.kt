package com.redonecollective.sitr.data

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeoutException

/**
 * 1 MHz – 6 GHz receiver (HackRF One and compatible) over Android's USB host API.
 *
 * Written from HackRF's documented USB vendor requests; no third-party driver or library.
 * Only the receive path is ever enabled: the transceiver is set to RECEIVE or OFF, never TRANSMIT,
 * and the front-end RF amplifier stays off.
 */
class HackRfUsb(private val usb: UsbManager, private val device: UsbDevice) : SdrSource {
    companion object {
        const val VENDOR_ID = 0x1d50
        /** HackRF One, Jawbreaker, rad1o. */
        val PRODUCT_IDS = setOf(0x6089, 0x604b, 0xcc15)

        fun find(usb: UsbManager): UsbDevice? =
            usb.deviceList.values.firstOrNull { it.vendorId == VENDOR_ID && it.productId in PRODUCT_IDS }

        private const val OUT = UsbConstants.USB_DIR_OUT or UsbConstants.USB_TYPE_VENDOR // 0x40
        private const val IN = UsbConstants.USB_DIR_IN or UsbConstants.USB_TYPE_VENDOR // 0xC0

        private const val REQ_SET_TRANSCEIVER_MODE = 1
        private const val REQ_SAMPLE_RATE_SET = 6
        private const val REQ_BASEBAND_FILTER_BANDWIDTH_SET = 7
        private const val REQ_BOARD_ID_READ = 14
        private const val REQ_SET_FREQ = 16
        private const val REQ_AMP_ENABLE = 17
        private const val REQ_SET_LNA_GAIN = 19
        private const val REQ_SET_VGA_GAIN = 20

        private const val MODE_OFF = 0
        private const val MODE_RECEIVE = 1

        /** Filter widths the MAX2837 supports, Hz. */
        private val FILTERS = intArrayOf(
            1_750_000, 2_500_000, 3_500_000, 5_000_000, 5_500_000, 6_000_000, 7_000_000, 8_000_000,
            9_000_000, 10_000_000, 12_000_000, 14_000_000, 15_000_000, 20_000_000, 24_000_000, 28_000_000,
        )

        /** Widest supported filter at or below 75% of the sample rate. */
        fun filterFor(sampleRate: Int): Int = FILTERS.lastOrNull { it <= sampleRate * 3 / 4 } ?: FILTERS.first()

        /** Manual gain split: LNA in 8 dB steps (0–40), VGA in 2 dB steps (0–62). */
        fun gainSplit(tenthDb: Int): Pair<Int, Int> {
            val db = (tenthDb / 10).coerceIn(0, 102)
            val lna = ((db * 4 / 10) / 8 * 8).coerceIn(0, 40)
            val vga = ((db - lna) / 2 * 2).coerceIn(0, 62)
            return lna to vga
        }

        private const val TIMEOUT_MS = 1_000L
        /** Same request size and depth RF Analyzer uses, so the receiver always has somewhere to send. */
        private const val REQUEST_BYTES = 16 * 1024
        private const val REQUESTS = 16
    }

    private var conn: UsbDeviceConnection? = null
    private var iface: UsbInterface? = null
    private var bulkIn: UsbEndpoint? = null
    private val requests = ArrayList<UsbRequest>()
    /** Completed request being copied out, and its buffer. */
    private var current: UsbRequest? = null
    private var currentBuf: ByteBuffer? = null

    override var name: String = "HackRF"
        private set

    override val connected: Boolean get() = conn != null

    @Throws(IOException::class)
    fun open() {
        close()
        val c = usb.openDevice(device) ?: throw IOException("Could not open the USB receiver. Allow USB access and try again.")
        val i = device.getInterface(0)
        if (!c.claimInterface(i, true)) {
            c.close()
            throw IOException("The USB receiver is busy in another app.")
        }
        var ep: UsbEndpoint? = null
        for (n in 0 until i.endpointCount) {
            val e = i.getEndpoint(n)
            if (e.type == UsbConstants.USB_ENDPOINT_XFER_BULK && e.direction == UsbConstants.USB_DIR_IN) ep = e
        }
        if (ep == null) {
            c.releaseInterface(i)
            c.close()
            throw IOException("This USB device has no receive endpoint.")
        }
        conn = c
        iface = i
        bulkIn = ep
        name = when (readByte(REQ_BOARD_ID_READ)) {
            0 -> "Jellybean"
            1 -> "Jawbreaker"
            2, 4 -> "HackRF One"
            3 -> "rad1o"
            5 -> "HackRF One r9"
            else -> "HackRF"
        }
        control(REQ_SET_TRANSCEIVER_MODE, MODE_OFF)
        control(REQ_AMP_ENABLE, 0)
    }

    /**
     * Start streaming samples. Call after sample rate, frequency and gain are set.
     * Queues [REQUESTS] reads up front and keeps them queued while reading.
     */
    @Throws(IOException::class)
    fun startReceive() {
        val c = conn ?: throw IOException("Not connected")
        val ep = bulkIn ?: throw IOException("Not connected")
        stopRequests()
        control(REQ_SET_TRANSCEIVER_MODE, MODE_RECEIVE)
        repeat(REQUESTS) {
            val r = UsbRequest()
            if (!r.initialize(c, ep)) throw IOException("Could not set up USB reads.")
            val b = ByteBuffer.allocateDirect(REQUEST_BYTES)
            r.clientData = b
            if (!r.queue(b)) throw IOException("Could not queue USB reads.")
            requests += r
        }
    }

    private fun requeue(r: UsbRequest, b: ByteBuffer) {
        b.clear()
        r.queue(b)
    }

    private fun stopRequests() {
        for (r in requests) {
            runCatching { r.cancel() }
            runCatching { r.close() }
        }
        requests.clear()
        current = null
        currentBuf = null
    }

    override fun setSampleRate(rate: Int) {
        val data = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(rate).putInt(1).array()
        controlOut(REQ_SAMPLE_RATE_SET, 0, 0, data)
        val bw = filterFor(rate)
        control(REQ_BASEBAND_FILTER_BANDWIDTH_SET, bw and 0xFFFF, bw ushr 16)
    }

    override fun setFrequency(hz: Long) {
        val mhz = (hz / 1_000_000L).toInt()
        val rest = (hz % 1_000_000L).toInt()
        val data = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(mhz).putInt(rest).array()
        controlOut(REQ_SET_FREQ, 0, 0, data)
    }

    override fun setGain(auto: Boolean, tenthDb: Int) {
        // HackRF has no automatic gain; "auto" is a sensible indoor default.
        val (lna, vga) = if (auto) 24 to 20 else gainSplit(tenthDb)
        readByte(REQ_SET_LNA_GAIN, index = lna)
        readByte(REQ_SET_VGA_GAIN, index = vga)
        control(REQ_AMP_ENABLE, 0)
    }

    override fun readFully(buf: ByteArray, len: Int) {
        val c = conn ?: throw IOException("Not connected")
        if (requests.isEmpty()) startReceive()
        var off = 0
        var misses = 0
        while (off < len) {
            val b = currentBuf
            val r = current
            if (b != null && r != null && b.hasRemaining()) {
                val n = minOf(b.remaining(), len - off)
                b.get(buf, off, n)
                off += n
                if (!b.hasRemaining()) {
                    requeue(r, b)
                    current = null
                    currentBuf = null
                }
                continue
            }
            val done = try {
                c.requestWait(TIMEOUT_MS)
            } catch (_: TimeoutException) {
                null
            }
            if (done == null) {
                if (++misses >= 3) {
                    // One recovery attempt: restart the stream, as unplug/replug would.
                    if (misses == 3) {
                        runCatching { startReceive() }
                        continue
                    }
                    throw IOException("The USB receiver stopped sending samples.")
                }
                continue
            }
            misses = 0
            val db = done.clientData as? ByteBuffer ?: continue
            db.flip()
            if (!db.hasRemaining()) {
                requeue(done, db)
                continue
            }
            current = done
            currentBuf = db
        }
    }

    override fun close() {
        val c = conn
        stopRequests()
        if (c != null) {
            runCatching { c.controlTransfer(OUT, REQ_SET_TRANSCEIVER_MODE, MODE_OFF, 0, null, 0, TIMEOUT_MS.toInt()) }
            iface?.let { runCatching { c.releaseInterface(it) } }
            runCatching { c.close() }
        }
        conn = null
        iface = null
        bulkIn = null
    }

    @Throws(IOException::class)
    private fun control(request: Int, value: Int, index: Int = 0) {
        val c = conn ?: throw IOException("Not connected")
        if (c.controlTransfer(OUT, request, value, index, null, 0, TIMEOUT_MS.toInt()) < 0) {
            throw IOException("The USB receiver did not accept a setting.")
        }
    }

    @Throws(IOException::class)
    private fun controlOut(request: Int, value: Int, index: Int, data: ByteArray) {
        val c = conn ?: throw IOException("Not connected")
        if (c.controlTransfer(OUT, request, value, index, data, data.size, TIMEOUT_MS.toInt()) != data.size) {
            throw IOException("The USB receiver did not accept a setting.")
        }
    }

    @Throws(IOException::class)
    private fun readByte(request: Int, value: Int = 0, index: Int = 0): Int {
        val c = conn ?: throw IOException("Not connected")
        val b = ByteArray(1)
        if (c.controlTransfer(IN, request, value, index, b, 1, TIMEOUT_MS.toInt()) != 1) {
            throw IOException("The USB receiver did not answer.")
        }
        return b[0].toInt() and 0xFF
    }
}
