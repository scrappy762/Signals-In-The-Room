package com.redonecollective.sitr.domain.sdr

import com.redonecollective.sitr.domain.TscmFrequencyPlan
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Sweep planning, peak finding and classification for the external SDR (24 MHz – 1.7 GHz).
 * Pure Kotlin so it is unit-tested; the socket side lives in data/RtlTcpClient.
 */
object SdrSweep {
    /** Capture settings for one receiver type. */
    data class Config(
        val sampleRate: Int,
        val fftSize: Int,
        /** Each step keeps +/- this much of the capture; the filter roll-off at the edges is dropped. */
        val keepHalfHz: Long,
        /** Bins either side of centre dropped for the receiver's DC spike. */
        val dcBins: Int,
        /** HackRF sends signed 8-bit I/Q; rtl_tcp sends unsigned. */
        val signedSamples: Boolean,
        /** Receiver crystal whose multiples are spurs, or null. */
        val spurHz: Long?,
        /** Drop a weak mirror image of a strong signal across the centre (I/Q imbalance). */
        val dropImages: Boolean,
    ) {
        val binHz: Double get() = sampleRate.toDouble() / fftSize
        val stepHz: Long get() = 2 * keepHalfHz
    }

    /** 24 MHz - 1.7 GHz receiver through the Rtl-sdr driver app. */
    val RTL = Config(2_400_000, 1024, 1_000_000L, 3, signedSamples = false, spurHz = 28_800_000L, dropImages = false)

    /** 1 MHz - 6 GHz receiver over USB: 20 MS/s, 15 MHz filter, +/-7 MHz kept per step. */
    val HACKRF = Config(20_000_000, 2048, 7_000_000L, 5, signedSamples = true, spurHz = null, dropImages = true)

    const val SAMPLE_RATE = 2_400_000
    const val FFT_SIZE = 1024
    const val BIN_HZ = SAMPLE_RATE.toDouble() / FFT_SIZE
    /** Each step keeps ±1 MHz of the 2.4 MHz capture; the rolled-off edges are dropped. */
    const val KEEP_HALF_HZ = 1_000_000L
    const val STEP_HZ = 2 * KEEP_HALF_HZ
    /** Bins either side of the tuned centre dropped for the receiver's DC spike. */
    const val DC_BINS = 3
    /** Detections closer than this are one signal. */
    const val MERGE_HZ = 12_500L
    /** The receiver's own 28.8 MHz crystal makes spurs at its multiples. */
    const val CRYSTAL_HZ = 28_800_000L

    enum class Preset(val label: String) {
        FULL("Full range of the receiver"),
        HOTTEST("Hottest bug segments only"),
        AUDIO("Greatest audio threat · 36 MHz – 1.5 GHz"),
        ;

        fun spans(range: TscmFrequencyPlan.Sdr): List<Pair<Long, Long>> {
            val raw = when (this) {
                FULL -> listOf(range.minHz to range.maxHz)
                HOTTEST -> TscmFrequencyPlan.hottest
                AUDIO -> listOf(TscmFrequencyPlan.greatestAudioThreat)
            }
            return raw.mapNotNull { (lo, hi) ->
                val a = maxOf(lo, range.minHz)
                val b = minOf(hi, range.maxHz)
                if (b > a) a to b else null
            }
        }
    }

    /** Centre frequencies covering [spans] in [STEP_HZ] steps. */
    fun steps(spans: List<Pair<Long, Long>>, cfg: Config = RTL): List<Long> {
        val out = ArrayList<Long>()
        for ((lo, hi) in spans) {
            var c = lo + cfg.keepHalfHz
            while (c - cfg.keepHalfHz < hi) {
                out += c
                c += cfg.stepHz
            }
        }
        return out.distinct().sorted()
    }

    fun binHz(centerHz: Long, bin: Int, cfg: Config = RTL): Long =
        centerHz + ((bin - cfg.fftSize / 2) * cfg.binHz).roundToLong()

    /** Bins kept from one capture: inside ±[KEEP_HALF_HZ] and away from the DC spike. */
    fun keptBins(cfg: Config = RTL): IntRange {
        val half = (cfg.keepHalfHz / cfg.binHz).toInt()
        return (cfg.fftSize / 2 - half) until (cfg.fftSize / 2 + half)
    }

    fun isDc(bin: Int, cfg: Config = RTL): Boolean = abs(bin - cfg.fftSize / 2) <= cfg.dcBins

    data class Peak(val hz: Long, val db: Float, val floorDb: Float, val widthHz: Long) {
        val snrDb: Float get() = db - floorDb
    }

