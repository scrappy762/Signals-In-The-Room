package com.redonecollective.sitr.linux

import com.redonecollective.sitr.domain.ReceiverSource
import com.redonecollective.sitr.domain.SitrDisclaimer
import com.redonecollective.sitr.domain.project.ProjectCompare
import com.redonecollective.sitr.domain.project.SweepView
import com.redonecollective.sitr.domain.sdr.SdrResults
import com.redonecollective.sitr.domain.sdr.SdrSweep
import com.redonecollective.sitr.domain.sound.SoundResults
import com.redonecollective.sitr.domain.sound.SoundVersus
import com.redonecollective.sitr.domain.sound.Ultrasound
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * The technical report: bottom line first, then what was flagged and how it was resolved, then each source in
 * detail. Carries no app or company name, like the phone app's reports. Every conclusion is worked out from the
 * captures and the operator's own marks. Nothing is called clear while an item is still open.
 */
class Report(private val job: Job, private val zone: ZoneId = ZoneId.systemDefault(), private val project: Combined? = null) {
    /** On a whole project: every sweep in it, read as one survey. */
    constructor(project: Combined, zone: ZoneId = ZoneId.systemDefault()) : this(project.job, zone, project)

    private val leads = project?.leads ?: Screening.leads(job)
    /** Spectrum and sound results stay with their own sweep, since each has its own outside reference. */
    private val sdrs = project?.parts?.map { project.label(it) to it.job.sdr } ?: listOf("" to job.sdr)
    private fun of(name: String) = if (name.isEmpty()) "" else ": ${esc(name)}"
    private val leadMacs = leads.filter { it.priority != Priority.LOW }.flatMap { it.macs }.toSet()
    private fun mark(l: Lead) = job.marks[l.key] ?: Mark()

    private val threats = leads.filter { mark(it).resolution == Resolution.THREAT }
    private val open = leads.filter { !mark(it).resolution.settled && mark(it).resolution != Resolution.THREAT }
    private val openMain = open.filter { it.priority != Priority.LOW }
    private val wifiSpans = job.captures.filter { it.wifi }
    private val btSpans = job.captures.filter { it.bt }
    private val monitor = wifiSpans.any { !it.phone }
    private val phone = job.captures.any { it.phone }
    private val sdrUsed = SdrResults.RECEIVERS.filter { r -> sdrs.any { it.second.of(r).used } }
    private val sounds = sdrs.filter { it.second.sound.used }.map { it.first to it.second.sound }
    /** The ultrasound section comes only with a check, so other reports keep their numbering. A project adds what changed. */
    private val shift = (if (sounds.isNotEmpty()) 1 else 0) + if (project != null) 1 else 0
    private val outside = job.captures.any { it.phase == Phase.BASELINE }
    private val roomDone = job.captures.any { it.phase == Phase.ROOM }

    private fun at(t: Long, p: String): String = DateTimeFormatter.ofPattern(p, Locale.US).withZone(zone).format(Instant.ofEpochMilli(t))
    private val firstDay = at(job.captures.firstOrNull()?.start ?: job.createdAt, "d MMMM yyyy")
    private val lastDay = at(job.captures.lastOrNull()?.start ?: job.createdAt, "d MMMM yyyy")
    private val days = firstDay != lastDay
    private val day = if (project != null && days) "$firstDay to $lastDay" else firstDay
    private fun time(t: Long) = at(t, if (project != null && days) "d MMM HH:mm" else "HH:mm")
    private fun n(count: Int, one: String, many: String = one + "s") = "$count ${if (count == 1) one else many}"
    private fun list(items: List<String>): String = if (items.size < 2) items.joinToString() else items.dropLast(1).joinToString() + " and " + items.last()

    /** The one-sentence result. */
    fun bottomLine(): String = when {
        !roomDone -> "No room capture has been recorded yet, so this report makes no finding."
        threats.isNotEmpty() -> "${n(threats.size, "item was", "items were")} located on site and identified as a suspected surveillance device. See section 2."
        openMain.isNotEmpty() -> "The survey is not finished. ${n(openMain.size, "flagged item has", "flagged items have")} not been located and identified, so no finding is made that the area is clear."
        leads.isEmpty() -> "No surveillance devices were found by the methods used. Screening flagged nothing for follow-up."
        open.isNotEmpty() -> "No surveillance devices were found by the methods used. Every high and medium priority item was located and identified. ${n(open.size, "low priority item was", "low priority items were")} not followed up."
        else -> "No surveillance devices were found by the methods used. Every item flagged during screening was located and identified on site as non-malicious or expected."
    }

    fun html(): String = buildString {
        val title = "TSCM ${if (project == null) "Technical" else "Project"} Report: ${job.title}, $day"
        append("<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src 'unsafe-inline'\"><title>${esc(title)}</title><style>$CSS</style></head><body>")
        if (job.demo) append("<p class=\"demo\">DEMONSTRATION. Every signal in this report is made up.</p>")
        append("<h1>${esc(title)}</h1><p class=\"lead-line\">BLUF: ${esc(bottomLine())} See the scope disclaimer in section 1.1.</p>")
        summary()
        items()
        wifi()
        rf()
        bluetooth()
        ultrasound()
        changes()
        correlation()
        ruledOut()
        gaps()
        conclusion()
        append("<h2>Disclaimer</h2><p>${esc(SitrDisclaimer.REPORT_SUMMARY)}</p><p>Signature matches and priorities are indications to follow up. They are not device identification, confirmation of surveillance or a legal finding. Signal strength suggests distance but does not prove it.</p>")
        append("</body></html>")
    }

