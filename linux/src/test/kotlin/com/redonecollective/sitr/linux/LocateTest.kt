package com.redonecollective.sitr.linux

import com.redonecollective.sitr.data.SdrLocator
import com.redonecollective.sitr.data.SdrSource
import com.redonecollective.sitr.domain.ReceiverSource
import com.redonecollective.sitr.domain.sdr.Locate
import com.redonecollective.sitr.domain.sdr.LocateTarget
import com.redonecollective.sitr.domain.sdr.LocateTrend
import com.redonecollective.sitr.domain.sdr.LocateView
import com.redonecollective.sitr.domain.sdr.SdrSweep
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Locating one signal, with made-up receivers that answer to tuning and gain. */
class LocateTest {
    /** Runs for [seconds] of radio time and returns every reading. */
    private fun run(target: LocateTarget, seconds: Int, walk: (Double) -> Double = { 0.0 }): List<LocateView> {
        val out = ArrayList<LocateView>()
        SdrLocator(DemoReceiver(realTime = false, walk = walk), false, target).run({ out.size < seconds * 10 }) { out += it }
        return out
    }

    @Test fun findsTheSignalNearTheClickAndCentersOnIt() {
        val v = run(LocateTarget(433_905_000L, 0, 60_000L), 2).last()
        assertTrue(v.found)
        assertTrue("${v.hz}", abs(v.hz - 433_920_000L) < 4_000)
        assertTrue("${v.widthHz}", v.widthHz in 15_000L..40_000L)
        assertTrue("${v.overDb}", v.overDb in 25..60)
        assertTrue(v.tickMs!! < 1_000)
    }

    @Test fun theNumberFollowsTheDistanceEvenWhenTheGainHasToDrop() {
        // 45 dB nearer over 20 seconds: more than an 8-bit receiver can show at one gain.
        val got = run(LocateTarget(433_920_000L, 14_000, 25_000L), 30) { (it - 5).coerceIn(0.0, 20.0) * 2.25 }
        val start = got[30].overDb
        val end = got.last().overDb
        assertTrue("$start to $end", end - start in 41..49)
        assertEquals(end.toDouble(), got.last().best.toDouble(), 2.0)
        assertEquals(LocateTrend.STRONGER, got[150].trend)
        assertEquals(LocateTrend.SAME, got.take(48).last().trend)
        for ((a, b) in got.drop(30).zipWithNext()) assertTrue("jumped from ${a.overDb} to ${b.overDb}", abs(a.overDb - b.overDb) <= 4)
        assertEquals(LocateTrend.WEAKER, run(LocateTarget(433_920_000L, 14_000, 25_000L), 14) { -it * 1.5 }.last().trend)
    }

    @Test fun anEmptyPlaceReadsAsNothing() {
        val v = run(LocateTarget(300_000_000L, 0, 500_000L), 5).last()
        assertFalse(v.found)
        assertEquals(0, v.overDb)
        assertNull(v.tickMs)
        assertEquals(LocateTrend.LOST, v.trend)
    }

    @Test fun shortBurstsAreFoundAndHeldBetweenThem() {
        val v = run(LocateTarget(434_420_000L, 0, 30_000L), 6)
        assertTrue(v.last().found)
        assertTrue("${v.last().hz}", abs(v.last().hz - 434_420_000L) < 4_000)
        assertTrue("${v.last().best}", v.last().best >= 15)
    }

    @Test fun aClickOnTheLiveViewSwitchesSignal() {
        val got = ArrayList<LocateView>()
        lateinit var l: SdrLocator
        l = SdrLocator(DemoReceiver(realTime = false) { 0.0 }, false, LocateTarget(97_100_000L, 0, 100_000L))
        l.run({ got.size < 40 }) {
            got += it
            if (got.size == 20) l.follow(Locate.near(97_890_000L, it.highHz - it.lowHz))
        }
        assertTrue("${got[19].hz}", abs(got[19].hz - 97_100_000L) < 40_000)
        assertTrue("${got.last().hz}", abs(got.last().hz - 97_900_000L) < 40_000)
        // Wide FM is measured over its whole width.
        assertTrue("${got.last().widthHz}", got.last().widthHz > 80_000)
    }

