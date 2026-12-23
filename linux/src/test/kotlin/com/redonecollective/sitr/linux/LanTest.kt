package com.redonecollective.sitr.linux

import com.redonecollective.sitr.domain.net.NetworkCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.random.Random

class LanTest {
    @Before fun lookups() = loadLookups()

    private fun job(): Job {
        val s = Survey(Job("20260101-120000", "Test", createdAt = 0, clientNetworks = Demo.CLIENT_NETWORKS))
        s.edit { it.copy(captures = listOf(CaptureSpan(Phase.ROOM, "Office", 0, 60_000, wifi = true)), lan = listOf(Demo.lan(0))) }
        val d = Demo { s }
        for (t in 0 until 40) d.step(t, Random(1), t * 250L)
        s.match()
        return s.job()
    }

    @Test fun `gateway and neighbours come from the kernel's tables`() {
        val routes = "Iface\tDestination\tGateway\tFlags\nwlan1\t00000000\t0132A8C0\t0003\nwlan0\t0032A8C0\t00000000\t0001\nwlan0\t00000000\t0101A8C0\t0003\n"
        assertEquals("192.168.1.1", Networks.gateway(routes, "wlan0"))
        assertEquals(null, Networks.gateway(routes, "eth0"))
        val arp = """
            IP address       HW type     Flags       HW address            Mask     Device
            192.168.1.5      0x1         0x2         24:0a:c4:00:11:06     *        wlan0
            192.168.1.6      0x1         0x0         00:00:00:00:00:00     *        wlan0
            192.168.9.5      0x1         0x2         24:0a:c4:00:11:07     *        eth0
        """.trimIndent()
        assertEquals(mapOf("192.168.1.5" to "24:0A:C4:00:11:06"), Networks.neighbours(arp, "wlan0"))
    }

    @Test fun `network name is read from iw`() {
        assertEquals("Caf\u00e9 5G", Networks.ssidOf("Connected to 3c:62:f0:10:20:31 (on wlan0)\n\tSSID: Caf\\xc3\\xa9 5G\n\tfreq: 5220\n"))
        assertEquals("", Networks.ssidOf("Not connected.\n"))
    }

    @Test fun `names are read from mDNS and NetBIOS replies`() {
        val query = NameQueries.mdns("10.0.0.7")
        assertEquals("", NameQueries.mdnsName(query))
        val name = byteArrayOf(5) + "Dan-s".toByteArray() + byteArrayOf(5) + "local".toByteArray() + 0
        // The answer names the question by pointing back at byte 12.
        val reply = query.copyOf().also { it[2] = 0x84.toByte(); it[7] = 1 } + byteArrayOf(0xC0.toByte(), 12, 0, 12, 0, 1, 0, 0, 0, 10, 0, name.size.toByte()) + name
        assertEquals("Dan-s", NameQueries.mdnsName(reply))
        for (n in reply.indices) NameQueries.mdnsName(reply.copyOf(n))
        val loop = reply.copyOf().also { it[it.size - name.size] = 0xC0.toByte(); it[it.size - name.size + 1] = (it.size - name.size).toByte() }
        assertEquals("", NameQueries.mdnsName(loop))

        fun entry(s: String, kind: Int, group: Boolean) = s.padEnd(15).toByteArray() + byteArrayOf(kind.toByte(), if (group) 0x84.toByte() else 4, 0)
        val status = ByteArray(56).also { it[2] = 0x84.toByte() } + 2 + entry("WORKGROUP", 0, true) + entry("FRONT-DESK", 0, false)
        assertEquals("FRONT-DESK", NameQueries.netbiosName(status))
        for (n in status.indices) NameQueries.netbiosName(status.copyOf(n))
    }

    @Test fun `camera makers are recognised from the network hardware alone`() {
        val vendor = "Hangzhou Hikvision Digital Technology Co.,Ltd."
        val mac = listOf("28:57:BE", "44:19:B6", "C0:56:E3").map { "$it:00:00:01" }.first { com.redonecollective.sitr.domain.OuiLookup.vendor(it)?.contains("Hikvision") == true }
        val h = LanScanner.host(NetworkCheck.Host("192.168.1.9"), mac, "")
        assertTrue(vendor, h.camera)
        assertFalse(LanScanner.host(NetworkCheck.Host("192.168.1.9"), "5C:B4:7E:00:11:01", "").camera)
    }

    @Test fun `network devices are matched to what was heard on the air`() {
        val j = job()
        val r = Reconciled(j)
        assertTrue("5C:B4:7E:00:11:01" in r.both.map { it.mac })
        assertEquals(setOf("3C:62:F0:10:20:2F", "3C:5C:C4:00:44:10"), r.wireOnly.map { it.mac }.toSet())
        assertEquals(setOf("3C:5C:C4:00:11:05", "D8:28:C9:00:11:08"), r.airOnly.map { it.mac }.toSet())
    }

    @Test fun `a camera on the network is flagged and a module is flagged once`() {
        val leads = Screening.leads(job())
        assertEquals(Priority.HIGH, leads.single { it.key == "LAN:3C:5C:C4:00:44:10" }.priority)
        assertEquals(1, leads.count { "24:0A:C4:00:11:06" in it.macs })
    }

    @Test fun `this laptop is never listed as a finding`() {
        val s = Survey(job())
        val own = "24:0A:C4:00:00:99"
        s.edit { it.copy(lan = listOf(Demo.lan(0).copy(ownMac = own))) }
        s.onWifi(Dot11Parser.parse(Frames.toAp(own, "3C:62:F0:10:20:31", 2462, -20))!!, 0)
        val j = s.job()
        assertFalse(Screening.leads(j).any { own in it.macs })
        assertFalse(Reconciled(j).airOnly.any { it.mac == own })
    }

    @Test fun `the report shows the scan, or says there was none`() {
        val with = Report(job()).html()
        assertTrue("3.5 On the air compared with on the network" in with && "Demo Camera" in with)
        assertFalse("did not join the client" in with)
        val without = Report(job().copy(lan = emptyList())).html()
        assertTrue("did not join the client" in without)
        // A scan with no radio capture is still reported.
        assertTrue("Demo Camera" in Report(job().copy(captures = emptyList())).html())
    }

    @Test fun `device names cannot add markup`() {
        val scan = Demo.lan(0).let { s -> s.copy(network = "<b>x", hosts = s.hosts.map { it.copy(name = "<img src=x>", services = "<i>") }) }
        val j = job().copy(lan = listOf(scan))
        assertFalse("<img" in Report(j).html() || "<b>x" in Report(j).html().replace("<b>&lt;b&gt;x", ""))
        assertFalse("<img" in Charts.lanMap(scan, emptySet(), true))
    }
}