    /** Signals at least [snrDb] above this capture's median floor. */
    fun peaks(centerHz: Long, spectrumDb: FloatArray, snrDb: Float, cfg: Config = RTL): List<Peak> {
        val kept = keptBins(cfg).filterNot { isDc(it, cfg) }
        if (kept.isEmpty()) return emptyList()
        val sorted = kept.map { spectrumDb[it] }.sorted()
        val floor = sorted[sorted.size / 2]
        val limit = floor + snrDb
        val out = ArrayList<Peak>()
        var runStart = -1
        var best = -1
        fun close(end: Int) {
            if (best >= 0) {
                val width = ((end - runStart + 1) * cfg.binHz).roundToLong()
                out += Peak(binHz(centerHz, best, cfg), spectrumDb[best], floor, width)
            }
            runStart = -1
            best = -1
        }
        var prev = -2
        for (bin in kept) {
            val above = spectrumDb[bin] >= limit
            if (above) {
                if (runStart < 0 || bin != prev + 1) {
                    if (runStart >= 0) close(prev)
                    runStart = bin
                    best = bin
                } else if (spectrumDb[bin] > spectrumDb[best]) {
                    best = bin
                }
            } else if (runStart >= 0) {
                close(prev)
            }
            prev = bin
        }
        if (runStart >= 0) close(prev)
        if (!cfg.dropImages || out.size < 2) return out
        // A weak copy mirrored across the centre of a much stronger signal is the receiver's own image.
        val tol = (cfg.binHz * 2).roundToLong()
        return out.filterNot { p ->
            val mirror = 2 * centerHz - p.hz
            out.any { o -> o !== p && abs(o.hz - mirror) <= tol && o.db - p.db >= 20f }
        }
    }

    fun isCrystalSpur(hz: Long, toleranceHz: Long = 10_000, crystalHz: Long = CRYSTAL_HZ): Boolean {
        val n = (hz.toDouble() / crystalHz).roundToLong()
        return n >= 1 && abs(hz - n * crystalHz) <= toleranceHz
    }

    enum class Versus { NONE, NEW, STRONGER, SAME }

    data class Detection(
        val hz: Long,
        val peakDb: Float,
        val floorDb: Float,
        val firstSeen: Long,
        val lastSeen: Long,
        val hits: Int,
        val widthHz: Long,
        val versus: Versus = Versus.NONE,
    ) {
        val snrDb: Float get() = peakDb - floorDb
        val mhz: String get() = String.format(Locale.US, "%.4f", hz / 1_000_000.0)
    }

    /** Fold one capture's peaks into the running list (same signal within [MERGE_HZ]). */
    fun merge(current: List<Detection>, peaks: List<Peak>, now: Long): List<Detection> {
        if (peaks.isEmpty()) return current
        val out = current.toMutableList()
        for (p in peaks) {
            val i = out.indexOfFirst { abs(it.hz - p.hz) <= MERGE_HZ }
            if (i < 0) {
                out += Detection(p.hz, p.db, p.floorDb, now, now, 1, p.widthHz)
            } else {
                val d = out[i]
                val stronger = p.db > d.peakDb
                out[i] = d.copy(
                    hz = if (stronger) p.hz else d.hz,
                    peakDb = maxOf(d.peakDb, p.db),
                    floorDb = if (stronger) p.floorDb else d.floorDb,
                    lastSeen = now,
                    hits = d.hits + 1,
                    widthHz = maxOf(d.widthHz, p.widthHz),
                )
            }
        }
        return out
    }

    /** NEW when the baseline never heard it, STRONGER when 6 dB or more above it. */
    fun compare(room: List<Detection>, baseline: List<Detection>?): List<Detection> {
        if (baseline == null) return room.map { it.copy(versus = Versus.NONE) }
        return room.map { d ->
            val b = baseline.firstOrNull { abs(it.hz - d.hz) <= MERGE_HZ }
            val v = when {
                b == null -> Versus.NEW
                d.snrDb - b.snrDb >= 6f -> Versus.STRONGER
                else -> Versus.SAME
            }
            d.copy(versus = v)
        }
    }

