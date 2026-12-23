package com.redonecollective.sitr.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Dot11ParserTest {
    private val ap = "3C:62:F0:10:20:31"
    private val sta = "5C:B4:7E:00:11:01"

    private fun ap(frame: ByteArray) = Dot11Parser.parse(frame) as Dot11.Ap

    @Test fun `beacon gives name, channel, signal and security`() {
        val b = ap(Frames.beacon(ap, "Test Net", 2462, -41))
        assertEquals(ap, b.bssid)
        assertEquals("Test Net", b.ssid)
        assertEquals(11, b.channel)
        assertEquals(-41, b.rssi)
        assertEquals("WPA2", b.security)
        assertFalse(b.hidden)
        assertTrue(b.fromBeacon)
    }

    @Test fun `security follows the key types`() {
        assertEquals("Open", ap(Frames.beacon(ap, "x", 2412, -50, emptyList())).security)
        assertEquals("WPA3", ap(Frames.beacon(ap, "x", 2412, -50, listOf(8))).security)
        assertEquals("WPA2/WPA3", ap(Frames.beacon(ap, "x", 2412, -50, listOf(2, 8))).security)
        assertEquals("WPA2 Enterprise", ap(Frames.beacon(ap, "x", 2412, -50, listOf(1))).security)
        assertEquals("Enhanced Open", ap(Frames.beacon(ap, "x", 2412, -50, listOf(18))).security)
    }

    @Test fun `empty and zero-filled names are hidden`() {
        assertTrue(ap(Frames.beacon(ap, "", 5785, -60)).hidden)
        assertTrue(ap(Frames.beacon(ap, "\u0000\u0000\u0000", 5785, -60)).hidden)
    }

    @Test fun `probe names the network asked for, or none`() {
        val named = Dot11Parser.parse(Frames.probe(sta, "Cafe", 2437, -55)) as Dot11.Probe
        assertEquals(sta, named.station)
        assertEquals("Cafe", named.ssid)
        assertNull((Dot11Parser.parse(Frames.probe(sta, "", 2437, -55)) as Dot11.Probe).ssid)
    }

    @Test fun `data frames tie a client to its access point both ways`() {
        val up = Dot11Parser.parse(Frames.toAp(sta, ap, 2462, -50)) as Dot11.Link
        assertEquals(sta to ap, up.station to up.bssid)
        assertTrue(up.fromStation && up.joined)
        val down = Dot11Parser.parse(Frames.fromAp(sta, ap, 2462, -40)) as Dot11.Link
        assertEquals(sta to ap, down.station to down.bssid)
        assertFalse(down.fromStation)
    }

    @Test fun `broadcast traffic names no client`() {
        assertNull(Dot11Parser.parse(Frames.fromAp(Frames.BROADCAST, ap, 2462, -40)))
        assertNull(Dot11Parser.parse(Frames.fromAp("01:00:5E:00:00:FB", ap, 2462, -40)))
    }

    @Test fun `damaged frames are dropped`() {
        val bad = Frames.beacon(ap, "Test Net", 2462, -41).also { it[8] = 0x40 }
        assertNull(Dot11Parser.parse(bad))
    }

    @Test fun `no length of cut-off frame crashes the parser`() {
        val whole = Frames.beacon(ap, "Test Net", 2462, -41, listOf(2, 8), byteArrayOf(221.toByte(), 5, 0, 0x50, 0xF2.toByte(), 4, 1))
        for (n in 0..whole.size) Dot11Parser.parse(whole.copyOf(n))
    }

    @Test fun `a second radiotap word shifts the fields`() {
        val plain = Frames.beacon(ap, "x", 2437, -47)
        // Same header with the "another word follows" bit set and an empty second word.
        val wide = byteArrayOf(0, 0, 19, 0, 0x2E, 0, 0, 0x80.toByte(), 0, 0, 0, 0) + plain.copyOfRange(8, plain.size)
        assertEquals(-47, ap(wide).rssi)
        assertEquals(6, ap(wide).channel)
    }

    @Test fun `control characters in a name are replaced`() {
        assertEquals("a\uFFFDb", ap(Frames.beacon(ap, "a\nb", 2412, -50)).ssid)
    }
}
