package com.redonecollective.sitr.linux

import com.redonecollective.sitr.domain.assist.DraftCheck
import com.redonecollective.sitr.domain.assist.Labels
import com.redonecollective.sitr.domain.assist.PlainNotes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistTest {
    private val cases = AssistCases.all()
    private fun told(job: Job) = Assist.labels(job).let { l -> Assist.items(job).joinToString("\n") { Assist.facts(it, l, true) } }
    private val labels = Labels().apply { of("Network", "Acme") }
    private fun problems(draft: String) = DraftCheck.problems(draft, "A radio signal. Frequency: 433.92 MHz. Near Network A.", labels, 60)

    @Test fun `no name or address reaches the model`() {
        for (job in cases.values) {
            val text = told(job)
            val names = job.aps.values.map { it.ssid } + job.clientNetworks + job.captures.map { it.zone } + job.ble.values.map { it.name } + job.lan.flatMap { it.hosts }.map { it.name } + job.title + job.operator
            for (n in names.filter { it.isNotBlank() }) assertFalse("$n in $text", text.contains(n, ignoreCase = true))
            for (m in job.aps.keys + job.stations.keys + job.ble.keys) assertFalse(text.contains(m, ignoreCase = true))
        }
    }

    @Test fun `a hostile network name never reaches the model`() {
        val job = cases.getValue("hostile")
        assertTrue(Screening.leads(job).any { AssistCases.HOSTILE in it.why })
        assertFalse("ignore" in told(job).lowercase())
    }

    @Test fun `short names are hidden in quotes without spoiling words`() {
        val l = Labels().apply { of("Network", "at") }
        assertEquals("Connected to Network A, seen at noon", l.hide("Connected to \"at\", seen at noon"))
    }

    @Test fun `labels go there and back`() {
        val l = Labels()
        assertEquals("Network A", l.of("Network", "Acme HQ"))
        assertEquals("Joined \"Acme HQ\".", l.restore(l.hide("Joined \"Acme HQ\".")))
        assertEquals("AA", Labels.letters(27))
    }

    @Test fun `a fair draft passes`() {
        for (ok in listOf(
            "A radio signal was heard at 433.92 MHz. It could be a key fob.", "This is a radio signal of the kind that some listening devices can use.",
            "It joined Network A. It could be an ordinary or an unwanted device.",
        )) assertEquals(ok, emptyList<String>(), problems(ok))
    }

    @Test fun `inventions, verdicts and wrong results are refused`() {
        for (bad in listOf(
            "It was heard at 915 MHz.", "Network B was heard.", "Three devices were heard.", "The room is clear.", "It is harmless.", "There is no cause for concern.", "It is a hidden listening device.",
            "This proves someone is there.", "It was heard. It was heard.", "It has been identified as a key fob.", "It was located on site.", "It has not been found.", "It is an ordinary camera that belongs to the building.", "See www.example.com for more.", "", "word ".repeat(80),
        )) assertTrue(bad, problems(bad).isNotEmpty())
    }

    @Test fun `SITR's own words replace a refused draft`() {
        val job = cases.getValue("planted camera")
        val asked = ArrayList<String>()
        val d = Assist.summary(job, { _, p -> asked += p; "Everything is clear." })
        assertEquals(2, asked.size)
        assertTrue("refused" in asked[1])
        assertEquals(1, d.refused)
        assertTrue(d.text.startsWith(Report(job).bottomLine()))
        assertTrue(d.text.endsWith(Assist.LIMITS))
        assertFalse("Everything is clear" in d.text)
        assertTrue("network camera" in d.text)
        assertTrue("still open" in d.text)
    }

    @Test fun `SITR's own words pass its own check`() {
        for ((name, job) in cases) for (item in Assist.items(job)) {
            val l = Assist.labels(job)
            val facts = Assist.facts(item, l, true)
            assertEquals(name, emptyList<String>(), DraftCheck.problems(facts.substringAfter("What it means: ").substringBefore("\nTechnical"), facts, l, 400))
        }
    }

    @Test fun `every flagged item is covered by its number in the report`() {
        val job = cases.getValue("unfinished")
        val flagged = Screening.leads(job).withIndex().filter { it.value.priority != Priority.LOW }.map { it.index + 1 }
        assertEquals(flagged, Assist.items(job).flatMap { it.numbers }.sorted())
        val twins = Assist.items(cases.getValue("hostile")).single { it.leads.size > 1 }
        assertEquals(listOf("STA:24:0A:C4:00:11:06", "STA:24:0A:C4:00:11:07"), twins.leads.map { it.key })
    }

    @Test fun `each reason the screening gives has a plain note`() {
        for (job in cases.values) for (l in Screening.leads(job).filter { it.priority != Priority.LOW }) assertFalse(l.why, PlainNotes.of(l.source, l.why).meaning.startsWith("Something about"))
    }

    @Test fun `a clean room needs no model`() {
        val job = cases.getValue("clean room")
        assertEquals("${Report(job).bottomLine()}\n\n${Assist.LIMITS}", Assist.summary(job, { _, _ -> error("asked") }).text)
    }
}