    private fun StringBuilder.summary() {
        append("<h2>1. Bottom Line Up Front (BLUF)</h2><p><b>${esc(bottomLine())}</b></p>")
        val used = buildList {
            if (monitor) add("passive Wi-Fi in monitor mode")
            if (phone) add("Wi-Fi and Bluetooth as a phone hears them")
            if (btSpans.any { !it.phone }) add("passive Bluetooth LE")
            if (job.lan.isNotEmpty()) add("a scan of the client's network")
            sdrUsed.forEach { add("radio spectrum from ${SdrResults.rangeFor(it)}") }
            if (sounds.isNotEmpty()) add("sound above hearing, with a microphone")
        }
        if (used.isNotEmpty()) append("<p>The survey of ${esc(job.title)}${if (project == null) " on $day" else ", ${n(project.parts.size, "sweep")} on $day,"} covered ${esc(list(used))}.")
        else append("<p>Nothing has been captured.")
        if (job.operator.isNotBlank()) append(" Operator: ${esc(job.operator)}.")
        append("</p>")
        val clients = job.stations.values.count { s -> s.bssid?.let { job.aps[it] }?.let(job::isClient) == true }
        append("<p>The captures recorded ${n(job.aps.size, "access point")}, ${n(job.stations.size, "Wi-Fi client device")}" + (if (job.clientNetworks.isNotEmpty()) " ($clients connected to the client's networks)" else "") + ", ${n(job.ble.size, "Bluetooth LE address", "Bluetooth LE addresses")} and ${n(sdrUsed.sumOf { confirmed(it).size }, "radio signal")}${if (project == null) "" else " in all"}." + (if (job.lan.isEmpty()) "" else " The network scan found ${n(job.lan.sumOf { it.hosts.size }, "device")}.") + "</p>")
        val rows = Priority.entries.map { p -> val of = leads.filter { it.priority == p }; listOf(p.label, "${of.size}", "${of.count { mark(it).resolution.settled }}", "${of.count { it in open }}", "${of.count { it in threats }}") }
        table(listOf("Screening priority", "Flagged", "Resolved", "Still open", "Suspected device"), rows)
        append("<h3>1.1 Scope disclaimer</h3><p><b>This result applies only to the areas and methods actually covered. It is not a guarantee that the site is free of surveillance devices.</b></p><ul>")
        val zones = job.captures.filter { it.phase == Phase.ROOM }.map { it.zone }.filter { it.isNotBlank() }.distinct()
        if (!job.scope.wholeSite) append("<li><b>Partial coverage:</b> the whole site was not swept." + (if (zones.isNotEmpty()) " Areas captured: ${esc(list(zones))}." else "") + " A device elsewhere could have gone undetected, especially a low-power or intermittent one.</li>")
        if (!job.scope.nljd) append("<li><b>No Non-Linear Junction Detector (NLJD)</b> was used. Devices that are off, dormant, or record without transmitting would not be detected by radio methods.</li>")
        val skipped = buildList {
            if (!job.scope.physical) add("physical search")
            if (!job.scope.thermal) add("thermal inspection")
            if (!job.scope.wired) add("wired-line test")
            if (!job.scope.vehicle) add("vehicle inspection")
        }
        if (skipped.isNotEmpty()) append("<li><b>Not performed:</b> ${esc(list(skipped))}.</li>")
        if (wifiSpans.isEmpty()) append("<li><b>No Wi-Fi capture</b> was taken.</li>")
        else if (!monitor) append("<li><b>Wi-Fi was captured with a phone only.</b> A phone hears access points, but not the devices using them.</li>")
        if (btSpans.isEmpty()) append("<li><b>No Bluetooth capture</b> was taken.</li>")
        if (sdrUsed.isEmpty()) append("<li><b>No radio spectrum scan</b> was taken. Transmitters other than Wi-Fi and Bluetooth would not be detected.</li>")
        if (sounds.isEmpty()) append("<li><b>No ultrasound check</b> was made. Devices that signal with sound above hearing would not be detected.</li>")
        if (job.lan.isEmpty()) append("<li><b>The client's network was not scanned.</b> Wired devices on it were not checked.</li>")
        if (!outside) append("<li><b>No outside reference</b> was captured, so signals from inside and outside could not be compared.</li>")
        if (!job.scope.phonesOff) append("<li>Phones on site were not recorded as switched off. Phone signals can hide or resemble a cellular device.</li>")
        append("<li>Results reflect the capture times only. A device that was off or silent then is outside the scope of this survey.</li></ul>")
        project?.let { sweeps(it) }
    }

    private fun StringBuilder.sweeps(p: Combined) {
        append("<h3>1.2 Sweeps in this project</h3>")
        table(
            listOf("Date", "Place", "Sweep", "Taken with", "Minutes", "Operator", "Wi-Fi", "Bluetooth", "Radio signals", "Flagged"),
            p.parts.map { x ->
                val j = x.job
                listOf(
                    at(j.start, "d MMM yyyy HH:mm"), if (x.view.outside) "Outside reference" else x.room, j.title, x.view.source.label, "${(j.captures.sumOf { it.end - it.start } + 30_000) / 60_000}", j.operator,
                    "${j.aps.size + j.stations.size}", "${j.ble.size}", "${SdrResults.RECEIVERS.sumOf { r -> confirmed(j.sdr, r).size }}", "${x.leads.count { it.priority != Priority.LOW }}",
                )
            },
        )
        append("<p class=\"small\">Each sweep was screened by itself, against its own outside reference where it has one. A device flagged in several sweeps is one item in section 2.</p>")
    }

