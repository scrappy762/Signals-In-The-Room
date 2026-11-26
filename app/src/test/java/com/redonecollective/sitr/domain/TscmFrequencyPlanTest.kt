package com.redonecollective.sitr.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TscmFrequencyPlanTest {
    private val plan = TscmFrequencyPlan

    @Test
    fun bandsAreOrderedAndDoNotOverlap() {
        for ((a, b) in plan.bands.zipWithNext()) {
            assertTrue("${a.name} before ${b.name}", a.startHz < a.endHz)
            assertTrue("${a.name} overlaps ${b.name}", a.endHz <= b.startHz)
        }
        assertEquals(31, plan.bands.size)
    }

    @Test
    fun everyChannelSitsInsideABand() {
        for (c in plan.channels) {
            assertNotNull("no band for ${c.hz}", plan.bandAt(c.hz))
        }
    }

    @Test
    fun lookupsFindTheGuideExamples() {
        assertEquals("UHF-5", plan.bandAt(433_920_000)?.name)
        assertTrue(plan.channelsNear(433_925_000).any { it.hz == 433_920_000L })
        assertTrue(plan.innocentAt(433_920_000).any { "Key fobs" in it.source })
        assertTrue(plan.isHottest(49_830_000))
        assertFalse(plan.isHottest(600_000_000))
        assertEquals(TscmFrequencyPlan.Threat.EXTREME, plan.bandAt(915_000_000)?.threat)
    }

    @Test
    fun harmonicsSpotCameraAndClockFamilies() {
        val burst4 = plan.harmonicsOf(14_318_180)
        assertTrue(burst4.any { it.first.name == "NTSC color burst" && it.second == 4L })
        val line = plan.harmonicsOf(31_468)
        assertTrue(line.any { it.first.name == "NTSC horizontal line rate" && it.second == 2L })
        assertTrue(plan.harmonicsOf(100_000_123).isEmpty() || plan.harmonicsOf(100_000_123).all { it.second > 1 })
    }

    @Test
    fun sdrReachMatchesHardware() {
        val low = plan.reachable(TscmFrequencyPlan.Sdr.RANGE_24M_1_7G).map { it.name }
        assertFalse("VLF needs an upconverter", "VLF" in low)
        assertTrue("UHF-5" in low)
        assertFalse("MW-8" in low)
        val wide = plan.reachable(TscmFrequencyPlan.Sdr.RANGE_1M_6G).map { it.name }
        assertTrue("MW-8" in wide)
        assertTrue("HF-1" in wide)
    }

    @Test
    fun threePassMethod() {
        assertEquals(
            listOf(TscmFrequencyPlan.Demod.NFM, TscmFrequencyPlan.Demod.WFM, TscmFrequencyPlan.Demod.WIDE_AM),
            plan.passes.map { it.demod },
        )
        assertEquals(8, plan.receiverSplit.size)
    }

    @Test
    fun redOneAdditionsAreSeparateFromTheGuide() {
        assertEquals(31, plan.bands.size)
        assertTrue(plan.bands.all { it.source == TscmFrequencyPlan.Source.GUIDE })
        assertTrue(plan.additions.all { it.source == TscmFrequencyPlan.Source.RED_ONE })
        assertTrue(plan.additionsAt(1_925_000_000).any { it.kind == TscmFrequencyPlan.Kind.DECT })
        assertTrue(plan.additionsAt(1_880_000_000).any { it.kind == TscmFrequencyPlan.Kind.CELL_UPLINK })
        assertTrue(plan.innocentAt(345_000_000).any { "Honeywell" in it.source })
    }
}
