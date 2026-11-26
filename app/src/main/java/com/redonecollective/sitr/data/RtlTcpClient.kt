package com.redonecollective.sitr.data

import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer

/**
 * rtl_tcp client for the external 24 MHz – 1.7 GHz receiver.
 *
 * The free "Rtl-sdr driver" app (marto.rtl_tcp_andro, the same driver RF Analyzer and SDR Touch
 * use) owns the USB receiver and serves unsigned 8-bit I/Q on 127.0.0.1. Nothing leaves the phone.
 */
class RtlTcpClient(private val port: Int = PORT) {
    companion object {
        const val PORT = 14423
        const val DRIVER_PACKAGE = "marto.rtl_tcp_andro"

        /** URI the driver app understands: listen on this phone only, one client. */
        fun driverUri(sampleRate: Int, port: Int = PORT): String =
            "iqsrc://-a 127.0.0.1 -p $port -n 1 -s $sampleRate"

        private const val CMD_FREQ: Byte = 0x01
        private const val CMD_RATE: Byte = 0x02
        private const val CMD_GAIN_MODE: Byte = 0x03
        private const val CMD_GAIN: Byte = 0x04
        private const val CMD_PPM: Byte = 0x05
        private const val CMD_AGC: Byte = 0x08
    }

    private var socket: Socket? = null
    private var input: DataInputStream? = null
    private var output: OutputStream? = null

    /** Tuner chip name from the driver's greeting, e.g. "R820T". */
    var tuner: String = ""
        private set

    val connected: Boolean get() = socket?.isConnected == true && socket?.isClosed == false

    @Throws(IOException::class)
    fun connect(timeoutMs: Int = 3_000) {
        close()
        val s = Socket()
        // A small buffer keeps old samples from piling up between frequency steps.
        s.receiveBufferSize = 64 * 1024
        s.tcpNoDelay = true
        s.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
        s.soTimeout = 5_000
        val din = DataInputStream(s.getInputStream().buffered(64 * 1024))
        val header = ByteArray(12)
        din.readFully(header)
        if (header[0] != 'R'.code.toByte() || header[1] != 'T'.code.toByte() ||
            header[2] != 'L'.code.toByte() || header[3] != '0'.code.toByte()
        ) {
            s.close()
            throw IOException("Not an rtl_tcp server")
        }
        tuner = when (ByteBuffer.wrap(header, 4, 4).int) {
            1 -> "E4000"
            2 -> "FC0012"
            3 -> "FC0013"
            4 -> "FC2580"
            5 -> "R820T"
            6 -> "R828D"
            else -> "unknown tuner"
        }
        socket = s
        input = din
        output = s.getOutputStream()
    }

    fun close() {
        runCatching { socket?.close() }
        socket = null
        input = null
        output = null
    }

    @Throws(IOException::class)
    private fun send(cmd: Byte, value: Int) {
        val out = output ?: throw IOException("Not connected")
        val buf = ByteBuffer.allocate(5).put(cmd).putInt(value).array()
        synchronized(this) { out.write(buf); out.flush() }
    }

    fun setFrequency(hz: Long) = send(CMD_FREQ, hz.toInt())
    fun setSampleRate(rate: Int) = send(CMD_RATE, rate)
    fun setPpm(ppm: Int) = send(CMD_PPM, ppm)

    /** Auto gain, or manual gain in tenths of a dB (e.g. 296 = 29.6 dB). */
    fun setGain(auto: Boolean, tenthDb: Int) {
        send(CMD_GAIN_MODE, if (auto) 0 else 1)
        send(CMD_AGC, if (auto) 1 else 0)
        if (!auto) send(CMD_GAIN, tenthDb)
    }

    @Throws(IOException::class)
    fun readFully(buf: ByteArray, len: Int = buf.size) {
        (input ?: throw IOException("Not connected")).readFully(buf, 0, len)
    }

    /** Throw away [bytes] of samples, e.g. those captured before the tuner settled. */
    @Throws(IOException::class)
    fun skip(bytes: Int, scratch: ByteArray) {
        var left = bytes
        while (left > 0) {
            val n = minOf(left, scratch.size)
            readFully(scratch, n)
            left -= n
        }
    }
}