    /** How devices came and went. Only addresses that stay the same can be followed. */
    private fun StringBuilder.changes() {
        val p = project ?: return
        append("<h2>${5 + shift}. Changes between sweeps</h2>")
        val views = p.parts.map { it.view }
        val pair = ProjectCompare.suggested(views)
        if (pair == null) {
            append("<p>There are not yet two room sweeps to compare.</p>")
            return
        }
        val c = ProjectCompare.between(pair.first, pair.second)
        fun name(v: SweepView) = "${v.room.ifEmpty { v.name }}, ${at(v.start, "d MMM yyyy HH:mm")}"
        append("<h3>${5 + shift}.1 Latest sweep and the one before it</h3><p><b>${esc(name(c.later))}</b> compared with <b>${esc(name(c.earlier))}</b>: ${n(c.new.size, "new device")}, ${c.gone.size} no longer heard, ${c.both.count { it.stronger }} clearly stronger (${ProjectCompare.STRONGER_DB} dB or more).</p>")
        val moved = c.new.map { "New" to it } + c.both.filter { it.stronger }.map { "Stronger" to it } + c.gone.map { "Not heard" to it }
        if (moved.isNotEmpty()) table(
            listOf("Change", "Device", "Name", "Maker", "Before", "Now", "Flagged"),
            moved.take(ROWS).map { (what, x) -> listOf(what, x.device.mac, x.device.name.ifEmpty { x.device.kind.label }, x.device.maker, db(x.before?.level), db(x.after?.level), if (x.device.flag) "\u2691" else "") },
        )
        if (moved.size > ROWS) append("<p class=\"small\">The other ${moved.size - ROWS} are in changes.csv.</p>")
        for (s in c.signals) if (s.new.isNotEmpty() || s.gone.isNotEmpty()) {
            append("<p><b>Radio signals, ${SdrResults.rangeFor(s.receiver)}.</b> New: ${esc(s.new.take(30).joinToString { "${it.mhz} MHz" }.ifEmpty { "none" })}${if (s.new.size > 30) " and ${s.new.size - 30} more" else ""}. No longer heard: ${esc(s.gone.take(30).joinToString { "${it.mhz} MHz" }.ifEmpty { "none" })}${if (s.gone.size > 30) " and ${s.gone.size - 30} more" else ""}.</p>")
        }
        if (c.changing.first + c.changing.second > 0) append("<p class=\"small\">Addresses that change cannot be followed: ${c.changing.first} before and ${c.changing.second} now, left out here.</p>")
        for (l in c.limits) append("<p class=\"small\">${esc(l)}</p>")
        ProjectCompare.timelines(views).forEachIndexed { i, t ->
            // A long project shows its latest visits. The file has them all.
            val from = (t.sweeps.size - COLUMNS).coerceAtLeast(0)
            val rows = t.rows.filter { r -> r.device.flag || r.heard.count { it != null } > 1 || t.repeated && r.trend == ProjectCompare.Trend.NEW }
            append("<h3>${5 + shift}.${i + 2} ${if (t.repeated) "${esc(t.room)} over time" else "Devices heard in more than one sweep"}</h3>")
            if (rows.isEmpty()) {
                append("<p>No device with a fixed address was heard more than once.</p>")
                return@forEachIndexed
            }
            append("<p>Strongest signal in each sweep, dBm. A dash means it was not heard, and a blank that the sweep did not listen for it.</p>")
            table(
                listOf("Device", "Name") + t.sweeps.drop(from).map { if (t.repeated) at(it.start, "d MMM HH:mm") else "${it.room.ifEmpty { it.name }}, ${at(it.start, "d MMM")}" } + if (t.repeated) listOf("Trend") else emptyList(),
                rows.take(ROWS).map { r ->
                    listOf(r.device.mac, (if (r.device.flag) "\u2691 " else "") + r.device.title) + r.heard.drop(from).mapIndexed { k, h -> if (h != null) h.level?.toString() ?: "heard" else if (r.device.kind in t.sweeps[from + k].kinds) "\u2013" else "" } + if (t.repeated) listOf(r.trend.label) else emptyList()
                },
            )
            if (rows.size > ROWS || from > 0) append("<p class=\"small\">All devices and sweeps are in over_time.csv.</p>")
        }
    }

    private fun StringBuilder.items() {
        append("<h2>2. Items investigated</h2><p>These items were flagged by automated screening. The priority shows how much follow-up each needs. It is not a threat rating.</p>")
        if (leads.isEmpty()) append("<p>Nothing was flagged.</p>")
        var number = 1
        Priority.entries.forEachIndexed { i, p ->
            val rows = leads.filter { it.priority == p }
            if (rows.isEmpty()) return@forEachIndexed
            append("<h3>2.${i + 1} Screening priority: ${p.label}</h3>")
            append("<table class=\"items\"><colgroup><col style=\"width:4%\"><col style=\"width:9%\"><col style=\"width:21%\"><col style=\"width:13%\"><col style=\"width:9%\"><col style=\"width:28%\"><col style=\"width:16%\"></colgroup><thead><tr><th>#</th><th>Source</th><th>Identifier</th><th>Maker</th><th>Signal (dBm)</th><th>Why it was flagged</th><th>On-site result</th></tr></thead><tbody>")
            for (l in rows) {
                val m = mark(l)
                val cls = if (m.resolution == Resolution.THREAT) "bad" else if (m.resolution.settled) "good" else "todo"
                append("<tr><td>${number++}</td><td>${l.source}</td><td>${esc(l.identifier)}</td><td>${esc(l.vendor)}</td><td>${esc(l.signal)}</td><td>${esc(l.why)}</td><td class=\"$cls\">${m.resolution.label}${if (m.note.isNotBlank()) "<br><span class=\"note\">${esc(m.note)}</span>" else ""}</td></tr>")
            }
            append("</tbody></table>")
        }
    }

    private fun StringBuilder.wifi() {
        append("<h2>3. Wi-Fi and network analysis</h2>")
        if (wifiSpans.isEmpty()) append("<p>No Wi-Fi capture was taken.</p>") else air()
        lan()
    }

