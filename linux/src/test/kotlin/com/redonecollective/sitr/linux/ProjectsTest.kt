package com.redonecollective.sitr.linux

import com.redonecollective.sitr.data.ProjectStore
import com.redonecollective.sitr.domain.RadioKind
import com.redonecollective.sitr.domain.SitFile
import com.redonecollective.sitr.domain.SitRadio
import com.redonecollective.sitr.domain.SitSummary
import com.redonecollective.sitr.domain.project.PackedSweep
import com.redonecollective.sitr.domain.project.ProjectFile
import com.redonecollective.sitr.domain.project.SweepExtra
import com.redonecollective.sitr.domain.project.SweepSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import kotlin.io.path.createTempDirectory

/** Project folders on the laptop, and sweeps that come from a phone or another operator. */
class ProjectsTest {
    private val dir = createTempDirectory("sitr").toFile()
    private val store = JobStore(File(dir, "a/jobs"))
    private val app = App(store, emptyList())
    private val hour = 3_600_000L
    private val day = 24 * hour

    init { loadLookups() }

    @After fun clean() { dir.deleteRecursively() }

    private val ap = "3C:62:F0:10:20:31"
    private val tag = "C4:AC:59:00:11:22"

    private fun radio(mac: String, kind: RadioKind, name: String, db: Int, flag: Boolean = false) = SitRadio("${kind.name}:$mac", kind, mac, name, emptySet(), 1, 2, 9, db, db, db, channel = 6, extraAttention = flag)
    private fun phone(id: String, name: String, start: Long, vararg radios: SitRadio, notes: Map<String, String> = emptyMap(), friendly: Set<String> = emptySet()) =
        PackedSweep(SitFile(summary = SitSummary(id, name, start, start + 10 * 60_000, radios.size), radios = radios.toList(), notes = notes, friendly = friendly), SweepExtra(operator = "Sam"))
    private fun file(vararg s: PackedSweep, id: String = "", name: String = "Client") = ProjectFile.write(id, name, 1, 2, s.map { x -> { x } })

    private fun laptop(title: String, start: Long, project: String, room: String = "Office", db: Int = -50): Job {
        app.create(title, demo = false, project = project)
        app.close()
        return store.list().first { it.title == title }.let { j ->
            j.copy(
                createdAt = start, operator = "Alex", captures = listOf(CaptureSpan(Phase.ROOM, room, start, start + hour, wifi = true, bt = true)),
                aps = mapOf(ap to ApRecord(ap, "Test Net", levels = Levels(room = db), firstSeen = start, lastSeen = start, phases = setOf(Phase.ROOM))),
                stations = mapOf("5C:B4:7E:00:11:01" to StationRecord("5C:B4:7E:00:11:01", bssid = ap, levels = Levels(room = -55), phases = setOf(Phase.ROOM))),
            )
        }.also(store::save)
    }

    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content

    @Test fun `jobs from before projects open and move into one unharmed`() {
        val old = """{"id":"20250101-120000","title":"Old","operator":"Alex","createdAt":1735732800000,"captures":[{"phase":"ROOM","zone":"Office","start":1735732800000,"end":1735736400000}],
            "aps":{"$ap":{"bssid":"$ap","ssid":"Test Net","levels":{"room":-50}}},"marks":{"AP:$ap":{"resolution":"EXPECTED","note":"Ours"}}}"""
        File(dir, "a/jobs/20250101-120000").mkdirs()
        val f = File(dir, "a/jobs/20250101-120000/job.json").also { it.writeText(old) }
        val before = store.load("20250101-120000")!!
        assertEquals(old, f.readText())
        val p = app.newProject("Client")
        app.move(before.id, p)
        val after = store.load(before.id)!!
        assertEquals(before, after.copy(uid = before.uid))
        assertTrue(after.uid.isNotEmpty())
        app.deleteProject(p, sweeps = false)
        assertNotNull(store.load(before.id))
    }

