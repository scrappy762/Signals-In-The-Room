package com.redonecollective.sitr.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanHoldTest {
    @Test
    fun keepsEveryRadioTheScanHeardAndDropsTheScanBefore() {
        val hold = ScanHold.of(
            listOf(radio("old", seen = 900), radio("faded", seen = 1_100, gone = true), radio("near", seen = 5_000)),
            startedAt = 1_000,
            now = 6_000,
        )
        assertEquals(listOf("faded", "near"), hold.devices.map { it.key })
        assertTrue(hold.has("faded"))
        assertFalse(hold.has("old"))
    }

    @Test
    fun heldListSurvivesAnEmptyStore() {
        val hold = ScanHold(listOf(radio("a", seen = 10)), stoppedAt = 20)
        assertEquals(listOf("a"), hold.shown(emptyList()).map { it.key })
    }

    @Test
    fun huntUpdatesAHeldRadioAndAddsNoNewOnes() {
        val hold = ScanHold(listOf(radio("a", seen = 10, rssi = -80), radio("b", seen = 10)), stoppedAt = 20)
        val shown = hold.shown(listOf(radio("new", seen = 30), radio("a", seen = 30, rssi = -50)))
        assertEquals(listOf("a", "b"), shown.map { it.key })
        assertEquals(-50, shown.first().rssi)
    }

    private fun radio(key: String, seen: Long, rssi: Int = -60, gone: Boolean = false) = Sighting(
        key = key,
        kind = RadioKind.BLE,
        mac = "11:22:33:44:55:66",
        name = key,
        rssi = rssi,
        rssiMin = rssi,
        rssiMax = rssi,
        channel = 0,
        frequencyMhz = 0,
        vendor = null,
        randomized = false,
        hiddenSsid = false,
        serviceUuids = emptyList(),
        manufacturerId = null,
        manufacturerDataHex = "",
        rawHex = "",
        extras = "",
        firstSeen = seen,
        lastSeen = seen,
        hitCount = 1,
        fleetIds = emptySet(),
        rssiHistory = emptyList(),
        presence = emptyList(),
        gone = gone,
    )
}
