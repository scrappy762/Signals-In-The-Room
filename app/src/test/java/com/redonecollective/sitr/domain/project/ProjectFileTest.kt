package com.redonecollective.sitr.domain.project

import com.redonecollective.sitr.data.ProjectStore
import com.redonecollective.sitr.domain.RadioKind
import com.redonecollective.sitr.domain.SitFile
import com.redonecollective.sitr.domain.SitRadio
import com.redonecollective.sitr.domain.SitSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory

class ProjectFileTest {
    private val day = 86_400_000L
    private fun radio(mac: String, kind: RadioKind = RadioKind.WIFI, db: Int = -50, random: Boolean = false, flag: Boolean = false, name: String = "Net") =
        SitRadio("${kind.name}:$mac", kind, mac, name, emptySet(), 1, 2, 3, db, db, db, randomized = random, extraAttention = flag, payloadLat = 1.5)

    private fun sweep(id: String, name: String, start: Long, vararg radios: SitRadio) =
        PackedSweep(SitFile(summary = SitSummary("sweep-$id", name, start, start + 60_000, radios.size), radios = radios.toList(), notes = mapOf("WIFI:00:11:22:33:44:01" to "By the door"), friendly = setOf("WIFI:00:11:22:33:44:01")), SweepExtra(operator = "Sam", room = "Office"))

    private val one = sweep("one-1111", "Office", day, radio("00:11:22:33:44:01"), radio("00:11:22:33:44:02", db = -70))
    private val two = sweep("two-2222", "Office", 2 * day, radio("00:11:22:33:44:02", db = -50), radio("00:11:22:33:44:03", RadioKind.BLE, flag = true))

    private fun pack(password: String = "", vararg s: PackedSweep = arrayOf(one, two)) = ProjectFile.write("project-1", "Client", 5, 6, s.map { x -> { x } }, password)
    private fun read(data: ByteArray, password: String = ""): Pair<ProjectFile.Header, List<PackedSweep>> {
        val got = ArrayList<PackedSweep>()
        return ProjectFile.read(data, password) { _, s -> got += s } to got
    }

    @Test fun `a project reads back as it was written`() {
        val (h, got) = read(pack())
        assertEquals("Client", h.name)
        assertEquals("project-1", h.id)
        assertEquals(listOf(one.sit, two.sit), got.map { it.sit })
        assertEquals(one.extra, got[0].extra)
    }

    @Test fun `a password is needed, and the right one`() {
        val data = pack("open sesame")
        assertFalse("Client" in data.decodeToString())
        assertFalse(assertThrows(ProjectFile.PasswordNeeded::class.java) { read(data) }.wrong)
        assertTrue(assertThrows(ProjectFile.PasswordNeeded::class.java) { read(data, "open sesam") }.wrong)
        assertEquals(2, read(data, "open sesame").second.size)
    }

    @Test fun `a damaged file hands over nothing`() {
        val data = pack()
        for (cut in listOf(0, 3, data.size / 2, data.size * 3 / 4)) {
            var taken = 0
            assertThrows(ProjectFile.Unreadable::class.java) { ProjectFile.read(data.copyOf(cut), "") { _, _ -> taken++ } }
            assertEquals(0, taken)
        }
        assertThrows(ProjectFile.Unreadable::class.java) { read("not a zip".toByteArray()) }
    }

