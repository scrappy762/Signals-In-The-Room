package com.redonecollective.sitr.domain

/**
 * The Live find bar. Session only: it is not saved with the filters.
 *
 * [query] matches a MAC (full or partial, any separators), a name, a vendor,
 * a custom name or a signature name. [calledOutOnly] keeps radios that raised
 * an alert this session. [label] keeps one called-out device by its row label.
 */
data class LiveFind(
    val open: Boolean = false,
    val query: String = "",
    val calledOutOnly: Boolean = false,
    val label: String? = null,
) {
    fun active(): Boolean = query.isNotBlank() || calledOutOnly || label != null

    fun cleared(): LiveFind = copy(query = "", calledOutOnly = false, label = null)
}

/** One called-out device on the find bar: its row label and how many live radios carry it. */
data class CalledOutGroup(val label: String, val count: Int)

object MacQuery {
    private val SEPARATORS = setOf(':', '-', '.', ' ', '_')

    /** Hex digits only, upper case. "a4:c1-38" -> "A4C138". */
    fun hex(text: String): String = buildString(text.length) {
        for (ch in text) if (ch.isHexDigit()) append(ch.uppercaseChar())
    }

    /**
     * True when the text could only be part of a MAC: hex digits and separators,
     * with at least two hex digits. "a4c1" and "38:1f" are; "Tile" is not.
     */
    fun looksLikeMac(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        var digits = 0
        for (ch in t) {
            when {
                ch.isHexDigit() -> digits++
                ch in SEPARATORS -> Unit
                else -> return false
            }
        }
        return digits >= 2
    }

    /**
     * Partial MAC match that ignores separators and case.
     * "a4c1", "A4:C1", "a4-c1" and "c138" all match A4:C1:38:9F:00:12.
     */
    fun matches(mac: String, query: String): Boolean {
        if (!looksLikeMac(query)) return false
        val q = hex(query)
        if (q.isEmpty()) return false
        return hex(mac).contains(q)
    }

    private fun Char.isHexDigit(): Boolean =
        this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
}

object LiveSearch {
    /**
     * Find bar text match. A MAC-shaped query matches the address with any separators.
     * Any query also matches the name, address text, vendor, custom name and signature names.
     */
    fun matches(
        device: Sighting,
        query: String,
        customName: String? = null,
        signatureNames: List<String> = emptyList(),
    ): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        if (MacQuery.matches(device.mac, q)) return true
        if (device.mac.contains(q, ignoreCase = true)) return true
        if (device.name.contains(q, ignoreCase = true)) return true
        if (device.vendor?.contains(q, ignoreCase = true) == true) return true
        if (customName?.contains(q, ignoreCase = true) == true) return true
        return signatureNames.any { it.contains(q, ignoreCase = true) }
    }

    /**
     * The label a called-out device is grouped by on the find bar.
     * Custom name first, then signature names, then the advertised name, then the MAC.
     */
    fun label(device: Sighting, customName: String?, signatureNames: List<String>): String {
        customName?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val sig = signatureNames.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (sig.isNotEmpty()) return sig.joinToString(" · ")
        device.name.trim().takeIf { it.isNotEmpty() }?.let { return it }
        return device.mac
    }

    /** Called-out groups, largest first, then by label. */
    fun groups(labels: List<String>): List<CalledOutGroup> =
        labels.groupingBy { it }.eachCount()
            .map { (label, n) -> CalledOutGroup(label, n) }
            .sortedWith(compareByDescending<CalledOutGroup> { it.count }.thenBy { it.label.lowercase() })

    /** Whether one radio stays on Live under the find bar. */
    fun keep(
        device: Sighting,
        find: LiveFind,
        calledOut: Boolean,
        label: String,
        customName: String?,
        signatureNames: List<String>,
    ): Boolean {
        if (find.calledOutOnly && !calledOut) return false
        if (find.label != null && (!calledOut || label != find.label)) return false
        return matches(device, find.query, customName, signatureNames)
    }
}
