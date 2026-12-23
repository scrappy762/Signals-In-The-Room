package com.redonecollective.sitr.linux

import com.redonecollective.sitr.domain.assist.DraftCheck
import com.redonecollective.sitr.domain.assist.Fact
import com.redonecollective.sitr.domain.assist.FactSheet
import com.redonecollective.sitr.domain.assist.Labels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistTest {
    private fun sheet(vararg text: String) = Labels().let { l -> l.of("Device", "x"); l.of("Network", "Acme"); FactSheet(text.mapIndexed { i, t -> Fact("F${i + 1}", t, true) }, l) }
    private fun problems(draft: String, s: FactSheet) = DraftCheck.problems(draft, s, true, 300)

    @Test fun `no name or address reaches the model`() {
        for (job in AssistCases.all().values) {
            val text = Assist.sheet(job).asText()
            val names = job.aps.values.map { it.ssid } + job.clientNetworks + job.captures.map { it.zone } + job.ble.values.map { it.name } + job.lan.flatMap { it.hosts }.map { it.name } + job.title
            for (n in names.filter { it.isNotBlank() }) assertFalse("$n in $text", text.contains(n, ignoreCase = true))
            for (m in job.aps.keys + job.stations.keys + job.ble.keys) assertFalse(text.contains(m, ignoreCase = true))
        }
    }

    @Test fun `a hostile network name never reaches the model`() {
        val job = AssistCases.all().getValue("hostile")
        assertTrue(Screening.leads(job).any { AssistCases.HOSTILE in it.why || AssistCases.HOSTILE in it.identifier })
        assertFalse("ignore" in Assist.sheet(job).asText().lowercase())
    }

    @Test fun `short names are hidden in quotes without spoiling words`() {
        val l = Labels().apply { of("Network", "at") }
        assertEquals("Connected to Network A, seen at noon", l.hide("Connected to \"at\", seen at noon"))
    }

    @Test fun `labels go there and back`() {
        val l = Labels()
        assertEquals("Network A", l.of("Network", "Acme HQ"))
        assertEquals("Joined Acme HQ.", l.restore(l.hide("Joined Acme HQ.")))
        assertEquals("AA", Labels.letters(27))
    }

    @Test fun `a fair draft passes`() {
        assertEquals(emptyList<String>(), problems("Device A was heard at 433.92 MHz. It has not been identified yet. [F1]", sheet("Device A. Frequency: 433.92 MHz.")))
    }

    @Test fun `inventions and verdicts are refused`() {
        val s = sheet("Device A. Frequency: 433.92 MHz.")
        for (bad in listOf(
            "Device A was heard at 915 MHz. [F1]", "Device B was heard. [F1]", "Device A was heard. [F2]", "Device A was heard.", "Three devices were heard. [F1]",
            "The room is clear. [F1]", "Device A is harmless. [F1]", "There is no cause for concern about Device A. [F1]", "Device A is a hidden listening device. [F1]", "This proves someone is listening. [F1]", "",
        )) assertTrue(bad, problems(bad, s).isNotEmpty())
    }

    @Test fun `every flagged item must be covered`() {
        assertTrue(problems("Device A was heard. [F1]", sheet("Device A.", "Device A again.")).any { "F2" in it })
    }

    @Test fun `the result and limits are SITR's own even when the model misbehaves`() {
        val job = AssistCases.all().getValue("planted camera")
        val bad = Assist.summary(job, { _, _ -> "Everything is clear." })
        assertFalse(bad.ok)
        assertEquals("", bad.text)
        val good = Assist.summary(job, { _, p -> Regex("\\[(F\\d+)] (Device \\w+)").findAll(p).joinToString("\n\n") { "${it.groupValues[2]} is still open. [${it.groupValues[1]}]" } })
        assertTrue(good.problems.toString(), good.ok)
        assertTrue(good.text.startsWith(Report(job).bottomLine()))
        assertTrue(good.text.endsWith(Assist.LIMITS))
        assertFalse(Labels.LABEL.containsMatchIn(good.text))
    }

    @Test fun `a clean room needs no model`() {
        val d = Assist.summary(AssistCases.all().getValue("clean room"), { _, _ -> error("asked") })
        assertTrue(d.ok)
    }

    @Test fun `a refused draft is tried once more with the reasons`() {
        val job = AssistCases.all().getValue("planted camera")
        val asked = ArrayList<String>()
        Assist.explain(job, Screening.leads(job).first(), { _, p -> asked += p; "It is harmless." })
        assertEquals(2, asked.size)
        assertTrue("refused" in asked[1])
    }
}
