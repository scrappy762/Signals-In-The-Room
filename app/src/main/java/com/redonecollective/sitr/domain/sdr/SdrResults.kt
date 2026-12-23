package com.redonecollective.sitr.domain.sdr

import com.redonecollective.sitr.domain.OperatorSummary
import com.redonecollective.sitr.domain.ReceiverSource
import com.redonecollective.sitr.domain.RfReport
import com.redonecollective.sitr.domain.sound.SoundResults
import kotlinx.serialization.Serializable

/** What one external receiver heard. */
@Serializable
data class SdrReceiverResults(
    val raw: List<SdrSweep.Detection> = emptyList(),
    val baseline: List<SdrSweep.Detection>? = null,
    val sweeps: Int = 0,
    val preset: SdrSweep.Preset = SdrSweep.Preset.FULL,
    /** Last complete pass, for the chart. */
    val spectrum: List<Float> = emptyList(),
    val lowHz: Long = 0L,
    val highHz: Long = 0L,
    /** Hardware name reported when it connected, for the operator summary. */
    val tuner: String = "",
) {
    val used: Boolean get() = sweeps > 0 || raw.isNotEmpty()

    /** Results dropped. The baseline and the chosen range stay for the next room. */
    fun cleared() = SdrReceiverResults(baseline = baseline, preset = preset, tuner = tuner)
}

/** External SDR results for one sweep, as saved on the phone and as printed in its report. */
@Serializable
data class SdrResults(
    val format: Int = FORMAT,
    /** The sweep these belong to, or null when they were taken with no sweep recording. */
    val sitId: String? = null,
    val receivers: Map<ReceiverSource, SdrReceiverResults> = emptyMap(),
    /** The ultrasound check, made with a microphone and kept with the same sweep. */
    val sound: SoundResults = SoundResults(),
) {
    val used: Boolean get() = receivers.values.any { it.used } || sound.used

    /** When the newest signal was heard, or the microphone last listened. Null with neither. */
    val lastHeardAt: Long? get() = (receivers.values.flatMap { it.raw }.map { it.lastSeen } + listOfNotNull(sound.lastAt.takeIf { it > 0 })).maxOrNull()

    fun of(r: ReceiverSource): SdrReceiverResults = receivers[r] ?: SdrReceiverResults()

    fun with(r: ReceiverSource, next: SdrReceiverResults) = copy(receivers = receivers + (r to next))

    fun cleared(sitId: String?) = copy(sitId = sitId, receivers = receivers.mapValues { it.value.cleared() }, sound = sound.cleared())

    fun compared(r: ReceiverSource): List<SdrSweep.Detection> =
        of(r).let { SdrSweep.compare(it.raw, it.baseline, baselineTolFor(cfgFor(r))) }

    private fun section(r: ReceiverSource): Triple<String, String, RfReport>? {
        val st = of(r)
        if (st.raw.isEmpty()) return null
        val (body, rf) = SdrSweep.reportModel(
            compared(r),
            st.baseline != null,
            st.preset.label,
            st.sweeps.coerceAtLeast(1),
            receiverLabel = "External SDR, ${rangeFor(r)}",
            spurHz = cfgFor(r).spurHz,
            rangeLabel = rangeFor(r),
            spectrum = st.spectrum.takeIf { it.isNotEmpty() }?.toFloatArray(),
            lowHz = st.lowHz,
            highHz = st.highHz,
        ) ?: return null
        return Triple("RF spectrum sweep \u2014 ${rangeFor(r)}", body, rf)
    }

    /** One report section per receiver that has results: title, text copy, PDF layout. */
    fun reportSections(): List<Triple<String, String, RfReport>> = RECEIVERS.mapNotNull(::section)

    /** What each receiver used contributes to the operator summary. */
    fun operatorInputs(): List<OperatorSummary.SdrInput> = RECEIVERS.filter { of(it).used }.map { r ->
        val st = of(r)
        OperatorSummary.SdrInput(
            rangeLabel = rangeFor(r),
            tuner = st.tuner,
            sweeps = st.sweeps.coerceAtLeast(if (st.raw.isEmpty()) 0 else 1),
            baselineUsed = st.baseline != null,
            rows = section(r)?.third?.rows.orEmpty(),
        )
    }

    /** Range labels of the receivers not used. */
    fun unusedLabels(): List<String> = RECEIVERS.filterNot { of(it).used }.map { "External SDR ${rangeFor(it)}" }

    /** One signal list per receiver with results, for email: file tag to CSV text. */
    fun csvFiles(): List<Pair<String, String>> = RECEIVERS.filter { of(it).raw.isNotEmpty() }.map { r ->
        tagFor(r) to SdrSweep.csv(compared(r), of(r).baseline != null, cfgFor(r).spurHz)
    }

    companion object {
        const val FORMAT = 1

        /** After this long with nothing heard, a scan is new work, not more of an ended sweep. */
        const val SAME_JOB_MS = 6 * 60 * 60_000L

        val RECEIVERS = listOf(ReceiverSource.SDR_24M_1_7G, ReceiverSource.SDR_1M_6G)

        fun cfgFor(r: ReceiverSource) = if (r == ReceiverSource.SDR_1M_6G) SdrSweep.HACKRF else SdrSweep.RTL

        fun rangeFor(r: ReceiverSource) =
            if (r == ReceiverSource.SDR_1M_6G) "1 MHz \u2013 6 GHz" else "24 MHz \u2013 1.7 GHz"

        fun tagFor(r: ReceiverSource) = if (r == ReceiverSource.SDR_1M_6G) "1M-6G" else "24M-1.7G"

        /** Same signal across scans: wider for the 20 MS/s receiver's coarser bins. */
        fun mergeHzFor(c: SdrSweep.Config): Long = maxOf(SdrSweep.MERGE_HZ, (2 * c.binHz).toLong())

        fun baselineTolFor(c: SdrSweep.Config): Long = maxOf(SdrSweep.MERGE_HZ, (3 * c.binHz).toLong())
    }
}