    private fun zip(vararg files: Pair<String, String>) = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> files.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
    }.toByteArray()

    @Test fun `ids that would leave the folder and newer files are refused`() {
        val head = """{"format":"sitr-project","version":1,"id":"project-1","name":"x","sweeps":1}"""
        val bad = """{"summary":{"id":"../../evil","name":"x","startAt":1,"endAt":2}}"""
        assertThrows(ProjectFile.Unreadable::class.java) { read(zip("project.json" to head, "sweeps/0/sweep.json" to bad)) }
        assertThrows(ProjectFile.Unreadable::class.java) { read(zip("project.json" to head.replace("project-1", "../project"), "sweeps/0/sweep.json" to bad)) }
        val e = assertThrows(ProjectFile.Unreadable::class.java) { read(zip("project.json" to head.replace("\"version\":1", "\"version\":2"))) }
        assertTrue("newer" in e.message!!)
        assertFalse(ProjectFile.safeId("../../../etc"))
    }

    @Test fun `radios that are not radios are dropped`() {
        val odd = radio("00:11:22:33:44:09").copy(mac = "<script>", key = "WIFI:<script>")
        assertEquals(1, read(pack("", one.copy(sit = one.sit.copy(radios = listOf(odd, radio("00:11:22:33:44:01")))))).second[0].sit.radios.size)
    }

    @Test fun `places and notes can be left out`() {
        assertNull(ProjectFile.withoutLocation(one.sit).radios[0].payloadLat)
        val bare = ProjectFile.withoutNotes(one.copy(laptop = """{"notes":"secret","marks":{},"operator":"Sam","title":"Office"}"""))
        assertTrue(bare.sit.notes.isEmpty() && bare.sit.friendly.isEmpty() && bare.extra.operator.isEmpty())
        assertEquals("""{"title":"Office"}""", bare.laptop)
    }

    // ---------- comparing ----------

    private fun view(p: PackedSweep, room: String = "Office") = PhoneSweep.view(p.sit, p.extra, p.sdr, room, { "" })

    @Test fun `two visits show what is new, gone and stronger`() {
        // Given the wrong way round, the earlier sweep still comes first.
        val c = ProjectCompare.between(view(two), view(one))
        assertEquals("sweep-one-1111", c.earlier.id)
        assertEquals(listOf("00:11:22:33:44:03"), c.new.map { it.device.mac })
        assertEquals(listOf("00:11:22:33:44:01"), c.gone.map { it.device.mac })
        assertTrue(c.both.single().stronger)
        assertEquals(20, c.both.single().delta)
    }

    @Test fun `changing addresses are counted and never called new`() {
        val c = ProjectCompare.between(view(one), view(sweep("three-333", "Office", 3 * day, radio("5A:11:22:33:44:01", RadioKind.BLE, random = true))))
        assertTrue(c.new.isEmpty())
        assertEquals(0 to 1, c.changing)
    }

    @Test fun `a phone is not held against a laptop for what it cannot hear`() {
        val laptop = one.copy(extra = SweepExtra(SweepSource.LAPTOP, clients = listOf(HeardClient("00:11:22:33:44:AA", level = -40))))
        val c = ProjectCompare.between(view(laptop), view(two))
        assertTrue(c.gone.none { it.device.kind == HeardKind.CLIENT })
        assertNull(c.both.single().delta)
        assertTrue(c.limits.any { "Wi-Fi devices" in it } && c.limits.any { "laptop" in it })
    }

    @Test fun `visits to one room line up over time`() {
        val back = sweep("three-333", "office ", 3 * day, radio("00:11:22:33:44:01"), radio("00:11:22:33:44:02"))
        val t = ProjectCompare.timelines(listOf(view(back, " OFFICE"), view(one), view(two), view(sweep("base-0000", "Baseline", 0), ""))).single()
        assertTrue(t.repeated)
        val trend = t.rows.associate { it.device.mac.takeLast(2) to it.trend }
        assertEquals(mapOf("01" to ProjectCompare.Trend.RETURNED, "02" to ProjectCompare.Trend.ALWAYS, "03" to ProjectCompare.Trend.GONE), trend)
        assertEquals("sweep-two-2222" to "sweep-three-333", ProjectCompare.suggested(listOf(view(one), view(two), view(back)))!!.let { it.first.id to it.second.id })
    }

    @Test fun `only a name the operator typed counts as a room`() {
        assertEquals("Boardroom", PhoneSweep.roomOf("Static sweep \u00b7 Boardroom"))
        assertEquals("Boardroom", PhoneSweep.roomOf("Boardroom"))
        assertEquals("", PhoneSweep.roomOf("Static sweep \u00b7 3 Dec 14:05"))
        assertEquals("", PhoneSweep.roomOf("Baseline \u00b7 3 Dec 14:05"))
    }

    // ---------- folders ----------

    @Test fun `folders keep names of sweeps and one sweep has one folder`() {
        val dir = createTempDirectory("projects").toFile()
        try {
            val store = ProjectStore(dir)
            val a = store.create(" Client\nA ", 1)
            val b = store.create("B", 2)
            assertEquals("Client A", a.name)
            store.add(a.id, "sweep-one", "Office")
            store.add(b.id, "sweep-one")
            assertEquals(b.id, store.of("sweep-one")?.id)
            assertTrue(store.load(a.id)!!.sweeps.isEmpty() && store.load(a.id)!!.rooms.isEmpty())
            store.add(b.id, "sweep-two")
            store.keep("sweep-two", ProjectStore.Kept(SweepExtra(operator = "Sam"), "{}"))
            assertEquals("Sam", ProjectStore(dir).kept("sweep-two")?.extra?.operator)
            store.setCurrent(b.id)
            store.forget { it == "sweep-one" }
            assertEquals(setOf("sweep-one"), store.members())
            assertNull(store.kept("sweep-two"))
            store.delete(b.id)
            assertNull(store.current())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `with a folder that cannot be read nobody claims to know its sweeps`() {
        val dir = createTempDirectory("projects").toFile()
        try {
            val store = ProjectStore(dir)
            assertEquals(emptySet<String>(), store.members())
            store.create("A", 1)
            File(dir, "broken-one.json").writeText("{")
            assertNull(store.members())
            assertEquals(1, store.list().size)
        } finally {
            dir.deleteRecursively()
        }
    }
}
