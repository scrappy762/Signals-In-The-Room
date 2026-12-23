package com.redonecollective.sitr.linux

import com.redonecollective.sitr.domain.SignatureClass
import com.redonecollective.sitr.domain.sdr.SdrResults
import com.redonecollective.sitr.domain.sdr.SdrSweep
import com.redonecollective.sitr.domain.sound.SoundVersus
import java.util.Locale
import kotlin.math.abs

enum class Priority(val label: String) { HIGH("High"), MEDIUM("Medium"), LOW("Low") }

/** Something the operator should walk over to and identify. [key] ties it to the operator's mark. */
data class Lead(
    val key: String,
    val source: String,
    val identifier: String,
    val vendor: String,
    val signal: String,
    val why: String,
    val priority: Priority,
    /** Devices behind this lead, for drawing them in red. */
    val macs: Set<String> = emptySet(),
    /** Strongest frequency behind an RF lead, for locating it. */
    val rfHz: Long = 0,
)

/** Picks out what deserves a closer look. A lead is a reason to check, never an identification. */
object Screening {
    fun leads(job: Job): List<Lead> =
        (ble(job) + accessPoints(job) + stations(job) + rf(job) + sound(job)).let { it + lan(job, it) }.sortedWith(compareBy({ it.priority }, { it.source }, { it.key }))

    // ---------- Bluetooth ----------

    private fun ble(job: Job): List<Lead> = job.ble.values.mapNotNull { d ->
        val max = d.levels.max ?: return@mapNotNull null
        val fleets = d.signatures.mapNotNull(Survey::fleet)
        val kinds = fleets.map { it.kind }.toSet()
        val name = fleets.firstOrNull { it.kind in WATCHED }?.name ?: d.type
        var (priority, why) = when {
            d.separated == true ->
                by(max, -75, -90) to "Apple Find My tracker reporting that it is away from its owner."
            d.separated == false -> Priority.LOW to "Apple Find My accessory near its owner's phone. Usually carried by someone on site."
            SignatureClass.FINDER in kinds -> by(max, -75, -90) to "Matches a tracker signature ($name)."
            SignatureClass.SURVEILLANCE in kinds -> by(max, -80, -95) to "Matches a surveillance equipment signature ($name)."
            SignatureClass.HACKING in kinds -> by(max, -80, -95) to "Matches a security testing or attack tool signature ($name)."
            SignatureClass.CAMERA in kinds -> lower(by(max, -60, -85)) to "Matches a camera signature ($name)."
            SignatureClass.GLASSES in kinds || SignatureClass.BODYWORN in kinds ->
                lower(by(max, -70, -88)) to "Wearable that can record ($name)."
            SignatureClass.DRONE in kinds -> lower(by(max, -70, -90)) to "Matches a drone signature ($name)."
            SignatureClass.MESH in kinds -> lower(by(max, -75, -90)) to "Long-range data radio ($name). Can carry data off site without Wi-Fi."
            SignatureClass.BEACON in kinds -> (if (max >= -60) Priority.MEDIUM else Priority.LOW) to "Fixed beacon ($name). Find the device it is built into."
            d.phoneFlag -> Priority.MEDIUM to PHONE
            else -> return@mapNotNull null
        }
        val note = outside(d.levels) { priority = it(priority) }
        Lead("BLE:${d.mac}", "Bluetooth", idOf(d.mac, d.name), d.vendor.orEmpty(), dbm(d.levels), why + note, priority, setOf(d.mac))
    }

    // ---------- Wi-Fi ----------

