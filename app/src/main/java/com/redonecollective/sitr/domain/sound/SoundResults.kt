package com.redonecollective.sitr.domain.sound

import kotlinx.serialization.Serializable
import java.time.Instant
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** One steady or repeating sound above hearing. */
@Serializable
data class Tone(
    /** Where it was first heard. Stays fixed, so notes about it keep pointing at it. */
    val hz: Int,
    /** Strongest level, dB below full scale. */
    val db: Float,
    /** Strongest level over the noise around it. */
    val overDb: Float,
    val heardSec: Float,
    val firstSeen: Long,
    val lastSeen: Long,
    /** A broad band of noise centered on [hz], not a single tone. */
    val wide: Boolean = false,
    /** Rooms it was heard in. */
    val zones: Set<String> = emptySet(),
) {
    val khz: String get() = String.format(Locale.US, "%.1f", hz / 1000.0)

    /** What usually makes a sound like this. Never an identification. */
    fun usual(): String = when {
        wide -> "Broad ultrasonic noise. Some microphone jammers do this, and so do ultrasonic cleaners and leaking air lines."
        hz < 18_000 -> "At the top of human hearing. Usually a power supply, screen or light."
        hz <= 20_500 -> "In the 18 to 20 kHz band used by ultrasonic beacons in shops, TV adverts and phone apps. Power supplies and screens can also be here."
        else -> "Motion sensors, distance sensors and pest repellers work up here, and some power supplies whine here."
    }
}

enum class SoundVersus { NONE, NEW, STRONGER, SAME }

data class ComparedTone(val tone: Tone, val versus: SoundVersus)

/** A tone in one short stretch of sound. */
data class SoundPeak(val hz: Int, val db: Float, val overDb: Float, val wide: Boolean = false)

