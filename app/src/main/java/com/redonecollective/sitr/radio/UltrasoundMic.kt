package com.redonecollective.sitr.radio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.Closeable
import java.io.IOException

/**
 * The microphone, opened to reach as high as it can. Needs RECORD_AUDIO. Sound is only ever handed to the caller
 * in memory.
 */
class UltrasoundMic private constructor(private val record: AudioRecord, val name: String, val rate: Int) : Closeable {
    /** Blocks until [out] has sound. Returns the samples read. */
    fun read(out: FloatArray): Int {
        val n = record.read(out, 0, out.size, AudioRecord.READ_BLOCKING)
        if (n <= 0) throw IOException("The microphone stopped. Was it unplugged?")
        return n
    }

    /** Android sends silence when another app, such as a call, has the microphone. */
    val silenced: Boolean get() = runCatching { record.activeRecordingConfiguration?.isClientSilenced == true }.getOrDefault(false)

    override fun close() {
        runCatching { record.stop() }
        record.release()
    }

    companion object {
        private val USB = setOf(AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY)
        private const val TOP_RATE = 384_000

        @SuppressLint("MissingPermission") // The screen asks before it calls this.
        fun open(context: Context): UltrasoundMic {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val inputs = audio.getDevices(AudioManager.GET_DEVICES_INPUTS)
            val usb = inputs.firstOrNull { it.type in USB }
            val mic = usb ?: inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
            // Unprocessed sound where the phone offers it. Voice recognition is the next least filtered.
            val source = if (audio.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true") {
                MediaRecorder.AudioSource.UNPROCESSED
            } else {
                MediaRecorder.AudioSource.VOICE_RECOGNITION
            }
            val offered = usb?.sampleRates.orEmpty().filter { it in 44_100..TOP_RATE }
            // An empty list means the device takes any rate, so the usual ones are tried from the top.
            val rates = if (usb == null) listOf(48_000, 44_100) else offered.sortedDescending().ifEmpty { listOf(384_000, 250_000, 192_000, 96_000) } + listOf(48_000, 44_100)
            for (rate in rates.distinct()) {
                val record = start(source, rate, mic) ?: continue
                // Android converts silently, so what the microphone itself runs at is what counts.
                val real = runCatching { record.activeRecordingConfiguration?.format?.sampleRate }.getOrNull() ?: rate
                if (real in 44_100 until rate && rate != rates.last()) {
                    record.stop()
                    record.release()
                    val plain = start(source, real, mic) ?: continue
                    return UltrasoundMic(plain, label(usb), real)
                }
                return UltrasoundMic(record, label(usb), rate)
            }
            throw IOException("The microphone could not be opened. Close other apps using it and try again.")
        }

        private fun IntArray?.orEmpty(): List<Int> = this?.toList() ?: emptyList()

        private fun label(usb: AudioDeviceInfo?) = usb?.productName?.toString()?.ifBlank { null }?.let { "USB microphone $it" } ?: if (usb != null) "USB microphone" else "Built-in microphone"

        @SuppressLint("MissingPermission")
        private fun start(source: Int, rate: Int, mic: AudioDeviceInfo?): AudioRecord? {
            val least = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
            if (least <= 0) return null
            val record = runCatching {
                AudioRecord.Builder()
                    .setAudioSource(source)
                    .setAudioFormat(
                        AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build(),
                    )
                    // Half a second of room, so a busy phone drops nothing.
                    .setBufferSizeInBytes(maxOf(least * 2, rate * 4 / 2))
                    .build()
            }.getOrNull() ?: return null
            val ok = runCatching {
                if (mic != null) record.preferredDevice = mic
                record.startRecording()
                record.recordingState == AudioRecord.RECORDSTATE_RECORDING
            }.getOrDefault(false)
            if (!ok) record.release()
            return record.takeIf { ok }
        }
    }
}
