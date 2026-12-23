package com.redonecollective.sitr.linux

import com.redonecollective.sitr.domain.ReceiverSource
import com.redonecollective.sitr.domain.TscmFrequencyPlan
import com.redonecollective.sitr.domain.sdr.LocateView
import com.redonecollective.sitr.domain.sdr.SdrResults
import com.redonecollective.sitr.domain.sdr.SignalLocator
import com.redonecollective.sitr.domain.sound.SoundView
import com.redonecollective.sitr.domain.sound.Ultrasound
import java.util.Locale
import kotlin.math.max

/** Escapes text heard on the air. Network and device names are chosen by strangers. */
fun esc(s: String): String = buildString(s.length + 8) {
    for (c in s) when (c) {
        '&' -> append("&amp;")
        '<' -> append("&lt;")
        '>' -> append("&gt;")
        '"' -> append("&quot;")
        '\'' -> append("&#39;")
        else -> if (c.isISOControl() && c != '\n' && c != '\t' || c in '\u202A'..'\u202E' || c in '\u2066'..'\u2069') append('\uFFFD') else append(c)
    }
}

/**
 * Drawings used by both the screen and the report. Colors come from CSS variables, so one drawing is dark on
 * screen and white on paper.
 */
object Charts {
    private const val W = 960
    private const val ROW = 20

    private fun cut(s: String, n: Int) = if (s.length > n) s.take(n - 1) + "\u2026" else s
    private fun vendor(v: String?, random: Boolean) = if (random) "Changing address" else v?.let { cut(it, 26) } ?: "Unknown maker"

    private fun svg(h: Int, title: String, body: String, w: Int = W, extra: String = "") =
        "<svg $extra class=\"chart\" viewBox=\"0 0 $w $h\" role=\"img\" aria-label=\"${esc(title)}\" xmlns=\"http://www.w3.org/2000/svg\">$body</svg>"

    private fun text(x: Number, y: Number, s: String, cls: String = "", extra: String = "") = "<text x=\"$x\" y=\"$y\" class=\"$cls\" $extra>$s</text>"

    /** A page-sized piece of a drawing, so long lists print without being cut in half. */
    private fun pages(blocks: List<Pair<Int, (Int) -> String>>, title: String, limit: Int): String {
        val out = StringBuilder()
        var y = 8
        val body = StringBuilder()
        fun close() {
            if (body.isNotEmpty()) out.append(svg(y + 4, title, body.toString()))
            body.clear()
            y = 8
        }
        for ((h, draw) in blocks) {
            if (y > 8 && y + h > limit) close()
            body.append(draw(y))
            y += h
        }
        close()
        return out.toString()
    }

    /** Access points by strongest signal, client networks in blue. */
    fun accessPoints(job: Job, leads: Set<String>): String {
        val rows = job.aps.values.filter { it.levels.max != null }.sortedByDescending { it.levels.max }
        val left = 370
        val span = W - left - 60
        return pages(
            rows.map { ap ->
                val db = ap.levels.max!!
                val len = ((db + 100).coerceIn(1, 80) / 80.0 * span).toInt()
                val cls = if (ap.bssid in leads) "lead" else if (job.isClient(ap)) "client" else "other"
                ROW to { y: Int ->
                    text(left - 8, y + 14, "<tspan class=\"strong\">${esc(cut(ap.ssid.ifEmpty { "(hidden)" }, 24))}</tspan> <tspan class=\"dim\">${ap.bssid} ch ${ap.channel}</tspan>", "", "text-anchor=\"end\"") +
                        "<rect x=\"$left\" y=\"${y + 3}\" width=\"$len\" height=\"13\" rx=\"3\" class=\"fill-$cls\"/>" + text(left + len + 6, y + 14, "$db", "dim")
                }
            },
            "Access points by strongest signal", 1100,
        )
    }

