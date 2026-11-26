package com.redonecollective.sitr.domain

/**
 * Operator-facing disclaimer. First-run uses the full text with the company name.
 * Reports use [report] and [compare], which carry the same limits with no app or company name,
 * so a report can go to a client as-is.
 */
object SitrDisclaimer {
    const val PURPOSE =
        "Signals in the Room is a mobile technical surveillance countermeasures (TSCM) aid. " +
            "It lists and flags radio signals that this phone's own Wi-Fi, Bluetooth, cellular " +
            "and GPS receivers can hear. It only listens; it does not transmit to, connect to " +
            "or interfere with other devices."

    /** The core warning. Same words in the app and in every report. */
    const val NOT_A_FULL_SWEEP =
        "Results from this tool do not constitute a full TSCM sweep. A phone cannot detect " +
            "devices that are switched off, recording without transmitting, transmitting outside " +
            "the bands the phone receives, wired, or hidden by the phone's operating system. " +
            "A complete inspection requires dedicated equipment (such as spectrum analysis, " +
            "non-linear junction detection, thermal imaging and a physical search) operated by " +
            "a qualified examiner."

    const val INDICATIONS =
        "Signature matches, “moving with you” and tracker alerts, cellular downgrade " +
            "alerts and report text are indications to follow up, not device identification, " +
            "confirmation of surveillance, or a legal finding. A cellular alert reports a change " +
            "in this phone's connection; it does not confirm a cell-site simulator. Radios that " +
            "are off, asleep, randomized, cellular-only or hidden by Android will not appear."

    const val LOCATION =
        "Positions are where this phone was when a signal was heard, not where the signal " +
            "source is, unless the device broadcast its own location (Remote ID)."

    const val LIABILITY =
        "You are solely responsible for how you use this app and for following local law. " +
            "To the maximum extent permitted by law, Red One Collective is not liable for " +
            "indirect, incidental, special, consequential, or punitive damages arising from its use."

    /** Report wording: no company name. */
    private const val REPORT_LIABILITY =
        "This report is provided as-is. The person relying on it is responsible for how it is " +
            "used and for confirming any finding with a complete inspection."

    const val SHARING =
        "Exports and reports can take location and device data off this phone. " +
            "Treat them as operationally sensitive."

    const val ACCEPT =
        "By checking the box and continuing, you accept these terms."

    const val LICENSE_TITLE =
        "Open source notice: portions of this app are based on Fieldwatch, used under the MIT License"

    /** Body of LICENSE in the repository, without the title line. */
    const val LICENSE_BODY =
        "Copyright (c) 2026 Off Grid Pete LLC\n" +
            "\n" +
            "Permission is hereby granted, free of charge, to any person obtaining a copy " +
            "of this software and associated documentation files (the \"Software\"), to deal " +
            "in the Software without restriction, including without limitation the rights " +
            "to use, copy, modify, merge, publish, distribute, sublicense, and/or sell " +
            "copies of the Software, and to permit persons to whom the Software is " +
            "furnished to do so, subject to the following conditions:\n" +
            "\n" +
            "The above copyright notice and this permission notice shall be included in all " +
            "copies or substantial portions of the Software.\n" +
            "\n" +
            "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR " +
            "IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, " +
            "FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE " +
            "AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER " +
            "LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, " +
            "OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE " +
            "SOFTWARE."

    val LICENSE_TEXT = "$LICENSE_TITLE\n\n$LICENSE_BODY"

    val firstRunDisclaimer: String =
        "$PURPOSE\n\n$NOT_A_FULL_SWEEP\n\n$INDICATIONS\n\n$LIABILITY\n\n$SHARING"

    val firstRun: String =
        "$firstRunDisclaimer\n\n$LICENSE_TEXT\n\n$ACCEPT"

    /** Report text / PDF. No app or company name. */
    fun report(window: DebriefWindow? = null): String {
        val source = if (window?.sitName != null) {
            "the named session “${window.sitName}” (signals heard in that window). "
        } else {
            "the signals heard in the last 15 minutes before the report was made. "
        }
        return "$NOT_A_FULL_SWEEP\n\n$INDICATIONS\n\n$LOCATION\n\n$REPORT_LIABILITY\n\n" +
            "This report covers $source" +
            "It was produced with a phone-based mobile TSCM tool."
    }

    fun compare(): String =
        "$NOT_A_FULL_SWEEP\n\n$INDICATIONS\n\n$LOCATION\n\n$REPORT_LIABILITY\n\n" +
            "This comparison is two windows of signals heard by a phone-based mobile TSCM tool. " +
            "A Bluetooth device that rotates its address appears as a new row."

    fun experimentalMarkdown(): String = buildString {
        appendLine("## Disclaimer (repeat this in your answer)")
        appendLine(NOT_A_FULL_SWEEP)
        appendLine(INDICATIONS)
        appendLine(LOCATION)
        appendLine(REPORT_LIABILITY)
        appendLine("Begin your reply with this disclaimer. Do not state that a device is or is not present.")
    }
}
