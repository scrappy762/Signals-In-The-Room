package com.redonecollective.sitr.linux

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.Socket
import kotlin.io.path.createTempDirectory

/** The app as the window sees it, with a stand-in for the radio helper. */
class AppTest {
    private val dir = createTempDirectory("sitr").toFile()
    private val log = File(dir, "helper.log")
    private var server: Server? = null

    @After fun clean() {
        server?.stop()
        dir.deleteRecursively()
    }

    /** Sends one beacon and one data frame, then waits for the app to say stop, like the real helper. */
    private fun helper(): List<String> {
        val frames = listOf(Frames.beacon("3C:62:F0:10:20:31", "Test Net", 2462, -41), Frames.toAp("5C:B4:7E:00:11:01", "3C:62:F0:10:20:31", 2462, -50))
        fun q(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        val script = File(dir, "helper.py")
        script.writeText(
            """
            import os, struct, sys, time
            def emit(k, b): os.write(1, k + struct.pack(">I", len(b)) + b)
            emit(b"S", b'{"t":"wifi","freqs":[2462]}')
            for f in [${frames.joinToString { "\"${q(it)}\"" }}]: emit(b"W", bytes.fromhex(f))
            emit(b"S", b'{"t":"tick","freq":2462,"locked":false,"wifi_quiet":0,"bt_quiet":-1}')
            open(${"\"" + log.path + "\""}, "w").write(" ".join(sys.argv[1:]) + "\n" + sys.stdin.readline())
            """.trimIndent(),
        )
        return listOf("python3", script.path)
    }

    private fun waitFor(what: () -> Boolean) {
        val until = System.currentTimeMillis() + 10_000
        while (!what()) {
            assertTrue("timed out", System.currentTimeMillis() < until)
            Thread.sleep(20)
        }
    }

    @Test fun `a capture runs from helper to saved job and stops cleanly`() {
        loadLookups()
        val app = App(JobStore(File(dir, "jobs")), helper())
        app.create("Test", demo = false)
        app.start(Phase.ROOM, "Office", "wlan0", null, "", "FULL")
        waitFor { app.state()["clients"]!!.jsonArray.isNotEmpty() }
        val client = app.state()["clients"]!!.jsonArray[0].jsonObject
        assertEquals("Test Net", client["ssid"]!!.jsonPrimitive.content)
        waitFor { app.state()["job"]!!.jsonObject["captures"]!!.jsonArray[0].jsonObject["wifi"]!!.jsonPrimitive.boolean }
        app.stop()
        assertFalse(app.state()["capturing"]!!.jsonPrimitive.boolean)
        assertEquals("--wifi wlan0\n{\"c\":\"stop\"}\n", log.readText())
        assertEquals(1, JobStore(File(dir, "jobs")).list().single().stations.size)
    }

    @Test fun `demo lookups are made up and the WiGLE key never comes back`() {
        loadLookups()
        val app = App(JobStore(File(dir, "jobs")), helper(), wigleHost = "http://127.0.0.1:1")
        app.saveWigleKey("AIDmadeup123", "0123abcd")
        assertTrue(app.wigleSettings()["set"]!!.jsonPrimitive.boolean)
        assertFalse(app.wigleSettings().toString().contains("0123abcd"))
        app.create("Demo", demo = true)
        assertEquals(1, app.wigle("NAME", "HomeNet-5G")["places"]!!.jsonArray.size)
        assertEquals("Seen in 2 places", app.wigle("ADDRESS", "24:0A:C4:0A:0B:0C")["headline"]!!.jsonPrimitive.content)
        app.create("Real", demo = false)
        val why = runCatching { app.wigle("NAME", "HomeNet-5G") }.exceptionOrNull()
        assertTrue("$why", why is App.Refused && why.message!!.contains("could not be reached"))
        app.clearWigleKey()
        assertFalse(File(dir, "wigle.json").exists())
    }

    @Test fun `a helper that cannot start leaves no capture behind`() {
        val app = App(JobStore(File(dir, "jobs")), listOf(File(dir, "missing").path))
        app.create("Test", demo = false)
        app.start(Phase.ROOM, "", "wlan0", null, "", "FULL")
        waitFor { !app.state()["capturing"]!!.jsonPrimitive.boolean }
        assertTrue(app.state()["job"]!!.jsonObject["captures"]!!.jsonArray.isEmpty())
        assertNotEquals("", app.state()["radio"]!!.jsonObject["message"]!!.jsonPrimitive.content)
    }

    private fun ask(port: Int, path: String, host: String, vararg headers: String): String = Socket("127.0.0.1", port).use { s ->
        s.getOutputStream().write(("GET $path HTTP/1.1\r\nHost: $host\r\n" + headers.joinToString("") { "$it\r\n" } + "Connection: close\r\n\r\n").toByteArray())
        s.getInputStream().readBytes().decodeToString()
    }

    @Test fun `data needs the key and this computer's address`() {
        val s = Server(App(JobStore(File(dir, "jobs")), emptyList())).also { server = it; it.start() }
        val port = s.url.substringAfter("127.0.0.1:").substringBefore("/").toInt()
        val key = s.url.substringAfter("#")
        val here = "127.0.0.1:$port"
        assertTrue("200" in ask(port, "/api/jobs", here, "X-Sitr-Key: $key").lines()[0])
        assertTrue("403" in ask(port, "/api/jobs", here).lines()[0])
        assertTrue("403" in ask(port, "/api/jobs", here, "X-Sitr-Key: wrong").lines()[0])
        // A web page can make the browser send cookies, so they do not open the controls.
        assertTrue("403" in ask(port, "/api/jobs", here, "Cookie: sitr=$key").lines()[0])
        assertTrue("403" in ask(port, "/api/jobs", "evil.example:$port", "X-Sitr-Key: $key").lines()[0])
        assertTrue("404" in ask(port, "/../version.txt", here).lines()[0])
        val page = ask(port, "/", here)
        assertTrue("200" in page.lines()[0] && "Content-security-policy" in page)
        assertFalse(key in page)
        Json.parseToJsonElement(ask(port, "/api/state", here, "X-Sitr-Key: $key").substringAfter("\r\n\r\n"))
    }

    @Test fun `a link opens the window once and does not hold the key`() {
        val s = Server(App(JobStore(File(dir, "jobs")), emptyList())).also { server = it; it.start() }
        val port = s.url.substringAfter("127.0.0.1:").substringBefore("/").toInt()
        val key = s.url.substringAfter("#")
        val here = "127.0.0.1:$port"
        val link = s.link()
        assertFalse(key in link)
        val path = link.substringAfter(here)
        assertTrue("403" in ask(port, "/open/", here).lines()[0])
        assertTrue("403" in ask(port, "/open/wrong", here).lines()[0])
        assertTrue("403" in ask(port, path, "evil.example:$port").lines()[0])
        val first = ask(port, path, here)
        assertTrue("303" in first.lines()[0] && "Location: /#$key" in first)
        val again = ask(port, path, here)
        assertTrue("403" in again.lines()[0] && key !in again)
        // A second start asks the running copy for its own link. Without the key there is none.
        assertTrue("403" in ask(port, "/api/link", here).lines()[0])
        val second = Running.link("url=${s.url}\">")!!
        assertNotEquals(link, second)
        assertTrue("303" in ask(port, second.substringAfter(here), here).lines()[0])
        assertEquals(s.url, Running.address("url=${s.url}\">"))
        assertEquals(null, Running.link(""))
    }

    @Test fun `the other end of a connection is matched to its user`() {
        val row = "   3: 0100007F:C350 0100007F:1F90 01 00000000:00000000 00:00000000 00000000  1001        0 12345 1 0000000000000000"
        assertEquals(1001, Peer.find(row, 0xC350, 0x1F90))
        // The app's own end of the same connection, and the table's heading, are not the browser.
        assertEquals(null, Peer.find(row, 0x1F90, 0xC350))
        assertEquals(null, Peer.find("  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode", 0xC350, 0x1F90))
    }

    @Test fun `a Snap browser is recognised`() {
        val stub = File(dir, "chromium-browser").apply { writeText("#!/bin/sh\nexec /snap/bin/chromium \"${'$'}@\"\n") }
        val plain = File(dir, "chromium").apply { writeText("#!/bin/sh\nexec /usr/lib/chromium/chromium \"${'$'}@\"\n") }
        val home = System.getProperty("user.home")
        System.setProperty("user.home", dir.path)
        try {
            assertEquals(File(dir, "snap/chromium/common"), Report.snapFolder(stub.path))
            assertEquals(null, Report.snapFolder(plain.path))
        } finally {
            System.setProperty("user.home", home)
        }
    }

    @Test fun `an update closes the old copy unless it is busy`() {
        val quit = java.util.concurrent.CountDownLatch(1)
        val app = App(JobStore(File(dir, "jobs")), helper())
        val s = Server(app) { quit.countDown() }.also { server = it; it.start() }
        assertFalse(Running.retire(s.url, App.VERSION))
        assertFalse(Running.retire("", "new"))
        app.create("Test", demo = true)
        app.start(Phase.ROOM, "", "demo0", null, "", "FULL")
        assertFalse(Running.retire(s.url, "new"))
        app.stop()
        assertTrue(Running.retire(s.url, "new"))
        assertTrue(quit.await(2, java.util.concurrent.TimeUnit.SECONDS))
    }
}
