package com.redonecollective.sitr.domain.sdr

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin

/** Small radix-2 FFT for the external SDR sweep and the ultrasound check. Pure Kotlin, no native code. */
class Fft(val size: Int) {
    init {
        require(size >= 16 && (size and (size - 1)) == 0) { "FFT size must be a power of two" }
    }

    private val window = FloatArray(size) { i -> (0.5 - 0.5 * cos(2.0 * PI * i / (size - 1))).toFloat() }
    private val windowPower = window.fold(0.0) { acc, w -> acc + w * w }
    private val toneScale = window.sum().let { (it / 2) * (it / 2) }
    private val cosT = FloatArray(size / 2) { i -> cos(-2.0 * PI * i / size).toFloat() }
    private val sinT = FloatArray(size / 2) { i -> sin(-2.0 * PI * i / size).toFloat() }
    private val bitRev = IntArray(size).also { rev ->
        val bits = Integer.numberOfTrailingZeros(size)
        for (i in 0 until size) rev[i] = Integer.reverse(i) ushr (32 - bits)
    }
    private val re = FloatArray(size)
    private val im = FloatArray(size)

    /**
     * Adds the power spectrum of one frame of unsigned 8-bit interleaved I/Q (rtl_tcp format)
     * into [acc], already shifted so index size/2 is the tuned centre. Linear power units.
     */
    fun accumulate(iq: ByteArray, offset: Int, acc: DoubleArray, signed: Boolean = false) {
        require(acc.size == size)
        for (i in 0 until size) {
            val j = bitRev[i]
            val p = offset + 2 * i
            if (signed) {
                re[j] = iq[p] / 128f * window[i]
                im[j] = iq[p + 1] / 128f * window[i]
            } else {
                re[j] = ((iq[p].toInt() and 0xFF) - 127.5f) / 127.5f * window[i]
                im[j] = ((iq[p + 1].toInt() and 0xFF) - 127.5f) / 127.5f * window[i]
            }
        }
        transform()
        val halfSize = size / 2
        for (i in 0 until size) {
            val shifted = (i + halfSize) % size
            acc[shifted] += (re[i] * re[i] + im[i] * im[i]).toDouble()
        }
    }

    /**
     * Power of one frame of sound, from 0 Hz up to half the sample rate, into [out]. A full-scale tone reads 1.
     * [stride] steps over the other channels.
     */
    fun real(samples: FloatArray, offset: Int, stride: Int, out: FloatArray) {
        require(out.size == size / 2)
        for (i in 0 until size) {
            val j = bitRev[i]
            re[j] = samples[offset + i * stride] * window[i]
            im[j] = 0f
        }
        transform()
        for (i in out.indices) out[i] = (re[i] * re[i] + im[i] * im[i]) / toneScale
    }

    private fun transform() {
        var len = 2
        while (len <= size) {
            val half = len / 2
            val step = size / len
            var start = 0
            while (start < size) {
                var k = 0
                for (m in 0 until half) {
                    val wr = cosT[k]
                    val wi = sinT[k]
                    val a = start + m
                    val b = a + half
                    val tr = wr * re[b] - wi * im[b]
                    val ti = wr * im[b] + wi * re[b]
                    re[b] = re[a] - tr
                    im[b] = im[a] - ti
                    re[a] += tr
                    im[a] += ti
                    k += step
                }
                start += len
            }
            len = len shl 1
        }
    }

    /** Linear accumulated power to dB (relative to full scale), averaged over [frames]. */
    fun toDb(acc: DoubleArray, frames: Int): FloatArray {
        val norm = frames * windowPower
        return FloatArray(size) { i ->
            val p = acc[i] / norm
            (10.0 * log10(p.coerceAtLeast(1e-20))).toFloat()
        }
    }
}