    private fun accessPoints(job: Job): List<Lead> = job.aps.values.mapNotNull { ap ->
        if (job.isClient(ap)) return@mapNotNull null
        val max = ap.levels.max ?: return@mapNotNull null
        val twin = job.clientNetworks.firstOrNull { it.isNotBlank() && it != ap.ssid && it.trim().equals(ap.ssid.trim(), ignoreCase = true) }
        val sameBox = job.aps.values.any { it.bssid != ap.bssid && it.ssid.isNotEmpty() && sameHardware(it.bssid, ap.bssid) }
        var (priority, why) = signature(ap.signatures, max) ?: when {
            twin != null -> by(max, -80, -127) to "Network name is a near copy of the client network \"$twin\"."
            ap.adhoc -> by(max, -60, -80).let(::lower) to "Peer-to-peer (ad hoc) network rather than a normal access point."
            module(ap.vendor) -> lower(by(max, -65, -82)) to "Access point run by a bare Wi-Fi module (${ap.vendor}). Used in many gadgets, and in home-made cameras and bugs."
            ap.ssid.isEmpty() && !sameBox && max >= -65 -> Priority.MEDIUM to "Strong network that hides its name and does not match any other equipment heard."
            ap.phoneFlag -> Priority.MEDIUM to PHONE
            else -> return@mapNotNull null
        }
        val note = outside(ap.levels) { priority = it(priority) }
        Lead("AP:${ap.bssid}", "Wi-Fi", idOf(ap.bssid, ap.ssid.ifEmpty { "hidden network" }), ap.vendor.orEmpty(), dbm(ap.levels), why + note, priority, setOf(ap.bssid))
    } + imposters(job)

    /** The client's network name coming from equipment with different security than the rest. */
    private fun imposters(job: Job): List<Lead> = job.aps.values.filter { job.isClient(it) && it.security.isNotEmpty() }.groupBy { it.ssid }.flatMap { (ssid, rows) ->
        if (rows.none { it.security != "Open" }) return@flatMap emptyList()
        rows.filter { it.security == "Open" }.map { ap ->
            Lead(
                "AP:${ap.bssid}", "Wi-Fi", idOf(ap.bssid, ssid), ap.vendor.orEmpty(), dbm(ap.levels),
                "Uses the client network name \"$ssid\" with no password while the client's other access points require one. This is how an impostor access point looks.",
                Priority.HIGH, setOf(ap.bssid),
            )
        }
    }

