package com.redonecollective.sitr.domain.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkCheckTest {

    @Test
    fun sweepTargetsCoverTheSlash24WithoutSelfNetworkOrBroadcast() {
        val t = NetworkCheck.sweepTargets("192.168.1.37", 24)
        assertEquals(253, t.size)
        assertFalse("192.168.1.37" in t)
        assertFalse("192.168.1.0" in t)
        assertFalse("192.168.1.255" in t)
        assertTrue("192.168.1.1" in t)
        assertTrue("192.168.1.254" in t)
    }

    @Test
    fun bigNetworksAreCappedToTheSlash24AroundThePhone() {
        val t = NetworkCheck.sweepTargets("10.20.30.40", 16)
        assertEquals(253, t.size)
        assertTrue(t.all { it.startsWith("10.20.30.") })
    }

    @Test
    fun smallNetworksStayInsideTheirPrefix() {
        assertEquals(listOf("192.168.5.2"), NetworkCheck.sweepTargets("192.168.5.1", 30))
    }

    @Test
    fun badAddressesGiveNoTargets() {
        assertTrue(NetworkCheck.sweepTargets("not an ip", 24).isEmpty())
        assertNull(NetworkCheck.ipToInt("300.1.1.1"))
    }

    @Test
    fun ipRoundTripsIncludingHighAddresses() {
        for (ip in listOf("0.0.0.0", "192.168.1.1", "255.255.255.254", "172.16.0.9")) {
            assertEquals(ip, NetworkCheck.intToIp(NetworkCheck.ipToInt(ip)!!))
        }
    }

    @Test
    fun privateRanges() {
        assertTrue(NetworkCheck.isPrivate("10.0.0.5"))
        assertTrue(NetworkCheck.isPrivate("172.20.1.1"))
        assertTrue(NetworkCheck.isPrivate("192.168.0.1"))
        assertFalse(NetworkCheck.isPrivate("172.32.0.1"))
        assertFalse(NetworkCheck.isPrivate("8.8.8.8"))
    }

    @Test
    fun parsesSsdpReplyHeaders() {
        val text = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nLOCATION: http://192.168.1.50:49152/rootDesc.xml\r\n" +
            "SERVER: Linux/3.10 UPnP/1.0 IpCam/1.0\r\nST: upnp:rootdevice\r\nUSN: uuid:abc::upnp:rootdevice\r\n\r\n"
        val r = NetworkCheck.parseSsdp(text)!!
        assertEquals("http://192.168.1.50:49152/rootDesc.xml", r.location)
        assertEquals("Linux/3.10 UPnP/1.0 IpCam/1.0", r.server)
        assertEquals("upnp:rootdevice", r.st)
        assertNull(NetworkCheck.parseSsdp("M-SEARCH * HTTP/1.1\r\n\r\n"))
    }

    @Test
    fun readsUpnpDescription() {
        val xml = "<root><device><deviceType>urn:schemas-upnp-org:device:Basic:1</deviceType>" +
            "<friendlyName>Hallway &amp; Door</friendlyName><manufacturer>Reolink</manufacturer>" +
            "<modelName>RLC-510A</modelName></device></root>"
        val r = NetworkCheck.withDescription(NetworkCheck.SsdpReply(), xml)
        assertEquals("Hallway & Door", r.friendlyName)
        assertEquals("Reolink", r.manufacturer)
        assertEquals("RLC-510A", r.model)
    }

    @Test
    fun parsesOnvifProbeMatchWithScopes() {
        val xml = "<SOAP-ENV:Envelope><SOAP-ENV:Body><d:ProbeMatches><d:ProbeMatch>" +
            "<d:Scopes>onvif://www.onvif.org/type/video_encoder onvif://www.onvif.org/name/Front%20Cam " +
            "onvif://www.onvif.org/hardware/DS-2CD2043</d:Scopes>" +
            "<d:XAddrs>http://192.168.1.64/onvif/device_service</d:XAddrs>" +
            "</d:ProbeMatch></d:ProbeMatches></SOAP-ENV:Body></SOAP-ENV:Envelope>"
        val r = NetworkCheck.parseOnvifProbeMatch(xml)!!
        assertEquals("Front Cam", r.name)
        assertEquals("DS-2CD2043", r.hardware)
        assertEquals(listOf("http://192.168.1.64/onvif/device_service"), r.xaddrs)
        assertNull(NetworkCheck.parseOnvifProbeMatch("<Envelope><Probe/></Envelope>"))
    }

    @Test
    fun parsesHttpAndRtspBanners() {
        val (server, title) = NetworkCheck.parseHttp(
            "HTTP/1.1 200 OK\r\nServer: App-webs/\r\nContent-Type: text/html\r\n\r\n<html><head><title> NVR  Login </title></head>",
        )
        assertEquals("App-webs/", server)
        assertEquals("NVR Login", title)
        assertEquals("" to "", NetworkCheck.parseHttp("garbage"))
        assertEquals("Hipcam RealServer/V1.0", NetworkCheck.parseRtsp("RTSP/1.0 200 OK\r\nCSeq: 1\r\nServer: Hipcam RealServer/V1.0\r\n\r\n"))
        assertEquals("RTSP", NetworkCheck.parseRtsp("RTSP/1.0 401 Unauthorized\r\nCSeq: 1\r\n\r\n"))
        assertEquals("", NetworkCheck.parseRtsp("HTTP/1.1 400 Bad Request\r\n\r\n"))
    }

    @Test
    fun splitsOnlyPlainLocalHttpUrls() {
        assertEquals(Triple("192.168.1.50", 49152, "/rootDesc.xml"), NetworkCheck.splitHttpUrl("http://192.168.1.50:49152/rootDesc.xml"))
        assertEquals(Triple("10.0.0.2", 80, "/"), NetworkCheck.splitHttpUrl("http://10.0.0.2"))
        assertNull(NetworkCheck.splitHttpUrl("https://example.com/desc.xml"))
    }

    @Test
    fun onvifCameraIsFlagged() {
        val h = NetworkCheck.Host("192.168.1.64", openPorts = setOf(80, 554), onvif = NetworkCheck.OnvifReply(emptyList(), emptyList()))
        val v = NetworkCheck.classify(h)
        assertTrue(v.camera)
        assertTrue(v.reasons.any { it.contains("ONVIF") })
    }

    @Test
    fun rtspServerAloneIsEnoughToFlag() {
        assertTrue(NetworkCheck.classify(NetworkCheck.Host("10.0.0.9", openPorts = setOf(554), rtspServer = "RTSP")).camera)
    }

    @Test
    fun cameraMakerInBannerIsFlagged() {
        val v = NetworkCheck.classify(NetworkCheck.Host("10.0.0.8", openPorts = setOf(80), httpTitle = "Hikvision web"))
        assertTrue(v.camera)
        assertTrue(v.reasons.any { it.contains("Hikvision") })
    }

    @Test
    fun ordinaryDevicesAreNotFlagged() {
        val printer = NetworkCheck.Host(
            "10.0.0.7",
            openPorts = setOf(80, 443),
            httpTitle = "HP LaserJet",
            ssdp = listOf(NetworkCheck.SsdpReply(manufacturer = "HP", model = "LaserJet M404")),
        )
        assertFalse(NetworkCheck.classify(printer).camera)
        assertFalse(NetworkCheck.classify(NetworkCheck.Host("10.0.0.6")).camera)
    }

    @Test
    fun dahuaPortPlusWebIsFlaggedButPortAloneIsNot() {
        assertFalse(NetworkCheck.classify(NetworkCheck.Host("10.0.0.5", openPorts = setOf(37777))).camera)
        assertTrue(NetworkCheck.classify(NetworkCheck.Host("10.0.0.5", openPorts = setOf(37777, 8000))).camera)
    }

    @Test
    fun namesPreferTheDevicesOwnName() {
        val h = NetworkCheck.Host(
            "10.0.0.4",
            onvif = NetworkCheck.OnvifReply(emptyList(), listOf("onvif://www.onvif.org/name/Lobby")),
            httpTitle = "Login",
        )
        assertEquals("Lobby", NetworkCheck.nameOf(h))
        assertEquals("Router / gateway", NetworkCheck.nameOf(NetworkCheck.Host("10.0.0.1", isGateway = true)))
        assertEquals("Unnamed device", NetworkCheck.nameOf(NetworkCheck.Host("10.0.0.3")))
    }

    @Test
    fun rankedPutsCamerasFirstThenAddressOrder() {
        val hosts = listOf(
            NetworkCheck.Host("192.168.1.200"),
            NetworkCheck.Host("192.168.1.20", rtspServer = "RTSP", openPorts = setOf(554)),
            NetworkCheck.Host("192.168.1.3"),
        )
        assertEquals(listOf("192.168.1.20", "192.168.1.3", "192.168.1.200"), NetworkCheck.ranked(hosts).map { it.first.ip })
    }

    @Test
    fun reportModelCountsAndMarksCameraRows() {
        val hosts = listOf(
            NetworkCheck.Host("192.168.1.1", openPorts = setOf(80), isGateway = true),
            NetworkCheck.Host("192.168.1.64", openPorts = setOf(554), rtspServer = "RTSP"),
        )
        val info = NetworkCheck.NetInfo("Hotel Guest", "192.168.1.37", 24, "192.168.1.1")
        val (text, model) = NetworkCheck.reportModel(hosts, info, "2026-11-26 14:40", 14)
        assertEquals(2, model.rows.size)
        assertTrue(model.rows.first().flagged)
        assertEquals("192.168.1.64", model.rows.first().ip)
        assertTrue(model.facts.any { it.second.contains("1 camera-like") })
        assertTrue(text.contains("[CAMERA-LIKE] 192.168.1.64"))
        assertTrue(text.contains("Hotel Guest"))
    }

    @Test
    fun csvHasHeaderAndQuotesFields() {
        val csv = NetworkCheck.csv(listOf(NetworkCheck.Host("10.0.0.2", httpTitle = "Say \"hi\"")), null)
        val lines = csv.trim().lines()
        assertEquals(2, lines.size)
        assertTrue(lines[0].startsWith("ip,camera_like,score"))
        assertTrue(lines[1].contains("\"Say \"\"hi\"\"\""))
    }

    @Test
    fun discoveryMessagesAreWellFormed() {
        assertTrue(NetworkCheck.SSDP_SEARCH.startsWith("M-SEARCH * HTTP/1.1\r\n"))
        assertTrue(NetworkCheck.SSDP_SEARCH.endsWith("\r\n\r\n"))
        val probe = NetworkCheck.onvifProbe("1234")
        assertTrue(probe.contains("uuid:1234"))
        assertTrue(probe.contains("dn:NetworkVideoTransmitter"))
        assertNotNull(NetworkCheck.rtspOptions("10.0.0.1", 554).takeIf { it.startsWith("OPTIONS rtsp://10.0.0.1:554/") })
    }
}
