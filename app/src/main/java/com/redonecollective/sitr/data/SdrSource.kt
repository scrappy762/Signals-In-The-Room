package com.redonecollective.sitr.data

import java.io.IOException

/** One external receiver the sweep can tune and read. Receive-only. */
interface SdrSource {
    /** Shown on the Spectrum screen, e.g. "R820T" or "HackRF One". */
    val name: String
    val connected: Boolean

    @Throws(IOException::class)
    fun setSampleRate(rate: Int)

    @Throws(IOException::class)
    fun setFrequency(hz: Long)

    /** Automatic gain, or manual gain in tenths of a dB. */
    @Throws(IOException::class)
    fun setGain(auto: Boolean, tenthDb: Int)

    @Throws(IOException::class)
    fun readFully(buf: ByteArray, len: Int = buf.size)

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

    fun close()
}
