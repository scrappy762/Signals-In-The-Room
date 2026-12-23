package com.redonecollective.sitr.domain.project

import com.redonecollective.sitr.domain.RadioKind
import com.redonecollective.sitr.domain.Rssi
import com.redonecollective.sitr.domain.SitFile
import com.redonecollective.sitr.domain.SitRadio
import com.redonecollective.sitr.domain.sdr.SdrResults
import kotlinx.serialization.Serializable

/** A folder of sweeps, usually one client or site. The sweeps stay where they were saved. This only names them. */
@Serializable
data class Project(
    /** The same on every device, so a project sent back and forth stays one project. */
    val id: String,
    val name: String,
    val createdAt: Long,
    /** Sweeps in it, by the name this device saves them under. */
    val sweeps: List<String> = emptyList(),
    /** Rooms the operator typed in for sweeps, which is how visits to one room are matched up. */
    val rooms: Map<String, String> = emptyMap(),
) {
    companion object {
        const val NAME_MAX = 80
        const val ROOM_MAX = 60

        fun clip(raw: String, max: Int = NAME_MAX): String = raw.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim().take(max)
    }
}

/** A Wi-Fi device that is not an access point. Only the laptop hears these. */
@Serializable
data class HeardClient(
    val mac: String,
    val random: Boolean = false,
    val level: Int? = null,
    val firstSeen: Long = 0,
    val lastSeen: Long = 0,
    /** Network it was connected to. Empty when it was connected to none, or to a hidden one. */
    val network: String = "",
    /** Networks it asked for. */
    val asks: List<String> = emptyList(),
    val flag: Boolean = false,
)

/** What a sweep carries besides the phone's own sweep file. */
@Serializable
data class SweepExtra(
    /** PHONE or LAPTOP. Levels from the two cannot be compared. */
    val source: SweepSource = SweepSource.PHONE,
    val operator: String = "",
    val room: String = "",
    val clients: List<HeardClient> = emptyList(),
    val clientNetworks: List<String> = emptyList(),
    /** What the operator typed about the whole sweep. The phone has notes on radios only. */
    val notes: String = "",
)

@Serializable
enum class SweepSource(val label: String) { PHONE("Phone"), LAPTOP("Laptop") }

enum class HeardKind(val label: String) { AP("Access point"), CLIENT("Wi-Fi device"), BLE("Bluetooth") }

/** One device in one sweep. */
data class Heard(
    val kind: HeardKind,
    val mac: String,
    val name: String = "",
    val maker: String = "",
    /** Strongest signal, or null when it was not measured. */
    val level: Int? = null,
    /** The address changes, so the device cannot be followed from one sweep to the next. */
    val random: Boolean = false,
    /** Worth a closer look, and not cleared by the operator. */
    val flag: Boolean = false,
    /** The operator found it to be known or harmless. */
    val cleared: Boolean = false,
) {
    val key: String get() = "$kind:$mac"
    val title: String get() = name.ifBlank { maker.ifBlank { "Unnamed" } }
}

/** One sweep, as the comparison and the project report see it. Both apps build these from their own files. */
data class SweepView(
    val id: String,
    val name: String,
    /** Where it was taken. Blank when nobody said. */
    val room: String,
    val start: Long,
    val end: Long,
    val source: SweepSource,
    val operator: String = "",
    /** Taken outside as the reference, not in a room. */
    val outside: Boolean = false,
    val kinds: Set<HeardKind> = emptySet(),
    val heard: List<Heard> = emptyList(),
    val sdr: SdrResults = SdrResults(),
) {
    val byKey: Map<String, Heard> by lazy { heard.associateBy { it.key } }
}

/** Reads the phone's sweep files. Shared, because the laptop opens them too. */
object PhoneSweep {
    private const val BASELINE = "Baseline"
    private val PREFIXES = listOf("Static sweep", "Mobile survey")
    private val STAMP = Regex("\\d{1,2} \\S+ \\d{1,2}:\\d{2}")

    fun isBaseline(name: String): Boolean = name.startsWith(BASELINE, ignoreCase = true)

    /** A name the operator typed is taken for the room. One the app made up says nothing about where it was. */
    fun roomOf(name: String): String {
        val own = PREFIXES.fold(name.trim()) { s, p -> if (s.startsWith(p, ignoreCase = true)) s.drop(p.length).trimStart(' ', '\u00b7') else s }
        return if (isBaseline(own) || STAMP.matches(own)) "" else own
    }

    /** Strongest level heard, or null. Android reports 0 and 127 when it has none. */
    fun level(r: SitRadio): Int? = listOf(r.rssiMax, r.rssi).filter { Rssi.measured(it) && it < 0 }.maxOrNull()

    fun view(file: SitFile, extra: SweepExtra, sdr: SdrResults, room: String, maker: (SitRadio) -> String, settled: Set<String> = emptySet()): SweepView {
        val cleared = file.friendly + settled
        val radios = file.radios.map { r ->
            val known = r.key in cleared
            Heard(
                kind = if (r.kind == RadioKind.WIFI) HeardKind.AP else HeardKind.BLE,
                mac = r.mac, name = r.name, maker = maker(r), level = level(r),
                random = r.kind == RadioKind.BLE && r.randomized, flag = r.extraAttention && !known, cleared = known,
            )
        }
        val clients = extra.clients.map { Heard(HeardKind.CLIENT, it.mac, level = it.level, random = it.random, flag = it.flag) }
        return SweepView(
            id = file.summary.id, name = file.summary.name, room = room, start = file.summary.startAt, end = file.summary.endAt ?: file.summary.startAt,
            source = extra.source, operator = extra.operator, outside = isBaseline(file.summary.name),
            kinds = buildSet {
                // A phone always listens for both. A laptop may have had one of them off.
                if (extra.source == SweepSource.PHONE || radios.any { it.kind == HeardKind.AP }) add(HeardKind.AP)
                if (extra.source == SweepSource.PHONE || radios.any { it.kind == HeardKind.BLE }) add(HeardKind.BLE)
                if (extra.source == SweepSource.LAPTOP && (clients.isNotEmpty() || HeardKind.AP in this)) add(HeardKind.CLIENT)
            },
            heard = radios + clients, sdr = sdr,
        )
    }
}