    /** Clusters: every access point with the devices connected to it. */
    fun clusters(job: Job, leads: Set<String>): String {
        val members = job.stations.values.filter { it.bssid != null }.groupBy { it.bssid!! }
        val groups = members.keys.mapNotNull { job.aps[it] }
            .sortedWith(compareBy<ApRecord>({ !job.isClient(it) }, { it.ssid.isEmpty() }, { it.ssid }).thenByDescending { it.levels.max ?: -127 })
        val blocks = groups.flatMap { ap ->
            val all = members.getValue(ap.bssid).sortedByDescending { it.levels.max ?: -127 }
            // A very busy access point is split so each piece fits a page.
            all.chunked(48).mapIndexed { part, stas -> cluster(ap, stas, job.isClient(ap), part, leads) }
        }
        return pages(blocks, "Devices connected to each access point", 1100)
    }

    private fun cluster(ap: ApRecord, stas: List<StationRecord>, client: Boolean, part: Int, leads: Set<String>): Pair<Int, (Int) -> String> {
        val boxH = max(46, stas.size * ROW)
        val cls = if (ap.bssid in leads) "lead" else if (client) "client" else "other"
        return boxH + 14 to { y ->
            val s = StringBuilder()
            s.append("<rect x=\"6\" y=\"$y\" width=\"290\" height=\"$boxH\" rx=\"7\" class=\"box-$cls\"/>")
            s.append(text(18, y + 19, esc(cut(ap.ssid.ifEmpty { "(hidden network)" }, 32)) + if (part > 0) " (continued)" else "", "strong"))
            s.append(text(18, y + 36, "${ap.bssid} \u00b7 ch ${ap.channel}" + (ap.levels.max?.let { " \u00b7 $it dBm" } ?: ""), "dim"))
            val from = y + boxH / 2
            val top = y + (boxH - stas.size * ROW) / 2
            stas.forEachIndexed { i, sta ->
                val sy = top + i * ROW + ROW / 2
                val c = if (sta.mac in leads) "lead" else cls.takeIf { it != "lead" } ?: "other"
                s.append("<path d=\"M296 $from C 370 $from, 370 $sy, 440 $sy\" class=\"line-$c\"/>")
                s.append("<circle cx=\"446\" cy=\"$sy\" r=\"5\" class=\"fill-$c\"/>")
                s.append(text(458, sy + 4, label(sta, sta.mac in leads)))
            }
            s.toString()
        }
    }

    private fun label(sta: StationRecord, lead: Boolean) =
        (if (lead) "<tspan class=\"flag\">\u2691 </tspan>" else "") + "<tspan class=\"mac\">${sta.mac}</tspan> <tspan class=\"dim\">${esc(vendor(sta.vendor, sta.random))}" +
            (sta.levels.max?.let { " \u00b7 $it dBm" } ?: "") + "</tspan>"

