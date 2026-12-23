package com.redonecollective.sitr.linux

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HackRfSweepLineTest {
    @Test fun `reads a sweep line`() {
        val s = HackRfSweepLine.parse("2026-01-01, 12:00:00.123456, 2400000000, 2405000000, 1000000.00, 20, -64.72, -63.36, -60.91, -61.74, -58.58")!!
        assertEquals(2_400_000_000L, s.lowHz)
        assertEquals(1_000_000.0, s.binHz, 0.0)
        assertArrayEquals(floatArrayOf(-64.72f, -63.36f, -60.91f, -61.74f, -58.58f), s.db, 0.001f)
    }

    @Test fun `ignores anything else`() {
        assertNull(HackRfSweepLine.parse("call hackrf_sample_rate_set(20.000 MHz)"))
        assertNull(HackRfSweepLine.parse("a, b, x, y, z, 20, -1, -2"))
        assertNull(HackRfSweepLine.parse(""))
    }

    @Test fun `neighbouring slices are joined and gaps are not`() {
        fun seg(low: Long) = SdrScanner.Segment(low, 1_000_000.0, DoubleArray(5)).also { it.add(FloatArray(5) { -60f }) }
        val out = SdrScanner.Segment.joined(listOf(seg(10_000_000), seg(0), seg(5_000_000), seg(15_000_000), seg(40_000_000)))
        assertEquals(listOf(0L to 20, 40_000_000L to 5), out.map { it.lowHz to it.db().size })
        assertEquals(-60f, out[0].db()[7], 0.01f)
    }
}
