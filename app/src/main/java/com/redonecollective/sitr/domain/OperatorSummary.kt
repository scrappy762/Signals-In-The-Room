package com.redonecollective.sitr.domain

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
    )

    enum class Family(val cap: Int) { SDR(50), NETWORK(45), SIGNATURE(30), OTHER(100) }

    data class Reason(val points: Int, val text: String, val family: Family = Family.OTHER)

    data class Result(
        val level: Level,
        val score: Int,
        val reasons: List<Reason>,
        val sources: List<String>,
        val notUsed: List<String>,
        val baselineUsed: Boolean,
        val caveat: String,
        val nextStep: String,
    )

    const val CAVEAT =
        "This level is based only on what the receivers and input sources listed below received during " +
            "this sweep. It is an indicator, not a probability, and not a clearance. Devices that were off, " +
            "silent, wired, recording without transmitting, or outside these receivers' ranges would not appear."

    private const val MAX_REASONS = 6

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
            reasons += Reason(if (i == 0) 30 else 10, "${r.base.lowercase().replaceFirstChar { it.uppercase() }} signal at ${r.mhz} MHz, ${r.aboveDb} dB above the noise floor (${r.band})", Family.SDR)
        }
        sdrHighOther.forEachIndexed { i, (s, r) ->
            val pts = if (s.baselineUsed) (if (i == 0) 8 else 3) else (if (i == 0) 15 else 5)
            reasons += Reason(pts, "Signal at ${r.mhz} MHz, ${r.aboveDb} dB above the noise floor (${r.band})" + (if (s.baselineUsed) ", also in the baseline" else ""), Family.SDR)
        }

        // Network Check: camera-like devices on the joined network.
        inp.net?.cameraLike?.forEachIndexed { i, d ->
            reasons += Reason(if (i == 0) 30 else 10, "Camera-like device on the joined Wi-Fi: $d", Family.NETWORK)
        }

        // Phone radios: known surveillance and tracking signatures.
        inp.attention.distinctBy { it.signature + "|" + it.radioLabel }.forEachIndexed { i, hit ->
            reasons += Reason(if (i == 0) 20 else 5, "Matches “${hit.signature}”: ${hit.radioLabel}", Family.SIGNATURE)
        }
        if (inp.followerAlert) reasons += Reason(20, "A radio stayed with this phone across the sweep (possible tracker)")

        // Cell watch.
        if (inp.cellKinds.any { it == "2g" }) reasons += Reason(25, "Phone dropped to 2G (US 2G networks are retired; a cell-site simulator can force this)")
        if (inp.cellKinds.any { it == "3g" }) reasons += Reason(10, "Phone dropped to 3G")
        val newCells = inp.cellKinds.count { it == "new" }
        if (newCells > 0) reasons += Reason(minOf(10, 5 * newCells), "Unfamiliar cell tower${if (newCells == 1) "" else "s"} seen ($newCells)")

        // GNSS.
        if (inp.gnssKinds.any { it == "spoofing" }) reasons += Reason(15, "Possible GNSS spoofing")
        if (inp.gnssKinds.any { it == "interference" }) reasons += Reason(10, "Possible GNSS interference or jamming")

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
        inp.net?.let { sources += "Network Check on ${it.network} (${it.devices} device${if (it.devices == 1) "" else "s"})" }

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
        )
    }

    /** Plain-text block for the text report and email. */
    fun plainText(r: Result): String = buildString {
        append("OPERATOR SUMMARY: ").append(r.level.label.uppercase()).append(" (").append(r.score).append(" / 100)\n")
        append(r.caveat).append('\n')
        append('\n')
        if (r.reasons.isEmpty()) append("No findings from these receivers.\n")
        else {
            append("Reasons:\n")
            r.reasons.forEach { append("  • ").append(it.text).append('\n') }
        }
        append("Next step: ").append(r.nextStep).append('\n')
        append('\n')
        append("Receivers and input sources used:\n")
        r.sources.forEach { append("  • ").append(it).append('\n') }
        if (r.notUsed.isNotEmpty()) {
            append("Not used in this sweep:\n")
            r.notUsed.forEach { append("  • ").append(it).append('\n') }
        }
    }
}
