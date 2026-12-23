package com.redonecollective.sitr.domain

import com.redonecollective.sitr.domain.sound.SoundResults

/**
 * One-glance operator summary for a sweep: Low, Guarded, Elevated or High, a 0–100 indicator score,
 * the reasons behind it, and the receivers and input sources it was based on.
 *
 * The score is an indicator built only from what this sweep's receivers received. It is not a
 * probability and not a clearance. Weights live here so they can be tuned from field feedback.
 */
object OperatorSummary {

    enum class Level(val label: String, val floor: Int) {
        LOW("Low", 0),
        GUARDED("Guarded", 25),
        ELEVATED("Elevated", 50),
        HIGH("High", 75),
        ;

        companion object {
            fun of(score: Int): Level = entries.last { score >= it.floor }
        }
    }

    /** One external SDR receiver used in the sweep. */
    data class SdrInput(
        val rangeLabel: String,
        val tuner: String,
        val sweeps: Int,
        val baselineUsed: Boolean,
        /** Priority rows from the RF section. */
        val rows: List<RfRow>,
    )

    /** Network Check results, when it ran. */
    data class NetInput(
        val network: String,
        val devices: Int,
        /** "address · name" of camera-like devices. */
        val cameraLike: List<String>,
    )

    data class Inputs(
        val phoneRadiosHeard: Int,
        val attention: List<ExtraAttentionHit>,
        val followerAlert: Boolean,
        /** Cell watch marks in the sweep: "2g", "3g", "new". */
        val cellKinds: List<String>,
        /** GNSS marks in the sweep: "interference", "spoofing". */
        val gnssKinds: List<String>,
        val gpsUsed: Boolean,
        val sdr: List<SdrInput>,
        val net: NetInput?,
        /** Receiver choices that were available but not used in this sweep. */
        val notUsed: List<String> = emptyList(),
        /** Devices marked friendly that were heard in the sweep. */
        val friendly: List<FriendlyDevice> = emptyList(),
        /** The ultrasound check, or null when none was made. Listed as a source, never scored: most ultrasound is harmless. */
        val sound: SoundResults? = null,
    )

    enum class Family(val cap: Int) { SDR(50), NETWORK(45), SIGNATURE(30), OTHER(100) }

    /**
     * One finding. [text] is the operator's technical line; [plain] says the same thing for a client
     * with no radio background.
     */
    data class Reason(val points: Int, val text: String, val family: Family = Family.OTHER, val plain: String = text)

    data class Result(
        val level: Level,
        val score: Int,
        val reasons: List<Reason>,
        val sources: List<String>,
        val notUsed: List<String>,
        val baselineUsed: Boolean,
        val caveat: String,
        val nextStep: String,
        /** One plain sentence that answers "should I be worried?". */
        val headline: String = "",
        /** Client wording of [nextStep]. */
        val clientNextStep: String = nextStep,
        /** Client wording of [caveat]. */
        val clientCaveat: String = caveat,
        /** Client wording of [sources]: what was checked, without hardware names. */
        val clientSources: List<String> = sources,
        /** Client wording of [notUsed]. */
        val clientNotUsed: List<String> = notUsed,
        /** Devices the operator marked friendly, one line each. [FriendlyCopy.CLIENT_NOTE] goes with them. */
        val friendly: List<String> = emptyList(),
    )

    const val CAVEAT =
        "This level is based only on what the receivers and input sources listed below received during " +
            "this sweep. It is an indicator, not a probability, and not a clearance. Devices that were off, " +
            "silent, wired, recording without transmitting, or outside these receivers' ranges would not appear."

    const val CLIENT_CAVEAT =
        "This check only covers wireless signals our equipment could pick up while it was running. " +
            "It is not a guarantee that the space is clean: a device that was switched off, wired in, or " +
            "only recording (not transmitting) would not show up."

    /** Plain answer for each level, shown before anything else. */
    fun headline(level: Level): String = when (level) {
        Level.LOW -> "Nothing suspicious was picked up during this check."
        Level.GUARDED -> "A few things are worth a second look, but nothing points clearly to surveillance."
        Level.ELEVATED -> "Several warning signs were found. This space should be checked more closely."
        Level.HIGH -> "Strong warning signs were found. Assume conversations here may not be private until it is checked."
    }

