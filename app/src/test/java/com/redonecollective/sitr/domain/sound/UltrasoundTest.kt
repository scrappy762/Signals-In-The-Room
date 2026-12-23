package com.redonecollective.sitr.domain.sound

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

class UltrasoundTest {
    private fun amp(db: Double) = 10.0.pow(db / 20)

    private fun listen(rate: Int, sec: Double, channels: Int = 1, noiseDb: Double = -80.0, on: Ultrasound = Ultrasound(rate, channels), sound: (Double) -> Double): Pair<Ultrasound, SoundResults> {
        val rnd = Random(3)
        val n = (rate * sec).toInt()
        val x = FloatArray(n * channels)
        for (i in 0 until n) {
            val v = sound(i.toDouble() / rate)
            // The signal is on the last channel only.
            for (c in 0 until channels) x[i * channels + c] = ((if (c == channels - 1) v else 0.0) + amp(noiseDb) * rnd.nextGaussian()).toFloat()
        }
        var r = SoundResults()
        var now = 1_000L
        on.feed(x) { r = r.heard(it, now, on.blockSec, "Test mic", on.view.topHz); now += 85 }
        return on to r
    }

    private fun tone(hz: Double, db: Double) = { t: Double -> amp(db) * sin(2 * PI * hz * t) }

    @Test fun findsATone() {
        val (_, r) = listen(48_000, 4.0, sound = tone(19_200.0, -70.0))
        assertEquals(1, r.raw.size)
        assertTrue(abs(r.raw[0].hz - 19_200) <= 12)
        assertEquals(-70f, r.raw[0].db, 2.5f)
        assertTrue(r.raw[0].heardSec > 3f)
    }

    @Test fun noiseAloneGivesNothing() {
        for (rate in listOf(44_100, 48_000, 192_000)) {
            val (u, r) = listen(rate, 40.0, channels = 2) { 0.0 }
            assertEquals("$rate", emptyList<Tone>(), r.raw)
            assertTrue("$rate ${u.view.topHz}", u.view.topHz > rate / 2 - 1_100)
        }
    }

    @Test fun hearsHighTonesWithAFastMicrophone() {
        val (_, r) = listen(192_000, 3.0, sound = tone(40_000.0, -65.0))
        assertTrue(abs(r.raw.single().hz - 40_000) <= 12)
    }

    @Test fun twoToneBeaconInShortBurstsIsHeard() {
        val (_, r) = listen(48_000, 5.0) { t -> tone(if ((t * 5).toInt() % 2 == 0) 18_500.0 else 19_500.0, -65.0)(t) }
        assertTrue(r.raw.any { abs(it.hz - 18_500) < 60 } && r.raw.any { abs(it.hz - 19_500) < 60 })
        assertTrue(r.raw.none { it.wide })
    }

    @Test fun usesTheMicrophoneThatHearsIt() {
        val (_, r) = listen(48_000, 3.0, channels = 2, sound = tone(20_000.0, -65.0))
        assertEquals(1, r.raw.size)
    }

    @Test fun speechBandIsIgnored() {
        val (_, r) = listen(48_000, 3.0) { t -> tone(3_000.0, -20.0)(t) + tone(9_000.0, -30.0)(t) }
        assertEquals(emptyList<Tone>(), r.raw)
    }

    @Test fun oneClickIsNotATone() {
        val (_, r) = listen(48_000, 4.0) { t -> if (t in 1.0..1.06) tone(19_000.0, -50.0)(t) else 0.0 }
        assertEquals(emptyList<Tone>(), r.raw)
    }

    /** Sound cut at 16 kHz by whatever is behind the microphone must not read as a clean result. */
    @Test fun noticesAMicrophoneThatStopsShort() {
        val rnd = Random(5)
        // Noise made of many tones below 16 kHz, over a much lower floor.
        val parts = List(300) { Triple(500 + it * 51.0 + rnd.nextInt(9), rnd.nextDouble() * 6.28, amp(-75.0)) }
        val (u, r) = listen(48_000, 3.0, noiseDb = -115.0) { t -> parts.sumOf { (f, p, a) -> a * sin(2 * PI * f * t + p) } }
        assertTrue("${u.view.topHz}", u.view.topHz in 15_000..17_000)
        assertTrue(r.reach().contains("cannot check for ultrasound"))
        assertEquals(emptyList<Tone>(), r.raw)
    }

    @Test fun mutedMicrophoneIsReported() {
        val u = Ultrasound(48_000, 1)
        u.feed(FloatArray(48_000 * 2)) { assertTrue(it.isEmpty()) }
        assertTrue(u.view.silent)
        assertEquals(0, u.view.topHz)
        val (v, _) = listen(48_000, 2.0) { 0.0 }
        assertFalse(v.view.silent)
    }

    @Test fun broadNoiseIsOneFinding() {
        val rnd = Random(9)
        val parts = List(400) { Triple(24_000.0 + rnd.nextDouble() * 3_000, rnd.nextDouble() * 6.28, amp(-62.0)) }
        val (_, r) = listen(96_000, 4.0) { t -> parts.sumOf { (f, p, a) -> a * sin(2 * PI * f * t + p) } }
        val wide = r.raw.filter { it.wide }
        assertEquals(1, wide.size)
        assertTrue(abs(wide[0].hz - 25_500) < 800)
    }

    @Test fun followsLevelUpAndDown() {
        val u = Ultrasound(48_000, 1)
        u.track(19_000)
        listen(48_000, 2.0, on = u, sound = tone(19_000.0, -75.0))
        val far = u.view.track!!.overDb
        listen(48_000, 2.0, on = u, sound = tone(19_000.0, -55.0))
        val near = u.view.track!!.overDb
        assertEquals(20, near - far, 3)
        listen(48_000, 2.0, on = u) { 0.0 }
        assertEquals(0, u.view.track!!.overDb)
        assertEquals(near, u.view.track!!.best, 3)
        u.track(null)
        listen(48_000, 0.2, on = u) { 0.0 }
        assertNull(u.view.track)
    }

    private fun assertEquals(want: Int, got: Int, within: Int) = assertTrue("$got, want $want", abs(want - got) <= within)

    @Test fun comparesWithOutside() {
        val outside = SoundResults().heard(listOf(SoundPeak(19_000, -70f, 20f), SoundPeak(21_000, -70f, 20f)), 1, 60f, "A", 23_000).asBaseline()
        assertFalse(outside.used)
        fun room(mic: String) = outside.heard(listOf(SoundPeak(19_010, -69f, 21f), SoundPeak(20_000, -70f, 20f), SoundPeak(21_000, -60f, 30f), SoundPeak(40_000, -60f, 30f)), 2, 60f, mic, 90_000)
            .compared().associate { it.tone.hz to it.versus }
        assertEquals(mapOf(19_010 to SoundVersus.SAME, 20_000 to SoundVersus.NEW, 21_000 to SoundVersus.STRONGER, 40_000 to SoundVersus.NONE), room("A"))
        // A different microphone reads levels differently, so "stronger" would mean nothing.
        assertEquals(SoundVersus.SAME, room("B")[21_000])
    }

    @Test fun reportSaysWhatWasNotHeard() {
        val r = SoundResults().heard(emptyList(), 1, 61f, "Built-in", 20_500)
        assertTrue(r.reportText().contains("No ultrasonic sound stood out"))
        assertTrue(r.reportText().contains("about 20 kHz") || r.reportText().contains("about 21 kHz"))
        assertTrue(r.reportText().contains("No outside reference"))
    }
}
