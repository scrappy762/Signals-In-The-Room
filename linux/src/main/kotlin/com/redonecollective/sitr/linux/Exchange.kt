package com.redonecollective.sitr.linux

import com.redonecollective.sitr.domain.FriendlyCopy
import com.redonecollective.sitr.domain.OuiLookup
import com.redonecollective.sitr.domain.RadioKind
import com.redonecollective.sitr.domain.Sit
import com.redonecollective.sitr.domain.SitFile
import com.redonecollective.sitr.domain.SitRadio
import com.redonecollective.sitr.domain.SitSummary
import com.redonecollective.sitr.domain.net.NetworkCheck
import com.redonecollective.sitr.domain.project.Heard
import com.redonecollective.sitr.domain.project.HeardClient
import com.redonecollective.sitr.domain.project.HeardKind
import com.redonecollective.sitr.domain.project.PackedSweep
import com.redonecollective.sitr.domain.project.PhoneSweep
import com.redonecollective.sitr.domain.project.Project
import com.redonecollective.sitr.domain.project.ProjectFile
import com.redonecollective.sitr.domain.project.SweepExtra
import com.redonecollective.sitr.domain.project.SweepSource
import com.redonecollective.sitr.domain.project.SweepView
import com.redonecollective.sitr.domain.reportLabels

/** Turns this laptop's sweeps into the form both apps read, and the phone's sweeps into the laptop's. */
object Exchange {
    /** [phone] is the phone's own file when the sweep came from one. */
    fun pack(job: Job, phone: SitFile?, room: String, text: String): PackedSweep {
        val settled = job.marks.filterValues { it.resolution.settled }.keys.mapNotNull(::phoneKey).toSet()
        // A mark that is not "fine" would be lost on a phone, which has only friendly or not. It travels as a note.
        val notes = job.marks.entries.mapNotNull { (key, m) ->
            val note = listOf(if (m.resolution == Resolution.THREAT || m.resolution == Resolution.NOT_FOUND) m.resolution.label else "", m.note.takeIf { it != FriendlyCopy.STATEMENT }.orEmpty()).filter { it.isNotBlank() }.joinToString(". ")
            phoneKey(key)?.takeIf { note.isNotEmpty() }?.let { it to note }
        }.toMap()
        val leads = Screening.leads(job).filter { it.priority != Priority.LOW }.flatMap { it.macs }.toSet()
        val sit = phone?.copy(friendly = phone.friendly.filter { it in settled || laptopKey(it) !in job.marks }.toSet() + settled, notes = phone.notes + notes) ?: sit(job, settled, notes, leads)
        val clients = job.stations.values.filter { it.mac !in job.ownMacs }.map { s ->
            HeardClient(s.mac, s.random, s.levels.room ?: s.levels.max.takeIf { !job.roomDone }, s.firstSeen, s.lastSeen, s.bssid?.let { job.aps[it]?.ssid }.orEmpty(), s.probes.keys.toList(), s.mac in leads && job.marks["STA:${s.mac}"]?.resolution?.settled != true)
        }
        return PackedSweep(
            sit.copy(summary = sit.summary.copy(id = job.uid)),
            SweepExtra(job.source, job.operator, room, clients, job.clientNetworks, if (phone == null) job.notes else ""),
            job.sdr.copy(sitId = job.uid), text,
        )
    }

    private fun sit(job: Job, settled: Set<String>, notes: Map<String, String>, leads: Set<String>): SitFile {
        val room = job.roomDone
        // What was only heard outside is not in the room.
        fun level(l: Levels) = if (room) l.room else l.max
        fun radio(kind: RadioKind, mac: String, name: String, l: Levels, first: Long, last: Long, hits: Int, ids: List<String>, random: Boolean, channel: Int = 0, mhz: Int = 0, hidden: Boolean = false) =
            level(l)?.let { SitRadio("${kind.name}:$mac", kind, mac, name, ids.toSet(), first, last, hits, it, it, it, channel, mhz, random, hidden, extraAttention = mac in leads) }
        val radios = job.aps.values.mapNotNull { radio(RadioKind.WIFI, it.bssid, it.ssid, it.levels, it.firstSeen, it.lastSeen, it.beacons, it.signatures, it.random, it.channel, it.freqMhz, it.hidden) } +
            job.ble.values.mapNotNull { radio(RadioKind.BLE, it.mac, it.name, it.levels, it.firstSeen, it.lastSeen, it.adverts, it.signatures, it.random) }
        val name = Sit.clipName(if (room || job.captures.isEmpty()) job.title else "Baseline \u00b7 ${job.title}").ifEmpty { "Sweep" }
        return SitFile(summary = SitSummary(job.uid, name, job.start, job.end, radios.size, radios.count { it.extraAttention }), radios = radios, friendly = settled, notes = notes)
    }