    /** What the client should do next, per level. */
    fun clientNextStep(level: Level): String = when (level) {
        Level.LOW -> "No action needed now. If you need full assurance, a professional sweep with dedicated equipment is the next level up."
        Level.GUARDED -> "We recommend rechecking the items below. If any can't be explained, a professional sweep is the next step."
        Level.ELEVATED -> "We recommend a hands-on search near the items below and a professional sweep to confirm."
        Level.HIGH -> "Avoid sensitive conversations in this space until it has had a hands-on search and a professional sweep."
    }

    /** "Name  AA:BB:..  -60 dBm" → "Name". */
    private fun shortName(radioLabel: String): String = radioLabel.substringBefore("  ").trim().ifBlank { "an unnamed device" }

    /** "192.168.1.64 · Front Cam" → "Front Cam". */
    private fun deviceName(d: String): String = d.substringAfter(" \u00b7 ", d).trim()

    /** Client wording for a receiver that was available but not used. */
    private fun plainNotUsed(label: String): String = when {
        label.startsWith("External SDR ") -> "Radio scanner covering ${label.removePrefix("External SDR ")}"
        label.startsWith("Ultrasound") -> "Listening for sounds too high to hear"
        label.startsWith("Network Check") -> "Check of devices connected to the Wi-Fi network"
        else -> label
    }

    private const val MAX_REASONS = 6
    private const val MAX_FRIENDLY = 12

    /** One line per name. A device that changed its address is one line with a count. */
    private fun friendlyLines(devices: List<FriendlyDevice>): List<String> {
        val groups = devices.groupBy { it.name to it.kind }.entries
            .sortedWith(compareByDescending<Map.Entry<Pair<String, RadioKind>, List<FriendlyDevice>>> { e -> e.value.any { it.signatures.isNotEmpty() } }
                .thenBy { it.key.first.lowercase() })
        val lines = groups.take(MAX_FRIENDLY).map { (key, rows) ->
            val radio = if (key.second == RadioKind.WIFI) "Wi-Fi" else "Bluetooth"
            val count = if (rows.size > 1) ", ${rows.size} addresses" else ""
            val matched = rows.flatMap { it.signatures }.distinct()
            "${key.first} ($radio$count)" + if (matched.isEmpty()) "" else ". Matches ${matched.joinToString(", ")}"
        }
        val more = groups.size - lines.size
        return if (more > 0) lines + "$more more, listed in the full report" else lines
    }