    /** The router of a scanned network with everything that answered on it. */
    fun lanMap(scan: LanScan, leads: Set<String>, client: Boolean): String {
        val router = scan.hosts.firstOrNull { it.gateway }
        val rows = scan.hosts.filterNot { it.gateway }.sortedWith(compareByDescending<LanHost> { flagged(it, leads) }.thenBy { com.redonecollective.sitr.domain.net.NetworkCheck.ipToInt(it.ip) })
        val cls = if (client) "client" else "other"
        val blocks = rows.chunked(48).mapIndexed { part, hosts ->
            val boxH = max(46, hosts.size * ROW)
            boxH + 14 to { y: Int ->
                val s = StringBuilder("<rect x=\"6\" y=\"$y\" width=\"290\" height=\"$boxH\" rx=\"7\" class=\"box-$cls\"/>")
                s.append(text(18, y + 19, esc(cut(scan.network, 32)) + if (part > 0) " (continued)" else "", "strong"))
                s.append(text(18, y + 36, if (router == null) "Router not identified" else esc(cut("${router.ip} \u00b7 ${vendor(router.vendor, router.random)}", 42)), "dim"))
                val from = y + boxH / 2
                val top = y + (boxH - hosts.size * ROW) / 2
                hosts.forEachIndexed { i, h ->
                    val sy = top + i * ROW + ROW / 2
                    val lead = flagged(h, leads)
                    val c = if (lead) "lead" else cls
                    s.append("<path d=\"M296 $from C 350 $from, 340 $sy, 390 $sy\" class=\"line-$c\"/><circle cx=\"396\" cy=\"$sy\" r=\"5\" class=\"fill-$c\"/>")
                    val who = listOf(if (h.mac.isEmpty()) "" else vendor(h.vendor, h.random), cut(h.name, 34)).filter { it.isNotEmpty() }.joinToString(" \u00b7 ")
                    s.append(text(408, sy + 4, (if (lead) "<tspan class=\"flag\">\u2691 </tspan>" else "") + "<tspan class=\"strong\">${esc(h.ip)}</tspan> <tspan class=\"mac\">${h.mac}</tspan> <tspan class=\"dim\">${esc(who)}</tspan>"))
                }
                s.toString()
            }
        }
        return pages(blocks, "Devices on ${scan.network}", 1100)
    }

    private fun flagged(h: LanHost, leads: Set<String>) = h.camera || h.mac in leads

    /** Devices connected to nothing, and the network names they are asking for. */
    fun lookingFor(job: Job, leads: Set<String>): String {
        val all = job.stations.values.filter { it.bssid == null && (it.probes.isNotEmpty() || it.wildcards > 0) }
            // Those naming a network first: they say something about where the device has been.
            .sortedWith(compareBy<StationRecord>({ it.mac !in leads }, { it.probes.isEmpty() }, { it.probes.keys.minOrNull() ?: "" }).thenByDescending { it.levels.max ?: -127 })
        return all.chunked(44).joinToString("") { stas -> lookingPage(job, stas, leads) }
    }

    private fun lookingPage(job: Job, stas: List<StationRecord>, leads: Set<String>): String {
        val names = stas.flatMap { it.probes.keys }.distinct().sortedWith(compareBy({ it !in job.clientNetworks }, { it }))
        val any = stas.any { it.probes.isEmpty() }
        val slots = names.size + if (any) 1 else 0
        val h = max(stas.size * ROW, slots * 32) + 16
        fun slotY(i: Int) = 8 + (h - 16) * (2 * i + 1) / (2 * slots.coerceAtLeast(1))
        val s = StringBuilder()
        stas.forEachIndexed { i, sta ->
            val y = 8 + (h - 16) * (2 * i + 1) / (2 * stas.size)
            val lead = sta.mac in leads
            val to = if (sta.probes.isEmpty()) listOf(slots - 1) else sta.probes.keys.map { names.indexOf(it) }
            for (n in to) s.append("<path d=\"M446 $y C 540 $y, 540 ${slotY(n)}, 640 ${slotY(n)}\" class=\"line-${if (lead) "lead" else "other"}\"/>")
            s.append("<circle cx=\"440\" cy=\"$y\" r=\"5\" class=\"fill-${if (lead) "lead" else "dot"}\"/>").append(text(426, y + 4, label(sta, lead), "", "text-anchor=\"end\""))
        }
        for (n in 0 until slots) {
            val name = names.getOrNull(n)
            val cls = if (name != null && name in job.clientNetworks) "client" else "other"
            s.append("<rect x=\"640\" y=\"${slotY(n) - 13}\" width=\"308\" height=\"26\" rx=\"13\" class=\"box-$cls\"/>")
            s.append(text(656, slotY(n) + 4, name?.let { esc(cut(it, 36)) } ?: "Any network (no name given)", if (name == null) "dim" else "strong"))
        }
        return svg(h, "Networks that unconnected devices are looking for", s.toString())
    }

