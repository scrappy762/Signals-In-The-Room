package com.redonecollective.sitr.linux

import com.redonecollective.sitr.domain.assist.DraftCheck
import com.redonecollective.sitr.domain.assist.Labels
import com.redonecollective.sitr.domain.assist.PlainNotes

/** A model running on this laptop. */
fun interface Writer {
    fun write(system: String, prompt: String): String
}

/**
 * Writes up what [Screening] and [Report] have already decided. It cannot change a priority, a mark or the result.
 * The model is asked about one item at a time, which small models do far better than a long list. SITR's own words go
 * around the drafts: the result first, each item's number, and the limits last.
 */
object Assist {
    /** One part of a draft. [problems] says why the model's words were refused, in which case [text] is SITR's own. */
    data class Part(val text: String, val problems: List<String>, val raw: String)

    data class Draft(val text: String, val parts: List<Part>) {
        val refused: Int get() = parts.count { it.problems.isNotEmpty() }
    }

    /** Flagged items that gave the same reading and stand the same, by their numbers in the report. */
    class Item(val numbers: List<Int>, val leads: List<Lead>, val mark: Resolution) {
        val lead get() = leads.first()
    }

    /** High and medium priority only. Low ones stay in the report's own table. */
    fun items(job: Job): List<Item> = Screening.leads(job).withIndex().filter { it.value.priority != Priority.LOW }
        .groupBy { (_, l) -> Triple(l.source, if (l.source == "RF") l.key else l.why, job.marks[l.key]?.resolution ?: Resolution.OPEN) }
        .map { (k, rows) -> Item(rows.map { it.index + 1 }, rows.map { it.value }, k.third) }

    /** Changes when a flagged item, its result or the outcome does, which makes an earlier summary out of date. */
    fun basis(job: Job): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest((items(job).map { i -> listOf(i.numbers, i.leads.map { it.key }, i.mark) } + Report(job).bottomLine()).toString().toByteArray()).joinToString("") { "%02x".format(it) }

    /** The summary the report may carry. */
    fun accepted(job: Job): ClientSummary? = job.summary?.takeIf { it.accepted && it.basis == basis(job) }

    /**
     * Everything the model is told about an item. The on-site result stays out, so that SITR states it and the model
     * cannot get it wrong. The operator's note stays out because it is free text and may name people.
     */
    fun facts(item: Item, labels: Labels, checks: Boolean): String = buildString {
        val l = item.lead
        val note = PlainNotes.of(l.source, l.why)
        append("What was noticed: ")
        append(if (item.leads.size > 1) "${item.leads.size} separate devices, each flagged for the same reason. This describes each of them. " else "")
        append(HEARD[l.source] ?: "Heard on the air.")
        if (l.source == "RF") append(" Frequency: ").append(l.identifier.replace(Regex("(\\.\\d*?[1-9])0+\\b|\\.0+\\b"), "$1")).append('.')
        append("\nWhat it means: ").append(note.meaning)
        // The reasons for a radio signal are shorthand for operators, and some of it would alarm a client.
        val why = if (l.source == "RF") RF_PLACE.find(l.why)?.value.orEmpty() else labels.hide(l.why).replace("which is not a client network", "which is not one of the client's own networks")
        if (why.isNotBlank()) append("\nTechnical reason: ").append(why)
        append("\nWhat it could turn out to be: ").append(note.ordinary).append(". This is only a possibility.")
        if (checks) append("\nHow to check it: ").append(note.check)
    }

    fun labels(job: Job) = Labels().apply {
        (job.clientNetworks + job.aps.values.map { it.ssid } + job.stations.values.flatMap { it.probes.keys } + job.lan.map { it.network }).filter { it.isNotBlank() }.distinct().forEach { of("Network", it) }
        (job.captures.map { it.zone } + job.zone).filter { it.isNotBlank() }.distinct().forEach { of("Room", it) }
        (job.ble.values.map { it.name } + job.lan.flatMap { it.hosts }.map { it.name } + listOf(job.title, job.operator)).filter { it.isNotBlank() }.distinct().forEach { of("Device", it) }
    }

    fun summary(job: Job, writer: Writer, progress: (Int, Int) -> Unit = { _, _ -> }): Draft {
        val labels = labels(job)
        val items = items(job)
        val parts = items.mapIndexed { i, item ->
            progress(i, items.size)
            describe(item, labels, writer)
        }
        val body = items.zip(parts) { item, p -> "${if (item.numbers.size > 1) "Items" else "Item"} ${list(item.numbers)} (${item.lead.source}). ${p.text}" }
        return Draft((listOf(Report(job).bottomLine()) + body + LIMITS).joinToString("\n\n"), parts)
    }