    private fun StringBuilder.air() {
        if (phone) append("<p><b>Phone sweeps.</b> The phone listed the access points it could hear with its own Wi-Fi scan. It cannot hear the devices using them.</p>")
        if (monitor) append("<p><b>Method.</b> The Wi-Fi card was put in monitor mode. It listened without joining any network or transmitting, moving through the channels it supports. Message content was discarded before it reached the survey software. A device's maker comes from the IEEE address registry. Devices using a changing (randomized) address cannot be traced to a maker.</p>")
        append("<p>Captured: ${esc(spans(wifiSpans))}.</p>")
        append("<h3>3.1 Access points</h3><figure>${Charts.accessPoints(job, leadMacs)}<figcaption>Access points by strongest signal, dBm. ${LEGEND}</figcaption></figure>")
        table(
            listOf("Network", "BSSID", "Ch", "MHz", "Security", "Maker", "Max dBm", "Outside", "Owner"),
            job.aps.values.sortedWith(compareBy<ApRecord>({ !job.isClient(it) }, { it.ssid.isEmpty() }, { it.ssid }, { it.bssid })).map { a ->
                listOf(a.ssid.ifEmpty { "(hidden)" }, a.bssid, num(a.channel), num(a.freqMhz), a.security, if (a.random) "Changing address" else a.vendor.orEmpty(), db(a.levels.room), db(a.levels.baseline), if (job.isClient(a)) "client" else "other")
            },
        )
        val linked = job.stations.values.filter { it.bssid != null }
        append("<h3>3.2 Clusters: devices connected to each access point</h3>")
        if (linked.isEmpty()) append("<p>No connected devices were heard.</p>")
        else {
            append("<figure>${Charts.clusters(job, leadMacs)}<figcaption>Each box is an access point. The lines lead to the devices exchanging data with it. ${LEGEND}</figcaption></figure>")
            table(
                listOf("Device", "Maker", "Network", "Access point", "Max dBm", "Frames"),
                linked.sortedWith(compareBy({ job.aps[it.bssid]?.let(job::isClient) != true }, { it.bssid }, { it.mac })).map { s ->
                    listOf(s.mac, if (s.random) "Changing address" else s.vendor.orEmpty(), job.aps[s.bssid]?.ssid?.ifEmpty { "(hidden)" }.orEmpty(), s.bssid.orEmpty(), db(s.levels.max), "${s.frames}")
                },
            )
            append("<p class=\"small\">A blank signal means only the access point's side of the exchange was heard.</p>")
        }
        val loose = job.stations.values.filter { it.bssid == null }
        append("<h3>3.3 Clusters: unconnected devices and the networks they are looking for</h3>")
        if (loose.isEmpty()) append("<p>Every device heard was connected to an access point.</p>")
        else {
            append("<figure>${Charts.lookingFor(job, leadMacs)}<figcaption>Left: devices not connected to anything during the capture. Right: the networks they asked for. ${LEGEND}</figcaption></figure>")
            val changing = loose.count { it.random }
            append("<p>${n(loose.size, "device was", "devices were")} never seen connected. $changing of them used a changing address, which is normal for phones. A device that names a network has usually joined it before.</p>")
            val naming = loose.filter { it.probes.isNotEmpty() }
            if (naming.isNotEmpty()) table(
                listOf("Device", "Maker", "Looking for", "Max dBm", "Requests"),
                naming.sortedBy { it.mac }.map { s -> listOf(s.mac, if (s.random) "Changing address" else s.vendor.orEmpty(), s.probes.keys.sorted().joinToString(), db(s.levels.max), "${s.probes.values.sum() + s.wildcards}") },
            )
        }
    }

    private fun StringBuilder.lan() {
        append("<h3>3.4 On-network scan</h3>")
        if (job.lan.isEmpty()) {
            append("<p>Not performed. This survey did not join the client's network.</p>")
            return
        }
        append("<p><b>Method.</b> The laptop joined the network and asked every address in its range to identify itself, using discovery requests and a short list of web, video and camera ports. Unlike the radio captures, this step sends packets. It did not log in to anything, guess passwords or read traffic. Devices on a separate network, or kept apart from guests, do not show up.</p>")
        for (n in job.lan) {
            val others = n.hosts.count { !it.gateway }
            append("<p><b>${esc(n.network)}</b>${if (n.wifi) "" else " (by cable)"}, ${esc(n.ip)}/${n.prefix}, scanned at ${time(n.at)} in ${n.seconds} seconds: ${n(others, "device")} besides the router, ${n.hosts.count { it.camera }} camera-like.${if (n.prefix < 24) " This is a large network, and only the 254 addresses nearest the laptop were checked." else ""}</p>")
            if (others > 0) append("<figure>${Charts.lanMap(n, leadMacs, n.network in job.clientNetworks)}<figcaption>Devices that answered on ${esc(n.network)}. Red \u2691 = flagged.</figcaption></figure>")
            table(
                listOf("Address", "Hardware address", "Maker", "Name", "Services", "Notes"),
                n.hosts.sortedBy { (com.redonecollective.sitr.domain.net.NetworkCheck.ipToInt(it.ip) ?: 0).toLong() and 0xffffffffL }.map { h ->
                    listOf(h.ip, h.mac, if (h.random) "Changing address" else h.vendor.orEmpty(), h.name, h.services, h.reasons.joinToString("; ").ifEmpty { if (h.gateway) "Router" else "" })
                },
            )
        }
        if (wifiSpans.isEmpty()) return
        val r = Reconciled(job)
        append("<h3>3.5 On the air compared with on the network</h3><p>Matched by hardware address.</p>")
        fun who(mac: String, vendor: String?, random: Boolean) = "$mac " + if (random) "(changing address)" else "(${vendor ?: "unknown maker"})"
        fun hosts(l: List<LanHost>) = l.map { who(it.mac, it.vendor, it.random) }
        table(
            listOf("Seen", "Count", "Devices"),
            listOf(
                listOf("On the air and on the network", "${r.both.size}", hosts(r.both).joinToString()),
                listOf("On the network only: wired, behind a repeater, or quiet during the capture", "${r.wireOnly.size}", hosts(r.wireOnly).joinToString()),
                listOf("Using the network by radio, but no answer to the scan", "${r.airOnly.size}", r.airOnly.map { who(it.mac, it.vendor, it.random) }.joinToString()),
            ),
        )
        append("<p class=\"small\">The survey laptop itself (${esc(job.ownMacs.joinToString())}) is left out.</p>")
    }

    private fun confirmed(sdr: SdrResults, r: ReceiverSource): List<SdrSweep.Detection> =
        sdr.of(r).let { got -> sdr.compared(r).filter { it.hits >= if (got.sweeps >= 2) 2 else 1 } }

    private fun confirmed(r: ReceiverSource): List<SdrSweep.Detection> = sdrs.flatMap { confirmed(it.second, r) }