/** The summary from draft to report, and the model's file, with a stand-in for the model. */
class AssistantTest {
    private val dir = kotlin.io.path.createTempDirectory("sitr").toFile()
    @org.junit.After fun clean() { dir.deleteRecursively() }

    private fun sha(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private val bytes = ByteArray(3_000_000) { (it * 31 % 251).toByte() }
    private fun waitFor(what: () -> Boolean) {
        val until = System.currentTimeMillis() + 10_000
        while (!what()) { assertTrue("timed out", System.currentTimeMillis() < until); Thread.sleep(10) }
    }

    @Test fun `a summary is in the report only once accepted and only while it is current`() {
        loadLookups()
        val model = ModelFile(java.io.File(dir, "model").apply { mkdirs() }, bytes.size.toLong(), sha(bytes))
        model.file.writeBytes(bytes)
        assertTrue(model.unchecked)
        val store = JobStore(java.io.File(dir, "jobs"))
        val job = AssistCases.all().getValue("planted camera")
        store.save(job)
        val app = App(store, listOf("false"), assistant = Assistant(model) { Writer { _, _ -> "It behaves like a camera. It could be a video doorbell." } })
        app.open(job.id)
        fun ai() = app.state()["ai"].toString()
        app.fetchModel()
        waitFor { "\"ready\":true" in ai() && "\"running\":false" in ai() }
        app.draftSummary()
        waitFor { "\"summary\"" in ai() && "\"running\":false" in ai() }
        fun saved() = store.load(job.id)!!
        app.keepSummary("My wording <b>", accept = false)
        assertFalse("Summary for the client" in Report(saved()).html())
        app.keepSummary("My wording <b>", accept = true)
        assertTrue("My wording &lt;b&gt;" in Report(saved()).html())
        app.edit { it.copy(marks = mapOf(Screening.leads(it).first().key to Mark(Resolution.THREAT))) }
        assertFalse("My wording" in Report(saved()).html())
        assertTrue(runCatching { app.keepSummary("My wording", accept = true) }.exceptionOrNull() is App.Refused)
        app.advise(Screening.leads(job).first().key)
        waitFor { "video doorbell" in app.state()["leads"].toString() }
    }

    @Test fun `nothing runs without the model file`() {
        val app = App(JobStore(java.io.File(dir, "jobs")).also { it.save(AssistCases.all().getValue("planted camera")) }, listOf("false"), assistant = Assistant(ModelFile(java.io.File(dir, "model"))) { error("opened") })
        app.open(AssistCases.all().getValue("planted camera").id)
        app.draftSummary()
        waitFor { "Get the writing model first" in app.state()["ai"].toString() }
    }

    @Test fun `a download carries on where it stopped and a wrong file is refused`() {
        val asked = ArrayList<String?>()
        val site = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        site.createContext("/") { x ->
            val range = x.requestHeaders.getFirst("Range")
            asked += range
            val at = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            x.sendResponseHeaders(if (at > 0) 206 else 200, (bytes.size - at).toLong())
            runCatching { x.responseBody.use { it.write(bytes, at, bytes.size - at) } }
        }
        site.start()
        try {
            val url = "http://127.0.0.1:${site.address.port}/f"
            val m = ModelFile(java.io.File(dir, "m"), bytes.size.toLong(), sha(bytes), url)
            var seen = 0
            m.fetch({ seen > 0 }, { seen = it })
            assertFalse(m.ready)
            m.fetch({ false }, {})
            assertTrue(m.ready)
            assertTrue(asked[1]!!.startsWith("bytes="))
            m.file.appendText("x")
            assertFalse(m.ready)
            assertTrue(runCatching { m.check() }.isFailure)
            val wrong = ModelFile(java.io.File(dir, "w"), bytes.size.toLong(), sha(ByteArray(1)), url)
            assertTrue(runCatching { wrong.fetch({ false }, {}) }.isFailure)
            assertFalse(wrong.file.exists())
        } finally { site.stop(0) }
    }
}
