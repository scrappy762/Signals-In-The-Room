package com.redonecollective.sitr.linux

import com.redonecollective.sitr.data.WigleClient
import com.redonecollective.sitr.data.WigleKeyStore
import com.redonecollective.sitr.domain.net.Wigle
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.Base64
import kotlin.io.path.createTempDirectory

/** Shared with the Android app. Tested here because its test run has no web server. Keys, names and places are made up. */
class WigleTest {
    private val dir = createTempDirectory("wigle").toFile()
    private val key = Wigle.key("AIDmadeup123", "0123abcd")!!
    private var server: HttpServer? = null
    private val asked = ArrayList<Pair<String, String?>>()
    @Volatile private var reply: Pair<Int, String> = 200 to "{}"
    private val cafe = Wigle.name("Cafe")!!
    private val ap = Wigle.address("02:00:00:00:00:01")!!

    @After fun clean() {
        server?.stop(0)
        dir.deleteRecursively()
    }

    private fun row(ssid: String, lat: Double, mac: String = "02:00:00:00:00:02", last: String = "2025-01-02T03:04:05.000Z") =
        """{"trilat":$lat,"trilong":-140.0,"ssid":"$ssid","netid":"$mac","road":"A St","city":"B","firsttime":"2020-01-02T00:00:00.000Z","lasttime":"$last"}"""
    private fun answer(vararg rows: String, total: Int = rows.size) = """{"success":true,"totalResults":$total,"results":[${rows.joinToString(",")}]}"""

    private fun client(): WigleClient {
        val s = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        s.createContext("/") { x ->
            asked += x.requestURI.toString() to x.requestHeaders.getFirst("Authorization")
            val (code, body) = reply
            if (code in 300..399) x.responseHeaders.set("Location", "/elsewhere")
            x.sendResponseHeaders(code, body.toByteArray().size.toLong().let { if (it == 0L) -1 else it })
            x.responseBody.use { it.write(body.toByteArray()) }
        }
        s.start()
        server = s
        val store = WigleKeyStore(File(dir, "wigle.json")).also { it.save(key) }
        return WigleClient(store, "http://127.0.0.1:${s.address.port}")
    }

    private fun why(what: () -> Unit): String {
        try { what() } catch (e: Wigle.Problem) { return e.message.orEmpty() }
        fail("no problem reported")
        return ""
    }

    @Test fun namesAreSentExactlyAndAddressesMustBeWhole() {
        assertEquals("/api/v2/network/search?resultsPerPage=100&ssid=Joe%27s%20%26%20Co%2B", Wigle.name("Joe's & Co+")!!.path)
        assertEquals("/api/v2/network/detail?netid=02%3A00%3A00%3A00%3A00%3A01", ap.path)
        assertNull(Wigle.address("02:00:00"))
        assertNull(Wigle.name("  "))
    }

    @Test fun nearbyReportsAreOnePlaceAndOtherSpellingsAreLeftOut() {
        val f = Wigle.parse(cafe, answer(row("Cafe", 45.0), row("Cafe", 45.001, "02:00:00:00:00:03"), row("Cafe", 46.0), row("CAFE", 50.0)))
        assertEquals("3 networks with this name, in 2 places", f.headline())
        val first = f.places.single { it.networks == 2 }
        assertEquals("A St, B", first.area)
        assertEquals("Seen 2020-01-02 to 2025-01-02", first.seen())
        assertEquals(46.0, f.from(46.1, -140.0).first().first.lat, 0.001)
    }

    @Test fun aNameSharedByManyIsNotPresentedAsALead() {
        // As the real service answers: capitals ignored, a hundred rows at most, and few or none spelled as asked.
        val some = Wigle.parse(cafe, answer(row("Cafe", 45.0), row("CAFE", 46.0), total = 19_185))
        assertEquals("19185 networks use this name, in any capitals. Of the first 2, 1 is spelled exactly like this", some.headline())
        assertTrue(some.meaning().contains("says little"))
        val none = Wigle.parse(cafe, answer(row("CAFE", 46.0), total = 30))
        assertTrue(none.headline().contains("none is spelled"))
        assertTrue(none.meaning().contains("says little"))
        assertEquals("Not in WiGLE with these capitals", Wigle.parse(cafe, answer(row("CAFE", 46.0))).headline())
    }

    @Test fun anAddressThatMovedShowsEachPlace() {
        val body = """{"success":true,"results":[{"trilat":45.5,"trilong":-140.0,"road":"A St","locationData":[
            {"latitude":45.0,"longitude":-140.0,"time":"2024-01-01T00:00:00.000Z"},{"latitude":45.0001,"longitude":-140.0,"time":"2024-02-01T00:00:00.000Z"},
            {"latitude":46.0,"longitude":-140.0,"time":"2026-01-01T00:00:00.000Z"},{"latitude":0,"longitude":0}]}]}"""
        val f = Wigle.parse(ap, body)
        assertEquals("Seen in 2 places", f.headline())
        assertEquals(listOf(1, 2), f.places.map { it.sightings })
        assertTrue("one street cannot fit two places", f.places.all { it.area.isEmpty() })
    }

    @Test fun lookupsSendTheKeyOnceAndAreRemembered() {
        val c = client()
        reply = 200 to answer(row("Cafe", 45.0))
        assertEquals(1, c.look(cafe).places.size)
        c.look(cafe)
        assertEquals(1, asked.size)
        assertEquals("Basic " + Base64.getEncoder().encodeToString("AIDmadeup123:0123abcd".toByteArray()), asked[0].second)
    }

    @Test fun problemsAreExplainedAndNotRemembered() {
        val c = client()
        reply = 401 to ""
        assertTrue(why { c.look(cafe) }.contains("did not accept the key"))
        reply = 429 to ""
        assertTrue(why { c.look(cafe) }.contains("daily lookup limit"))
        reply = 200 to """{"success":false,"message":"too many queries today."}"""
        assertTrue(why { c.look(cafe) }.contains("daily lookup limit"))
        reply = 200 to "<html>Hotel sign-in</html>"
        assertTrue(why { c.look(cafe) }.contains("sign-in page"))
        reply = 404 to ""
        assertEquals("Not in WiGLE", c.look(ap).headline())
        reply = 200 to answer(row("Cafe", 45.0))
        assertEquals(1, c.look(cafe).places.size)
    }

    @Test fun theKeyIsNotCarriedToAnotherAddress() {
        val c = client()
        reply = 302 to ""
        why { c.look(cafe) }
        assertEquals(1, asked.size)
    }

    @Test fun noInternetIsSaidPlainly() {
        val c = client()
        server!!.stop(0)
        assertTrue(why { c.look(cafe) }.contains("could not be reached"))
    }

    @Test fun theKeyIsPrivateAndCanBeRemoved() {
        val file = File(dir, "k/wigle.json")
        WigleKeyStore(file).save(key)
        assertEquals(key, WigleKeyStore(file).read())
        assertFalse(key.toString().contains(key.token))
        val open = java.nio.file.Files.getPosixFilePermissions(file.toPath()).map { it.name }
        assertEquals(setOf("OWNER_READ", "OWNER_WRITE"), open.toSet())
        WigleKeyStore(file).clear()
        assertNull(WigleKeyStore(file).read())
        assertNull(Wigle.key("has space", "0123abcd"))
    }
}
