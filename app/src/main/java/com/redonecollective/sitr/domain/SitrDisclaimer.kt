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
            "and GPS receivers can hear. It is passive by default: it does not transmit to, connect to " +
            "or interfere with other devices. The optional Network Check is the one exception: it sends " +
            "discovery requests on a Wi-Fi network the operator has joined."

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

    /** Opening paragraph of every report disclaimer, worded by Red One Collective. No app name, so reports stay unbranded. */
    const val REPORT_SUMMARY =
        "This tool is not a complete bug sweep. It uses consumer-grade radios that only hear part " +
            "of the radio spectrum, can miss short or hidden transmissions, and cannot detect " +
            "devices that are off, recording locally, wired, or using non-radio methods. A clean " +
            "result does not mean your space is free of surveillance devices. If you have a genuine " +
            "concern, contact an experienced TSCM professional. Anyone relying on this report " +
            "accepts these limitations and the full disclaimer."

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
        return "$REPORT_SUMMARY\n\n$NOT_A_FULL_SWEEP\n\n$INDICATIONS\n\n$LOCATION\n\n$REPORT_LIABILITY\n\n" +
            "This report covers $source" +
            "It was produced with a phone-based mobile TSCM tool."
    }

    fun compare(): String =
        "$REPORT_SUMMARY\n\n$NOT_A_FULL_SWEEP\n\n$INDICATIONS\n\n$LOCATION\n\n$REPORT_LIABILITY\n\n" +
            "This comparison is two windows of signals heard by a phone-based mobile TSCM tool. " +
            "A Bluetooth device that rotates its address appears as a new row."

    fun project(sweeps: Int): String =
        "$REPORT_SUMMARY\n\n$NOT_A_FULL_SWEEP\n\n$INDICATIONS\n\n$LOCATION\n\n$REPORT_LIABILITY\n\n" +
            "This report covers $sweeps saved ${if (sweeps == 1) "sweep" else "sweeps"}. A device that was off or silent during all of them does not appear. " +
            "Signals change with where the equipment stood, so a difference between two sweeps is a reason to look, not a finding."

    fun experimentalMarkdown(): String = buildString {
        appendLine("## Disclaimer (repeat this in your answer)")
        appendLine(REPORT_SUMMARY)
        appendLine(NOT_A_FULL_SWEEP)
        appendLine(INDICATIONS)
        appendLine(LOCATION)
        appendLine(REPORT_LIABILITY)
        appendLine("Begin your reply with this disclaimer. Do not state that a device is or is not present.")
    }
}

/** One block of the first-run disclaimer. [level] 1 is a section heading, 2 a numbered sub-heading. */
data class DisclaimerBlock(
    val heading: String? = null,
    val level: Int = 1,
    val paragraphs: List<String> = emptyList(),
    val bullets: List<String> = emptyList(),
    val closing: List<String> = emptyList(),
)

/** First-run "Important Disclaimer and Limitations", worded by Red One Collective. */
object FirstRunDisclaimer {
    const val TITLE = "Signals in the Room: Important Disclaimer and Limitations"