    fun compute(inp: Inputs): Result {
        val reasons = ArrayList<Reason>()

        // External SDR: priority signals in high-threat bands, weighted by the baseline comparison.
        val sdrBaseline = inp.sdr.any { it.baselineUsed }
        val sdrHighNew = inp.sdr.flatMap { s ->
            s.rows.filter { it.high && (it.base == "NEW" || it.base == "STRONGER") }.map { s to it }
        }
        val sdrHighOther = inp.sdr.flatMap { s ->
            s.rows.filter { it.high && it.base != "NEW" && it.base != "STRONGER" && it.base != "—" }.map { s to it }
        }
        sdrHighNew.forEachIndexed { i, (_, r) ->
            val plain = if (r.base == "NEW") {
                "A new radio signal appeared on a frequency often used by hidden listening devices (${r.mhz} MHz). " +
                    "It was not there in the earlier comparison scan."
            } else {
                "A radio signal on a frequency often used by hidden listening devices (${r.mhz} MHz) was clearly " +
                    "stronger than in the earlier comparison scan."
            }
            reasons += Reason(
                if (i == 0) 30 else 10,
                "${r.base.lowercase().replaceFirstChar { it.uppercase() }} signal at ${r.mhz} MHz, ${r.aboveDb} dB above the noise floor (${r.band})",
                Family.SDR,
                plain,
            )
        }
        sdrHighOther.forEachIndexed { i, (s, r) ->
            val pts = if (s.baselineUsed) (if (i == 0) 8 else 3) else (if (i == 0) 15 else 5)
            val plain = if (s.baselineUsed) {
                "A radio signal on a frequency sometimes used by listening devices (${r.mhz} MHz). It was also there " +
                    "in the earlier comparison scan, so it is probably part of the normal background."
            } else {
                "A radio signal on a frequency sometimes used by listening devices (${r.mhz} MHz). Without an earlier " +
                    "comparison scan we can't tell whether it is normal for this location."
            }
            reasons += Reason(
                pts,
                "Signal at ${r.mhz} MHz, ${r.aboveDb} dB above the noise floor (${r.band})" + (if (s.baselineUsed) ", also in the baseline" else ""),
                Family.SDR,
                plain,
            )
        }

        // Network Check: camera-like devices on the joined network.
        inp.net?.cameraLike?.forEachIndexed { i, d ->
            reasons += Reason(
                if (i == 0) 30 else 10,
                "Camera-like device on the joined Wi-Fi: $d",
                Family.NETWORK,
                "A device that looks like a camera is connected to the Wi-Fi network here (\u201c${deviceName(d)}\u201d). Check whether it belongs to the venue and where it is pointed.",
            )
        }

        // Phone radios: known surveillance and tracking signatures.
        // A friendly device is listed on its own with what it matched, and does not raise the level.
        inp.attention.filterNot { it.friendly }.distinctBy { it.signature + "|" + it.radioLabel }.forEachIndexed { i, hit ->
            reasons += Reason(
                if (i == 0) 20 else 5,
                "Matches “${hit.signature}”: ${hit.radioLabel}",
                Family.SIGNATURE,
                "A nearby device matches a known tracking or surveillance product (${hit.signature}: ${shortName(hit.radioLabel)}).",
            )
        }
        if (inp.followerAlert) {
            reasons += Reason(
                20,
                "A radio stayed with this phone across the sweep (possible tracker)",
                plain = "A wireless device seemed to move with us for the whole check. This is how a hidden tracker (for example in a bag or car) usually shows up.",
            )
        }

        // Cell watch.
        if (inp.cellKinds.any { it == "2g" }) {
            reasons += Reason(
                25,
                "Phone dropped to 2G (US 2G networks are retired; a cell-site simulator can force this)",
                plain = "The phone was pushed onto an old 2G mobile network that is no longer in normal use in the US. Fake cell towers, used to intercept calls and texts, can cause this.",
            )
        }
        if (inp.cellKinds.any { it == "3g" }) {
            reasons += Reason(
                10,
                "Phone dropped to 3G",
                plain = "The phone dropped to an older 3G mobile network. This is usually poor coverage, but it can also be caused by interference.",
            )
        }
        val newCells = inp.cellKinds.count { it == "new" }
        if (newCells > 0) {
            reasons += Reason(
                minOf(10, 5 * newCells),
                "Unfamiliar cell tower${if (newCells == 1) "" else "s"} seen ($newCells)",
                plain = if (newCells == 1) "The phone connected to a mobile phone tower it had not seen before here."
                else "The phone connected to $newCells mobile phone towers it had not seen before here.",
            )
        }

        // GNSS.
        if (inp.gnssKinds.any { it == "spoofing" }) {
            reasons += Reason(15, "Possible GNSS spoofing", plain = "The phone's GPS showed signs of being fed a false location.")
        }
        if (inp.gnssKinds.any { it == "interference" }) {
            reasons += Reason(10, "Possible GNSS interference or jamming", plain = "The phone's GPS signal was disrupted, which can mean a GPS jammer is nearby (some trackers and vehicles carry one).")
        }

        // Caps per evidence family keep one noisy source from dominating.
        val score = minOf(100, Family.entries.sumOf { f -> minOf(f.cap, reasons.filter { it.family == f }.sumOf { it.points }) })
        val level = Level.of(score)

        val sources = ArrayList<String>()
        sources += "Phone Wi-Fi and Bluetooth (${inp.phoneRadiosHeard} radio${if (inp.phoneRadiosHeard == 1) "" else "s"} heard)"
        sources += "Phone cellular (cell watch)"
        if (inp.gpsUsed) sources += "Phone GPS / GNSS"
        inp.sdr.forEach { s ->
            sources += "External SDR ${s.rangeLabel}" + (if (s.tuner.isNotBlank()) " (${s.tuner})" else "") +
                ", ${s.sweeps} sweep${if (s.sweeps == 1) "" else "s"}, " + (if (s.baselineUsed) "baseline compared" else "no baseline")
        }
        inp.sound?.let {
            sources += "Ultrasound check with ${it.mic.ifBlank { "the microphone" }}, ${SoundResults.duration(it.seconds)}, ${it.raw.size} sound${if (it.raw.size == 1) "" else "s"} found, " +
                (if (it.baseline != null) "baseline compared" else "no baseline")
        }
        inp.net?.let { sources += "Network Check on ${it.network} (${it.devices} device${if (it.devices == 1) "" else "s"})" }

        val clientSources = ArrayList<String>()
        clientSources += "Nearby Wi-Fi and Bluetooth devices (${inp.phoneRadiosHeard} heard)"
        clientSources += "Mobile phone network (watching for fake or unusual cell towers)"
        if (inp.gpsUsed) clientSources += "GPS (watching for jamming)"
        inp.sdr.forEach { s ->
            clientSources += "Radio scanner covering ${s.rangeLabel}, " +
                (if (s.baselineUsed) "compared against an earlier scan" else "no earlier scan to compare against")
        }
        inp.sound?.let { clientSources += "Listening for sounds too high to hear (${it.raw.size} found; not counted in the level above)" }
        inp.net?.let {
            clientSources += "Devices connected to the Wi-Fi network \u201c${it.network}\u201d (${it.devices} found)"
        }

        val baseline = sdrBaseline
        val next = when (level) {
            Level.LOW -> "Nothing stood out to these receivers. This is not a clearance; a full TSCM sweep is still needed for assurance."
            Level.GUARDED -> "Review the reasons below and recheck them; use full TSCM equipment if any can't be explained."
            Level.ELEVATED -> "Physical search near the strongest readings, and confirm with full TSCM equipment."
            Level.HIGH -> "Treat the space as compromised until checked: physical search, full TSCM sweep, limit sensitive conversation."
        }
        return Result(
            level = level,
            score = score,
            reasons = reasons.sortedByDescending { it.points }.take(MAX_REASONS),
            sources = sources,
            notUsed = inp.notUsed,
            baselineUsed = baseline,
            caveat = CAVEAT,
            nextStep = next,
            headline = headline(level),
            clientNextStep = clientNextStep(level),
            clientCaveat = CLIENT_CAVEAT,
            clientSources = clientSources,
            clientNotUsed = inp.notUsed.map(::plainNotUsed),
            friendly = friendlyLines(inp.friendly),
        )
    }