    @Test fun `a phone sweep joins a laptop project and the report covers both`() {
        val p = app.newProject("Client")
        laptop("Visit one", day, p)
        val got = app.import(file(phone("phone-sweep-1", "Office", 3 * day, radio(ap, RadioKind.WIFI, "Test Net", -48), radio(tag, RadioKind.BLE, "Odd tag", -40, flag = true), notes = mapOf("BLE:$tag" to "Under the desk"))), p, "")
        assertEquals(1, got["added"]!!.jsonPrimitive.int)
        assertEquals(p, got.s("project"))
        val page = app.project(p)
        assertEquals(listOf("Phone", "Laptop"), page["sweeps"]!!.jsonArray.map { it.jsonObject.s("source") })
        val lead = page["leads"]!!.jsonArray.map { it.jsonObject }.single { it.s("key") == "BLE:$tag" }
        assertTrue("Marked for extra attention by the phone" in lead.s("why") && "Office" in lead.s("why"))
        val t = page["timelines"]!!.jsonArray.single().jsonObject
        assertTrue(t["repeated"]!!.jsonPrimitive.boolean)

        app.projectReport(p)
        val out = app.projectReportDir(p)
        val html = out.listFiles()!!.single { it.extension == "html" }.readText()
        for (part in listOf("Visit one", "Odd tag", "Under the desk", "Test Net", "5C:B4:7E:00:11:01", "Alex, Sam")) assertTrue(part, part in html)
        for (csv in listOf("sweeps.csv", "over_time.csv", "changes.csv")) assertTrue(csv, File(out, csv).isFile)
    }

    @Test fun `a second copy updates the sweep and keeps what was marked here`() {
        val first = phone("phone-sweep-1", "Office", day, radio(tag, RadioKind.BLE, "Odd tag", -40, flag = true))
        val p = app.import(file(first, id = "project-one"), "", "").s("project")
        assertEquals("project-one", p)
        app.markProject(p, "BLE:$tag", Mark(Resolution.CLEARED, "Asset tag", 9 * day))
        val again = app.import(file(first, id = "project-one"), "", "")
        assertEquals(0, again["added"]!!.jsonPrimitive.int)
        assertEquals(1, again["updated"]!!.jsonPrimitive.int)
        assertEquals(1, store.list().size)
        assertEquals("CLEARED", app.project(p)["leads"]!!.jsonArray.single().jsonObject.s("resolution"))
    }

    @Test fun `another laptop gets everything, or everything but the notes`() {
        val p = app.newProject("Client")
        val j = laptop("Visit one", day, p)
        store.save(store.load(j.id)!!.copy(notes = "Gate code on file", marks = mapOf("AP:$ap" to Mark(Resolution.EXPECTED, "Ours", 5))))
        val out = File(dir, "out")
        val full = app.share(p, emptyList(), notes = true, password = "secret", to = out)
        val bare = app.share(p, emptyList(), notes = false, password = "", to = out)

        val other = JobStore(File(dir, "b/jobs")); val there = App(other, emptyList())
        assertTrue(there.import(full.readBytes(), "", "")["password"]!!.jsonPrimitive.boolean)
        assertTrue(there.import(null, "", "wrong")["wrong"]!!.jsonPrimitive.boolean)
        assertTrue(other.list().isEmpty())
        there.import(null, "", "secret")
        val mine = store.load(j.id)!!
        assertEquals(mine.copy(id = ""), other.list().single().copy(id = ""))

        val third = JobStore(File(dir, "c/jobs"))
        App(third, emptyList()).import(bare.readBytes(), "", "")
        val got = third.list().single()
        assertEquals(mine.aps, got.aps)
        assertTrue(got.notes.isEmpty() && got.marks.isEmpty() && got.operator.isEmpty())
        assertFalse("Gate code" in third.text(got))
    }

    @Test fun `a phone can open a laptop sweep and send it back whole`() {
        val p = app.newProject("Client")
        val j = laptop("Visit one", day, p)
        val f = app.share(p, emptyList(), notes = true, password = "", to = File(dir, "out")).readBytes()
        var packed: PackedSweep? = null
        ProjectFile.read(f) { _, s -> packed = s }
        val s = packed!!
        assertEquals(listOf("WIFI:$ap"), s.sit.radios.map { it.key })
        assertEquals(SweepSource.LAPTOP, s.extra.source)
        assertEquals("Office", s.extra.room)
        assertEquals(listOf("5C:B4:7E:00:11:01"), s.extra.clients.map { it.mac })
        // The phone's operator marks the access point as fine, then sends it back.
        val back = Exchange.unpack(s.copy(sit = s.sit.copy(friendly = setOf("WIFI:$ap"))), "20250102-120000", store::parse)
        assertEquals(store.load(j.id)!!.stations, back.stations)
        assertEquals(Resolution.EXPECTED, back.marks["AP:$ap"]?.resolution)
    }