    data class Verdict(
        val band: TscmFrequencyPlan.Band?,
        /** Red One additions that match (cellular uplink, DECT, 1.2/5.8 GHz video, GPS). */
        val additions: List<TscmFrequencyPlan.Band> = emptyList(),
        /** Wide energy on a GPS band: possible jammer. */
        val jammer: Boolean = false,
        val listed: List<TscmFrequencyPlan.Channel>,
        val harmonics: List<Pair<TscmFrequencyPlan.Harmonic, Long>>,
        val innocent: List<TscmFrequencyPlan.InnocentSource>,
        val hottest: Boolean,
        val spur: Boolean,
        val score: Int,
    ) {
        /** Highest threat from the guide band or a Red One addition. */
        val threat: TscmFrequencyPlan.Threat?
            get() = (listOfNotNull(band?.threat) + additions.filter { it.kind != TscmFrequencyPlan.Kind.GNSS }.map { it.threat })
                .minByOrNull { it.ordinal }

        /** Band name for lists: the guide's, else the first addition's. */
        val bandName: String get() = band?.name ?: additions.firstOrNull()?.name.orEmpty()

        /** One line for the list and the CSV. */
        fun notes(): String = buildList {
            band?.let { add("${it.name} · ${it.threat.name.lowercase().replaceFirstChar { c -> c.uppercase() }} threat") }
            if (jammer) add("wide energy on a GPS band: possible GPS jammer (Red One list)")
            additions.filter { it.kind != TscmFrequencyPlan.Kind.GNSS }.forEach { a ->
                add("${a.name}: ${a.expect.lowercase()} (Red One list)")
            }
            if (hottest) add("hottest bug segment")
            listed.firstOrNull()?.let { c ->
                add("listed channel " + String.format(Locale.US, "%.4f MHz", c.hz / 1_000_000.0) + if (c.label.isNotBlank()) " (${c.label})" else "")
            }
            harmonics.firstOrNull()?.let { (h, n) -> add("${ordinal(n)} harmonic of ${h.name}: ${h.meaning.lowercase()}") }
            if (spur) add("probably this receiver's own 28.8 MHz crystal spur")
            innocent.firstOrNull()?.let {
                add("likely innocent: ${it.source}" + if (it.from == TscmFrequencyPlan.Source.RED_ONE) " (Red One list)" else "")
            }
        }.joinToString(" · ")
    }

    fun classify(d: Detection, spurHz: Long? = CRYSTAL_HZ): Verdict {
        val plan = TscmFrequencyPlan
        val band = plan.bandAt(d.hz)
        val listed = plan.channelsNear(d.hz)
        val harmonics = plan.harmonicsOf(d.hz)
        val innocent = plan.innocentAt(d.hz)
        val hottest = plan.isHottest(d.hz)
        val spur = spurHz != null && isCrystalSpur(d.hz, crystalHz = spurHz)
        val additions = plan.additionsAt(d.hz)
        val uplink = additions.any { it.kind == TscmFrequencyPlan.Kind.CELL_UPLINK }
        val jammer = additions.any { it.kind == TscmFrequencyPlan.Kind.GNSS } && d.widthHz >= 1_000_000L
        val threat = (listOfNotNull(band?.threat) + additions.filter { it.kind != TscmFrequencyPlan.Kind.GNSS }.map { it.threat })
            .minByOrNull { it.ordinal }
        var score = when (threat) {
            TscmFrequencyPlan.Threat.EXTREME -> 40
            TscmFrequencyPlan.Threat.HIGH -> 30
            TscmFrequencyPlan.Threat.MODERATE -> 15
            TscmFrequencyPlan.Threat.LOW, null -> 5
        }
        if (uplink) score += 10
        if (jammer) score += 30
        if (hottest) score += 15
        if (listed.isNotEmpty()) score += 20
        if (listed.any { it.note == TscmFrequencyPlan.ChannelNote.HOSTILE }) score += 10
        if (harmonics.isNotEmpty()) score += 10
        score += min(d.snrDb.toInt().coerceAtLeast(0), 30)
        // A cellular uplink burst is a lead even where towers also make innocent signals.
        if (innocent.isNotEmpty() && !uplink && !jammer) score -= 20
        if (spur) score -= 50
        score += when (d.versus) {
            Versus.NEW -> 25
            Versus.STRONGER -> 15
            Versus.SAME -> -10
            Versus.NONE -> 0
        }
        return Verdict(band, additions, jammer, listed, harmonics, innocent, hottest, spur, score)
    }

    private fun ordinal(n: Long): String = when {
        n % 100 in 11L..13L -> "${n}th"
        n % 10 == 1L -> "${n}st"
        n % 10 == 2L -> "${n}nd"
        n % 10 == 3L -> "${n}rd"
        else -> "${n}th"
    }

