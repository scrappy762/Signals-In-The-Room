package com.redonecollective.sitr.linux

import com.redonecollective.sitr.domain.project.Project
import com.redonecollective.sitr.domain.project.ProjectFile
import com.redonecollective.sitr.domain.project.SweepSource
import com.redonecollective.sitr.domain.project.SweepView
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * All sweeps of a project read as one survey. Each sweep is screened by itself first, against its own outside
 * reference, so a device that was loud outside on one visit cannot excuse one that was loud inside on another.
 */
class Combined(val project: Project, jobs: List<Job>, private val zone: ZoneId = ZoneId.systemDefault()) {
    class Part(val job: Job, val room: String, val leads: List<Lead>, val view: SweepView)

    val parts: List<Part>
    val leads: List<Lead>
    /** Every device from every sweep, with marks that belong to [leads]. */
    val job: Job

    /** Where each lead came from: the sweep and the lead's own name in it. */
    private val origins = HashMap<String, List<Pair<Part, Lead>>>()

    init {
        val networks = jobs.flatMap { it.clientNetworks }.distinct()
        val sorted = jobs.sortedBy { it.start }
        parts = sorted.map { j ->
            val ready = referenced(j, sorted).copy(clientNetworks = networks)
            val room = Exchange.room(j, project.rooms[j.id])
            val leads = Screening.leads(ready)
            Part(ready, room, leads, Exchange.view(ready, room, leads))
        }
        val byKey = LinkedHashMap<String, MutableList<Pair<Part, Lead>>>()
        for (p in parts) for (l in p.leads) byKey.getOrPut(if (sameThing(l)) l.key else "${p.job.id}|${l.key}") { ArrayList() } += p to l
        val marks = HashMap<String, Mark>()
        leads = byKey.map { (key, of) ->
            origins[key] = of
            marks[key] = mark(of)
            // The strongest reason counts. Among equals, the latest.
            val best = of.reversed().minBy { it.second.priority }.second
            best.copy(key = key, why = best.why + " " + if (of.size == 1) "Heard in ${label(of[0].first)}." else "Heard in ${of.size} sweeps: ${of.joinToString("; ") { label(it.first) }}.")
        }.sortedWith(compareBy({ it.priority }, { it.source }, { it.key }))
        job = merge(networks, marks)
    }

    fun label(p: Part): String = (if (p.view.outside) "outside" else p.room.ifEmpty { p.job.title }) + ", " + DateTimeFormatter.ofPattern("d MMM", Locale.US).withZone(zone).format(Instant.ofEpochMilli(p.job.start))

    /** Sweeps and marks to change when the operator settles a lead of the project. */
    fun targets(key: String): List<Pair<String, String>> = origins[key].orEmpty().map { (p, l) -> p.job.id to l.key }

    /**
     * An address is one device wherever it turns up. Leads named after a band or a sound are not: the next visit's
     * may have another source, so each sweep's has to be settled on its own.
     */
    private fun sameThing(l: Lead): Boolean = ProjectFile.isMac(l.key.substringAfter(':')) && l.key.substringBefore(':') in setOf("BLE", "AP", "STA", "LAN")

    private fun mark(of: List<Pair<Part, Lead>>): Mark {
        fun made(p: Part, m: Mark) = if (m.at > 0) m.at else p.job.end
        val said = of.mapNotNull { (p, l) -> p.job.marks[l.key]?.takeIf { it.resolution != Resolution.OPEN }?.let { Triple(p, l, it) } }
        val (p, l, m) = said.maxByOrNull { (p, _, m) -> made(p, m) } ?: return of.firstNotNullOfOrNull { (p, l) -> p.job.marks[l.key]?.takeIf { it.note.isNotBlank() } } ?: Mark()
        // Cleared once, and since then flagged for something worse: that is a new question.
        val worse = m.resolution.settled && of.any { (q, k) -> q.job.start > made(p, m) && k.priority < l.priority }
        return if (worse) Mark(Resolution.OPEN, "Settled earlier (${m.resolution.label.replaceFirstChar { it.lowercase() }}), but flagged higher since. ${m.note}".trim()) else m
    }