    /** One dot per Bluetooth address: how long it stayed against how strong it was. */
    fun bluetooth(job: Job, leads: List<Lead>): String {
        val rows = job.ble.values.filter { it.levels.max != null }
        if (rows.isEmpty()) return ""
        val longest = max(60_000L, rows.maxOf { it.lastSeen - it.firstSeen })
        val h = 330
        fun x(ms: Long) = 60 + (ms.toDouble() / longest * (W - 90)).toInt()
        fun y(db: Int) = 12 + ((-30 - db).coerceIn(0, 75) / 75.0 * (h - 60)).toInt()
        val s = StringBuilder()
        for (db in -30 downTo -100 step 10) {
            s.append("<line x1=\"60\" x2=\"${W - 30}\" y1=\"${y(db)}\" y2=\"${y(db)}\" class=\"grid\"/>").append(text(50, y(db) + 4, "$db", "dim", "text-anchor=\"end\""))
        }
        for (i in 0..4) {
            val at = longest * i / 4
            s.append(text(x(at), h - 24, String.format(Locale.US, if (longest < 240_000) "%.2f" else "%.0f", at / 60_000.0), "dim", "text-anchor=\"middle\""))
        }
        s.append(text(W / 2, h - 6, "Minutes from first to last heard \u00b7 strongest signal in dBm", "dim", "text-anchor=\"middle\""))
        val red = leads.filter { it.source == "Bluetooth" && it.priority != Priority.LOW }.flatMap { it.macs }.toSet()
        for (d in rows.sortedBy { it.mac in red }) {
            val cx = x(d.lastSeen - d.firstSeen)
            val cy = y(d.levels.max!!)
            s.append("<circle cx=\"$cx\" cy=\"$cy\" r=\"${if (d.mac in red) 6 else 4}\" class=\"fill-${if (d.mac in red) "lead" else "client"}\" fill-opacity=\"0.75\"/>")
        }
        // Labels are placed top to bottom and pushed apart so they stay readable.
        var lastY = -100
        for (d in rows.filter { it.mac in red }.sortedBy { y(it.levels.max!!) }) {
            val cx = x(d.lastSeen - d.firstSeen)
            val ty = max(y(d.levels.max!!) + 4, lastY + 15)
            lastY = ty
            val right = cx > W * 2 / 3
            s.append(text(if (right) cx - 10 else cx + 10, ty, esc(cut(d.name.ifEmpty { Survey.names(d.signatures).firstOrNull() ?: d.type }.ifEmpty { d.mac }, 30)), "flag", if (right) "text-anchor=\"end\"" else ""))
        }
        return svg(h, "Bluetooth devices by time present and signal", s.toString())
    }

    /** Signal against time for one device. */
    fun history(rows: List<Sample>, from: Long, to: Long, w: Int = W): String {
        if (rows.isEmpty()) return ""
        val span = max(60_000L, to - from)
        fun x(t: Long) = 44 + ((t - from).toDouble() / span * (w - 60)).toInt().coerceIn(0, w - 60)
        fun y(db: Int) = 8 + ((-30 - db).coerceIn(0, 70) / 70.0 * 70).toInt()
        val s = StringBuilder()
        for (db in listOf(-40, -60, -80, -100)) s.append("<line x1=\"44\" x2=\"${w - 16}\" y1=\"${y(db)}\" y2=\"${y(db)}\" class=\"grid\"/>").append(text(36, y(db) + 4, "$db", "dim", "text-anchor=\"end\""))
        for (r in rows) s.append("<circle cx=\"${x(r.at)}\" cy=\"${y(r.rssi)}\" r=\"2.6\" class=\"fill-client\"/>")
        return svg(88, "Signal over time", s.toString(), w)
    }

