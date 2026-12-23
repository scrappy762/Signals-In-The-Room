package com.redonecollective.sitr.domain

/**
 * Standard wording for a device the operator marked friendly. Reports print this in place of the
 * operator's own note, so a client reads the same sentence every time.
 */
object FriendlyCopy {
    const val LABEL = "Marked friendly"

    const val STATEMENT = "The operator reviewed this device and recognized it as known and expected at this location."

    const val LINE = "$LABEL. $STATEMENT"

    /** Opens the section in the full report and the comparison. */
    const val SECTION_INTRO =
        "Devices the operator marked friendly. The mark is the operator's judgment, not a technical test."

    /** Under the list in the operator summary. */
    const val CLIENT_NOTE =
        "The operator reviewed these devices and recognized them as known and expected at this location. " +
            "If one matches a known tracking or surveillance product, that match was not counted in the level above."

    /** What a client can recognize: the name when there is one, else the address. */
    fun clientName(device: Sighting, customNames: Map<String, String>): String {
        val name = device.reportName(customNames)
        return when {
            name.equals(device.mac, ignoreCase = true) -> "Unnamed device ${device.mac}"
            name == "<hidden>" -> "Hidden Wi-Fi network ${device.mac}"
            else -> name
        }
    }
}

/** A friendly device heard in the sweep. [signatures] are the extra attention names it matched. */
data class FriendlyDevice(
    val name: String,
    val kind: RadioKind,
    val signatures: List<String> = emptyList(),
)