    /** A HackRF hears signed samples at a higher rate, and wide video needs its widest setting. */
    private class Tone(val hz: Long, val db: Double) : SdrSource {
        override val name = "test"
        override val connected = true
        var rate = 0
        private var center = 0L
        private var gain = 0.0
        private var n = 0L
        private val rnd = java.util.Random(3)
        private val hiss = DoubleArray(1 shl 16) { rnd.nextGaussian() }
        override fun setSampleRate(rate: Int) { this.rate = rate }
        override fun setFrequency(hz: Long) { center = hz }
        override fun setGain(auto: Boolean, tenthDb: Int) { gain = tenthDb / 10.0 }
        override fun close() {}
        override fun readFully(buf: ByteArray, len: Int) {
            val a = 10.0.pow((db + gain) / 20)
            for (i in 0 until len / 2) {
                val ph = 2 * PI * ((n * (hz - center)) % rate) / rate
                n++
                buf[2 * i] = (127 * a * cos(ph) + 2 * hiss[(n * 3 % 65_536).toInt()] + 3).toInt().coerceIn(-128, 127).toByte()
                buf[2 * i + 1] = (127 * a * sin(ph) + 2 * hiss[((n * 5 + 77) % 65_536).toInt()]).toInt().coerceIn(-128, 127).toByte()
            }
        }
    }

    @Test fun hackRfTunesBesideTheSignalAndPlacesIt() {
        for (hz in listOf(2_000_000L, 915_000_000L, 5_800_000_000L)) for (width in listOf(20_000L, 6_000_000L)) {
            val radio = Tone(hz, -70.0)
            var v: LocateView? = null
            var n = 0
            SdrLocator(radio, true, LocateTarget(hz + 40_000, width, 100_000L)).run({ n < 6 }) { v = it; n++ }
            assertEquals(if (width > 3_000_000L) 20_000_000 else 8_000_000, radio.rate)
            assertTrue("$hz: ${v!!.hz}", v!!.found && abs(v!!.hz - hz) < 6_000)
            assertTrue("$hz: ${v!!.overDb}", v!!.overDb > 8)
        }
    }

    @Test fun aClickPicksTheStrongSignalNearItAndOtherwiseThePlace() {
        fun d(hz: Long, db: Float) = SdrSweep.Detection(hz, db, -50f, 0, 0, 1, 12_000)
        val heard = listOf(d(433_920_000L, -20f), d(434_900_000L, -40f), d(460_000_000L, -10f))
        assertEquals(433_920_000L, Locate.pick(heard, 434_600_000L, 3_000_000L, 2_400_000L, 2_343.0).hz)
        assertEquals(434_900_000L, Locate.pick(heard, 434_900_000L, 1, 2_400_000L, 2_343.0).hz)
        val empty = Locate.pick(heard, 300_000_000L, 3_000_000L, 2_400_000L, 2_343.0)
        assertEquals(300_000_000L to 2_400_000L, empty.hz to empty.tolHz)
    }

    @Test fun hackrfTransferOnlyReceives() {
        val a = HackRfTransfer.arguments(433_600_000L, 8_000_000, 440)
        assertEquals("-r - -f 433600000 -s 8000000 -l 16 -g 28 -a 0 -p 0", a.joinToString(" "))
        assertFalse(a.any { it in setOf("-t", "-c", "-x") })
        assertTrue("No HackRF" in HackRfTransfer.problem("hackrf_open() failed: HackRF not found (-5)"))
    }

    private fun waitFor(what: () -> Boolean) {
        val until = System.currentTimeMillis() + 15_000
        while (!what()) {
            assertTrue("timed out", System.currentTimeMillis() < until)
            Thread.sleep(50)
        }
    }

    @Test fun clickingTheDemoChartLocatesBesideACapture() {
        loadLookups()
        val dir = createTempDirectory("sitr").toFile()
        try {
            val app = App(JobStore(File(dir, "jobs")), emptyList())
            app.create("Demo", demo = true)
            app.start(Phase.ROOM, "Office", "demo0", null, "SDR_24M_1_7G", "FULL")
            waitFor { app.state()["rf"]!!.jsonArray.isNotEmpty() }
            app.locate("SDR_24M_1_7G", 434_100_000L, 3_000_000L, live = false)
            fun now(): JsonObject = app.located()
            waitFor { now()["found"]?.jsonPrimitive?.boolean == true }
            assertTrue(now()["mhz"]!!.jsonPrimitive.content.startsWith("433.9"))
            waitFor { now()["over"]!!.jsonPrimitive.int > 10 }
            assertTrue("data-low" in now()["svg"]!!.jsonPrimitive.content)
            app.stop()
            assertTrue("locating outlives the capture", now()["running"]!!.jsonPrimitive.boolean)
            app.stopLocating()
            assertFalse(now()["running"]!!.jsonPrimitive.boolean)
            app.close()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun withoutAReceiverBothScanAndLocateSayWhyAndLetGo() {
        val job = Survey(Job("20260101-000000", "Test", createdAt = 1))
        val s = SdrScanner { job }
        s.start(ReceiverSource.SDR_1M_6G, SdrSweep.Preset.HOTTEST)
        waitFor { !s.state.running }
        assertTrue(s.state.message.isNotEmpty())
        s.locate(ReceiverSource.SDR_1M_6G, LocateTarget(433_920_000L, 0, 25_000L), demo = false)
        waitFor { !s.locating.running }
        assertTrue(s.locating.message.isNotEmpty())
    }
}