/** What the microphone picked up above hearing in one sweep. Holds frequencies and levels only, never sound. */
@Serializable
data class SoundResults(
    val raw: List<Tone> = emptyList(),
    val baseline: List<Tone>? = null,
    val seconds: Float = 0f,
    val baselineSeconds: Float = 0f,
    val mic: String = "",
    val baselineMic: String = "",
    /** Highest frequency the microphone seemed to pick up. 0 when not worked out. */
    val topHz: Int = 0,
    val baselineTopHz: Int = 0,
    val lastAt: Long = 0L,
) {
    val used: Boolean get() = seconds > 0f

    /** Results dropped. The baseline stays for the next room. */
    fun cleared() = SoundResults(baseline = baseline, baselineSeconds = baselineSeconds, baselineMic = baselineMic, baselineTopHz = baselineTopHz)

    /** Adds [sec] seconds of listening. [outside] adds to the baseline instead of the room. */
    fun heard(peaks: List<SoundPeak>, now: Long, sec: Float, mic: String, topHz: Int, outside: Boolean = false, zone: String = ""): SoundResults =
        if (outside) copy(baseline = merge(baseline.orEmpty(), peaks, now, sec, ""), baselineSeconds = baselineSeconds + sec, baselineMic = mic, baselineTopHz = topHz, lastAt = now)
        else copy(raw = merge(raw, peaks, now, sec, zone), seconds = seconds + sec, mic = mic, topHz = topHz, lastAt = now)

    /** What was heard so far becomes the outside reference. */
    fun asBaseline() = SoundResults(baseline = raw, baselineSeconds = seconds, baselineMic = mic, baselineTopHz = topHz)

    fun compared(): List<ComparedTone> = raw.map { t ->
        val base = baseline
        val match = base?.filter { it.wide == t.wide && abs(it.hz - t.hz) <= tol(t.wide) }?.maxByOrNull { it.db }
        ComparedTone(
            t,
            when {
                base == null -> SoundVersus.NONE
                // The reference microphone could not have heard it, so its silence says nothing.
                match == null -> if (t.hz <= baselineTopHz) SoundVersus.NEW else SoundVersus.NONE
                // Two microphones do not read the same level for the same sound.
                mic == baselineMic && t.db - match.db >= STRONGER_DB -> SoundVersus.STRONGER
                else -> SoundVersus.SAME
            },
        )
    }.sortedWith(compareBy<ComparedTone> { it.versus == SoundVersus.SAME }.thenByDescending { it.tone.overDb })

    /** Says how far the microphone reached. Silence above that is not a finding. */
    fun reach(): String = when {
        topHz <= 0 -> "Its upper limit could not be worked out."
        topHz < Ultrasound.LOW_HZ + 1_000 -> "It appears to stop near ${kHz(topHz)} kHz, so it cannot check for ultrasound."
        else -> "It appears to pick up sound to about ${kHz(topHz)} kHz. Anything higher would not be heard."
    }

    /** Text for the phone report. */
    fun reportText(): String = buildString {
        append("Microphone: ").append(mic.ifBlank { "built in" }).append(". ").append(reach()).append('\n')
        append("Listened for ").append(duration(seconds)).append(". ")
        append(if (baseline == null) "No outside reference was taken, so a sound may come from outside." else "Compared with ${duration(baselineSeconds)} of listening outside.").append('\n')
        if (raw.isEmpty()) append("No ultrasonic sound stood out from the noise.\n")
        for ((t, v) in compared()) {
            append("\u2022 ").append(t.khz).append(" kHz").append(if (t.wide) " (broad)" else "").append(", ")
            append(t.overDb.roundToInt()).append(" dB over noise, heard for ").append(duration(t.heardSec))
            append(versusText(v)?.let { ", $it" }.orEmpty()).append(". ").append(t.usual()).append('\n')
        }
        append(LIMITS)
    }

    fun csv(): String = buildString {
        append("khz,broad,over_noise_db,level_dbfs,heard_s,first_seen,last_seen,versus_outside,rooms\n")
        for ((t, v) in compared()) {
            val rooms = t.zones.joinToString("; ").let { if (it.firstOrNull() in listOf('=', '+', '-', '@')) "'$it" else it }.replace("\"", "\"\"")
            append(t.khz).append(',').append(t.wide).append(',').append(t.overDb.roundToInt()).append(',').append(t.db.roundToInt()).append(',')
            append(t.heardSec.roundToInt()).append(',').append(Instant.ofEpochMilli(t.firstSeen)).append(',').append(Instant.ofEpochMilli(t.lastSeen)).append(',')
            append(v.name.lowercase()).append(",\"").append(rooms).append("\"\n")
        }
    }

    companion object {
        private const val STRONGER_DB = 6f
        const val LIMITS = "Only frequencies and levels were kept. No sound was recorded. A microphone check hears sound only: it cannot find recorders, " +
            "or transmitters that use radio, wires or light. Ultrasound fades fast and is blocked by walls, furniture and hands."

        private fun tol(wide: Boolean) = if (wide) 1_500 else 150

        fun kHz(hz: Int): String = String.format(Locale.US, "%.0f", hz / 1000.0)

        fun duration(sec: Float): String = sec.roundToInt().coerceAtLeast(1).let { if (it < 120) "$it seconds" else "${it / 60} minutes" }.let { if (it == "1 seconds") "1 second" else it }

        fun versusText(v: SoundVersus): String? = when (v) {
            SoundVersus.NEW -> "not heard outside"
            SoundVersus.STRONGER -> "stronger than outside"
            SoundVersus.SAME -> "also heard outside"
            SoundVersus.NONE -> null
        }

        private fun merge(old: List<Tone>, peaks: List<SoundPeak>, now: Long, sec: Float, zone: String): List<Tone> {
            if (peaks.isEmpty()) return old
            val out = old.toMutableList()
            val rooms = if (zone.isBlank()) emptySet() else setOf(zone)
            for (p in peaks) {
                val i = out.indices.filter { out[it].wide == p.wide && abs(out[it].hz - p.hz) <= tol(p.wide) }.minByOrNull { abs(out[it].hz - p.hz) }
                if (i == null) {
                    if (out.size < MAX_TONES) out += Tone(p.hz, p.db, p.overDb, sec, now, now, p.wide, rooms)
                } else {
                    val t = out[i]
                    // Two peaks of one tone in the same moment count once.
                    val more = if (t.lastSeen == now) 0f else sec
                    out[i] = t.copy(db = maxOf(t.db, p.db), overDb = maxOf(t.overDb, p.overDb), heardSec = t.heardSec + more, lastSeen = now, zones = t.zones + rooms)
                }
            }
            return out
        }

        private const val MAX_TONES = 300
    }
}
