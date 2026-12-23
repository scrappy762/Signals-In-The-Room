package com.redonecollective.sitr.linux

import com.redonecollective.sitr.domain.sound.SoundPeak
import com.redonecollective.sitr.domain.sound.SoundResults
import com.redonecollective.sitr.domain.sound.Ultrasound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundTest {
    @Test fun listsMicrophonesUsbFirst() {
        val mics = Mics.parse(
            """
            **** List of CAPTURE Hardware Devices ****
            card 0: sofhdadsp [sof-hda-dsp], device 0: HDA Analog (*) []
              Subdevices: 1/1
            card 0: sofhdadsp [sof-hda-dsp], device 6: DMIC (*) []
              Subdevices: 1/1
            card 1: r4 [UltraMic 384K 16 bit r4], device 0: USB Audio [USB Audio]
            """.trimIndent(),
        )
        assertEquals(listOf("hw:CARD=r4,DEV=0", "hw:CARD=sofhdadsp,DEV=6", "hw:CARD=sofhdadsp,DEV=0"), mics.map { it.device })
        assertEquals("sof-hda-dsp, DMIC", mics[1].name)
    }

    @Test fun picksTheFastestAndDeepestTheHardwareOffers() {
        val laptop = "HW Params of device \"hw:0,6\":\n--------------------\nACCESS:  MMAP_INTERLEAVED RW_INTERLEAVED\nFORMAT:  S16_LE S32_LE\nCHANNELS: [2 4]\nRATE: [48000 96000]\n"
        assertEquals(MicFormat("S32_LE", 2, 96_000), Mics.parseParams(laptop))
        assertEquals(MicFormat("S16_LE", 1, 384_000), Mics.parseParams("FORMAT:  S16_LE\nCHANNELS: 1\nRATE: 384000\n"))
        assertEquals(384_000, Mics.parseParams("FORMAT:  S16_LE\nCHANNELS: 1\nRATE: [8000 768000]\n")!!.rate)
        assertNull(Mics.parseParams("arecord: main:831: audio open error: Device or resource busy\n"))
        assertEquals(48_000, Listener.realRate("Warning: rate is not accurate (requested = 192000Hz, got = 48000Hz)"))
        assertNull(Listener.realRate("Recording raw data 'stdin' : Signed 32 bit Little Endian, Rate 48000 Hz, Mono"))
    }

    @Test fun readsEverySampleSize() {
        val out = FloatArray(2)
        MicFormat("S16_LE", 1, 48_000).decode(byteArrayOf(0, 0x40, 0, 0xC0.toByte()), 2, out)
        assertEquals(listOf(0.5f, -0.5f), out.toList())
        MicFormat("S24_3LE", 1, 48_000).decode(byteArrayOf(0, 0, 0x40, 0, 0, 0xC0.toByte()), 2, out)
        assertEquals(listOf(0.5f, -0.5f), out.toList())
        MicFormat("S32_LE", 1, 48_000).decode(byteArrayOf(0, 0, 0, 0x40, 0, 0, 0, 0xC0.toByte()), 2, out)
        assertEquals(listOf(0.5f, -0.5f), out.toList())
    }

    private fun demo(room: Boolean): SoundResults {
        val u = Ultrasound(96_000, 1)
        val x = FloatArray(96_000 * 6).also { DemoSound(96_000, room).fill(it) }
        var r = SoundResults()
        var t = 0L
        u.feed(x) { r = r.heard(it, t++, u.blockSec, "Demo microphone", u.view.topHz, outside = !room, zone = if (room) "Office" else "") }
        return r
    }

    private fun job(sound: SoundResults) = Job("20260101-000000", "Test", createdAt = 1).let { it.copy(sdr = it.sdr.copy(sound = sound)) }

    @Test fun onlyWhatIsNewInTheRoomIsFlaggedAndReported() {
        val outside = demo(room = false)
        val room = demo(room = true)
        val job = job(room.copy(baseline = outside.baseline, baselineSeconds = outside.baselineSeconds, baselineMic = outside.baselineMic, baselineTopHz = outside.baselineTopHz))
        val leads = Screening.leads(job)
        assertEquals(setOf("18.5 kHz", "19.5 kHz", "40.0 kHz"), leads.map { it.identifier }.toSet())
        assertTrue(leads.all { it.source == "Ultrasound" && "Not heard outside" in it.why })
        val html = Report(job).html()
        assertTrue("6. Ultrasonic sound" in html && "7. Cross-source" in html && "10. Conclusion" in html)
        assertTrue("18.5" in Report(job).files().getValue("ultrasound.csv"))
        assertFalse("No ultrasound check" in html)
    }

    @Test fun withoutACheckTheReportSaysSoAndKeepsItsNumbers() {
        val html = Report(job(SoundResults())).html()
        assertTrue("No ultrasound check" in html && "6. Cross-source" in html)
        assertFalse("Ultrasonic sound</h2>" in html)
    }

    @Test fun aSweepingSoundIsOneItem() {
        val peaks = (0 until 12).map { SoundPeak(20_000 + it * 700, -60f, 30f) }
        val got = SoundResults().heard(peaks, 1, 3f, "Mic", 48_000)
        assertEquals("SOUND:many", Screening.leads(job(got)).single().key)
    }
}