    private fun phoneKey(key: String): String? = when {
        key.startsWith("BLE:") -> key
        key.startsWith("AP:") -> "WIFI:" + key.removePrefix("AP:")
        else -> null
    }

    private fun laptopKey(key: String) = if (key.startsWith("WIFI:")) "AP:" + key.removePrefix("WIFI:") else key

    /** A sweep from another device as a sweep of this laptop. [parse] reads a laptop's own file. */
    fun unpack(p: PackedSweep, id: String, parse: (String) -> Job): Job {
        val friendly = p.sit.friendly.map(::laptopKey).filter { ProjectFile.isMac(it.substringAfter(':')) }
        val at = p.sit.summary.endAt ?: 0
        fun known(had: Map<String, Mark>) = friendly.filter { it !in had }.associateWith { Mark(Resolution.EXPECTED, FriendlyCopy.STATEMENT, at) }
        p.laptop?.let { text ->
            val job = clean(parse(text)).copy(id = id, uid = p.sit.summary.id, sdr = ProjectFile.finite(p.sdr).copy(sitId = null))
            return job.copy(marks = job.marks + known(job.marks))
        }
        val s = p.sit.summary
        val outside = PhoneSweep.isBaseline(s.name)
        val phase = if (outside) Phase.BASELINE else Phase.ROOM
        val room = if (outside) "" else p.extra.room.ifBlank { PhoneSweep.roomOf(s.name) }
        fun levels(r: SitRadio) = Levels().with(phase, PhoneSweep.level(r))
        val zones = if (room.isEmpty()) emptySet() else setOf(room)
        val (wifi, ble) = p.sit.radios.partition { it.kind == RadioKind.WIFI }
        val remarks = p.sit.notes.entries.mapNotNull { (key, note) -> p.sit.radios.firstOrNull { it.key == key }?.let { "${it.mac}${if (it.name.isBlank()) "" else " (${it.name})"}: $note" } }
        return Job(
            id = id, uid = s.id, title = s.name, operator = p.extra.operator, createdAt = s.startAt, source = p.extra.source, zone = room,
            clientNetworks = p.extra.clientNetworks, notes = (remarks + p.extra.notes).filter { it.isNotBlank() }.joinToString("\n"), marks = known(emptyMap()),
            captures = listOf(CaptureSpan(phase, room, s.startAt, s.endAt ?: s.startAt, wifi = true, bt = true, phone = true)),
            aps = wifi.associate { r ->
                r.mac to ApRecord(
                    r.mac, r.name, r.hiddenSsid || r.name.isBlank(), r.channel, r.frequencyMhz, vendor = OuiLookup.vendor(r.mac), random = r.randomized, signatures = r.fleetIds.toList(),
                    levels = levels(r), rssi = PhoneSweep.level(r), firstSeen = r.firstSeen, lastSeen = r.lastSeen, beacons = r.hitCount, phases = setOf(phase), zones = zones, phoneFlag = r.extraAttention,
                )
            },
            ble = ble.associate { r ->
                r.mac to BleRecord(
                    r.mac, r.name, if (r.randomized) null else OuiLookup.vendor(r.mac), r.randomized, Survey.names(r.fleetIds).firstOrNull() ?: r.liveDecode.reportLabels().firstOrNull().orEmpty(), r.fleetIds.toList(),
                    levels = levels(r), rssi = PhoneSweep.level(r), firstSeen = r.firstSeen, lastSeen = r.lastSeen, adverts = r.hitCount, phases = setOf(phase), zones = zones, phoneFlag = r.extraAttention,
                )
            },
            sdr = p.sdr.copy(sitId = null),
        )
    }

