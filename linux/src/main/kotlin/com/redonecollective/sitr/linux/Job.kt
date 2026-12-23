package com.redonecollective.sitr.linux

import com.redonecollective.sitr.domain.SitFile
import com.redonecollective.sitr.domain.project.SweepSource
import com.redonecollective.sitr.domain.sdr.SdrResults
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Where the operator is capturing: outside for reference, or in the room under test. */
@Serializable
enum class Phase { BASELINE, ROOM }

@Serializable
enum class Resolution(val label: String) {
    OPEN("Not yet resolved"),
    CLEARED("Located and identified on site: non-malicious"),
    EXPECTED("Known device, expected here"),
    NOT_FOUND("Not located"),
    THREAT("Located: suspected surveillance device");

    /** Nothing left to do on site. */
    val settled: Boolean get() = this == CLEARED || this == EXPECTED
}

@Serializable
data class Mark(
    val resolution: Resolution = Resolution.OPEN,
    val note: String = "",
    /** When it was made. 0 on marks from before projects, which count as made at the end of their sweep. */
    val at: Long = 0,
)

/** Strongest signal in each phase. Null where it was not heard. */
@Serializable
data class Levels(val baseline: Int? = null, val room: Int? = null) {
    val max: Int? get() = listOfNotNull(baseline, room).maxOrNull()

    fun with(phase: Phase, rssi: Int?): Levels = when {
        rssi == null -> this
        phase == Phase.BASELINE -> copy(baseline = maxOf(baseline ?: rssi, rssi))
        else -> copy(room = maxOf(room ?: rssi, rssi))
    }
}

@Serializable
data class Sample(val at: Long, val rssi: Int)

@Serializable
data class ApRecord(
    val bssid: String,
    val ssid: String = "",
    /** The beacon carries no name. [ssid] may still hold one learned from another frame. */
    val hidden: Boolean = false,
    val channel: Int = 0,
    val freqMhz: Int = 0,
    val security: String = "",
    val vendor: String? = null,
    val random: Boolean = false,
    val adhoc: Boolean = false,
    val signatures: List<String> = emptyList(),
    val levels: Levels = Levels(),
    val rssi: Int? = null,
    val firstSeen: Long = 0,
    val lastSeen: Long = 0,
    val beacons: Int = 0,
    val history: List<Sample> = emptyList(),
    val phases: Set<Phase> = emptySet(),
    val zones: Set<String> = emptySet(),
    /** The phone that heard it marked it for extra attention. */
    val phoneFlag: Boolean = false,
)

@Serializable
data class StationRecord(
    val mac: String,
    val vendor: String? = null,
    val random: Boolean = false,
    /** Access point it last exchanged data with. */
    val bssid: String? = null,
    /** Frames with each access point. */
    val links: Map<String, Int> = emptyMap(),
    /** Networks it asked for by name, with counts. */
    val probes: Map<String, Int> = emptyMap(),
    /** Requests that named no network. */
    val wildcards: Int = 0,
    val signatures: List<String> = emptyList(),
    val levels: Levels = Levels(),
    val rssi: Int? = null,
    val freqMhz: Int = 0,
    val firstSeen: Long = 0,
    val lastSeen: Long = 0,
    val frames: Int = 0,
    val history: List<Sample> = emptyList(),
    val phases: Set<Phase> = emptySet(),
    val zones: Set<String> = emptySet(),
)

@Serializable
data class BleRecord(
    val mac: String,
    val name: String = "",
    val vendor: String? = null,
    val random: Boolean = false,
    /** Plain-language type, from the shared SITR decoder. */
    val type: String = "",
    val signatures: List<String> = emptyList(),
    /** Apple Find My state: true when away from its owner, false when near, null when not Find My. */
    val separated: Boolean? = null,
    val levels: Levels = Levels(),
    val rssi: Int? = null,
    val firstSeen: Long = 0,
    val lastSeen: Long = 0,
    val adverts: Int = 0,
    val history: List<Sample> = emptyList(),
    val phases: Set<Phase> = emptySet(),
    val zones: Set<String> = emptySet(),
    /** The phone that heard it marked it for extra attention. */
    val phoneFlag: Boolean = false,
)

@Serializable
data class CaptureSpan(
    val phase: Phase,
    val zone: String,
    val start: Long,
    val end: Long,
    val wifi: Boolean = false,
    val bt: Boolean = false,
    val sdr: String = "",
    /** Taken with a phone, which hears access points but not the devices using them. */
    val phone: Boolean = false,
)

