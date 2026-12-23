package com.redonecollective.sitr.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The demo site is made of raw frames, so these run the whole path from radio record to flagged item. */
class SurveyTest {
    private fun job(clientNetworks: List<String> = Demo.CLIENT_NETWORKS) = Job("20260101-120000", "Test", createdAt = 0, clientNetworks = clientNetworks, zone = "Office")

    private fun demo(phases: List<Phase> = listOf(Phase.BASELINE, Phase.ROOM), clientNetworks: List<String> = Demo.CLIENT_NETWORKS): Job {
        val s = Survey(job(clientNetworks))
        val d = Demo { s }
        val rnd = Random(1)
        var now = 1_000_000L
        for (p in phases) {
            s.phase = p
            s.edit { it.copy(captures = it.captures + CaptureSpan(p, "Office", now, now + 60_000, wifi = true, bt = true)) }
            for (t in 0 until 40) { d.step(t, rnd, now); now += 250 }
            s.match()
        }
        return s.job()
    }

    private fun hear(s: Survey, frame: ByteArray, now: Long = 0) = s.onWifi(Dot11Parser.parse(frame)!!, now)
    private val ap = "3C:62:F0:10:20:31"
    private val sta = "5C:B4:7E:00:11:01"

    @Test fun `clients are listed under the access point they use`() {
        val j = demo()
        assertEquals("3C:62:F0:10:20:30", j.stations.getValue(sta).bssid)
        assertNull(j.stations.getValue("16:1A:57:00:11:0A").bssid)
        assertEquals(setOf("Demo Office", "HomeNet-5G"), j.stations.getValue("30:52:CB:00:11:0C").probes.keys)
        assertFalse(j.stations.keys.any { it in j.aps })
    }

    @Test fun `a client's signal is not taken from its access point`() {
        val s = Survey(job())
        hear(s, Frames.fromAp(sta, ap, 2462, -30))
        assertNull(s.job().stations.getValue(sta).levels.max)
        assertEquals(-30, s.job().aps.getValue(ap).levels.max)
    }

    @Test fun `moving to another access point moves the client`() {
        val s = Survey(job())
        hear(s, Frames.toAp(sta, ap, 2462, -50), 1)
        hear(s, Frames.toAp(sta, "3C:62:F0:10:20:30", 5220, -50), 2)
        assertEquals("3C:62:F0:10:20:30", s.job().stations.getValue(sta).bssid)
    }

    @Test fun `outside and room levels stay apart`() {
        val a = demo().aps.getValue("24:0A:C4:0A:0B:0C")
        assertTrue(a.levels.baseline!! < -80)
        assertTrue(a.levels.room!! > -60)
    }

    @Test fun `trackers and bare Wi-Fi modules are flagged, phones are not`() {
        val leads = Screening.leads(demo()).associateBy { it.key }
        assertEquals(Priority.HIGH, leads.getValue("BLE:E9:6B:9D:00:22:01").priority)
        assertEquals(Priority.HIGH, leads.getValue("AP:24:0A:C4:0A:0B:0C").priority)
        assertTrue("STA:24:0A:C4:00:11:06" in leads)
        assertFalse("BLE:5A:11:22:00:22:03" in leads)
        assertFalse("STA:5C:B4:7E:00:11:01" in leads)
    }

    @Test fun `an open copy of the client network is flagged`() {
        val s = Survey(job(listOf("Home")))
        hear(s, Frames.beacon(ap, "Home", 2462, -50))
        assertTrue(Screening.leads(s.job()).isEmpty())
        hear(s, Frames.beacon("F0:09:0D:44:55:60", "Home", 2437, -50, emptyList()))
        assertEquals(listOf("AP:F0:09:0D:44:55:60"), Screening.leads(s.job()).filter { it.priority == Priority.HIGH }.map { it.key })
    }

    @Test fun `the report makes no clear finding while items are open`() {
        val j = demo()
        val open = Report(j).bottomLine()
        assertTrue(open, "not finished" in open)
        val looked = Screening.leads(j).associate { it.key to Mark(Resolution.NOT_FOUND) }
        assertTrue("not finished" in Report(j.copy(marks = looked)).bottomLine())
        val done = Screening.leads(j).associate { it.key to Mark(Resolution.CLEARED, "ok") }
        assertTrue("No surveillance devices were found by the methods used" in Report(j.copy(marks = done)).bottomLine())
        val threat = done + (done.keys.first() to Mark(Resolution.THREAT))
        assertTrue("suspected surveillance device" in Report(j.copy(marks = threat)).bottomLine())
    }

    @Test fun `without a room capture the report makes no finding`() {
        assertTrue("makes no finding" in Report(demo(listOf(Phase.BASELINE))).bottomLine())
        assertTrue("makes no finding" in Report(job()).bottomLine())
    }

    @Test fun `the report has both cluster drawings`() {
        val html = Report(demo()).html()
        assertTrue("Clusters: devices connected to each access point" in html)
        assertTrue("Clusters: unconnected devices and the networks they are looking for" in html)
        assertTrue("HomeNet-5G" in html)
    }

    @Test fun `names from the air cannot add markup to a report or drawing`() {
        val s = Survey(job(emptyList()))
        val evil = "<img src=x onerror=a()>\"&"
        hear(s, Frames.beacon(ap, evil, 2462, -40))
        hear(s, Frames.toAp(sta, ap, 2462, -40))
        hear(s, Frames.probe("30:52:CB:00:11:0C", evil, 2437, -40))
        s.onBle(BleAdvert.parse(Frames.advert("74:DA:78:00:11:03", false, -40, Frames.name(evil.take(26))), 0)!!, 0)
        s.edit { it.copy(title = evil, notes = evil, captures = listOf(CaptureSpan(Phase.ROOM, evil, 0, 1000, wifi = true, bt = true))) }
        val j = s.job()
        for (out in listOf(Report(j).html(), Charts.clusters(j, emptySet()), Charts.lookingFor(j, emptySet()), Charts.accessPoints(j, emptySet()))) {
            assertFalse("<img" in out)
        }
        assertTrue("&lt;img" in Report(j).html())
    }

    @Test fun `spreadsheets do not run names as formulas`() {
        val csv = Report.csv(listOf("name", "dbm"), listOf(listOf("=HYPERLINK(\"x\")", "-41"), listOf("a,b", "")))
        assertEquals("name,dbm\n\"'=HYPERLINK(\"\"x\"\")\",-41\n\"a,b\",\n", csv)
    }

    @Test fun `a job reads back as it was saved`() {
        val dir = kotlin.io.path.createTempDirectory("sitr").toFile()
        try {
            val store = JobStore(dir)
            val j = demo().copy(id = store.create("Test", 0).id)
            store.save(j)
            assertEquals(j, store.load(j.id))
            assertEquals("rwx------", java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(store.dir(j.id).toPath())))
            assertTrue(runCatching { store.dir("../x") }.isFailure)
        } finally {
            dir.deleteRecursively()
        }
    }
}