    private fun StringBuilder.rf() {
        append("<h2>4. RF spectrum analysis</h2>")
        if (sdrUsed.isEmpty()) {
            append("<p>No radio spectrum scan was taken.</p>")
            return
        }
        for ((sweep, sdr) in sdrs) for (r in SdrResults.RECEIVERS) {
            val got = sdr.of(r)
            if (!got.used) continue
            val rows = confirmed(sdr, r).map { it to SdrSweep.classify(it, SdrResults.cfgFor(r).spurHz) }
            val flagged = rows.filter { SdrSweep.isPriority(it.second) }
            append("<h3>${SdrResults.rangeFor(r)}${of(sweep)}</h3><p><b>Method.</b> A software-defined radio (${esc(got.tuner.ifEmpty { "receiver" })}), receive only, stepped through ${esc(got.preset.label.lowercase())} ${n(got.sweeps, "time")}. Signals at least 10 dB above the local noise" + (if (got.sweeps >= 2) " and heard in two or more scans" else "") + " are listed. " + (if (got.baseline != null) "They were compared with ${n(got.baseline!!.size, "signal")} heard in the outside reference." else "No outside reference was taken, so a signal may come from outside.") + "</p>")
            append("<figure>${Charts.spectrum(sdr, r, flagged.map { it.first.hz })}<figcaption>Strongest level at each frequency in the last full scan, relative dB.</figcaption></figure>")
            val shown = rows.filterNot { it.second.spur }.sortedByDescending { it.second.score }.take(60).sortedBy { it.first.hz }
            table(
                listOf("MHz", "Width kHz", "Over noise", "Band", "Outside", "Assessment"),
                shown.map { (d, v) -> listOf(d.mhz, String.format(Locale.US, "%.0f", d.widthHz / 1000.0), String.format(Locale.US, "%.0f dB", d.snrDb), SdrSweep.shortBand(v), if (got.baseline == null) "" else when (d.versus) { SdrSweep.Versus.NEW -> "not heard"; SdrSweep.Versus.STRONGER -> "weaker"; else -> "same" }, v.notes()) },
            )
            val rest = rows.count { !it.second.spur } - shown.size
            if (rest > 0) append("<p class=\"small\">The $rest lowest-ranked signals are in the CSV file only.</p>")
        }
    }

    private fun StringBuilder.bluetooth() {
        append("<h2>5. Bluetooth analysis</h2>")
        if (btSpans.isEmpty()) {
            append("<p>No Bluetooth capture was taken.</p>")
            return
        }
        if (phone) append("<p><b>Phone sweeps.</b> The phone's own Bluetooth scan was used.</p>")
        if (btSpans.any { !it.phone }) append("<p><b>Method.</b> The laptop's Bluetooth adapter listened for Bluetooth LE advertisements without answering or asking for more.</p>")
        append("<p>Many devices change address every few minutes, so one device can appear more than once. Devices that do not advertise, such as headphones already in use, are not heard. Captured: ${esc(spans(btSpans))}.</p>")
        // Weeks between sweeps would squeeze every dot to one side, so a project draws its latest one.
        val last = project?.parts?.lastOrNull { p -> p.job.captures.any { it.bt } }
        val scene = last?.job ?: job
        val heard = scene.captures.filter { it.bt }
        append("<figure>${Charts.bluetooth(scene, last?.leads ?: leads)}<figcaption>${if (last == null) "" else "Latest sweep, ${esc(project!!.label(last))}. "}Each dot is one Bluetooth address. Dots to the right stayed longest. Red = flagged.</figcaption></figure>")
        val marked = (last?.leads ?: leads).filter { it.source == "Bluetooth" && it.priority != Priority.LOW }.flatMap { l -> l.macs.mapNotNull { scene.ble[it] } }.filter { project == null || it.history.isNotEmpty() }.take(8)
        if (marked.isNotEmpty()) {
            val from = heard.minOf { it.start }
            val to = heard.maxOf { it.end }
            append("<h3>Signal over time for flagged devices</h3>")
            for (d in marked) append("<figure class=\"slim\"><figcaption><b>${esc(d.mac)}</b> ${esc(d.name.ifEmpty { d.type })}</figcaption>${Charts.history(d.history, from, to)}</figure>")
            append("<p class=\"small\">dBm, from ${time(from)} to ${time(to)}.</p>")
        }
        val kinds = job.ble.values.groupingBy { it.type.ifEmpty { it.vendor?.let { v -> "$v device" } ?: "Not identified" } }.eachCount().entries.sortedByDescending { it.value }
        table(listOf("Type", "Addresses"), kinds.map { listOf(it.key, "${it.value}") })
        append("<h3>5.1 Trackers</h3>")
        val trackers = job.ble.values.filter { d -> d.separated != null || d.signatures.any { Survey.fleet(it)?.kind == com.redonecollective.sitr.domain.SignatureClass.FINDER } }
        if (trackers.isEmpty()) append("<p>No tracker advertisements were heard.</p>")
        else table(
            listOf("Address", "Match", "State", "Max dBm", "First", "Last", "Adverts"),
            trackers.sortedByDescending { it.levels.max }.map { d ->
                listOf(d.mac, Survey.names(d.signatures).firstOrNull() ?: d.type, when (d.separated) { true -> "away from owner"; false -> "near owner"; null -> "" }, db(d.levels.max), time(d.firstSeen), time(d.lastSeen), "${d.adverts}")
            },
        )
    }

    private fun StringBuilder.ultrasound() {
        if (sounds.isEmpty()) return
        append("<h2>6. Ultrasonic sound</h2>")
        for ((sweep, sound) in sounds) {
            if (sweep.isNotEmpty()) append("<h3>${esc(sweep)}</h3>")
            heard(sound)
        }
    }

    private fun StringBuilder.heard(sound: SoundResults) {
        append("<p><b>Method.</b> A microphone (${esc(sound.mic)}) listened for ${SoundResults.duration(sound.seconds)} for tones and noise above ${Ultrasound.LOW_HZ / 1000} kHz, higher than people normally hear. ${esc(sound.reach())} ")
        append(if (sound.baseline == null) "No outside reference was taken." else "Results were compared with ${SoundResults.duration(sound.baselineSeconds)} of listening outside.")
        append(" ${esc(SoundResults.LIMITS)}</p>")
        if (sound.raw.isEmpty()) {
            append("<p>No ultrasonic sound stood out from the noise.</p>")
            return
        }
        val rows = sound.compared()
        table(
            listOf("kHz", "Over noise", "Heard for", "Room", "Outside", "What usually makes it"),
            rows.take(40).map { (t, v) ->
                listOf(t.khz + if (t.wide) " (broad)" else "", String.format(Locale.US, "%.0f dB", t.overDb), SoundResults.duration(t.heardSec), t.zones.joinToString(), when (v) { SoundVersus.NEW -> "not heard"; SoundVersus.STRONGER -> "weaker"; SoundVersus.SAME -> "heard"; SoundVersus.NONE -> "" }, t.usual())
            },
        )
        if (rows.size > 40) append("<p class=\"small\">The other ${rows.size - 40} are in the CSV file only.</p>")
    }

