package com.redonecollective.sitr.domain.sdr

import com.redonecollective.sitr.domain.TscmFrequencyPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class SdrSweepTest {
    private val n = SdrSweep.FFT_SIZE

    /** Unsigned 8-bit I/Q frames holding one tone [offsetHz] from centre, plus a little noise. */
    private fun tone(offsetHz: Double, frames: Int, amp: Double = 0.5): ByteArray {
        val rnd = java.util.Random(7)
        val out = ByteArray(n * 2 * frames)
        for (k in 0 until n * frames) {
            val ph = 2 * PI * offsetHz * k / SdrSweep.SAMPLE_RATE
            val i = amp * cos(ph) + rnd.nextGaussian() * 0.01
            val q = amp * sin(ph) + rnd.nextGaussian() * 0.01
            out[2 * k] = (127.5 + 127.5 * i).roundToInt().coerceIn(0, 255).toByte()
            out[2 * k + 1] = (127.5 + 127.5 * q).roundToInt().coerceIn(0, 255).toByte()
        }
        return out
    }

    private fun spectrum(offsetHz: Double): FloatArray {
        val fft = Fft(n)
        val frames = 4
        val iq = tone(offsetHz, frames)
        val acc = DoubleArray(n)
        for (f in 0 until frames) fft.accumulate(iq, f * n * 2, acc)
        return fft.toDb(acc, frames)
    }

    @Test
    fun fftPutsAToneInTheRightBin() {
        val db = spectrum(300_000.0)
        val peak = db.indices.maxByOrNull { db[it] }!!
        val hz = SdrSweep.binHz(433_000_000L, peak)
        assertTrue("got $hz", abs(hz - 433_300_000L) <= SdrSweep.BIN_HZ * 1.5)
    }

    @Test
    fun peaksFindTheToneAndIgnoreTheFloor() {
        val db = spectrum(-450_000.0)
        val peaks = SdrSweep.peaks(162_000_000L, db, snrDb = 10f)
        assertEquals(1, peaks.size)
        assertTrue(abs(peaks[0].hz - 161_550_000L) <= SdrSweep.BIN_HZ * 1.5)
        assertTrue(peaks[0].snrDb > 20f)
    }

    @Test
    fun stepsCoverTheSpanWithoutGaps() {
        val steps = SdrSweep.steps(listOf(400_000_000L to 434_000_000L))
        assertEquals(17, steps.size)
        assertEquals(401_000_000L, steps.first())
        for ((a, b) in steps.zipWithNext()) assertEquals(SdrSweep.STEP_HZ, b - a)
        val full = SdrSweep.steps(SdrSweep.Preset.FULL.spans(TscmFrequencyPlan.Sdr.RANGE_24M_1_7G))
        assertTrue(full.size in 860..880)
    }

    @Test
    fun mergeAndBaselineCompare() {
        val p1 = SdrSweep.Peak(433_920_000L, -40f, -80f, 10_000)
        val p2 = SdrSweep.Peak(433_925_000L, -35f, -80f, 10_000)
        val merged = SdrSweep.merge(SdrSweep.merge(emptyList(), listOf(p1), 1L), listOf(p2), 2L)
        assertEquals(1, merged.size)
        assertEquals(433_925_000L, merged[0].hz)
        assertEquals(2, merged[0].hits)
        val baseline = listOf(merged[0].copy(peakDb = -60f))
        val room = SdrSweep.merge(merged, listOf(SdrSweep.Peak(171_845_000L, -50f, -85f, 5_000)), 3L)
        val compared = SdrSweep.compare(room, baseline)
        assertEquals(SdrSweep.Versus.STRONGER, compared.first { it.hz == 433_925_000L }.versus)
        assertEquals(SdrSweep.Versus.NEW, compared.first { it.hz == 171_845_000L }.versus)
    }

    @Test
    fun classifyRanksAListedHotChannelOverASpur() {
        val bodyWire = SdrSweep.Detection(171_845_000L, -50f, -80f, 0, 0, 3, 5_000, SdrSweep.Versus.NEW)
        val spur = SdrSweep.Detection(SdrSweep.CRYSTAL_HZ * 10, -50f, -80f, 0, 0, 3, 5_000)
        val vb = SdrSweep.classify(bodyWire)
        val vs = SdrSweep.classify(spur)
        assertTrue(vb.listed.isNotEmpty())
        assertTrue(vb.hottest)
        assertTrue(vs.spur)
        assertTrue(vb.score > vs.score)
        assertTrue(vb.notes().contains("listed channel"))
        assertFalse(SdrSweep.isCrystalSpur(433_920_000L))
    }

    @Test
    fun csvHasAHeaderAndQuotesNotes() {
        val d = SdrSweep.Detection(433_920_000L, -40f, -80f, 1, 2, 2, 10_000)
        val csv = SdrSweep.csv(listOf(d), baselineSet = false).lines()
        assertTrue(csv[0].startsWith("frequency_mhz,"))
        assertTrue(csv[1].startsWith("433.9200,"))
    }

    @Test
    fun reportSummaryRanksAgainstTheFrequencyList() {
        val list = listOf(
            SdrSweep.Detection(171_845_000L, -50f, -82f, 0, 0, 4, 5_000, SdrSweep.Versus.NEW),
            SdrSweep.Detection(98_100_000L, -30f, -80f, 0, 0, 9, 150_000, SdrSweep.Versus.SAME),
            SdrSweep.Detection(SdrSweep.CRYSTAL_HZ * 10, -60f, -80f, 0, 0, 9, 3_000, SdrSweep.Versus.SAME),
        )
        val text = SdrSweep.reportSummary(list, baselineSet = true, presetLabel = "Full range", sweeps = 3)!!
        assertTrue(text.contains("2 signals above the noise floor"))
        assertTrue(text.contains("1 receiver spur filtered"))
        assertTrue(text.contains("171.8450 MHz"))
        assertTrue(text.contains("NEW"))
        assertTrue(text.contains("FM broadcast"))
        assertFalse(text.contains("288.0000 MHz"))
        assertEquals(null, SdrSweep.reportSummary(emptyList(), false, "Full range", 0))
    }

    @Test
    fun wideReceiverConfigSignedSamplesAndImages() {
        val c = SdrSweep.HACKRF
        // Signed 8-bit I/Q: a tone lands in the right bin.
        val n = c.fftSize
        val iq = ByteArray(n * 2)
        val offset = 2_000_000.0
        for (k in 0 until n) {
            val ph = 2 * PI * offset * k / c.sampleRate
            iq[2 * k] = (64 * cos(ph)).roundToInt().toByte()
            iq[2 * k + 1] = (64 * sin(ph)).roundToInt().toByte()
        }
        val fft = Fft(n)
        val acc = DoubleArray(n)
        fft.accumulate(iq, 0, acc, signed = true)
        val db = fft.toDb(acc, 1)
        val peak = db.indices.maxByOrNull { db[it] }!!
        assertTrue(abs(SdrSweep.binHz(2_400_000_000L, peak, c) - 2_402_000_000L) <= c.binHz * 1.5)
        // Steps cover 1 MHz - 6 GHz in 14 MHz slices.
        val steps = SdrSweep.steps(SdrSweep.Preset.FULL.spans(TscmFrequencyPlan.Sdr.RANGE_1M_6G), c)
        assertTrue(steps.size in 420..440)
        // A 30 dB weaker mirror across the centre is dropped as an image.
        val spec = FloatArray(n) { -90f }
        val bin = n / 2 + 300
        val mirror = n / 2 - 300
        spec[bin] = -30f
        spec[mirror] = -60f
        val peaks = SdrSweep.peaks(2_400_000_000L, spec, 10f, c)
        assertEquals(1, peaks.size)
        assertTrue(peaks[0].hz > 2_400_000_000L)
        // No crystal-spur filtering for this receiver.
        val d = SdrSweep.Detection(SdrSweep.CRYSTAL_HZ * 10, -50f, -80f, 0, 0, 1, 1_000)
        assertFalse(SdrSweep.classify(d, null).spur)
    }

    @Test
    fun redOneAdditionsScoreModernBands() {
        // 850 MHz cellular uplink: a lead even though the guide calls 800-900 MHz innocent cellular.
        val uplink = SdrSweep.classify(SdrSweep.Detection(836_500_000L, -45f, -85f, 0, 0, 2, 200_000))
        assertTrue(uplink.additions.any { it.kind == TscmFrequencyPlan.Kind.CELL_UPLINK })
        assertEquals(TscmFrequencyPlan.Threat.HIGH, uplink.threat)
        assertTrue(uplink.notes().contains("Red One list"))
        // The downlink half of the same band stays innocent.
        val downlink = SdrSweep.classify(SdrSweep.Detection(881_500_000L, -45f, -85f, 0, 0, 2, 200_000))
        assertTrue(downlink.additions.isEmpty())
        assertTrue(uplink.score > downlink.score)
        // 5.8 GHz video: no guide band, extreme from the additions.
        val video = SdrSweep.classify(SdrSweep.Detection(5_800_000_000L, -40f, -80f, 0, 0, 1, 6_000_000), null)
        assertEquals(null, video.band)
        assertEquals(TscmFrequencyPlan.Threat.EXTREME, video.threat)
        assertEquals("5.8 GHz analog video", video.bandName)
        // Narrow GPS L1 is satellites; wide energy is a possible jammer.
        val narrow = SdrSweep.classify(SdrSweep.Detection(1_575_420_000L, -70f, -80f, 0, 0, 1, 5_000))
        val wide = SdrSweep.classify(SdrSweep.Detection(1_575_420_000L, -50f, -80f, 0, 0, 1, 4_000_000))
        assertFalse(narrow.jammer)
        assertTrue(wide.jammer)
        assertTrue(wide.score > narrow.score)
        // A Qi charger at 140 kHz is marked innocent from the Red One list.
        val qi = SdrSweep.classify(SdrSweep.Detection(140_000L, -40f, -80f, 0, 0, 1, 2_000), null)
        assertTrue(qi.innocent.any { it.from == TscmFrequencyPlan.Source.RED_ONE })
    }

    @Test
    fun reportModelDropsNoiseAndInnocentFromPriority() {
        val list = listOf(
            // Heard once in five scans: noise, dropped.
            SdrSweep.Detection(171_845_000L, -50f, -82f, 0, 0, 1, 5_000, SdrSweep.Versus.NEW),
            // New Wi-Fi: likely innocent, not a priority even though new.
            SdrSweep.Detection(2_405_037_000L, -40f, -80f, 0, 0, 3, 20_000, SdrSweep.Versus.NEW),
            // 5.8 GHz video, heard 4 times: priority.
            SdrSweep.Detection(5_800_000_000L, -45f, -80f, 0, 0, 4, 6_000_000, SdrSweep.Versus.NEW),
        )
        val (text, rf) = SdrSweep.reportModel(list, true, "Full range", 5, spurHz = null, rangeLabel = "1 MHz \u2013 6 GHz")!!
        assertEquals(1, rf.rows.size)
        assertEquals("5.8 GHz video", rf.rows[0].why)
        assertEquals("NEW", rf.rows[0].base)
        assertTrue(rf.rows[0].high)
        assertTrue(rf.facts.any { it.first == "Signals" && it.second.startsWith("2 confirmed") })
        assertTrue(rf.innocent.contains("Wi-Fi"))
        assertFalse(text.contains("171.8450"))
        // Harmonic notes stop after a few dozen multiples.
        assertTrue(TscmFrequencyPlan.harmonicsOf(56_894_500L).isEmpty())
    }
}