    /** Live level at each frequency above hearing. Shaded where the microphone seems to hear nothing. */
    fun sound(v: SoundView, trackHz: Int?): String {
        val top = v.rate / 2
        val h = 230
        val heard = v.columns.filter { it > Ultrasound.FLOOR_DB }
        if (heard.isEmpty()) return ""
        val lo = heard.min() - 3
        val hi = max(heard.max() + 5, lo + 40)
        fun x(hz: Int) = 20 + ((hz - Ultrasound.LOW_HZ).toDouble() / (top - Ultrasound.LOW_HZ) * (W - 40)).toInt()
        fun y(db: Float) = 8 + ((hi - db.coerceIn(lo, hi)) / (hi - lo) * (h - 48)).toInt()
        val s = StringBuilder()
        if (v.topHz in 1 until top - 1_500) s.append("<rect x=\"${x(max(v.topHz, Ultrasound.LOW_HZ))}\" y=\"8\" width=\"${x(top) - x(max(v.topHz, Ultrasound.LOW_HZ))}\" height=\"${h - 48}\" class=\"deaf\"/>")
        val step = listOf(1_000, 2_000, 5_000, 10_000, 20_000, 50_000).first { (top - Ultrasound.LOW_HZ) / it <= 10 }
        for (hz in (Ultrasound.LOW_HZ + step - 1) / step * step..top step step) {
            s.append("<line x1=\"${x(hz)}\" x2=\"${x(hz)}\" y1=\"8\" y2=\"${h - 40}\" class=\"grid\"/>").append(text(x(hz), h - 24, "${hz / 1000}", "dim", "text-anchor=\"middle\""))
        }
        s.append(text(W / 2, h - 6, "kHz" + if (v.topHz in 1 until top - 1_500) " \u00b7 grey = this microphone hears little or nothing here" else "", "dim", "text-anchor=\"middle\""))
        s.append("<polyline class=\"trace\" points=\"")
        v.columns.forEachIndexed { i, db -> s.append("${20 + i * (W - 40) / (v.columns.size - 1)},${y(db)} ") }
        s.append("\"/>")
        if (trackHz != null && trackHz in Ultrasound.LOW_HZ..top) s.append("<line x1=\"${x(trackHz)}\" x2=\"${x(trackHz)}\" y1=\"8\" y2=\"${h - 40}\" class=\"mark\"/>")
        return svg(h, "Level at each frequency above hearing", s.toString())
    }

    /** A followed sound or signal over the last minute, dB over noise. [full] values fill the minute. */
    fun levelHistory(rows: List<Int>, full: Int, title: String, top: Int = 60): String {
        fun x(i: Int) = 44 + (i + full - rows.size) * (W - 60) / (full - 1)
        fun y(db: Int) = 10 + (top - db.coerceIn(0, top)) * 84 / top
        val s = StringBuilder()
        for (db in 0..top step 20) s.append("<line x1=\"44\" x2=\"${W - 16}\" y1=\"${y(db)}\" y2=\"${y(db)}\" class=\"grid\"/>").append(text(36, y(db) + 4, "$db", "dim", "text-anchor=\"end\""))
        s.append("<polyline class=\"trace\" points=\"")
        rows.forEachIndexed { i, db -> s.append("${x(i)},${y(db)} ") }
        s.append("\"/>").append(text(W / 2, 114, "Last minute, dB over noise", "dim", "text-anchor=\"middle\""))
        return svg(120, title, s.toString())
    }

