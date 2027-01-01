package com.redonecollective.sitr.domain.assist

/**
 * Refuses a draft that goes beyond what the model was told. It catches invented numbers and names, wording that
 * clears or accuses, and claims about what was found on site. It cannot catch every misleading sentence, so the operator still has
 * to read and accept each draft.
 */
object DraftCheck {
    /** Problems in plain words. Empty means the draft may be shown. [facts] is everything the model was given. */
    fun problems(draft: String, facts: String, labels: Labels, maxWords: Int): List<String> = buildList {
        val text = draft.replace('\u2019', '\'')
        if (text.isBlank()) return listOf("It is empty.")
        val words = text.split(Regex("\\s+")).size
        if (words > maxWords) add("It is too long ($words words).")
        if (Regex("(?i)https?://|www\\.").containsMatchIn(text)) add("It contains a web address.")
        val sentences = text.split(Regex("(?<=[.!?])\\s+")).map { it.trim().lowercase() }
        if (sentences.size != sentences.distinct().size) add("It repeats itself.")
        (Labels.LABEL.findAll(text).map { it.value }.toSet() - labels.all).forEach { add("It names $it, which does not exist.") }
        (numbers(text) - numbers(facts)).forEach { add("It uses the number $it, which is not in the findings.") }
        for ((pattern, why) in BANNED) pattern.find(text)?.let { add("$why (\"${it.value.trim()}\").") }
        SUSPECTED.find(text)?.let { add("It calls an item a surveillance device (\"${it.value.trim()}\").") }
        ORDINARY.find(text)?.let { add("It states a possibility as a fact (\"${it.value.trim()}\").") }
        IDENTIFIED.find(text)?.let { add("It says what was found on site, which is for SITR to state (\"${it.value.trim()}\").") }
    }.distinct()

    private fun numbers(text: String): Set<String> {
        val digits = Regex("\\d+(?:[.,]\\d+)*").findAll(text).map { it.value.replace(",", "").let { n -> if ('.' in n) n.trimEnd('0').trimEnd('.') else n } }
        // "One" is left out: "this one" and "one of the" are not counts.
        val spelled = Regex("[a-z]+").findAll(text.lowercase()).mapNotNull { w -> WORDS.indexOf(w.value).takeIf { it >= 0 }?.let { "${it + 2}" } }
        return (digits + spelled).toSet()
    }

    private val WORDS = listOf("two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve")

    private fun phrase(p: String) = Regex("(?i)\\b(?:$p)\\b")
    private val BANNED = listOf(
        phrase("all[- ]clear|(?:is|are|was|were|looks?|appears?|seems?|be) (?:now |all |completely |entirely )?(?:clear|clean|safe|secure)|bug[- ]free|free (?:of|from) (?:any )?(?:bugs?|surveillance|listening|hidden|threats?)") to "It says the area or a device is clear",
        phrase("no (?:bugs?|threats?|hidden (?:cameras?|devices?|microphones?)|listening devices?|surveillance|cause for concern|need to worry|reason to worry|risk)|nothing (?:suspicious|to worry about|of concern)|harmless|benign|poses? no|(?:not|n't) (?:a (?:threat|risk|concern|bug)|a surveillance|a cause for concern|need to worry|be (?:worried|concerned))") to "It reassures the reader",
        phrase("definitely|certainly|undoubtedly|without (?:a )?doubt|guarantee\\w*|proves?|confirms? that") to "It claims more certainty than the findings",
        phrase("(?:is|are|was|were) (?:being )?(?:used to (?:spy|listen|record|watch|eavesdrop)|(?:spying|eavesdropping|listening in))") to "It accuses someone",
    )
    private val ORDINARY = phrase("(?:it|this|this device|this item) is (?:just |only |simply |probably |likely )*(?:an? |the )?(?:unwanted|ordinary|normal|regular|everyday|common|like an?|something like)|belongs? to the building")
    private val SUSPECTED = phrase("(?:is|are|was|were) (?:a |an |the |likely |probably )*(?:hidden |secret |planted |malicious |suspected )*(?:bugs?|spy\\w*|listening devices?|surveillance (?:devices?|equipment)|eavesdropp\\w*)")
    private val IDENTIFIED = phrase("(?:has|have|had) (?:not |now |since |already )?been (?:found|located|identified|resolved|checked|confirmed)|(?:was|were) (?:located|resolved|confirmed|identified (?:on|as))|(?:still|remains?) open|(?:nobody|no one) has|recognized (?:it|them) as")
}
