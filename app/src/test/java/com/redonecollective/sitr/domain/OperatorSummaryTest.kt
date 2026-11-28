package com.redonecollective.sitr.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OperatorSummaryTest {

    private fun inputs(
        attention: List<ExtraAttentionHit> = emptyList(),
        follower: Boolean = false,
        cells: List<String> = emptyList(),
        gnss: List<String> = emptyList(),
        sdr: List<OperatorSummary.SdrInput> = emptyList(),
        net: OperatorSummary.NetInput? = null,
        notUsed: List<String> = emptyList(),
    ) = OperatorSummary.Inputs(
        phoneRadiosHeard = 42,
        attention = attention,
        followerAlert = follower,
        cellKinds = cells,
        gnssKinds = gnss,
        gpsUsed = true,
        sdr = sdr,
        net = net,
        notUsed = notUsed,
    )

    private fun row(mhz: String, base: String, high: Boolean = true) =
        RfRow(mhz = mhz, aboveDb = "18", band = "Audio bug band", high = high, why = "", base = base)

    private fun sdr(baseline: Boolean, vararg rows: RfRow) =
        OperatorSummary.SdrInput("24 MHz – 1.7 GHz", "R820T", 3, baseline, rows.toList())

    @Test
    fun levelsFollowTheScoreBands() {
        assertEquals(OperatorSummary.Level.LOW, OperatorSummary.Level.of(0))
        assertEquals(OperatorSummary.Level.LOW, OperatorSummary.Level.of(24))
        assertEquals(OperatorSummary.Level.GUARDED, OperatorSummary.Level.of(25))
        assertEquals(OperatorSummary.Level.ELEVATED, OperatorSummary.Level.of(50))
        assertEquals(OperatorSummary.Level.HIGH, OperatorSummary.Level.of(75))
        assertEquals(OperatorSummary.Level.HIGH, OperatorSummary.Level.of(100))
    }

    @Test
    fun quietSweepIsLowAndStillCarriesTheCaveat() {
        val r = OperatorSummary.compute(inputs())
        assertEquals(OperatorSummary.Level.LOW, r.level)
        assertEquals(0, r.score)
        assertTrue(r.caveat.contains("based only on what the receivers"))
        assertTrue(r.nextStep.contains("not a clearance"))
        assertTrue(OperatorSummary.plainText(r).contains("No findings from these receivers"))
    }

    @Test
    fun newHighThreatSignalAgainstBaselineIsGuardedAloneAndElevatedWithACamera() {
        val one = OperatorSummary.compute(inputs(sdr = listOf(sdr(true, row("433.920", "NEW")))))
        assertEquals(30, one.score)
        assertEquals(OperatorSummary.Level.GUARDED, one.level)
        val two = OperatorSummary.compute(
            inputs(
                sdr = listOf(sdr(true, row("433.920", "NEW"))),
                net = OperatorSummary.NetInput("Hotel Guest", 14, listOf("192.168.1.64 · Front Cam")),
            ),
        )
        assertEquals(60, two.score)
        assertEquals(OperatorSummary.Level.ELEVATED, two.level)
        assertTrue(two.reasons.first().text.contains("433.920") || two.reasons.first().text.contains("Camera-like"))
    }

    @Test
    fun signalsAlreadyInTheBaselineWeighLittle() {
        val r = OperatorSummary.compute(inputs(sdr = listOf(sdr(true, row("315.000", "—"), row("433.920", "")))))
        assertTrue(r.score < 25)
    }

    @Test
    fun noBaselineHighBandSignalCountsModerately() {
        val r = OperatorSummary.compute(inputs(sdr = listOf(sdr(false, row("433.920", "")))))
        assertEquals(15, r.score)
        assertFalse(r.baselineUsed)
        assertTrue(r.sources.any { it.contains("no baseline") })
    }

    @Test
    fun familiesAreCappedSoOneSourceCannotDominate() {
        val rows = (1..12).map { row("4${it}0.000", "NEW") }.toTypedArray()
        val r = OperatorSummary.compute(inputs(sdr = listOf(sdr(true, *rows))))
        assertEquals(50, r.score)
        assertEquals(OperatorSummary.Level.ELEVATED, r.level)
        assertTrue(r.reasons.size <= 6)
    }

    @Test
    fun manyIndicatorsReachHighAndCapAt100() {
        val r = OperatorSummary.compute(
            inputs(
                attention = listOf(ExtraAttentionHit("AirTag", "Apple Find My · AA:BB", "")),
                follower = true,
                cells = listOf("2g", "new"),
                gnss = listOf("interference"),
                sdr = listOf(sdr(true, row("433.920", "NEW"), row("1200.000", "STRONGER"))),
                net = OperatorSummary.NetInput("Office", 30, listOf("10.0.0.9 · IP camera")),
            ),
        )
        assertEquals(100, r.score)
        assertEquals(OperatorSummary.Level.HIGH, r.level)
    }

    @Test
    fun twoGDowngradeAloneIsGuarded() {
        val r = OperatorSummary.compute(inputs(cells = listOf("2g")))
        assertEquals(25, r.score)
        assertEquals(OperatorSummary.Level.GUARDED, r.level)
    }

    @Test
    fun sourcesListEveryReceiverAndWhatWasNotUsed() {
        val r = OperatorSummary.compute(
            inputs(
                sdr = listOf(sdr(true)),
                net = OperatorSummary.NetInput("Hotel Guest", 14, emptyList()),
                notUsed = listOf("External SDR 1 MHz – 6 GHz"),
            ),
        )
        val text = OperatorSummary.plainText(r)
        assertTrue(text.contains("Phone Wi-Fi and Bluetooth (42 radios heard)"))
        assertTrue(text.contains("Phone cellular"))
        assertTrue(text.contains("External SDR 24 MHz – 1.7 GHz (R820T), 3 sweeps, baseline compared"))
        assertTrue(text.contains("Network Check on Hotel Guest (14 devices)"))
        assertTrue(text.contains("Not used in this sweep"))
        assertTrue(text.contains("External SDR 1 MHz – 6 GHz"))
    }
}