    private fun StringBuilder.correlation() {
        append("<h2>${6 + shift}. Cross-source correlation</h2>")
        val rows = ArrayList<List<String>>()
        for (b in job.ble.values) {
            if (b.random) continue
            val hit = job.stations[b.mac]?.mac ?: job.aps[b.mac]?.bssid
                ?: job.stations.keys.firstOrNull { near(it, b.mac) } ?: job.aps.keys.firstOrNull { near(it, b.mac) } ?: continue
            val net = job.stations[hit]?.bssid?.let { job.aps[it]?.ssid } ?: job.aps[hit]?.ssid
            rows += listOf("${b.mac} ${b.name}".trim(), "Bluetooth and Wi-Fi ($hit)", if (hit == b.mac) "Same address on both" else "Neighbouring addresses, probably one device" + if (net.isNullOrEmpty()) "" else ", on \"$net\"")
        }
        val mesh = job.ble.values.any { d -> d.signatures.any { Survey.fleet(it)?.kind == com.redonecollective.sitr.domain.SignatureClass.MESH } }
        if (mesh && sdrUsed.any { r -> confirmed(r).any { it.hz in 902_000_000L..928_000_000L } }) {
            rows += listOf("Mesh radio and 902\u2013928 MHz signals", "Bluetooth and RF", "The mesh radio may explain this activity")
        }
        if (rows.isEmpty()) append("<p>No device was matched across Wi-Fi, Bluetooth and RF.</p>") else table(listOf("Item", "Sources", "What it suggests"), rows)
    }

    /** Wi-Fi and Bluetooth sides of one device often have consecutive addresses. */
    private fun near(a: String, b: String): Boolean =
        a.take(14) == b.take(14) && kotlin.math.abs(a.takeLast(2).toInt(16) - b.takeLast(2).toInt(16)) in 1..2

    private fun StringBuilder.ruledOut() {
        append("<h2>${7 + shift}. Ruled out or explained</h2><ul>")
        for (l in leads.filter { mark(it).resolution.settled }) append("<li>${esc(l.identifier)}: ${mark(l).resolution.label.replaceFirstChar { it.lowercase() }}.${if (mark(l).note.isNotBlank()) " " + esc(mark(l).note) else ""}</li>")
        val away = job.aps.values.filter { !job.isClient(it) && (it.levels.max ?: -127) < -75 }
        if (away.isNotEmpty()) append("<li>${n(away.size, "access point")} weaker than \u221275 dBm and not named as the client's, probably neighbours.</li>")
        if (outside) {
            val both = job.aps.values.count { (it.levels.baseline ?: -127) >= (it.levels.room ?: -127) && it.levels.baseline != null } + job.ble.values.count { (it.levels.baseline ?: -127) >= (it.levels.room ?: -127) && it.levels.baseline != null }
            if (both > 0) append("<li>${n(both, "device")} at least as strong in the outside reference as inside.</li>")
        }
        if (sdrUsed.isNotEmpty()) {
            val spurs = sdrUsed.sumOf { r -> confirmed(r).count { SdrSweep.classify(it, SdrResults.cfgFor(r).spurHz).spur } }
            if (spurs > 0) append("<li>${n(spurs, "signal")} made by the receiver itself.</li>")
        }
        append("</ul>")
    }

    private fun StringBuilder.gaps() {
        append("<h2>${8 + shift}. Gaps and data-handling notes</h2><ul>")
        val gaps = quiet { it.bt }
        for ((a, b) in gaps) append("<li>No Bluetooth capture from ${time(a)} to ${time(b)}.</li>")
        for ((a, b) in quiet { it.wifi }) append("<li>No Wi-Fi capture from ${time(a)} to ${time(b)}.</li>")
        if (job.captures.any { it.phase == Phase.ROOM && it.zone.isBlank() }) append("<li>Some captures were recorded without a room name.</li>")
        if (job.clientNetworks.isEmpty()) append("<li>No client network was named, so client and neighbouring equipment are not told apart.</li>")
        append("<li>The Wi-Fi card hears one channel at a time. A device that transmitted only briefly on another channel can be missed.</li>")
        append("<li>This report lists addresses of neighbouring equipment. They are identifiers only, with no message content.</li></ul>")
        if (job.notes.isNotBlank()) append("<h3>Operator notes</h3><p class=\"pre\">${esc(job.notes)}</p>")
    }

    /** Breaks of five minutes or more between captures. */
    private fun quiet(which: (CaptureSpan) -> Boolean): List<Pair<Long, Long>> = (project?.parts?.map { it.job } ?: listOf(job)).flatMap { quiet(it.captures.filter(which)) }

    private fun quiet(spans: List<CaptureSpan>): List<Pair<Long, Long>> =
        spans.sortedBy { it.start }.zipWithNext().filter { (a, b) -> b.start - a.end >= 5 * 60_000L }.map { (a, b) -> a.end to b.start }

    private fun StringBuilder.conclusion() {
        append("<h2>${9 + shift}. Conclusion and recommendations</h2><p>${esc(bottomLine())}</p><ol>")
        for (l in threats) append("<li>Leave ${esc(l.identifier)} in place, avoid discussing it in the room, and have it examined by a qualified examiner.</li>")
        if (openMain.isNotEmpty()) append("<li>Locate and identify the ${n(openMain.size, "open item")} in section 2.</li>")
        if (!roomDone || !job.scope.wholeSite) append("<li>Sweep the remaining rooms and areas with the same methods.</li>")
        if (!outside) append("<li>Capture an outside reference, so signals from inside can be told from those outside.</li>")
        if (sdrUsed.isEmpty()) append("<li>Scan the radio spectrum for transmitters other than Wi-Fi and Bluetooth.</li>")
        if (job.lan.isEmpty()) append("<li>Scan the client's network for cameras and unknown devices.</li>")
        if (!job.scope.nljd) append("<li>Survey priority rooms with an NLJD to find electronics that are off or not transmitting.</li>")
        if (!job.scope.physical || !job.scope.thermal) append("<li>Carry out a physical and thermal inspection of priority rooms.</li>")
        if (!job.scope.phonesOff) append("<li>Repeat the radio scan with all phones off.</li>")
        append("<li>Keep a list of the client's own devices, so future surveys can clear them quickly.</li></ol>")
    }

