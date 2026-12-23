package com.redonecollective.sitr.linux

import com.redonecollective.sitr.domain.assist.DraftCheck
import com.redonecollective.sitr.domain.assist.Fact
import com.redonecollective.sitr.domain.assist.FactSheet
import com.redonecollective.sitr.domain.assist.Labels

/** A model running on this laptop. */
fun interface Writer {
    fun write(system: String, prompt: String): String
}

/**
 * Writes up what [Screening] and [Report] have already decided. It cannot change a priority, a mark or the result.
 * The result and the limits of the survey are SITR's own words, added around the draft, so the model never gets to
 * state them.
 */
object Assist {
    data class Draft(val text: String, val problems: List<String>, val raw: String, val tries: Int) {
        val ok: Boolean get() = problems.isEmpty()
    }

    /** Low priority items are only counted: listing dozens of them would bury the rest. */
    fun sheet(job: Job): FactSheet {
        val leads = Screening.leads(job)
        val labels = labels(job)
        val lines = ArrayList<Pair<String, Boolean>>()
        for (l in leads.filter { it.priority != Priority.LOW }.take(MAX_ITEMS)) lines += describe(l, job, labels) to true
        val left = leads.count { it.priority != Priority.LOW } - MAX_ITEMS
        if (left > 0) lines += "$left more flagged items are listed in the report but not here." to true
        val low = leads.filter { it.priority == Priority.LOW }
        if (low.isNotEmpty()) lines += "${low.size} low priority ${if (low.size == 1) "item was" else "items were"} also noted. ${low.count { mark(job, it).resolution.settled }} of them were identified on site." to false
        return FactSheet(lines.mapIndexed { i, (t, need) -> Fact("F${i + 1}", t, need) }, labels)
    }

    fun sheet(job: Job, lead: Lead): FactSheet = labels(job).let { FactSheet(listOf(Fact("F1", describe(lead, job, it), true)), it) }

    private fun mark(job: Job, l: Lead) = job.marks[l.key] ?: Mark()

    /** The operator's note stays out: it is free text and may name people. */
    private fun describe(l: Lead, job: Job, labels: Labels): String = buildString {
        append(labels.of("Device", l.key)).append(". Heard by: ").append(l.source).append(". Priority: ").append(l.priority.label).append('.')
        if (l.source == "RF") append(" Frequency: ").append(l.identifier).append('.')
        if (l.vendor.isNotBlank()) append(" Maker: ").append(labels.hide(l.vendor)).append('.')
        append(" Why it was flagged: ").append(labels.hide(l.why))
        append(" On-site result: ").append(mark(job, l).resolution.label).append('.')
    }

    private fun labels(job: Job) = Labels().apply {
        (job.clientNetworks + job.aps.values.map { it.ssid } + job.stations.values.flatMap { it.probes.keys } + job.lan.map { it.network }).filter { it.isNotBlank() }.distinct().forEach { of("Network", it) }
        (job.captures.map { it.zone } + job.zone).filter { it.isNotBlank() }.distinct().forEach { of("Room", it) }
        // Leads take the first letters, so a draft reads "Device A" rather than "Device Q".
        Screening.leads(job).forEach { of("Device", it.key) }
        (job.ble.values.map { it.name } + job.lan.flatMap { it.hosts }.map { it.name } + listOf(job.title, job.operator)).filter { it.isNotBlank() }.distinct().forEach { of("Device", it) }
    }

    fun summary(job: Job, writer: Writer): Draft {
        val sheet = sheet(job)
        if (sheet.facts.none { it.required }) return Draft(frame(job, ""), emptyList(), "", 0)
        return attempt(writer, sheet, SUMMARY, "Findings:\n${sheet.asText()}", true, SUMMARY_WORDS) { body -> frame(job, named(job, body, sheet.labels)) }
    }

    fun explain(job: Job, lead: Lead, writer: Writer): Draft {
        val sheet = sheet(job, lead)
        return attempt(writer, sheet, EXPLAIN, "Finding:\n${sheet.facts.single().text}", false, EXPLAIN_WORDS) { named(job, it, sheet.labels) }
    }

    /** A refused draft gets one more try, told what was wrong. */
    private fun attempt(writer: Writer, sheet: FactSheet, system: String, prompt: String, cites: Boolean, words: Int, finish: (String) -> String): Draft {
        var raw = ""
        var problems = emptyList<String>()
        repeat(TRIES) { n ->
            val ask = if (n == 0) prompt else "$prompt\n\nAn earlier draft was refused for these reasons. Write a new one without these faults.\n" + problems.joinToString("\n") { "- $it" }
            raw = writer.write(system, ask).replace("**", "").trim()
            problems = DraftCheck.problems(raw, sheet, cites, words)
            if (problems.isEmpty()) return Draft(finish(DraftCheck.withoutCitations(raw)), problems, raw, n + 1)
        }
        return Draft("", problems, raw, TRIES)
    }

    /** SITR's own result first and its own limits last. */
    private fun frame(job: Job, body: String): String =
        listOf(Report(job).bottomLine(), body, LIMITS).filter { it.isNotBlank() }.joinToString("\n\n")

    /** A flagged item goes by what the report calls it. */
    private fun named(job: Job, text: String, labels: Labels): String {
        val ids = Screening.leads(job).associate { it.key to it.identifier }
        return Labels.LABEL.replace(text) { m -> labels.restore(m.value).let { ids[it] ?: it } }
    }

    const val LIMITS = "This survey covers only the areas, methods and times listed in the report. A device that was switched off, wired in, or recording without transmitting would not have been heard."
    private const val TRIES = 2
    private const val MAX_ITEMS = 12
    private const val SUMMARY_WORDS = 450
    private const val EXPLAIN_WORDS = 220

    private const val RULES = "Use only what the findings say. Do not add numbers. " +
        "Never say that a place or device is clear, safe, clean, harmless or not a threat, and never say that a device is a bug or is spying. " +
        "A flagged item is something to check, not proof. An item that is \"Not yet resolved\" or \"Not located\" is still open: say so. " +
        "Keep labels such as \"Device A\" and \"Network B\" exactly as written. Plain text only: no headings, bold or lists."

    const val SUMMARY = "You write one section of a radio survey report for a client with no technical background. " +
        "Write one short paragraph for each finding, separated by blank lines: what was noticed, why it was flagged in everyday words, and whether it has been identified on site. " +
        "End every paragraph with the number of the finding it came from, in square brackets, such as [F1]. Do not write an introduction, an overall result or advice. " + RULES

    const val EXPLAIN = "You help the operator of a radio survey decide how to check one flagged item by hand. " +
        "Write three short paragraphs. First: what kinds of ordinary and unwanted device usually give this reading. Second: why it was flagged. Third: what to look at or do on site to identify it. " + RULES
}