    private fun stations(job: Job): List<Lead> {
        val out = ArrayList<Lead>()
        val passing = ArrayList<StationRecord>()
        for (s in job.stations.values) {
            if (s.mac in job.ownMacs) continue
            val max = s.levels.max
            val ap = s.bssid?.let { job.aps[it] }
            val client = ap != null && job.isClient(ap)
            // A device on somebody else's network and barely heard is next door.
            if (ap != null && !client && (max ?: -100) < -75) continue
            val level = max ?: -90
            val where = when {
                client -> " It is connected to the client network \"${ap!!.ssid}\"."
                ap != null -> " It is connected to ${if (ap.ssid.isEmpty()) "a hidden network" else "\"${ap.ssid}\""}, which is not a client network."
                s.probes.isNotEmpty() -> " It is not connected and is looking for ${s.probes.keys.take(4).joinToString { "\"$it\"" }}."
                else -> " It was not connected to any network."
            }
            var (priority, why) = signature(s.signatures, level) ?: when {
                module(s.vendor) -> lower(by(level, -65, -82)) to "Device built on a bare Wi-Fi module (${s.vendor}). Used in many gadgets, and in home-made cameras and bugs."
                ap == null && !s.random && s.probes.keys.any { it in job.clientNetworks } ->
                    (if (level >= -65) Priority.MEDIUM else Priority.LOW) to "Knows the client network but never connected during the capture."
                ap == null && s.random && level >= -40 -> {
                    passing += s
                    continue
                }
                s.vendor == null && !s.random && level >= -65 -> Priority.MEDIUM to "Maker could not be identified from its address."
                else -> continue
            }
            val note = outside(s.levels) { priority = it(priority) }
            out += Lead("STA:${s.mac}", "Wi-Fi", s.mac, s.vendor.orEmpty(), dbm(s.levels), why + where + note, priority, setOf(s.mac))
        }
        if (passing.isNotEmpty()) {
            val shown = passing.sortedByDescending { it.levels.max }
            out += Lead(
                "STA:randomized", "Wi-Fi", shown.take(5).joinToString { it.mac } + if (shown.size > 5) " and ${shown.size - 5} more" else "",
                "Randomized", listOf(shown.last(), shown.first()).mapNotNull { it.levels.max }.distinct().joinToString(" to "),
                "Very close devices using changing addresses and not connected. Normal for phones carried by people on site.", Priority.LOW,
                shown.map { it.mac }.toSet(),
            )
        }
        return out
    }

    private fun signature(ids: List<String>, max: Int): Pair<Priority, String>? {
        val f = ids.mapNotNull(Survey::fleet).filter { it.kind in WATCHED_WIFI }.minByOrNull { WATCHED_WIFI.indexOf(it.kind) } ?: return null
        return when (f.kind) {
            SignatureClass.SURVEILLANCE -> by(max, -80, -95) to "Matches a surveillance equipment signature (${f.name})."
            SignatureClass.HACKING -> by(max, -80, -95) to "Matches a security testing or attack tool signature (${f.name})."
            SignatureClass.CAMERA -> lower(by(max, -65, -88)) to "Matches a camera signature (${f.name})."
            SignatureClass.DRONE -> lower(by(max, -70, -90)) to "Matches a drone signature (${f.name})."
            else -> lower(by(max, -70, -88)) to "Matches ${f.name}, which can record or relay."
        }
    }

    // ---------- the client's network ----------

    private fun lan(job: Job, others: List<Lead>): List<Lead> {
        val flagged = others.filter { it.priority != Priority.LOW }.flatMap { it.macs }.toSet()
        return job.lan.flatMap { it.hosts }.mapNotNull { h ->
            val (priority, why) = when {
                h.camera -> (if (h.score >= 60) Priority.HIGH else Priority.MEDIUM) to h.reasons.joinToString("; ") + ". On the client's network."
                h.gateway || h.mac in flagged || !module(h.vendor) -> return@mapNotNull null
                else -> Priority.MEDIUM to "Device built on a bare Wi-Fi module (${h.vendor}). Used in many gadgets, and in home-made cameras and bugs. On the client's network."
            }
            val key = h.mac.ifEmpty { h.ip }
            Lead("LAN:$key", "Network", idOf(listOf(h.ip, h.mac).filter { it.isNotEmpty() }.joinToString(" "), h.name), if (h.random) "Randomized" else h.vendor.orEmpty(), "n/a", why, priority, setOf(h.mac).filter { it.isNotEmpty() }.toSet())
        }.distinctBy { it.key }
    }

    // ---------- RF ----------

    private fun rf(job: Job): List<Lead> = SdrResults.RECEIVERS.flatMap { r ->
        val got = job.sdr.of(r)
        val minHits = if (got.sweeps >= 2) 2 else 1
        val spur = SdrResults.cfgFor(r).spurHz
        val rows = job.sdr.compared(r).filter { it.hits >= minHits }.map { it to SdrSweep.classify(it, spur) }
            .filter { SdrSweep.isPriority(it.second) && it.first.versus != SdrSweep.Versus.SAME }
        // Neighbouring peaks in one band for one reason are one thing to go and find.
        rows.groupBy { SdrSweep.shortBand(it.second) to SdrSweep.shortWhy(it.second) }.map { (k, group) ->
            val sorted = group.sortedBy { it.first.hz }
            val best = group.maxBy { it.second.score }
            val lo = sorted.first().first
            val hi = sorted.last().first
            val high = group.any { (d, v) -> d.versus == SdrSweep.Versus.NEW && v.score >= 75 || v.jammer }
            val versus = when {
                got.baseline == null -> " No outside reference was taken, so it may come from outside."
                group.any { it.first.versus == SdrSweep.Versus.NEW } -> " Not heard in the outside reference."
                else -> " Stronger than in the outside reference."
            }
            Lead(
                key = "RF:${r.name}:${k.first}:${k.second}",
                source = "RF",
                identifier = if (group.size == 1) "${lo.mhz} MHz" else "${lo.mhz}\u2013${hi.mhz} MHz (${group.size} peaks)",
                vendor = "",
                signal = String.format(Locale.US, "%.0f dB over noise", best.first.snrDb),
                why = best.second.notes().replaceFirstChar { it.uppercase() } + "." + versus,
                priority = if (high) Priority.HIGH else Priority.MEDIUM,
                rfHz = best.first.hz,
            )
        }
    }

    // ---------- sound above hearing ----------

    private fun sound(job: Job): List<Lead> {
        val rows = job.sdr.sound.compared().filter { it.versus != SoundVersus.SAME && it.tone.heardSec >= SOUND_SEC }
        fun versus(v: SoundVersus) = when (v) {
            SoundVersus.NEW -> " Not heard outside."
            SoundVersus.STRONGER -> " Stronger than outside."
            else -> if (job.sdr.sound.baseline == null) " No outside reference was taken, so it may come from outside." else " The outside microphone could not have heard this high."
        }
        // Something that sweeps up and down leaves tones all over, and is one thing to find.
        if (rows.size > SOUND_MANY) {
            val best = rows.maxBy { it.tone.overDb }
            return listOf(Lead("SOUND:many", "Ultrasound", "${rows.minOf { it.tone.hz } / 1000}\u2013${(rows.maxOf { it.tone.hz } + 999) / 1000} kHz (${rows.size} tones)", "", over(best.tone.overDb), "Many tones at once, or one that keeps moving, as pest repellers do. Strongest at ${best.tone.khz} kHz." + versus(best.versus), Priority.MEDIUM))
        }
        return rows.map { (t, v) -> Lead("SOUND:${t.hz}", "Ultrasound", "${t.khz} kHz" + if (t.wide) " (broad)" else "", "", over(t.overDb), t.usual() + versus(v), if (t.hz < 18_000) Priority.LOW else Priority.MEDIUM) }
    }

    private const val SOUND_SEC = 2f
    private const val SOUND_MANY = 8
    private fun over(db: Float) = String.format(Locale.US, "%.0f dB over noise", db)

    // ---------- shared ----------

    private const val PHONE = "Marked for extra attention by the phone that heard it."

    private val WATCHED = setOf(
        SignatureClass.FINDER, SignatureClass.SURVEILLANCE, SignatureClass.HACKING, SignatureClass.CAMERA, SignatureClass.GLASSES,
        SignatureClass.BODYWORN, SignatureClass.DRONE, SignatureClass.MESH, SignatureClass.BEACON,
    )
    private val WATCHED_WIFI = listOf(
        SignatureClass.SURVEILLANCE, SignatureClass.HACKING, SignatureClass.CAMERA, SignatureClass.DRONE, SignatureClass.GLASSES, SignatureClass.BODYWORN,
    )

    private val MODULES = listOf(
        "espressif", "tuya", "globalscale", "ai-thinker", "ai thinker", "hi-flying", "beken", "bouffalo", "raspberry", "realtek", "quectel", "particle", "winner micro", "shenzhen",
    )

    fun module(vendor: String?): Boolean = vendor != null && MODULES.any { vendor.contains(it, ignoreCase = true) }

    /** Several networks from one box share all but the ends of the address. */
    fun sameHardware(a: String, b: String): Boolean = a.substring(3, 15) == b.substring(3, 15) && abs(last(a) - last(b)) < 32

    private fun last(mac: String) = mac.takeLast(2).toInt(16)

    private fun by(max: Int, high: Int, medium: Int) = if (max >= high) Priority.HIGH else if (max >= medium) Priority.MEDIUM else Priority.LOW
    private fun lower(p: Priority) = if (p == Priority.HIGH) Priority.MEDIUM else Priority.LOW
    private fun raise(p: Priority) = if (p == Priority.LOW) Priority.MEDIUM else Priority.HIGH

    /** What the outside reference says about this device, adjusting its priority to match. */
    private fun outside(l: Levels, adjust: ((Priority) -> Priority) -> Unit): String {
        val out = l.baseline ?: return ""
        val room = l.room ?: run {
            adjust(::lower)
            return " Heard only in the outside reference."
        }
        return when {
            room - out >= 10 -> {
                adjust(::raise)
                " Much stronger inside ($room dBm) than outside ($out dBm)."
            }
            out >= room -> {
                adjust(::lower)
                " As strong outside ($out dBm) as inside, so the source is probably outside."
            }
            else -> ""
        }
    }

    private fun idOf(mac: String, name: String) = if (name.isBlank()) mac else "$mac ($name)"
    private fun dbm(l: Levels) = l.max?.toString() ?: "n/a"
}