    private fun spans(rows: List<CaptureSpan>) = rows.sortedBy { it.start }.joinToString("; ") {
        "${time(it.start)}\u2013${time(it.end)} " + if (it.phase == Phase.BASELINE) "outside reference" else it.zone.ifBlank { "room" }
    }

    private fun num(v: Int) = if (v > 0) "$v" else ""
    private fun db(v: Int?) = v?.toString().orEmpty()

    private fun StringBuilder.table(head: List<String>, rows: List<List<String>>) {
        append("<table><thead><tr>").append(head.joinToString("") { "<th>${esc(it)}</th>" }).append("</tr></thead><tbody>")
        for (r in rows) append("<tr>").append(r.joinToString("") { c -> if (MAC.matches(c)) "<td class=\"mac\">$c</td>" else if (NUMBER.matches(c)) "<td class=\"num\">$c</td>" else "<td>${esc(c)}</td>" }).append("</tr>")
        append("</tbody></table>")
    }

    /** Raw data next to the report: file name to content. */
    fun files(): Map<String, String> = buildMap {
        put("leads.csv", csv(listOf("priority", "source", "identifier", "maker", "signal", "why", "resolution", "note"), leads.map { listOf(it.priority.label, it.source, it.identifier, it.vendor, it.signal, it.why, mark(it).resolution.label, mark(it).note) }))
        put("wifi_aps.csv", csv(listOf("bssid", "ssid", "hidden", "channel", "mhz", "security", "maker", "randomized", "max_dbm_room", "max_dbm_outside", "first_seen", "last_seen", "beacons", "client", "signatures"), job.aps.values.map { listOf(it.bssid, it.ssid, "${it.hidden}", num(it.channel), num(it.freqMhz), it.security, it.vendor.orEmpty(), "${it.random}", db(it.levels.room), db(it.levels.baseline), iso(it.firstSeen), iso(it.lastSeen), "${it.beacons}", "${job.isClient(it)}", Survey.names(it.signatures).joinToString("; ")) }))
        put("wifi_clients.csv", csv(listOf("mac", "maker", "randomized", "connected_bssid", "connected_ssid", "looking_for", "max_dbm_room", "max_dbm_outside", "first_seen", "last_seen", "frames", "signatures"), job.stations.values.map { listOf(it.mac, it.vendor.orEmpty(), "${it.random}", it.bssid.orEmpty(), it.bssid?.let { b -> job.aps[b]?.ssid }.orEmpty(), it.probes.keys.joinToString("; "), db(it.levels.room), db(it.levels.baseline), iso(it.firstSeen), iso(it.lastSeen), "${it.frames}", Survey.names(it.signatures).joinToString("; ")) }))
        if (job.lan.isNotEmpty()) put("network.csv", csv(listOf("network", "ip", "mac", "maker", "randomized", "name", "services", "open_ports", "camera_like", "why", "router", "scanned"), job.lan.flatMap { n -> n.hosts.map { listOf(n.network, it.ip, it.mac, it.vendor.orEmpty(), "${it.random}", it.name, it.services, it.ports.joinToString(" "), "${it.camera}", it.reasons.joinToString("; "), "${it.gateway}", iso(n.at)) } }))
        put("bluetooth.csv", csv(listOf("mac", "name", "type", "maker", "randomized", "max_dbm_room", "max_dbm_outside", "first_seen", "last_seen", "adverts", "signatures"), job.ble.values.map { listOf(it.mac, it.name, it.type, it.vendor.orEmpty(), "${it.random}", db(it.levels.room), db(it.levels.baseline), iso(it.firstSeen), iso(it.lastSeen), "${it.adverts}", Survey.names(it.signatures).joinToString("; ")) }))
        // Named by number, since sweep names can hold anything. sweeps.csv says which is which.
        sdrs.forEachIndexed { i, (_, sdr) ->
            val which = if (project == null) "" else "_sweep${i + 1}"
            for ((tag, text) in sdr.csvFiles()) put("rf_$tag$which.csv", text)
            if (sdr.sound.used) put("ultrasound$which.csv", sdr.sound.csv())
        }
        val p = project ?: return@buildMap
        val views = p.parts.map { it.view }
        put("sweeps.csv", csv(listOf("number", "name", "place", "start", "end", "taken_with", "operator", "outside_reference", "access_points", "wifi_devices", "bluetooth"), p.parts.mapIndexed { i, x -> listOf("${i + 1}", x.job.title, x.room, iso(x.job.start), iso(x.job.end), x.view.source.label, x.job.operator, "${x.view.outside}", "${x.job.aps.size}", "${x.job.stations.size}", "${x.job.ble.size}") }))
        // One row per device and sweep, which a spreadsheet can turn any way round.
        put("over_time.csv", csv(listOf("sweep", "place", "start", "kind", "address", "name", "maker", "dbm", "address_changes", "flagged"), views.flatMap { v -> v.heard.map { h -> listOf(v.name, if (v.outside) "outside" else v.room, iso(v.start), h.kind.label, h.mac, h.name, h.maker, db(h.level), "${h.random}", "${h.flag}") } }))
        ProjectCompare.suggested(views)?.let { (a, b) -> put("changes.csv", changesCsv(ProjectCompare.between(a, b))) }
    }

    private fun iso(t: Long) = if (t > 0) at(t, "yyyy-MM-dd'T'HH:mm:ssxxx") else ""

