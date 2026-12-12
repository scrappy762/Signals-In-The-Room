package com.redonecollective.sitr.domain

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackerRingTest {
    @Test
    fun separatedAppleFindMyCanTryAirTagFirst() {
        val key = "12" + "19" + "10" + "00".repeat(24)
        val v = TrackerRing.verdict(radio(mfg = listOf(MfgRecord(0x004C, key))))!!
        assertEquals(TrackerRing.Family.APPLE_FIND_MY, v.family)
        assertEquals(
            listOf(TrackerRing.Protocol.AIRTAG, TrackerRing.Protocol.FINDMY, TrackerRing.Protocol.DULT),
            v.protocols,
        )
        assertFalse(v.nearOwner)
        assertTrue(v.canTry)
    }

    @Test
    fun shortAppleFindMyIsNearOwner() {
        val v = TrackerRing.verdict(radio(mfg = listOf(MfgRecord(0x004C, "1202" + "0001"))))!!
        assertTrue(v.nearOwner)
        assertFalse(v.canTry)
    }

    @Test
    fun appleWithoutFindMyIsNotATracker() {
        // Nearby Info (0x10) only.
        assertNull(TrackerRing.verdict(radio(mfg = listOf(MfgRecord(0x004C, "1005031C0000")))))
    }

    @Test
    fun googleFindHubUsesDultAndReadsSeparatedFrame() {
        val separated = TrackerRing.verdict(radio(service = listOf(ServiceDataRecord("FEAA", "41" + "00".repeat(20)))))!!
        assertEquals(TrackerRing.Family.GOOGLE_FIND_HUB, separated.family)
        assertEquals(listOf(TrackerRing.Protocol.DULT), separated.protocols)
        assertFalse(separated.nearOwner)
        val normal = TrackerRing.verdict(radio(service = listOf(ServiceDataRecord("FEAA", "40" + "00".repeat(20)))))!!
        assertTrue(normal.nearOwner)
        // Plain Eddystone UID is not a tracker.
        assertNull(TrackerRing.verdict(radio(service = listOf(ServiceDataRecord("FEAA", "00" + "00".repeat(17))))))
    }

    @Test
    fun dultAdvertCanTry() {
        val v = TrackerRing.verdict(radio(service = listOf(ServiceDataRecord("0000FCB2-0000-1000-8000-00805F9B34FB", "01"))))!!
        assertEquals(TrackerRing.Family.DULT, v.family)
        assertTrue(v.canTry)
    }

    @Test
    fun tileSmartTagAndChipoloAreOwnerOnly() {
        for (uuid in listOf("FEED", "FD5A", "FE33")) {
            val v = TrackerRing.verdict(radio(uuids = listOf(uuid)))!!
            assertTrue(uuid, v.protocols.isEmpty())
            assertFalse(uuid, v.canTry)
        }
    }

    @Test
    fun wifiIsNeverATracker() {
        assertNull(TrackerRing.verdict(radio(uuids = listOf("FEED")).copy(kind = RadioKind.WIFI)))
    }

    @Test
    fun commandsMatchTheSpecs() {
        val dult = TrackerRing.command(TrackerRing.Protocol.DULT)
        assertEquals("15190001-12f4-c226-88ed-2ac5579f2a85", dult.service.toString())
        assertArrayEquals(byteArrayOf(0x00, 0x03), dult.start)
        assertArrayEquals(byteArrayOf(0x01, 0x03), dult.stop)
        assertArrayEquals(byteArrayOf(0xAF.toByte()), TrackerRing.command(TrackerRing.Protocol.AIRTAG).start)
        assertEquals("0000fd44-0000-1000-8000-00805f9b34fb", TrackerRing.command(TrackerRing.Protocol.FINDMY).service.toString())
        assertEquals("00002902-0000-1000-8000-00805f9b34fb", TrackerRing.CCCD.toString())
    }

    @Test
    fun pickTakesFirstServiceTheTagHas() {
        val order = listOf(TrackerRing.Protocol.AIRTAG, TrackerRing.Protocol.FINDMY, TrackerRing.Protocol.DULT)
        assertEquals(TrackerRing.Protocol.DULT, TrackerRing.pick(order, setOf(TrackerRing.DULT_SERVICE)))
        assertEquals(TrackerRing.Protocol.AIRTAG, TrackerRing.pick(order, setOf(TrackerRing.DULT_SERVICE, TrackerRing.AIRTAG_SERVICE)))
        assertNull(TrackerRing.pick(order, emptySet()))
    }

    @Test
    fun dultIndicationReadsOpcodeAndStatus() {
        // Command_Response (0x0302) for Sound_Start (0x0300) with Invalid_command (0xFFFF).
        val refused = byteArrayOf(0x02, 0x03, 0x00, 0x03, 0xFF.toByte(), 0xFF.toByte())
        assertEquals(TrackerRing.OP_COMMAND_RESPONSE to 0xFFFF, TrackerRing.dultIndication(refused))
        assertEquals(TrackerRing.OP_SOUND_COMPLETED to null, TrackerRing.dultIndication(byteArrayOf(0x03, 0x03)))
        assertNull(TrackerRing.dultIndication(byteArrayOf(0x03)))
    }

    private fun radio(
        mfg: List<MfgRecord> = emptyList(),
        service: List<ServiceDataRecord> = emptyList(),
        uuids: List<String> = emptyList(),
    ) = Sighting(
        key = "BLE:AA:BB:CC:DD:EE:FF",
        kind = RadioKind.BLE,
        mac = "AA:BB:CC:DD:EE:FF",
        name = "",
        rssi = -50,
        rssiMin = -60,
        rssiMax = -40,
        channel = 0,
        frequencyMhz = 2402,
        vendor = null,
        randomized = true,
        hiddenSsid = false,
        serviceUuids = uuids,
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
        facts = RadioFacts(mfgRecords = mfg, serviceData = service),
    )
}