/** What the operator did by hand. Drives the scope disclaimer. */
@Serializable
data class Scope(
    val wholeSite: Boolean = false,
    val nljd: Boolean = false,
    val physical: Boolean = false,
    val thermal: Boolean = false,
    val wired: Boolean = false,
    val vehicle: Boolean = false,
    val phonesOff: Boolean = false,
)

@Serializable
data class Job(
    val id: String,
    val title: String,
    val operator: String = "",
    val createdAt: Long,
    /** Names of the client's own networks. */
    val clientNetworks: List<String> = emptyList(),
    val zone: String = "",
    val notes: String = "",
    val scope: Scope = Scope(),
    val marks: Map<String, Mark> = emptyMap(),
    val captures: List<CaptureSpan> = emptyList(),
    val aps: Map<String, ApRecord> = emptyMap(),
    val stations: Map<String, StationRecord> = emptyMap(),
    val ble: Map<String, BleRecord> = emptyMap(),
    val sdr: SdrResults = SdrResults(),
    /** Scans of the client's network, one per network. */
    val lan: List<LanScan> = emptyList(),
    /** Made-up signals from the built-in demo. Marked on every page of a report. */
    val demo: Boolean = false,
    /** The same on every device this sweep is copied to. Blank until it first joins a project or leaves this laptop. */
    val uid: String = "",
    val source: SweepSource = SweepSource.LAPTOP,
) {
    /** When it was taken, which for a sweep from another device is not when it arrived here. */
    val start: Long get() = captures.minOfOrNull { it.start } ?: createdAt
    val end: Long get() = captures.maxOfOrNull { it.end } ?: createdAt
    val roomNames: List<String> get() = captures.filter { it.phase == Phase.ROOM }.map { it.zone.trim() }.filter { it.isNotEmpty() }.distinct()
    val roomDone: Boolean get() = captures.any { it.phase == Phase.ROOM }

    /** This laptop's own addresses, which show up on the air while it scans a network. */
    val ownMacs: Set<String> get() = lan.map { it.ownMac }.filter { it.isNotEmpty() }.toSet()

    fun isClient(ap: ApRecord): Boolean = ap.ssid.isNotBlank() && clientNetworks.any { it.equals(ap.ssid, ignoreCase = false) }
}

/** Jobs on disk, readable only by this user. */
class JobStore(val root: File) {
    private val json = Json { ignoreUnknownKeys = true }

    init {
        private(root)
        // Folders are named after clients, and their reports are in there too.
        private(File(root.absoluteFile.parentFile, "projects"))
    }

    fun dir(id: String): File {
        require(ID.matches(id)) { "bad job id" }
        return File(root, id)
    }

    fun create(title: String, now: Long, demo: Boolean = false): Job = Job(id = newId(now), title = title.ifBlank { "Survey" }, createdAt = now, demo = demo).also(::save)

    fun newId(now: Long): String {
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(now))
        var id = stamp
        var n = 2
        while (dir(id).exists()) id = "$stamp-${n++}"
        return id
    }

    fun save(job: Job) {
        val d = dir(job.id)
        private(d)
        val tmp = File(d, "job.json.tmp")
        tmp.writeText(json.encodeToString(job))
        Files.move(tmp.toPath(), File(d, "job.json").toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    fun load(id: String): Job? =
        File(dir(id), "job.json").takeIf { it.isFile }?.let { f -> runCatching { json.decodeFromString<Job>(f.readText()) }.getOrNull() }

    fun list(): List<Job> = root.listFiles { f -> f.isDirectory && ID.matches(f.name) }.orEmpty()
        .mapNotNull { load(it.name) }.sortedByDescending { it.createdAt }

    fun exists(id: String): Boolean = ID.matches(id) && File(dir(id), "job.json").isFile

    /** The phone's own file for a sweep that came from one, so passing the sweep on loses nothing. */
    fun phone(id: String): SitFile? = File(dir(id), "phone.json").takeIf { it.isFile }?.let { f -> runCatching { json.decodeFromString<SitFile>(f.readText()) }.getOrNull() }

    fun savePhone(id: String, sit: SitFile) {
        private(dir(id))
        File(dir(id), "phone.json").writeText(json.encodeToString(sit))
    }

    fun text(job: Job): String = json.encodeToString(job)
    fun parse(text: String): Job = json.decodeFromString(text)

    fun delete(id: String) {
        dir(id).deleteRecursively()
    }

    private fun private(d: File) {
        d.mkdirs()
        runCatching { Files.setPosixFilePermissions(d.toPath(), PosixFilePermissions.fromString("rwx------")) }
    }

    private companion object {
        val ID = Regex("[0-9]{8}-[0-9]{6}(-[0-9]+)?")
    }
}