    /** One item for the client. */
    fun describe(item: Item, labels: Labels, writer: Writer): Part =
        part(writer, SUMMARY, facts(item, labels, false), labels, SUMMARY_WORDS) { plain(item.lead) }.let { it.copy(text = "${it.text} ${result(item)}") }

    /** One item for the operator. */
    fun advise(lead: Lead, labels: Labels, writer: Writer): Part =
        part(writer, EXPLAIN, facts(Item(listOf(1), listOf(lead), Resolution.OPEN), labels, true), labels, EXPLAIN_WORDS) { "${plain(lead)} ${PlainNotes.of(lead.source, lead.why).check}" }

    /** What SITR says when the model's words are refused. */
    private fun plain(l: Lead) = PlainNotes.of(l.source, l.why).let { "${it.meaning} It could turn out to be ${it.ordinary}." }

    private fun result(item: Item): String = RESULT.getValue(item.mark).let { (one, many) -> if (item.leads.size > 1) many else one }

    /** A refused draft gets one more try, told what was wrong. */
    private fun part(writer: Writer, system: String, facts: String, labels: Labels, words: Int, instead: () -> String): Part {
        var raw = ""
        var problems = emptyList<String>()
        repeat(TRIES) { n ->
            val ask = if (n == 0) facts else "$facts\n\nAn earlier draft was refused for these reasons. Write a new one without these faults.\n" + problems.joinToString("\n") { "- $it" }
            raw = writer.write(system, ask).replace("**", "").trim()
            problems = DraftCheck.problems(raw, facts, labels, words)
            if (problems.isEmpty()) return Part(labels.restore(raw), problems, raw)
        }
        return Part(instead(), problems, raw)
    }

    private fun list(n: List<Int>) = if (n.size < 2) n.joinToString() else n.dropLast(1).joinToString() + " and " + n.last()

    const val LIMITS = "This survey covers only the areas, methods and times listed in the report. A device that was switched off, wired in, or recording without transmitting would not have been heard."
    private const val TRIES = 2
    private const val SUMMARY_WORDS = 110
    private const val EXPLAIN_WORDS = 200
    private val RF_PLACE = Regex("(?:Not heard in|Stronger than in) the outside reference\\.|No outside reference was taken[^.]*\\.")

    private val HEARD = mapOf(
        "Bluetooth" to "A Bluetooth device was heard nearby.", "Wi-Fi" to "A Wi-Fi device was heard nearby.", "Network" to "A device was found on the client's own network.",
        "RF" to "A radio signal was picked up.", "Ultrasound" to "A sound above human hearing was picked up.",
    )
    private val RESULT = mapOf(
        Resolution.OPEN to ("On site, this item has not yet been found and identified, so it is still open." to "On site, these items have not yet been found and identified, so they are still open."),
        Resolution.NOT_FOUND to ("The operator looked for this item but did not find it, so it is still open." to "The operator looked for these items but did not find them, so they are still open."),
        Resolution.CLEARED to ("The operator found this item on site and identified it as non-malicious." to "The operator found these items on site and identified them as non-malicious."),
        Resolution.EXPECTED to ("The operator recognized this item as a known device that is expected here." to "The operator recognized these items as known devices that are expected here."),
        Resolution.THREAT to ("The operator found this item on site and suspects that it is a surveillance device." to "The operator found these items on site and suspects that they are surveillance devices."),
    )

    private const val RULES = "Use only the facts given. Do not add numbers, causes or advice of your own. " +
        "Never say that anything is clear, safe or harmless. Never say that a device is a bug or is spying. " +
        "Keep names such as \"Network B\" exactly as written. Plain sentences only: no headings, bold or lists."

    const val SUMMARY = "You explain one finding of a radio survey to a client who knows nothing about radio. " +
        "Write one paragraph of two or three short sentences: what was noticed, what it means in everyday words, and what it could turn out to be. " +
        "Say \"could be\" for what it could turn out to be, never \"is\". Do not say whether anyone has found it. " +
        "Leave out technical terms and abbreviations. " + RULES

    const val EXPLAIN = "You help the operator of a radio survey check one flagged item by hand. " +
        "Write two short paragraphs. The first says what the item could be, ordinary and unwanted, and why it was flagged. The second gives the steps to check it, in order. " + RULES
}
