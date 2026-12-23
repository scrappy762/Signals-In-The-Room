package com.redonecollective.sitr.domain.project

import com.redonecollective.sitr.domain.DebriefDoc
import com.redonecollective.sitr.domain.DebriefSection
import com.redonecollective.sitr.domain.ExtraAttentionHit
import com.redonecollective.sitr.domain.FriendlyCopy
import com.redonecollective.sitr.domain.OperatorSummary
import com.redonecollective.sitr.domain.Sit
import com.redonecollective.sitr.domain.SitrDisclaimer
import com.redonecollective.sitr.domain.sdr.SdrResults
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** The phone's report on a whole project. It has the same layout as the report on one sweep. */
object ProjectReport {
    /** One sweep with the report the app would make for it alone, which holds what was worked out about it. */
    class Part(val view: SweepView, val doc: DebriefDoc, val notes: Map<String, String> = emptyMap(), val cellKinds: List<String> = emptyList(), val gnssKinds: List<String> = emptyList(), val gps: Boolean = false, val remarks: String = "")

    private const val ROWS = 40

    fun document(name: String, all: List<Part>, zone: TimeZone = TimeZone.getDefault()): DebriefDoc {
        val parts = all.sortedBy { it.view.start }
        val views = parts.map { it.view }
        fun at(ms: Long, pattern: String = "d MMM yyyy HH:mm") = SimpleDateFormat(pattern, Locale.US).apply { timeZone = zone }.format(Date(ms))
        fun title(v: SweepView) = v.name + if (v.room.isNotBlank() && !v.name.equals(v.room, ignoreCase = true)) " (${v.room})" else ""
        val hits = parts.flatMap { it.doc.extraAttention }
        val open = hits.filterNot { it.friendly }
        val sections = ArrayList<DebriefSection>()
        fun add(title: String, body: String, alert: Boolean = false, rf: com.redonecollective.sitr.domain.RfReport? = null) {
            if (body.isNotBlank()) sections += DebriefSection("${sections.size + 1}", title, body.trimEnd(), alert = alert, rf = rf)
        }

        add("Sweeps in this project", buildString {
            parts.forEachIndexed { i, p ->
                val v = p.view
                append(i + 1).append(". ").append(title(v)).append('\n')
                append(at(v.start)).append(", ").append(Sit.fmtDuration(v.end - v.start)).append(". ").append(if (v.outside) "Outside reference. " else "").append(v.source.label).append(". ")
                append(HeardKind.entries.filter { k -> v.heard.any { it.kind == k } }.joinToString { k -> "${v.heard.count { it.kind == k }} ${count(k)}" }.ifEmpty { "No radios heard" })
                val rf = SdrResults.RECEIVERS.sumOf { v.sdr.of(it).raw.size }
                if (rf > 0) append(", ").append(rf).append(" radio signals")
                append('.')
                if (v.operator.isNotBlank()) append(" Operator: ").append(v.operator).append('.')
                append("\n\n")
            }
        })

        // A device flagged in several sweeps is one thing to go and find.
        val found = LinkedHashMap<String, MutableList<Pair<SweepView, ExtraAttentionHit>>>()
        for (p in parts) for (h in p.doc.extraAttention) if (!h.friendly) found.getOrPut(h.signature + "|" + (MAC.find(h.radioLabel)?.value ?: h.radioLabel)) { ArrayList() } += p.view to h
        add("Extra attention", found.values.joinToString("\n\n") { rows ->
            val h = rows.last().second
            "${h.signature}: ${h.radioLabel.trim()}\nHeard in ${rows.map { it.first }.distinctBy { it.id }.joinToString("; ") { "${it.name}, ${at(it.start, "d MMM")}" }}.\n${h.note}"
        }, alert = true)

        for (t in ProjectCompare.timelines(views)) add(if (t.repeated) "${t.room} over time" else "Devices heard in more than one sweep", overTime(t) { at(it, "d MMM") })

        ProjectCompare.suggested(views)?.let { (a, b) ->
            val c = ProjectCompare.between(a, b)
            add("What changed since the sweep before", buildString {
                append(title(c.later)).append(", ").append(at(c.later.start)).append(", compared with ").append(title(c.earlier)).append(", ").append(at(c.earlier.start)).append(".\n\n")
                block("New", c.new) { line(it.device) }
                block("No longer heard", c.gone) { line(it.device) }
                block("Clearly stronger", c.both.filter { it.stronger }) { line(it.device) + ", up ${it.delta} dB" }
                for (s in c.signals) {
                    block("New radio signals, ${SdrResults.rangeFor(s.receiver)}", s.new) { "${it.mhz} MHz, ${it.snrDb.toInt()} dB over noise" }
                    block("Radio signals no longer heard, ${SdrResults.rangeFor(s.receiver)}", s.gone) { "${it.mhz} MHz" }
                }
                if (c.changing.first + c.changing.second > 0) append("Devices with changing addresses: ").append(c.changing.first).append(" before, ").append(c.changing.second).append(" now. They cannot be followed from one sweep to the next.\n")
                c.limits.forEach { append(it).append('\n') }
            })
        }

        val friendly = parts.flatMap { it.doc.friendly }.distinctBy { it.name to it.kind }
        if (friendly.isNotEmpty()) add(FriendlyCopy.LABEL, FriendlyCopy.SECTION_INTRO + "\n\n" + friendly.joinToString("\n") { "\u2022 ${it.name}. ${FriendlyCopy.STATEMENT}" })
        add("Observer notes", parts.filter { it.notes.isNotEmpty() }.joinToString("\n\n") { p ->
            title(p.view) + "\n" + p.notes.entries.joinToString("\n") { (key, note) -> "\u2022 ${p.view.heard.firstOrNull { it.mac == key.substringAfter(':') }?.let { "${it.title}, " }.orEmpty()}${key.substringAfter(':')}: $note" }
        })
        add("Notes from the laptop", parts.filter { it.remarks.isNotBlank() }.joinToString("\n\n") { "${title(it.view)}\n${it.remarks.trim()}" })
        for (p in parts) {
            for ((title, body, rf) in p.view.sdr.reportSections()) add("$title, ${p.view.name}", body, rf = rf)
            if (p.view.sdr.sound.used) add("Ultrasonic sound, ${p.view.name}", p.view.sdr.sound.reportText())
        }

        val used = SdrResults.RECEIVERS.filter { r -> views.any { it.sdr.of(r).used } }
        val radios = views.flatMap { v -> v.heard.map { it.key } }.toSet().size
        val summary = OperatorSummary.compute(
            OperatorSummary.Inputs(
                phoneRadiosHeard = radios, attention = found.values.map { it.last().second } + hits.filter { it.friendly }, followerAlert = parts.any { it.doc.trackingAlert },
                cellKinds = parts.flatMap { it.cellKinds }, gnssKinds = parts.flatMap { it.gnssKinds }, gpsUsed = parts.any { it.gps },
                sdr = once(views.flatMap { it.sdr.operatorInputs() }), net = null, friendly = friendly,
                notUsed = SdrResults.RECEIVERS.filterNot { it in used }.map { "External SDR ${SdrResults.rangeFor(it)}" } + if (views.any { it.sdr.sound.used }) emptyList() else listOf("Ultrasound check (microphone)"),
            ),
        )
        val first = views.firstOrNull()
        val last = views.lastOrNull()
        return DebriefDoc(
            generatedUtc = "", windowLine = name,
            meta = buildList {
                add("Project" to name)
                add("Sweeps" to "${views.size}")
                if (first != null && last != null) add("Dates" to if (at(first.start, "d MMM yyyy") == at(last.start, "d MMM yyyy")) at(first.start, "d MMM yyyy") else "${at(first.start, "d MMM yyyy")} to ${at(last.start, "d MMM yyyy")}")
                views.map { it.room.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.takeIf { it.isNotEmpty() }?.let { add("Places" to it.joinToString()) }
                views.map { it.operator }.filter { it.isNotBlank() }.distinct().takeIf { it.isNotEmpty() }?.let { add("Operators" to it.joinToString()) }
                add("Different radios" to "$radios")
            },
            disclaimer = SitrDisclaimer.project(views.size),
            trackingAlert = parts.any { it.doc.trackingAlert },
            takeaway = if (open.isEmpty()) "Nothing in the ${views.size} sweeps matched a signature that needs extra attention, apart from anything marked friendly. This is not a clearance."
            else "${found.size} ${if (found.size == 1) "device needs" else "devices need"} a closer look across the ${views.size} sweeps. Find each one and identify it.",
            sections = sections, extraAttention = emptyList(),
            heading = "TSCM PROJECT REPORT", pdfKicker = "PROJECT REPORT", pdfTitle = "Project report",
            operator = summary, friendly = friendly,
        )
    }

    private val MAC = Regex("[0-9A-F]{2}(:[0-9A-F]{2}){5}")

    /** A signal heard on every visit is one finding, so it counts once. */
    private fun once(all: List<OperatorSummary.SdrInput>): List<OperatorSummary.SdrInput> = all.groupBy { it.rangeLabel }.values.map { of ->
        of.last().copy(
            tuner = of.map { it.tuner }.filter { it.isNotBlank() }.distinct().joinToString(), sweeps = of.sumOf { it.sweeps }, baselineUsed = of.any { it.baselineUsed },
            rows = of.flatMap { it.rows }.distinctBy { r -> (r.mhz.toDoubleOrNull()?.let { kotlin.math.round(it * 10) } ?: r.mhz) to r.base },
        )
    }

    private fun count(k: HeardKind) = when (k) { HeardKind.AP -> "Wi-Fi networks"; HeardKind.CLIENT -> "Wi-Fi devices"; HeardKind.BLE -> "Bluetooth devices" }

    private fun line(d: Heard): String = "${if (d.flag) "Check: " else ""}${d.title}, ${d.mac}, ${d.kind.label.lowercase()}" + (d.level?.let { ", $it dBm" } ?: "")

    private fun <T> StringBuilder.block(title: String, rows: List<T>, line: (T) -> String) {
        append(title).append(" (").append(rows.size).append(")\n")
        rows.take(ROWS).forEach { append("\u2022 ").append(line(it)).append('\n') }
        if (rows.size > ROWS) append("and ").append(rows.size - ROWS).append(" more, weaker or already known.\n")
        append('\n')
    }

    private fun overTime(t: ProjectCompare.Timeline, day: (Long) -> String): String = buildString {
        val rows = t.rows.filter { r -> r.device.flag || if (t.repeated) r.trend != ProjectCompare.Trend.SOMETIMES else r.heard.count { it != null } > 1 }
        if (rows.isEmpty()) return@buildString
        append("Strongest signal in each sweep, dBm: ").append(t.sweeps.joinToString(", ") { if (t.repeated) day(it.start) else "${it.name} ${day(it.start)}" }).append(". A dash means not heard. Devices with changing addresses are left out.\n\n")
        fun put(row: ProjectCompare.Row) {
            append("\u2022 ").append(if (row.device.flag) "Check: " else "").append(row.device.title).append(", ").append(row.device.mac).append(": ")
            append(row.heard.joinToString(" / ") { h -> if (h == null) "\u2013" else h.level?.toString() ?: "heard" }).append('\n')
        }
        if (!t.repeated) {
            rows.take(ROWS).forEach(::put)
            if (rows.size > ROWS) append("and ").append(rows.size - ROWS).append(" more.\n")
        } else {
            for ((trend, of) in rows.groupBy { it.trend }.toSortedMap()) {
                append(trend.label).append(" (").append(of.size).append(")\n")
                of.take(ROWS).forEach(::put)
                if (of.size > ROWS) append("and ").append(of.size - ROWS).append(" more.\n")
                append('\n')
            }
        }
    }
}
