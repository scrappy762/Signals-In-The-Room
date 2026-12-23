package com.redonecollective.sitr.domain.assist

/**
 * Refuses a draft that goes beyond the fact sheet. It catches invented numbers, devices and citations, missing
 * findings and wording that clears or accuses. It cannot catch every misleading sentence, so the operator still
 * has to read and accept each draft.
 */
object DraftCheck {
    /** Problems in plain words. Empty means the draft may be shown. */
    fun problems(draft: String, sheet: FactSheet, needsCitations: Boolean, maxWords: Int): List<String> = buildList {
        val text = draft.replace('\u2019', '\'')
        if (text.isBlank()) { add("It is empty."); return@buildList }
        val words = text.split(Regex("\\s+")).size
        if (words > maxWords) add("It is too long ($words words).")
        if (Regex("(?i)https?://|www\\.").containsMatchIn(text)) add("It contains a web address.")

        val known = sheet.facts.map { it.id }.toSet()
        val cited = CITE.findAll(text).flatMap { m -> ID.findAll(m.value).map { it.value } }.toSet()
        (cited - known).forEach { add("It cites $it, which does not exist.") }
        if (needsCitations) {
            sheet.facts.filter { it.required && it.id !in cited }.forEach { add("It leaves out ${it.id}.") }
            if (paragraphs(text).any { !CITE.containsMatchIn(it) }) add("Part of it does not say which finding it comes from.")
        }

        val bare = CITE.replace(text, " ")
        (Labels.LABEL.findAll(bare).map { it.value }.toSet() - sheet.labels.all).forEach { add("It names $it, which does not exist.") }

        val allowed = numbers(sheet.facts.joinToString(" ") { it.text })
        (numbers(bare) - allowed).forEach { add("It uses the number $it, which is not in the findings.") }

        for ((pattern, why) in BANNED) pattern.find(bare)?.let { add("$why (\"${it.value.trim()}\").") }
    }.distinct()

    /** What the operator reads: no citation marks. */
    fun withoutCitations(draft: String): String =
        CITE.replace(draft, "").replace(Regex("[ \\t]+([.,;:])"), "$1").replace(Regex("[ \\t]{2,}"), " ").lines().joinToString("\n") { it.trim() }.trim()

    fun paragraphs(text: String): List<String> = text.split(Regex("\\n\\s*\\n|\\n(?=\\s*[-*\\d])")).map { it.trim() }.filter { it.isNotEmpty() }

    private fun numbers(text: String): Set<String> {
        val digits = Regex("\\d+(?:[.,]\\d+)*").findAll(text).map { it.value.replace(",", "").let { n -> if ('.' in n) n.trimEnd('0').trimEnd('.') else n } }
        // "One" is left out: "this one" and "one of the" are not counts.
        val spelled = Regex("[a-z]+").findAll(text.lowercase()).mapNotNull { w -> WORDS.indexOf(w.value).takeIf { it >= 0 }?.let { "${it + 2}" } }
        return (digits + spelled).toSet()
    }

    private val WORDS = listOf("two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve")
    private val CITE = Regex("[\\[(]\\s*F\\d+(?:\\s*(?:,|;|and|&)\\s*F\\d+)*\\s*[\\])]")
    private val ID = Regex("F\\d+")

    private fun phrase(p: String) = Regex("(?i)\\b(?:$p)\\b")
    private val BANNED = listOf(
        phrase("all[- ]clear|(?:is|are|was|were|looks?|appears?|seems?|be) (?:now |all |completely |entirely )?(?:clear|clean|safe|secure)|bug[- ]free|free (?:of|from) (?:any )?(?:bugs?|surveillance|listening|hidden|threats?)") to "It says the area or a device is clear",
        phrase("no (?:bugs?|threats?|hidden (?:cameras?|devices?|microphones?)|listening devices?|surveillance|cause for concern|need to worry|reason to worry|risk)|nothing (?:suspicious|to worry about|of concern)|harmless|poses? no|(?:not|n't) (?:a (?:threat|risk|concern|bug)|a surveillance|a cause for concern|need to worry|be (?:worried|concerned))") to "It reassures the reader",
        phrase("(?:is|are|was|were) (?:a |an |the )?(?:confirmed |definitely |certainly )?(?:hidden |secret |planted |malicious )?(?:bugs?|spy\\w*|spying|listening devices?|surveillance devices?|eavesdropp\\w*)|definitely|certainly|without (?:a )?doubt|guarantee\\w*|proves?|confirms? that") to "It claims more certainty than the findings",
    )
}