    @Test fun `only this user can read the project folders`() {
        app.newProject("Client")
        assertEquals("rwx------", java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(File(dir, "a/projects").toPath())))
    }

    @Test fun `each sweep is judged against its own outside reference`() {
        val p = app.newProject("Client")
        val b = laptop("Visit one", day, p)
        store.save(store.load(b.id)!!.copy(ble = mapOf(tag to BleRecord(tag, "Odd tag", levels = Levels(baseline = -40, room = -80), phases = setOf(Phase.ROOM), phoneFlag = false))))
        app.import(file(phone("phone-sweep-1", "Office", 3 * day, radio(tag, RadioKind.BLE, "Odd tag", -40, flag = true))), p, "")
        val lead = app.project(p)["leads"]!!.jsonArray.map { it.jsonObject }.single { it.s("key") == "BLE:$tag" }
        assertEquals("MEDIUM", lead.s("priority"))
    }

    @Test fun `demo sweeps stay out of real projects and out of shared files`() {
        val p = app.newProject("Client")
        laptop("Visit one", day, p)
        assertThrows(App.Refused::class.java) { app.create("Demo", demo = true, project = p) }
        val d = app.newProject("Demo")
        app.create("Demo", demo = true, project = d)
        assertThrows(App.Refused::class.java) { app.share(d, emptyList(), notes = true, password = "", to = File(dir, "out")) }
        app.close()
    }

    @Test fun `a hostile laptop file cannot add markup or leave its folder`() {
        val p = app.newProject("Client")
        val j = laptop("Visit one", day, p)
        val s = Exchange.pack(store.load(j.id)!!, null, "Office", "")
        val evil = store.load(j.id)!!.copy(id = "../../evil", aps = mapOf("<script>" to ApRecord("<script>", "x"), ap to ApRecord(ap, "<img src=x>", levels = Levels(room = -40), phases = setOf(Phase.ROOM))))
        val got = app.import(file(s.copy(sit = s.sit.copy(summary = s.sit.summary.copy(id = "evil-sweep-1")), laptop = store.text(evil))), "", "")
        assertEquals(1, got["added"]!!.jsonPrimitive.int)
        assertEquals(2, store.list().size)
        assertEquals(setOf(ap), store.list().first { it.uid == "evil-sweep-1" }.aps.keys)
        app.projectReport(got.s("project"))
        assertFalse("<img src=x>" in app.projectReportDir(got.s("project")).listFiles()!!.single { it.extension == "html" }.readText())
    }

    @Test fun `the window can import, compare and report over its own address`() {
        val server = Server(app).also { it.start() }
        try {
            val base = server.url.substringBefore("#").trimEnd('/')
            val key = server.url.substringAfter("#")
            fun ask(path: String, body: ByteArray? = null): Pair<Int, String> {
                val c = URI("$base/api/$path").toURL().openConnection() as HttpURLConnection
                c.setRequestProperty("X-Sitr-Key", key)
                if (body != null) { c.requestMethod = "POST"; c.doOutput = true; c.outputStream.use { it.write(body) } }
                return c.responseCode to (if (c.responseCode < 400) c.inputStream else c.errorStream).readBytes().decodeToString()
            }
            val f = file(phone("phone-sweep-1", "Office", day, radio(ap, RadioKind.WIFI, "Test Net", -48)), phone("phone-sweep-2", "Office", 2 * day, radio(ap, RadioKind.WIFI, "Test Net", -30)), id = "project-one")
            assertEquals(200, ask("import/", f).first)
            assertEquals(409, ask("import/", "junk".toByteArray()).first)
            val ids = store.list().sortedBy { it.start }.map { it.id }
            val (code, text) = ask("compare/project-one/${ids[0]}/${ids[1]}")
            assertEquals(200, code)
            assertTrue("\"change\":\"Stronger\"" in text)
            assertEquals(200, ask("projectreport", """{"project":"project-one"}""".toByteArray()).first)
            assertEquals(409, ask("project/..").first)
        } finally {
            server.stop()
        }
    }
}