    /**
     * Plain-text block for the text report and email. Written for the client first: the verdict, what we
     * found in everyday words, what to do, what was covered, and the limits. The operator's technical
     * lines and the score follow at the end.
     */
    fun plainText(r: Result): String = buildString {
        append("SUMMARY: ").append(r.level.label.uppercase()).append('\n')
        append(r.headline).append('\n')
        append('\n')
        append("What we found:\n")
        if (r.reasons.isEmpty()) append("  \u2022 Nothing that stood out. No findings from these receivers.\n")
        else r.reasons.forEach { append("  \u2022 ").append(it.plain).append('\n') }
        if (r.friendly.isNotEmpty()) {
            append('\n')
            append("Devices marked friendly:\n")
            r.friendly.forEach { append("  \u2022 ").append(it).append('\n') }
            append("  ").append(FriendlyCopy.CLIENT_NOTE).append('\n')
        }
        append('\n')
        append("What we recommend: ").append(r.clientNextStep).append('\n')
        append('\n')
        append("What this check covered:\n")
        r.clientSources.forEach { append("  \u2022 ").append(it).append('\n') }
        if (r.clientNotUsed.isNotEmpty()) {
            append("Not checked this time:\n")
            r.clientNotUsed.forEach { append("  \u2022 ").append(it).append('\n') }
        }
        append('\n')
        append("Good to know: ").append(r.clientCaveat).append('\n')
        append('\n')
        append("Technical details (for the operator):\n")
        append("  Indicator score ").append(r.score).append(" / 100 (Low 0\u201324, Guarded 25\u201349, Elevated 50\u201374, High 75\u2013100). ")
        append("It is an indicator, not a probability.\n")
        r.reasons.forEach { append("  \u2022 ").append(it.text).append('\n') }
        append("  Next step: ").append(r.nextStep).append('\n')
        append("  Receivers and input sources used:\n")
        r.sources.forEach { append("    \u2022 ").append(it).append('\n') }
        if (r.notUsed.isNotEmpty()) {
            append("  Not used in this sweep:\n")
            r.notUsed.forEach { append("    \u2022 ").append(it).append('\n') }
        }
    }
}
