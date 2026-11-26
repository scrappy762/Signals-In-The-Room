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
        FULL("Full range · 24 MHz – 1.7 GHz"),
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
    fun steps(spans: List<Pair<Long, Long>>): List<Long> {
        val out = ArrayList<Long>()
        for ((lo, hi) in spans) {
            var c = lo + KEEP_HALF_HZ
            while (c - KEEP_HALF_HZ < hi) {
                out += c
                c += STEP_HZ
            }
        }
        return out.distinct().sorted()
    }

    fun binHz(centerHz: Long, bin: Int): Long = centerHz + ((bin - FFT_SIZE / 2) * BIN_HZ).roundToLong()

    /** Bins kept from one capture: inside ±[KEEP_HALF_HZ] and away from the DC spike. */
    fun keptBins(): IntRange {
        val half = (KEEP_HALF_HZ / BIN_HZ).toInt()
        return (FFT_SIZE / 2 - half) until (FFT_SIZE / 2 + half)
    }

    fun isDc(bin: Int): Boolean = abs(bin - FFT_SIZE / 2) <= DC_BINS

    data class Peak(val hz: Long, val db: Float, val floorDb: Float, val widthHz: Long) {
        val snrDb: Float get() = db - floorDb
    }

    /** Signals at least [snrDb] above this capture's median floor. */
    fun peaks(centerHz: Long, spectrumDb: FloatArray, snrDb: Float): List<Peak> {
        val kept = keptBins().filterNot { isDc(it) }
        if (kept.isEmpty()) return emptyList()
        val sorted = kept.map { spectrumDb[it] }.sorted()
        val floor = sorted[sorted.size / 2]
        val limit = floor + snrDb
        val out = ArrayList<Peak>()
        var runStart = -1
        var best = -1
        fun close(end: Int) {
            if (best >= 0) {
                val width = ((end - runStart + 1) * BIN_HZ).roundToLong()
                out += Peak(binHz(centerHz, best), spectrumDb[best], floor, width)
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
        return out
    }

    fun isCrystalSpur(hz: Long, toleranceHz: Long = 10_000): Boolean {
        val n = (hz.toDouble() / CRYSTAL_HZ).roundToLong()
        return n >= 1 && abs(hz - n * CRYSTAL_HZ) <= toleranceHz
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
        val listed: List<TscmFrequencyPlan.Channel>,
        val harmonics: List<Pair<TscmFrequencyPlan.Harmonic, Long>>,
        val innocent: List<TscmFrequencyPlan.InnocentSource>,
        val hottest: Boolean,
        val spur: Boolean,
        val score: Int,
    ) {
        /** One line for the list and the CSV. */
        fun notes(): String = buildList {
            band?.let { add("${it.name} · ${it.threat.name.lowercase().replaceFirstChar { c -> c.uppercase() }} threat") }
            if (hottest) add("hottest bug segment")
            listed.firstOrNull()?.let { c ->
                add("listed channel " + String.format(Locale.US, "%.4f MHz", c.hz / 1_000_000.0) + if (c.label.isNotBlank()) " (${c.label})" else "")
            }
            harmonics.firstOrNull()?.let { (h, n) -> add("${ordinal(n)} harmonic of ${h.name}: ${h.meaning.lowercase()}") }
            if (spur) add("probably this receiver's own 28.8 MHz crystal spur")
            innocent.firstOrNull()?.let { add("likely innocent: ${it.source}") }
        }.joinToString(" · ")
    }

    fun classify(d: Detection): Verdict {
        val plan = TscmFrequencyPlan
        val band = plan.bandAt(d.hz)
        val listed = plan.channelsNear(d.hz)
        val harmonics = plan.harmonicsOf(d.hz)
        val innocent = plan.innocentAt(d.hz)
        val hottest = plan.isHottest(d.hz)
        val spur = isCrystalSpur(d.hz)
        var score = when (band?.threat) {
            TscmFrequencyPlan.Threat.EXTREME -> 40
            TscmFrequencyPlan.Threat.HIGH -> 30
            TscmFrequencyPlan.Threat.MODERATE -> 15
            TscmFrequencyPlan.Threat.LOW, null -> 5
        }
        if (hottest) score += 15
        if (listed.isNotEmpty()) score += 20
        if (listed.any { it.note == TscmFrequencyPlan.ChannelNote.HOSTILE }) score += 10
        if (harmonics.isNotEmpty()) score += 10
        score += min(d.snrDb.toInt().coerceAtLeast(0), 30)
        if (innocent.isNotEmpty()) score -= 20
        if (spur) score -= 50
        score += when (d.versus) {
            Versus.NEW -> 25
            Versus.STRONGER -> 15
            Versus.SAME -> -10
            Versus.NONE -> 0
        }
        return Verdict(band, listed, harmonics, innocent, hottest, spur, score)
    }

    private fun ordinal(n: Long): String = when {
        n % 100 in 11L..13L -> "${n}th"
        n % 10 == 1L -> "${n}st"
        n % 10 == 2L -> "${n}nd"
        n % 10 == 3L -> "${n}rd"
        else -> "${n}th"
    }

    /** CSV for the collector service. One row per signal, highest priority first. */
    fun csv(detections: List<Detection>, baselineSet: Boolean): String = buildString {
        appendLine("frequency_mhz,peak_db,floor_db,snr_db,width_khz,hits,first_seen,last_seen,baseline,priority,band,threat,notes")
        val rows = detections.map { it to classify(it) }.sortedByDescending { it.second.score }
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
                v.band?.name.orEmpty(),
                v.band?.threat?.name?.lowercase().orEmpty(),
                v.notes(),
            )
            appendLine(cells.joinToString(",") { cell ->
                if (cell.any { it == ',' || it == '"' || it == '\n' }) "\"" + cell.replace("\"", "\"\"") + "\"" else cell
            })
        }
    }
}