    /** A phone takes its outside reference as a sweep of its own. The nearest one within half a day belongs to a room sweep. */
    private fun referenced(j: Job, all: List<Job>): Job {
        if (j.source != SweepSource.PHONE || !j.roomDone || j.captures.any { it.phase == Phase.BASELINE }) return j
        val ref = all.filter { it.source == SweepSource.PHONE && it.captures.isNotEmpty() && !it.roomDone && abs(it.start - j.start) < HALF_DAY }.minByOrNull { abs(it.start - j.start) } ?: return j
        return j.copy(
            aps = j.aps.mapValues { (k, v) -> v.copy(levels = v.levels.copy(baseline = ref.aps[k]?.levels?.baseline)) },
            ble = j.ble.mapValues { (k, v) -> v.copy(levels = v.levels.copy(baseline = ref.ble[k]?.levels?.baseline)) },
        )
    }

    private fun merge(networks: List<String>, marks: Map<String, Mark>): Job {
        val jobs = parts.map { it.job }
        fun <T> fold(of: (Job) -> Map<String, T>, both: (T, T) -> T): Map<String, T> {
            val out = LinkedHashMap<String, T>()
            for (j in jobs) for ((k, v) in of(j)) out[k] = out[k]?.let { both(it, v) } ?: v
            return out
        }
        fun levels(a: Levels, b: Levels) = Levels(listOfNotNull(a.baseline, b.baseline).maxOrNull(), listOfNotNull(a.room, b.room).maxOrNull())
        fun sum(a: Map<String, Int>, b: Map<String, Int>) = (a.keys + b.keys).associateWith { (a[it] ?: 0) + (b[it] ?: 0) }
        val scopes = jobs.map { it.scope }
        return Job(
            id = "project", title = project.name, createdAt = project.createdAt, clientNetworks = networks, marks = marks,
            operator = jobs.map { it.operator.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(),
            notes = parts.filter { it.job.notes.isNotBlank() }.joinToString("\n\n") { "${label(it)}:\n${it.job.notes.trim()}" },
            scope = Scope(
                scopes.any { it.wholeSite }, scopes.any { it.nljd }, scopes.any { it.physical }, scopes.any { it.thermal }, scopes.any { it.wired }, scopes.any { it.vehicle },
                // The others say that something was done at least once. This one has to hold for every sweep.
                scopes.isNotEmpty() && scopes.all { it.phonesOff },
            ),
            captures = parts.flatMap { p -> p.job.captures.map { if (it.phase == Phase.ROOM && it.zone.isBlank() && p.room.isNotEmpty()) it.copy(zone = p.room) else it } }.sortedBy { it.start },
            aps = fold({ it.aps }) { a, b ->
                b.copy(
                    ssid = b.ssid.ifEmpty { a.ssid }, channel = b.channel.takeIf { it > 0 } ?: a.channel, freqMhz = b.freqMhz.takeIf { it > 0 } ?: a.freqMhz, security = b.security.ifEmpty { a.security }, vendor = b.vendor ?: a.vendor,
                    signatures = (a.signatures + b.signatures).distinct(), levels = levels(a.levels, b.levels), firstSeen = a.firstSeen, beacons = a.beacons + b.beacons, history = emptyList(), phases = a.phases + b.phases, zones = a.zones + b.zones,
                )
            },
            stations = fold({ it.stations }) { a, b ->
                b.copy(
                    vendor = b.vendor ?: a.vendor, bssid = b.bssid ?: a.bssid, links = sum(a.links, b.links), probes = sum(a.probes, b.probes), wildcards = a.wildcards + b.wildcards, signatures = (a.signatures + b.signatures).distinct(),
                    levels = levels(a.levels, b.levels), firstSeen = a.firstSeen, frames = a.frames + b.frames, history = emptyList(), phases = a.phases + b.phases, zones = a.zones + b.zones,
                )
            },
            ble = fold({ it.ble }) { a, b ->
                b.copy(
                    name = b.name.ifEmpty { a.name }, vendor = b.vendor ?: a.vendor, type = b.type.ifEmpty { a.type }, signatures = (a.signatures + b.signatures).distinct(), separated = if (a.separated == true) true else b.separated ?: a.separated,
                    levels = levels(a.levels, b.levels), firstSeen = a.firstSeen, adverts = a.adverts + b.adverts, history = emptyList(), phases = a.phases + b.phases, zones = a.zones + b.zones,
                )
            },
            lan = jobs.flatMap { it.lan }.sortedBy { it.at }.fold(emptyList()) { l, n -> l.filterNot { it.sameNetwork(n) } + n },
            demo = jobs.any { it.demo },
        )
    }

    private companion object {
        const val HALF_DAY = 12 * 60 * 60_000L
    }
}