    companion object {
        private const val ROWS = 60
        private const val COLUMNS = 6

        fun changesCsv(c: ProjectCompare.Between): String = csv(
            listOf("change", "kind", "address", "name", "maker", "dbm_before", "dbm_now", "flagged", "earlier_sweep", "later_sweep"),
            (c.new.map { "new" to it } + c.gone.map { "not heard" to it } + c.both.map { (if (it.stronger) "stronger" else if (it.weaker) "weaker" else "same") to it }).map { (what, x) ->
                listOf(what, x.device.kind.label, x.device.mac, x.device.name, x.device.maker, x.before?.level?.toString().orEmpty(), x.after?.level?.toString().orEmpty(), "${x.device.flag}", c.earlier.name, c.later.name)
            },
        )

        private val MAC = Regex("[0-9A-F]{2}(:[0-9A-F]{2}){5}")
        private val NUMBER = Regex("-?[0-9.]+")
        private const val LEGEND = "Blue = client network, grey = other, red \u2691 = flagged."

        /** Cells starting like a formula are quoted with an apostrophe, since names come from strangers. */
        fun csv(head: List<String>, rows: List<List<String>>): String = (listOf(head) + rows).joinToString("\n", postfix = "\n") { r ->
            r.joinToString(",") { raw ->
                val c = if (raw.isNotEmpty() && (raw[0] in "=+@\t\r" || raw[0] == '-' && raw.toDoubleOrNull() == null)) "'$raw" else raw
                if (c.any { it in ",\"\n\r" }) "\"" + c.replace("\"", "\"\"") + "\"" else c
            }
        }

        private val BROWSERS = listOf("chromium-browser", "chromium", "google-chrome", "google-chrome-stable", "microsoft-edge", "brave-browser")
        /** Keeps the browser from contacting its maker, since this app should never use the network. */
        val QUIET = listOf("--no-first-run", "--no-default-browser-check", "--disable-background-networking", "--disable-component-update", "--disable-sync", "--no-pings")
        fun browser(): String? = BROWSERS.firstNotNullOfOrNull { Hardware.onPath(it) }

        /** Writes the report and its data into [dir]. The PDF needs a Chromium-type browser; without one only the web page is written. */
        fun write(job: Job, dir: File): File = write(Report(job), dir)

        fun write(report: Report, dir: File): File {
            dir.mkdirs()
            val html = File(dir, "report.html").apply { writeText(report.html()) }
            for ((name, text) in report.files()) File(dir, name).writeText(text)
            val exe = browser() ?: return html
            val pdf = File(dir, "report.pdf").apply { delete() }
            val profile = java.nio.file.Files.createTempDirectory("sitr-print").toFile()
            try {
                val p = ProcessBuilder(
                    listOf(exe, "--headless", "--disable-gpu", "--disable-extensions") + QUIET + listOf("--user-data-dir=$profile", "--no-pdf-header-footer", "--print-to-pdf=$pdf") +
                        (if (System.getProperty("user.name") == "root") listOf("--no-sandbox") else emptyList()) + html.toURI().toString(),
                ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
                if (!p.waitFor(90, TimeUnit.SECONDS)) p.destroyForcibly()
            } finally {
                profile.deleteRecursively()
            }
            return if (pdf.length() > 0) pdf else html
        }

        private const val CSS = """
@page{size:letter;margin:14mm 13mm}
:root{--client:#2978D5;--client-bg:#E3EEFB;--other:#8A8F96;--other-bg:#F1F2F4;--lead:#D32F3A;--lead-bg:#FCE8EA;--ink:#0B0B0B;--dim:#5A616A;--grid:#E4E7EB}
*{box-sizing:border-box}body{font:10.5pt/1.5 Inter,"Noto Sans",system-ui,sans-serif;color:var(--ink);max-width:190mm;margin:0 auto;padding-right:1px;-webkit-print-color-adjust:exact;print-color-adjust:exact}
h1{font-size:18pt;letter-spacing:-.3px;line-height:1.2;margin:4mm 0 3mm}h2{font-size:14pt;border-bottom:2px solid var(--client);padding-bottom:1.5mm;margin:9mm 0 3mm;break-after:avoid}h3{font-size:11.5pt;margin:6mm 0 2mm;break-after:avoid}
.lead-line{font-weight:700}table{width:100%;border-collapse:collapse;font-size:8.3pt;line-height:1.35;margin:3mm 0}th,td{border:1px solid #DDE1E6;padding:1.3mm 1.8mm;text-align:left;vertical-align:top;overflow-wrap:anywhere}th{background:#F0F5FB}thead{display:table-header-group}td.num{white-space:nowrap}th{overflow-wrap:normal}tr{break-inside:avoid}
.items{table-layout:fixed}td.mac{white-space:nowrap}.good{color:#1B6B3A}.bad{color:var(--lead);font-weight:700}.todo{color:#8A5A00;font-weight:600}.note{color:var(--dim);font-weight:400}
figure{margin:3mm 0;border:1px solid var(--grid);padding:3mm;border-radius:2mm}figure.slim{padding:1.5mm 3mm;break-inside:avoid}figcaption{font-size:8.5pt;color:var(--dim)}.small{font-size:8.5pt;color:var(--dim)}.pre{white-space:pre-wrap}
.demo{background:var(--lead-bg);color:var(--lead);font-weight:700;padding:2mm 3mm;border-radius:1.5mm}
.chart{width:100%;display:block;break-inside:avoid}.chart text{font-size:12px;fill:var(--ink)}.chart .dim{fill:var(--dim)}.chart .strong{font-weight:700}.chart .flag{fill:var(--lead);font-weight:600}
.fill-client{fill:var(--client)}.fill-other{fill:var(--other)}.fill-dot{fill:#5A616A}.fill-lead{fill:var(--lead)}.box-client{fill:var(--client-bg);stroke:var(--client)}.box-other{fill:var(--other-bg);stroke:var(--other)}.box-lead{fill:var(--lead-bg);stroke:var(--lead)}
.line-client,.line-other,.line-lead{fill:none;stroke-width:1.2}.line-client{stroke:var(--client)}.line-other{stroke:#A9AEB5}.line-lead{stroke:var(--lead);stroke-width:1.8}.grid{stroke:var(--grid)}.trace{fill:none;stroke:var(--client);stroke-width:1.2}.hot{fill:var(--lead);fill-opacity:.07}.mark{stroke:var(--lead);stroke-dasharray:2 3}
"""
    }
}