    /** Addresses go into drawings as they are, and are taken apart as numbers, so one from a file has to be one. */
    fun clean(j: Job): Job = j.copy(
        title = Project.clip(j.title, 120).ifEmpty { "Sweep" }, operator = Project.clip(j.operator, 120),
        aps = j.aps.filter { (k, v) -> k == v.bssid && ProjectFile.isMac(k) },
        stations = j.stations.filter { (k, v) -> k == v.mac && ProjectFile.isMac(k) }.mapValues { (_, v) -> v.copy(bssid = v.bssid?.takeIf(ProjectFile::isMac), links = v.links.filterKeys(ProjectFile::isMac)) },
        ble = j.ble.filter { (k, v) -> k == v.mac && ProjectFile.isMac(k) },
        lan = j.lan.filter { NetworkCheck.ipToInt(it.ip) != null }.map { n ->
            n.copy(ownMac = n.ownMac.takeIf(ProjectFile::isMac).orEmpty(), hosts = n.hosts.filter { NetworkCheck.ipToInt(it.ip) != null }.map { it.copy(mac = it.mac.takeIf(ProjectFile::isMac).orEmpty()) })
        },
    )

    /** A sweep that is here already, brought up to date with a copy of it. The newest word on each item is kept. */
    fun update(mine: Job, theirs: Job): Job {
        val newer = if (theirs.end > mine.end) theirs.copy(id = mine.id, title = mine.title) else mine
        val marks = (mine.marks.keys + theirs.marks.keys).associateWith { k ->
            val (a, b) = mine.marks[k] to theirs.marks[k]
            if (b != null && (a == null || b.at > a.at)) b else a!!
        }
        val notes = listOf(mine.notes, theirs.notes).filter { it.isNotBlank() }.let { if (it.size == 2 && it[1] in it[0]) it.take(1) else if (it.size == 2 && it[0] in it[1]) it.drop(1) else it }
        return newer.copy(marks = marks, notes = notes.joinToString("\n\n"), operator = mine.operator.ifBlank { theirs.operator }, clientNetworks = (mine.clientNetworks + theirs.clientNetworks).distinct())
    }

    /** Rooms captured, unless the operator named the sweep's place in the project. */
    fun room(job: Job, named: String?): String = named?.takeIf { it.isNotBlank() } ?: job.roomNames.joinToString()

    fun view(job: Job, room: String, leads: List<Lead>): SweepView {
        val flagged = leads.filter { it.priority != Priority.LOW && job.marks[it.key]?.resolution?.settled != true }.flatMap { it.macs }.toSet()
        val settled = job.marks.filterValues { it.resolution.settled }.keys.map { it.substringAfter(':') }.toSet()
        val outside = job.captures.isNotEmpty() && !job.roomDone
        fun level(l: Levels) = if (outside) l.baseline else l.room
        fun inside(l: Levels, phases: Set<Phase>) = outside || job.captures.isEmpty() || Phase.ROOM in phases || l.room != null
        val heard = job.aps.values.filter { inside(it.levels, it.phases) }.map { Heard(HeardKind.AP, it.bssid, it.ssid, it.vendor.orEmpty(), level(it.levels), false, it.bssid in flagged, it.bssid in settled) } +
            job.stations.values.filter { inside(it.levels, it.phases) && it.mac !in job.ownMacs }.map { Heard(HeardKind.CLIENT, it.mac, "", it.vendor.orEmpty(), level(it.levels), it.random, it.mac in flagged, it.mac in settled) } +
            job.ble.values.filter { inside(it.levels, it.phases) }.map { Heard(HeardKind.BLE, it.mac, it.name.ifEmpty { it.type }, it.vendor.orEmpty(), level(it.levels), it.random, it.mac in flagged, it.mac in settled) }
        val spans = job.captures.filter { outside || it.phase == Phase.ROOM }
        return SweepView(
            job.id, job.title, if (outside) "" else room, job.start, job.end, job.source, job.operator, outside,
            buildSet {
                if (spans.any { it.wifi }) add(HeardKind.AP)
                if (spans.any { it.wifi && !it.phone }) add(HeardKind.CLIENT)
                if (spans.any { it.bt }) add(HeardKind.BLE)
            },
            heard, job.sdr,
        )
    }
}