    /** Last full pass of a receiver with the signals to check marked. */
    fun spectrum(sdr: SdrResults, r: ReceiverSource, markHz: List<Long>): String {
        val got = sdr.of(r)
        val db = got.spectrum
        if (db.size < 2 || got.highHz <= got.lowHz) return ""
        val heard = db.filter { it > -119f }
        if (heard.isEmpty()) return ""
        val lo = heard.min() - 3
        val hi = heard.max() + 5
        val h = 250
        fun x(hz: Long) = 50 + ((hz - got.lowHz).toDouble() / (got.highHz - got.lowHz) * (W - 66)).toInt()
        fun y(v: Float) = 10 + ((hi - v.coerceIn(lo, hi)) / (hi - lo) * (h - 50)).toInt()
        val s = StringBuilder()
        for ((a, b) in TscmFrequencyPlan.hottest) if (b > got.lowHz && a < got.highHz) {
            s.append("<rect x=\"${x(maxOf(a, got.lowHz))}\" y=\"10\" width=\"${max(1, x(minOf(b, got.highHz)) - x(maxOf(a, got.lowHz)))}\" height=\"${h - 50}\" class=\"hot\"/>")
        }
        for (i in 0..5) {
            val hz = got.lowHz + (got.highHz - got.lowHz) * i / 5
            s.append(text(x(hz), h - 24, "${hz / 1_000_000}", "dim", "text-anchor=\"middle\""))
        }
        s.append(text(W / 2, h - 6, "MHz \u00b7 shaded = the bands most used by bugs \u00b7 red marks = signals to check", "dim", "text-anchor=\"middle\""))
        s.append("<polyline class=\"trace\" points=\"")
        db.forEachIndexed { i, v -> s.append("${50 + i * (W - 66) / (db.size - 1)},${y(if (v < -119f) lo else v)} ") }
        s.append("\"/>")
        for (hz in markHz) if (hz in got.lowHz..got.highHz) s.append("<path d=\"M${x(hz)} 4 l-5 -4 h10 z\" transform=\"translate(0 4)\" class=\"fill-lead\"/><line x1=\"${x(hz)}\" x2=\"${x(hz)}\" y1=\"8\" y2=\"${h - 40}\" class=\"mark\"/>")
        return svg(h, "Spectrum", s.toString(), extra = "data-receiver=\"$r\" data-low=\"${got.lowHz}\" data-high=\"${got.highHz}\" data-left=\"50\" data-right=\"${W - 16}\"")
    }

    /** The live spectrum around the signal being located. */
    fun locate(v: LocateView): String {
        val heard = v.columns.filter { it > SignalLocator.NONE }
        if (heard.isEmpty()) return ""
        val h = 210
        // The middle of the noise near the bottom, so the picture holds still.
        val lo = heard.sorted()[heard.size / 2] - 10
        val hi = max(heard.max() + 6, lo + 45)
        fun x(hz: Long) = 20 + ((hz - v.lowHz).toDouble() / (v.highHz - v.lowHz) * (W - 40)).toInt()
        fun y(db: Float) = 8 + ((hi - db.coerceIn(lo, hi)) / (hi - lo) * (h - 48)).toInt()
        val s = StringBuilder()
        for (i in 0..4) {
            val hz = v.lowHz + (v.highHz - v.lowHz) * (2 * i + 1) / 10
            s.append("<line x1=\"${x(hz)}\" x2=\"${x(hz)}\" y1=\"8\" y2=\"${h - 40}\" class=\"grid\"/>").append(text(x(hz), h - 24, String.format(Locale.US, "%.2f", hz / 1e6), "dim", "text-anchor=\"middle\""))
        }
        val from = x(max(v.hz - v.widthHz / 2, v.lowHz))
        s.append("<rect x=\"$from\" y=\"8\" width=\"${max(3, x(minOf(v.hz + v.widthHz / 2, v.highHz)) - from)}\" height=\"${h - 48}\" class=\"follow\"/>")
        s.append(text(W / 2, h - 6, "MHz, live \u00b7 blue band = the signal being measured \u00b7 click another peak to switch to it", "dim", "text-anchor=\"middle\""))
        s.append("<polyline class=\"trace\" points=\"")
        v.columns.forEachIndexed { i, db -> if (db > SignalLocator.NONE) s.append("${20 + i * (W - 40) / (v.columns.size - 1)},${y(db)} ") }
        s.append("\"/>")
        return svg(h, "Live spectrum around ${v.mhz} MHz", s.toString(), extra = "data-low=\"${v.lowHz}\" data-high=\"${v.highHz}\" data-left=\"20\" data-right=\"${W - 20}\"")
    }
}