    val blocks: List<DisclaimerBlock> = listOf(
        DisclaimerBlock(
            paragraphs = listOf(
                "Please read this before you use Signals in the Room. By using the application, " +
                    "you confirm that you have read and understood these limits.",
            ),
        ),
        DisclaimerBlock(
            heading = "What this tool is",
            paragraphs = listOf(
                "Signals in the Room works with this phone's built-in radios and, where supported, " +
                    "commercial off-the-shelf (COTS) software-defined radios (SDRs). These are " +
                    "low-cost, general-purpose radio receivers. The application uses them to look for radio signals in your area and show them to " +
                    "you. It can help you notice unusual radio activity and learn about the radio " +
                    "environment around you.",
                "It is not a complete bug-sweeping (TSCM) system. Do not treat it as one.",
            ),
        ),
        DisclaimerBlock(heading = "What these radios can't do (in plain terms)"),
        DisclaimerBlock(
            heading = "1. They only hear part of the radio spectrum.",
            level = 2,
            paragraphs = listOf(
                "Each radio can only tune within a set range of frequencies. Surveillance devices " +
                    "can use frequencies above, below or between the ranges your hardware covers. " +
                    "If a device transmits where your radio can't listen, this application won't see it.",
            ),
        ),
        DisclaimerBlock(
            heading = "2. They look through a narrow window and sweep it across the spectrum.",
            level = 2,
            paragraphs = listOf(
                "An SDR can only watch a small slice of the spectrum at any moment, so it has to " +
                    "step across a wide range one slice at a time. A device that sends short bursts, " +
                    "transmits only at certain times or hops between frequencies can transmit while " +
                    "the radio is looking somewhere else. It can be missed completely.",
            ),
        ),
        DisclaimerBlock(
            heading = "3. Strong signals can hide weak ones.",
            level = 2,
            paragraphs = listOf(
                "Wi-Fi, cell towers, Bluetooth, broadcast stations and other strong nearby signals " +
                    "can drown out a weak or well-hidden transmitter. Consumer-grade radios also " +
                    "create \u201cghost\u201d signals of their own. These are false readings that " +
                    "look real but aren't. The tool can miss real threats, and it can also flag " +
                    "things that aren't threats.",
            ),
        ),
        DisclaimerBlock(
            heading = "4. Many bugs blend in with normal signals.",
            level = 2,
            paragraphs = listOf(
                "Modern surveillance devices often use the same technology as everyday " +
                    "electronics: Wi-Fi, Bluetooth, cellular (4G/5G) or other common protocols. To " +
                    "a basic receiver, a hidden bug can look just like a phone, a smart speaker or a laptop.",
            ),
        ),
        DisclaimerBlock(
            heading = "5. A device that isn't transmitting can't be found.",
            level = 2,
            paragraphs = listOf(
                "This tool only detects devices that are actively sending radio signals at the " +
                    "time of the scan. It cannot detect:",
            ),
            bullets = listOf(
                "Recorders that store audio or video and don't transmit",
                "Devices that are switched off, asleep, or set to transmit later or on command",
                "Wired microphones, or devices that send data over phone, network or power lines",
                "Optical, infrared, laser or other non-radio methods",
                "Compromised phones, computers or software (spyware)",
                "Physically hidden devices that are emitting nothing at the moment",
            ),
        ),
        DisclaimerBlock(
            heading = "6. Results depend on the person and the place.",
            level = 2,
            paragraphs = listOf(
                "Accuracy depends on the radio hardware, antennas, settings, the building, " +
                    "interference and how experienced the operator is. Two scans of the same room " +
                    "can give different results.",
            ),
        ),
        DisclaimerBlock(
            heading = "Why this is not a complete solution",
            paragraphs = listOf(
                "A professional Technical Surveillance Countermeasures (TSCM) inspection uses far " +
                    "more than a radio receiver. Experienced practitioners typically combine:",
            ),
            bullets = listOf(
                "Professional-grade spectrum analyzers with much wider coverage, better " +
                    "sensitivity and the ability to capture fast or hidden signals",
                "Non-linear junction detectors (NLJD), which find electronics even when they're switched off",
                "Thermal imaging, and inspection of phone, network and power lines",
                "A careful hands-on physical search",
                "The training and experience to tell a real threat from normal background activity",
            ),
            closing = listOf(
                "Signals in the Room does none of these things. If the scan finds nothing, that " +
                    "does not mean your space is free of surveillance devices.",
            ),
        ),
        DisclaimerBlock(
            heading = "When to call a professional",
            paragraphs = listOf(
                "If you have a real reason to believe you are being monitored, contact an " +
                    "experienced, reputable TSCM professional. Examples include legal disputes, " +
                    "business negotiations, stalking or harassment, high-value information, or " +
                    "personal safety concerns.",
            ),
            bullets = listOf(
                "Ask about their training, experience, equipment and references.",
                "If you suspect a device, avoid discussing your concerns in the space you think is " +
                    "compromised, or on devices you think are compromised.",
                "If you believe you're in danger, contact law enforcement.",
            ),
        ),
        DisclaimerBlock(
            heading = "Legal notice",
            bullets = listOf(
                "Laws on receiving, monitoring, recording or decoding radio signals differ by " +
                    "country, state and locality. You are responsible for knowing and following the " +
                    "laws that apply to you.",
                "This application is intended for receiving only. Do not use any connected " +
                    "hardware to transmit or jam signals. Jamming is illegal in most jurisdictions.",
                "Use this tool only on property you own or are authorized to inspect.",
            ),
        ),
        DisclaimerBlock(
            heading = "No warranty and limitation of liability",
            paragraphs = listOf(
                "Signals in the Room is provided \u201cas is,\u201d without warranties of any kind, " +
                    "express or implied. That includes any warranty of accuracy, completeness or " +
                    "fitness for a particular purpose. The developers make no guarantee that the " +
                    "application will detect any particular device, signal or threat. To the fullest " +
                    "extent permitted by law, the developers are not liable for any loss, damage or " +
                    "harm resulting from the use of this application or from relying on its results.",
            ),
        ),
    )

    /** Plain-text copy, for sharing or tests. */
    val plainText: String = buildString {
        appendLine(TITLE)
        for (b in blocks) {
            appendLine()
            b.heading?.let { appendLine(it) }
            b.paragraphs.forEach { appendLine(it) }
            b.bullets.forEach { appendLine("\u2022 $it") }
            b.closing.forEach { appendLine(it) }
        }
    }.trimEnd()
}