    /**
     * Short report section: what the external SDR heard, ranked against the TSCM frequency plan.
     * Null when there is nothing to report.
     */
    fun reportSummary(
        detections: List<Detection>,
        baselineSet: Boolean,
        presetLabel: String,
        sweeps: Int,
        maxPriority: Int = 8,
        receiverLabel: String = "External SDR, 24 MHz \u2013 1.7 GHz",
        spurHz: Long? = CRYSTAL_HZ,
        rangeLabel: String = "24 MHz \u2013 1.7 GHz",
    ): String? {
        if (detections.isEmpty()) return null
        val rows = detections.map { it to classify(it, spurHz) }
        val spurs = rows.count { it.second.spur }
        val real = rows.filterNot { it.second.spur }
        val hot = real.count {
            it.second.threat == TscmFrequencyPlan.Threat.EXTREME || it.second.threat == TscmFrequencyPlan.Threat.HIGH
        }
        val listed = real.count { it.second.listed.isNotEmpty() }
        val innocent = real.filter {
            it.second.innocent.isNotEmpty() && it.second.listed.isEmpty() &&
                it.second.additions.none { a -> a.kind == TscmFrequencyPlan.Kind.CELL_UPLINK } && !it.second.jammer
        }
        val newCount = real.count { it.first.versus == Versus.NEW }
        val stronger = real.count { it.first.versus == Versus.STRONGER }
        val priority = real
            .filter { it.second.innocent.isEmpty() || it.second.listed.isNotEmpty() || it.first.versus == Versus.NEW || it.second.additions.isNotEmpty() }
            .filter { it.second.score >= 40 }
            .sortedByDescending { it.second.score }
            .take(maxPriority)
        return buildString {
            appendLine(
                "$receiverLabel \u00b7 $presetLabel \u00b7 " +
                    "$sweeps scan${if (sweeps == 1) "" else "s"} \u00b7 baseline ${if (baselineSet) "used" else "not used"}.",
            )
            appendLine(
                "${real.size} signal${if (real.size == 1) "" else "s"} above the noise floor: " +
                    "$hot in high or extreme threat bands, $listed on channels from the TSCM frequency list, " +
                    "${innocent.size} matching likely innocent services. $spurs receiver spur${if (spurs == 1) "" else "s"} filtered.",
            )
            val uplinks = real.count { r -> r.second.additions.any { it.kind == TscmFrequencyPlan.Kind.CELL_UPLINK } }
            val jammers = real.count { it.second.jammer }
            if (uplinks > 0) appendLine(
                "$uplinks on cellular uplink frequencies (phones and cellular bugs or trackers transmit there; " +
                    "check whether phones in the room were in use).",
            )
            if (jammers > 0) appendLine("$jammers wide signal${if (jammers == 1) "" else "s"} on a GPS band: possible GPS jammer.")
            appendLine("Matches use the TSCM frequency guide plus the Red One list of modern bands.")
            if (baselineSet) appendLine("Against the baseline: $newCount new, $stronger at least 6 dB stronger in the room.")
            appendLine()
            if (priority.isEmpty()) {
                appendLine("Priority signals: none. No signal fell on a listed channel or scored high enough to flag.")
            } else {
                appendLine("Priority signals to confirm:")
                for ((d, v) in priority) {
                    val tag = when (d.versus) {
                        Versus.NEW -> " \u00b7 NEW"
                        Versus.STRONGER -> " \u00b7 STRONGER"
                        else -> ""
                    }
                    appendLine(String.format(Locale.US, "  \u2022 %s MHz \u00b7 %.0f dB above floor \u00b7 %s%s", d.mhz, d.snrDb, v.notes(), tag))
                }
            }
            if (innocent.isNotEmpty()) {
                val groups = innocent.groupingBy { it.second.innocent.first().source }.eachCount()
                    .entries.sortedByDescending { it.value }.take(5)
                appendLine()
                appendLine("Likely innocent: " + groups.joinToString("; ") { "${it.key} (${it.value})" } + ".")
            }
            appendLine()
            append(
                "A listed channel or high-threat band is a lead to confirm with a spectrum analyzer and a " +
                    "physical search, not an identification. Hopping, burst and digital transmitters, and " +
                    "anything outside $rangeLabel, may not appear.",
            )
        }
    }

    /** CSV for the collector service. One row per signal, highest priority first. */
    fun csv(detections: List<Detection>, baselineSet: Boolean, spurHz: Long? = CRYSTAL_HZ): String = buildString {
        appendLine("frequency_mhz,peak_db,floor_db,snr_db,width_khz,hits,first_seen,last_seen,baseline,priority,band,threat,notes")
        val rows = detections.map { it to classify(it, spurHz) }.sortedByDescending { it.second.score }
        for ((d, v) in rows) {
            val cells = listOf(
                d.mhz,
                String.format(Locale.US, "%.1f", d.peakDb),
                String.format(Locale.US, "%.1f", d.floorDb),
                String.format(Locale.US, "%.1f", d.snrDb),
                String.format(Locale.US, "%.1f", d.widthHz / 1000.0),
                d.hits.toString(),
                d.firstSeen.toString(),
                d.lastSeen.toString(),
                if (baselineSet) d.versus.name.lowercase() else "",
                v.score.toString(),
                v.bandName,
                v.threat?.name?.lowercase().orEmpty(),
                v.notes(),
            )
            appendLine(cells.joinToString(",") { cell ->
                if (cell.any { it == ',' || it == '"' || it == '\n' }) "\"" + cell.replace("\"", "\"\"") + "\"" else cell
            })
        }
    }
}
