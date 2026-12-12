package com.redonecollective.sitr.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveFindTest {
    @Test
    fun partialMacMatchesWithAnySeparators() {
        val mac = "A4:C1:38:9F:00:12"
        assertTrue(MacQuery.matches(mac, "a4c1"))
        assertTrue(MacQuery.matches(mac, "A4:C1"))
        assertTrue(MacQuery.matches(mac, "a4-c1-38"))
        assertTrue(MacQuery.matches(mac, "c138"))
        assertTrue(MacQuery.matches(mac, "9f:00:12"))
        assertTrue(MacQuery.matches(mac, "A4C1389F0012"))
        assertFalse(MacQuery.matches(mac, "a4c2"))
        assertFalse(MacQuery.matches(mac, "Tile"))
        assertFalse(MacQuery.matches(mac, "a"))
    }

    @Test
    fun macShapeNeedsHexAndSeparatorsOnly() {
        assertTrue(MacQuery.looksLikeMac("38:1f"))
        assertTrue(MacQuery.looksLikeMac(" beef "))
        assertFalse(MacQuery.looksLikeMac("AirTag"))
        assertFalse(MacQuery.looksLikeMac(":"))
        assertFalse(MacQuery.looksLikeMac(""))
    }

    @Test
    fun searchAlsoMatchesNameVendorCustomAndSignature() {
        val d = radio(mac = "11:22:33:44:55:66", name = "Porch cam", vendor = "Espressif")
        assertTrue(LiveSearch.matches(d, ""))
        assertTrue(LiveSearch.matches(d, "porch"))
        assertTrue(LiveSearch.matches(d, "espress"))
        assertTrue(LiveSearch.matches(d, "3344"))
        assertTrue(LiveSearch.matches(d, "garage", customName = "Garage unit"))
        assertTrue(LiveSearch.matches(d, "flock", signatureNames = listOf("Flock camera")))
        assertFalse(LiveSearch.matches(d, "airtag"))
    }

    @Test
    fun labelPrefersCustomThenSignatureThenNameThenMac() {
        val d = radio(mac = "11:22:33:44:55:66", name = "Porch cam")
        assertEquals("Mine", LiveSearch.label(d, "Mine", listOf("Sig")))
        assertEquals("Sig A · Sig B", LiveSearch.label(d, null, listOf("Sig A", "Sig B", "Sig A")))
        assertEquals("Porch cam", LiveSearch.label(d, " ", emptyList()))
        assertEquals("11:22:33:44:55:66", LiveSearch.label(radio(mac = "11:22:33:44:55:66"), null, emptyList()))
    }

    @Test
    fun calledOutFilterKeepsOnlyAlertedAndPickedLabel() {
        val d = radio(mac = "11:22:33:44:55:66", name = "AirTag")
        val onlyCalled = LiveFind(calledOutOnly = true)
        assertTrue(LiveSearch.keep(d, onlyCalled, calledOut = true, label = "AirTag", customName = null, signatureNames = emptyList()))
        assertFalse(LiveSearch.keep(d, onlyCalled, calledOut = false, label = "", customName = null, signatureNames = emptyList()))
        val picked = LiveFind(label = "AirTag")
        assertTrue(LiveSearch.keep(d, picked, calledOut = true, label = "AirTag", customName = null, signatureNames = emptyList()))
        assertFalse(LiveSearch.keep(d, picked, calledOut = true, label = "Tile", customName = null, signatureNames = emptyList()))
        assertFalse(LiveSearch.keep(d, picked, calledOut = false, label = "AirTag", customName = null, signatureNames = emptyList()))
        val both = LiveFind(calledOutOnly = true, query = "5566")
        assertTrue(LiveSearch.keep(d, both, calledOut = true, label = "AirTag", customName = null, signatureNames = emptyList()))
        assertFalse(LiveSearch.keep(d, both.copy(query = "7788"), calledOut = true, label = "AirTag", customName = null, signatureNames = emptyList()))
    }

    @Test
    fun groupsCountLabelsLargestFirst() {
        val groups = LiveSearch.groups(listOf("Tile", "AirTag", "AirTag", "beacon"))
        assertEquals(listOf(CalledOutGroup("AirTag", 2), CalledOutGroup("beacon", 1), CalledOutGroup("Tile", 1)), groups)
    }

    @Test
    fun clearedKeepsOpenAndDropsTheRest() {
        val f = LiveFind(open = true, query = "a4", calledOutOnly = true, label = "x")
        assertTrue(f.active())
        val c = f.cleared()
        assertTrue(c.open)
        assertFalse(c.active())
    }

    @Test
    fun filterTabNameAndVendorBoxesAcceptPartialMac() {
        val d = radio(mac = "A4:C1:38:9F:00:12")
        val engine = FilterEngine()
        assertTrue(engine.pass(d, FilterState(nameQuery = "a4c138"), now = 1L))
        assertTrue(engine.pass(d, FilterState(ouiQuery = "a4-c1-38"), now = 1L))
        assertFalse(engine.pass(d, FilterState(nameQuery = "a4c139"), now = 1L))
    }

    private fun radio(mac: String, name: String = "", vendor: String? = null) = Sighting(
        key = "BLE:$mac",
        kind = RadioKind.BLE,
        mac = mac,
        name = name,
        rssi = -50,
        rssiMin = -60,
        rssiMax = -40,
        channel = 0,
        frequencyMhz = 2402,
        vendor = vendor,
        randomized = false,
        hiddenSsid = false,
        serviceUuids = emptyList(),
        manufacturerId = null,
        manufacturerDataHex = "",
        rawHex = "",
        extras = "",
        firstSeen = 1L,
        lastSeen = 1L,
        hitCount = 1,
        fleetIds = emptySet(),
        rssiHistory = emptyList(),
        presence = emptyList(),
    )
}
