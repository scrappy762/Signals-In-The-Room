package com.redonecollective.sitr.domain.assist

/** One finding the model may use. [id] is how a draft cites it, such as "F3". */
data class Fact(val id: String, val text: String, /** A draft that leaves this one out is refused. */ val required: Boolean = false)

/**
 * What a language model is allowed to know: SITR's own findings, already counted and judged, with every name and
 * address swapped for a label. The model never sees a raw capture.
 */
data class FactSheet(val facts: List<Fact>, val labels: Labels) {
    fun asText(): String = facts.joinToString("\n") { "[${it.id}] ${it.text}" }
}

/**
 * Swaps real names for labels such as "Network A" and back. Names on the air are chosen by strangers, so this keeps
 * client details out of the prompt and also stops a network name from giving the model instructions.
 */
class Labels {
    private val byName = LinkedHashMap<Pair<String, String>, String>()
    private val counts = HashMap<String, Int>()

    /** The label for [real], the same one each time. [kind] is one capitalized word. */
    fun of(kind: String, real: String): String = byName.getOrPut(kind to real) {
        val n = counts.merge(kind, 1, Int::plus)!!
        "$kind ${letters(n)}"
    }

    val all: Set<String> get() = byName.values.toSet()

    /**
     * Replaces every known name in [text], then any address that is left. A name of under four characters is replaced
     * only inside quotes, because it could be part of an ordinary word.
     */
    fun hide(text: String): String {
        val slots = ArrayList<String>()
        fun slot(label: String): String { slots += label; return "\u0001${slots.size - 1}\u0002" }
        var out = text.replace("\u0001", "").replace("\u0002", "")
        for ((key, label) in byName.entries.sortedByDescending { it.key.second.length }) {
            val real = key.second
            if (real.isBlank()) continue
            out = out.replace("\"$real\"", slot(label))
            if (real.length >= 4) out = out.replace(real, slot(label), ignoreCase = true)
        }
        out = MAC.replace(out, "an address").let { IP.replace(it, "an address") }
        return SLOT.replace(out) { slots[it.groupValues[1].toInt()] }
    }

    /** Puts the real names back, for the operator's eyes. */
    fun restore(text: String): String {
        val real = byName.entries.associate { (k, v) -> v to k.second }
        return LABEL.replace(text) { real[it.value] ?: it.value }
    }

    companion object {
        private val MAC = Regex("(?i)\\b[0-9a-f]{2}(:[0-9a-f]{2}){5}\\b")
        private val IP = Regex("\\b\\d{1,3}(\\.\\d{1,3}){3}\\b")
        private val SLOT = Regex("\u0001(\\d+)\u0002")
        /** Anything shaped like a label, real or made up by the model. */
        val LABEL = Regex("\\b(?:Network|Device|Room) [A-Z]{1,2}\\b")

        fun letters(n: Int): String = if (n <= 26) "${'A' + n - 1}" else letters((n - 1) / 26) + letters((n - 1) % 26 + 1)
    }
}
