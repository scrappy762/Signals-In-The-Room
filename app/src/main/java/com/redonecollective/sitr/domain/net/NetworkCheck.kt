package com.redonecollective.sitr.domain.net

import com.redonecollective.sitr.domain.NetReport
import com.redonecollective.sitr.domain.NetRow
import java.net.URLDecoder
import java.util.Locale

/**
 * Network Check: lists devices on the Wi-Fi network the phone has joined and flags camera-like ones.
 *
 * This file is the pure part (parsing, scoring, reporting) so it can be unit tested. The Android side
 * that sends discovery packets lives in data/NetworkScanner. It never logs in, guesses passwords or
 * reads anyone's traffic: it only asks devices what they are, the way discovery tools do.
 */
object NetworkCheck {

    /** Ports checked on every live address. Camera and video ports, plus web pages for a banner. */
    val PORTS: List<Int> = listOf(80, 443, 554, 8554, 8000, 8080, 8899, 37777, 34567, 6668, 1935)

    /** Largest sweep: one /24 around the phone's own address. */
    const val MAX_HOSTS = 254

    data class SsdpReply(
        val server: String = "",
        val location: String = "",
        val st: String = "",
        val usn: String = "",
        val friendlyName: String = "",
        val manufacturer: String = "",
        val model: String = "",
        val deviceType: String = "",
    )

    data class OnvifReply(val xaddrs: List<String>, val scopes: List<String>) {
        val name: String get() = scopeValue(scopes, "name")
        val hardware: String get() = scopeValue(scopes, "hardware")
    }

    data class Host(
        val ip: String,
        val openPorts: Set<Int> = emptySet(),
        val httpServer: String = "",
        val httpTitle: String = "",
        val rtspServer: String = "",
        val ssdp: List<SsdpReply> = emptyList(),
        val onvif: OnvifReply? = null,
        val isGateway: Boolean = false,
    )

    data class Verdict(val camera: Boolean, val score: Int, val reasons: List<String>)

    /** Network the check ran on, for the report. */
    data class NetInfo(val ssid: String?, val ip: String, val prefix: Int, val gateway: String?)

    // ---------- addresses ----------

    fun ipToInt(ip: String): Int? {
        val parts = ip.trim().split('.')
        if (parts.size != 4) return null
        var v = 0
        for (p in parts) {
            val n = p.toIntOrNull() ?: return null
            if (n !in 0..255) return null
            v = (v shl 8) or n
        }
        return v
    }

    fun intToIp(v: Int): String =
        "${(v ushr 24) and 255}.${(v ushr 16) and 255}.${(v ushr 8) and 255}.${v and 255}"

    /**
     * Addresses to sweep: the phone's subnet, capped to the /24 around its own address on bigger
     * networks. Leaves out the network and broadcast addresses and the phone itself.
     */
    fun sweepTargets(ownIp: String, prefix: Int): List<String> {
        val own = ipToInt(ownIp) ?: return emptyList()
        val p = prefix.coerceIn(24, 30)
        val mask = if (p == 0) 0 else (-1 shl (32 - p))
        val net = own and mask
        val size = 1 shl (32 - p)
        val out = ArrayList<String>(size)
        for (i in 1 until size - 1) {
            val a = net + i
            if (a != own) out += intToIp(a)
        }
        return out
    }

    fun isPrivate(ip: String): Boolean {
        val v = ipToInt(ip) ?: return false
        val a = (v ushr 24) and 255
        val b = (v ushr 16) and 255
        return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254)
    }

    // ---------- discovery messages ----------

    const val SSDP_ADDR = "239.255.255.250"
    const val SSDP_PORT = 1900
    const val WSD_PORT = 3702

    val SSDP_SEARCH: String =
        "M-SEARCH * HTTP/1.1\r\n" +
            "HOST: 239.255.255.250:1900\r\n" +
            "MAN: \"ssdp:discover\"\r\n" +
            "MX: 2\r\n" +
            "ST: ssdp:all\r\n\r\n"

    /** WS-Discovery probe for ONVIF network video transmitters (IP cameras). */
    fun onvifProbe(messageId: String): String =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
            "<e:Envelope xmlns:e=\"http://www.w3.org/2003/05/soap-envelope\" " +
            "xmlns:w=\"http://schemas.xmlsoap.org/ws/2004/08/addressing\" " +
            "xmlns:d=\"http://schemas.xmlsoap.org/ws/2005/04/discovery\" " +
            "xmlns:dn=\"http://www.onvif.org/ver10/network/wsdl\">" +
            "<e:Header><w:MessageID>uuid:$messageId</w:MessageID>" +
            "<w:To e:mustUnderstand=\"true\">urn:schemas-xmlsoap-org:ws:2005:04:discovery</w:To>" +
            "<w:Action e:mustUnderstand=\"true\">http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</w:Action>" +
            "</e:Header><e:Body><d:Probe><d:Types>dn:NetworkVideoTransmitter</d:Types></d:Probe></e:Body>" +
            "</e:Envelope>"

    fun rtspOptions(ip: String, port: Int): String =
        "OPTIONS rtsp://$ip:$port/ RTSP/1.0\r\nCSeq: 1\r\nUser-Agent: SITR\r\n\r\n"

    fun httpGet(host: String, port: Int, path: String): String =
        "GET $path HTTP/1.0\r\nHost: $host:$port\r\nUser-Agent: SITR\r\nConnection: close\r\n\r\n"

    // ---------- parsing ----------

    /** Header lines of an HTTP-style reply (SSDP, HTTP, RTSP), keys lower-cased. */
    fun headers(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val head = text.substringBefore("\r\n\r\n").substringBefore("\n\n")
        for (line in head.lines().drop(1)) {
            val i = line.indexOf(':')
            if (i <= 0) continue
            val k = line.substring(0, i).trim().lowercase(Locale.US)
            if (k !in out) out[k] = line.substring(i + 1).trim()
        }
        return out
    }

    fun parseSsdp(text: String): SsdpReply? {
        val first = text.lineSequence().firstOrNull()?.trim().orEmpty()
        if (!first.startsWith("HTTP/1.1 200") && !first.startsWith("NOTIFY")) return null
        val h = headers(text)
        return SsdpReply(
            server = h["server"].orEmpty().take(120),
            location = h["location"].orEmpty().take(300),
            st = h["st"] ?: h["nt"].orEmpty(),
            usn = h["usn"].orEmpty().take(200),
        )
    }

    private fun tag(xml: String, name: String): String {
        val m = Regex("<(?:[A-Za-z0-9_]+:)?$name\\b[^>]*>([^<]*)</(?:[A-Za-z0-9_]+:)?$name>", RegexOption.IGNORE_CASE)
            .find(xml) ?: return ""
        return unescape(m.groupValues[1]).trim().take(120)
    }

    private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

    /** UPnP device description: friendly name, maker, model, device type. */
    fun withDescription(reply: SsdpReply, xml: String): SsdpReply = reply.copy(
        friendlyName = tag(xml, "friendlyName"),
        manufacturer = tag(xml, "manufacturer"),
        model = listOf(tag(xml, "modelName"), tag(xml, "modelNumber")).filter { it.isNotBlank() }.distinct().joinToString(" "),
        deviceType = tag(xml, "deviceType"),
    )

    fun parseOnvifProbeMatch(xml: String): OnvifReply? {
        if (!xml.contains("ProbeMatch", ignoreCase = true)) return null
        val xaddrs = tag(xml, "XAddrs").split(Regex("\\s+")).filter { it.isNotBlank() }
        val scopes = Regex("<(?:[A-Za-z0-9_]+:)?Scopes\\b[^>]*>([^<]*)</", RegexOption.IGNORE_CASE)
            .find(xml)?.groupValues?.get(1).orEmpty()
            .split(Regex("\\s+")).filter { it.isNotBlank() }
        return OnvifReply(xaddrs, scopes)
    }

    /** onvif://www.onvif.org/name/Front%20Door → "Front Door". */
    fun scopeValue(scopes: List<String>, key: String): String {
        val prefix = "onvif://www.onvif.org/$key/"
        val raw = scopes.firstOrNull { it.startsWith(prefix, ignoreCase = true) }?.substring(prefix.length) ?: return ""
        return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw).replace('_', ' ').trim().take(60)
    }

    /** Server header and page title from an HTTP reply. */
    fun parseHttp(text: String): Pair<String, String> {
        if (!text.startsWith("HTTP/")) return "" to ""
        val server = headers(text)["server"].orEmpty().take(80)
        val title = Regex("<title[^>]*>([^<]{0,200})</title>", RegexOption.IGNORE_CASE)
            .find(text)?.groupValues?.get(1)?.let(::unescape)?.replace(Regex("\\s+"), " ")?.trim()?.take(80).orEmpty()
        return server to title
    }

    /** Server header from an RTSP reply, or "RTSP" when it answered without one. Blank if not RTSP. */
    fun parseRtsp(text: String): String {
        if (!text.startsWith("RTSP/")) return ""
        return headers(text)["server"]?.take(80)?.ifBlank { null } ?: "RTSP"
    }

    /** Host and port of an http:// URL on the local network, for fetching a UPnP description. */
    fun splitHttpUrl(url: String): Triple<String, Int, String>? {
        val m = Regex("^http://([0-9.]+)(?::(\\d+))?(/[^\\s]*)?$", RegexOption.IGNORE_CASE).find(url.trim()) ?: return null
        val host = m.groupValues[1]
        val port = m.groupValues[2].toIntOrNull() ?: 80
        val path = m.groupValues[3].ifBlank { "/" }
        return Triple(host, port, path)
    }

    // ---------- scoring ----------

    /** Camera and video makers, matched as words in names, banners and descriptions. */
    val CAMERA_MAKERS: List<Pair<String, String>> = listOf(
        "hikvision" to "Hikvision", "hikvisi" to "Hikvision", "dahua" to "Dahua", "reolink" to "Reolink",
        "wyze" to "Wyze", "amcrest" to "Amcrest", "foscam" to "Foscam", "ezviz" to "EZVIZ",
        "lorex" to "Lorex", "swann" to "Swann", "uniview" to "Uniview", "axis" to "Axis",
        "hanwha" to "Hanwha", "vivotek" to "Vivotek", "tapo" to "TP-Link Tapo", "eufy" to "eufy",
        "arlo" to "Arlo", "imou" to "Imou", "annke" to "Annke", "xmeye" to "XMEye",
        "sricam" to "Sricam", "wansview" to "Wansview", "v380" to "V380", "icsee" to "iCSee",
        "yoosee" to "Yoosee", "blink" to "Blink", "ipcam" to "IP camera", "netcam" to "Network camera",
    )

    private val CAMERA_WORDS = Regex(
        "\\b(camera|cam|ipc|nvr|dvr|webcam|network video|video server|surveillance|cctv|onvif)\\b",
        RegexOption.IGNORE_CASE,
    )

    private val VENDOR_PORTS = mapOf(
        8000 to "Port 8000 open (Hikvision-style camera service)",
        37777 to "Port 37777 open (Dahua-style camera service)",
        34567 to "Port 34567 open (XMEye-style DVR/camera service)",
        8899 to "Port 8899 open (common on low-cost ONVIF cameras)",
    )

    fun textOf(h: Host): String = buildString {
        append(h.httpServer).append(' ').append(h.httpTitle).append(' ').append(h.rtspServer).append(' ')
        h.ssdp.forEach { append(it.server).append(' ').append(it.friendlyName).append(' ').append(it.manufacturer).append(' ').append(it.model).append(' ').append(it.deviceType).append(' ') }
        h.onvif?.let { append(it.name).append(' ').append(it.hardware).append(' ') }
    }

    fun makerOf(h: Host): String? {
        val t = textOf(h).lowercase(Locale.US)
        return CAMERA_MAKERS.firstOrNull { (k, _) -> Regex("\\b$k").containsMatchIn(t) }?.second
    }

    fun classify(h: Host): Verdict {
        var score = 0
        val why = ArrayList<String>()
        if (h.onvif != null) {
            score += 60; why += "Answers ONVIF camera discovery"
        }
        val rtspPort = h.openPorts.any { it == 554 || it == 8554 }
        if (h.rtspServer.isNotBlank()) {
            score += 45; why += "Video stream server (RTSP) answers"
        } else if (rtspPort) {
            score += 35; why += "Video stream port (RTSP) open"
        }
        makerOf(h)?.let { score += 40; why += "Camera maker: $it" }
        if (h.ssdp.any { CAMERA_WORDS.containsMatchIn(it.deviceType + " " + it.friendlyName + " " + it.model) }) {
            score += 30; why += "Describes itself as a camera or video device"
        } else if (CAMERA_WORDS.containsMatchIn(h.httpTitle + " " + h.httpServer)) {
            score += 20; why += "Web page looks like a camera or recorder login"
        }
        for ((port, text) in VENDOR_PORTS) if (port in h.openPorts) { score += 25; why += text }
        if (6668 in h.openPorts) { score += 10; why += "Port 6668 open (Tuya smart device; some are cameras)" }
        if (1935 in h.openPorts) { score += 10; why += "Port 1935 open (live video streaming)" }
        return Verdict(camera = score >= 40, score = score, reasons = why)
    }

    /** Best short name for a device: its own name, then maker and model, then its web banner. */
    fun nameOf(h: Host): String {
        val parts = LinkedHashSet<String>()
        h.onvif?.name?.takeIf { it.isNotBlank() }?.let(parts::add)
        h.ssdp.firstOrNull { it.friendlyName.isNotBlank() }?.friendlyName?.let(parts::add)
        h.ssdp.firstOrNull { it.manufacturer.isNotBlank() }?.let { parts.add(listOf(it.manufacturer, it.model).filter(String::isNotBlank).joinToString(" ")) }
        h.onvif?.hardware?.takeIf { it.isNotBlank() }?.let(parts::add)
        if (parts.isEmpty()) h.httpTitle.takeIf { it.isNotBlank() }?.let(parts::add)
        if (parts.isEmpty()) h.httpServer.takeIf { it.isNotBlank() }?.let(parts::add)
        if (parts.isEmpty()) h.ssdp.firstOrNull { it.server.isNotBlank() }?.server?.let(parts::add)
        val name = parts.joinToString(" · ").take(70)
        return when {
            h.isGateway && name.isBlank() -> "Router / gateway"
            h.isGateway -> "Router / gateway · $name"
            name.isBlank() -> "Unnamed device"
            else -> name
        }
    }

    private val PORT_NAMES = mapOf(
        80 to "web", 443 to "web (TLS)", 554 to "RTSP", 8554 to "RTSP", 8000 to "8000", 8080 to "web 8080",
        8899 to "8899", 37777 to "37777", 34567 to "34567", 6668 to "Tuya", 1935 to "RTMP",
    )

    fun servicesOf(h: Host): String {
        val s = LinkedHashSet<String>()
        if (h.onvif != null) s += "ONVIF"
        if (h.ssdp.isNotEmpty()) s += "UPnP"
        h.openPorts.sorted().forEach { p -> PORT_NAMES[p]?.let(s::add) }
        return s.joinToString(", ").ifBlank { "—" }
    }

    /** Camera-like first, then by score, then by address. */
    fun ranked(hosts: List<Host>): List<Pair<Host, Verdict>> =
        hosts.map { it to classify(it) }.sortedWith(
            compareByDescending<Pair<Host, Verdict>> { it.second.camera }
                .thenByDescending { it.second.score }
                .thenBy { ipToInt(it.first.ip)?.toLong()?.and(0xffffffffL) ?: Long.MAX_VALUE },
        )

    const val LIMITS =
        "Network Check sends discovery requests on the joined network and checks a short list of camera " +
            "and web ports. It does not log in, guess passwords or read anyone's traffic. Devices on a " +
            "different or hidden network, devices that block discovery, and networks that keep guests " +
            "apart (client isolation) will not show up. A flag is a lead to follow up, not proof of a camera."

    /** Report section: summary rows, a device table and the limits line. Null when no check has run. */
    fun reportModel(
        hosts: List<Host>,
        info: NetInfo,
        ranAt: String,
        seconds: Int,
    ): Pair<String, NetReport> {
        val ranked = ranked(hosts)
        val flagged = ranked.count { it.second.camera }
        val facts = listOf(
            "Network" to (info.ssid?.takeIf { it.isNotBlank() } ?: "Joined Wi-Fi (name hidden)"),
            "Addresses" to "${info.ip}/${info.prefix}, gateway ${info.gateway ?: "unknown"}",
            "Checked" to "$ranAt · ${seconds}s",
            "Found" to "${hosts.size} device${if (hosts.size == 1) "" else "s"} · $flagged camera-like",
        )
        val rows = ranked.map { (h, v) ->
            NetRow(
                ip = h.ip,
                name = nameOf(h),
                services = servicesOf(h),
                why = v.reasons.joinToString("; ").ifBlank { if (h.isGateway) "Network router" else "—" },
                flagged = v.camera,
            )
        }
        val text = buildString {
            facts.forEach { (k, v) -> append(k).append(": ").append(v).append('\n') }
            append('\n')
            if (rows.isEmpty()) append("No other devices answered on this network.\n")
            rows.forEach { r ->
                append(if (r.flagged) "[CAMERA-LIKE] " else "").append(r.ip).append("  ").append(r.name)
                    .append("  (").append(r.services).append(")")
                if (r.why != "—") append("  ").append(r.why)
                append('\n')
            }
            append('\n').append(LIMITS)
        }
        return text to NetReport(facts = facts, rows = rows, limits = LIMITS)
    }

    private fun cell(s: String): String = "\"" + s.replace("\"", "\"\"") + "\""

    fun csv(hosts: List<Host>, info: NetInfo?): String = buildString {
        append("ip,camera_like,score,name,services,open_ports,http_server,http_title,rtsp_server,onvif_name,onvif_hardware,upnp_manufacturer,upnp_model,gateway,network\n")
        for ((h, v) in ranked(hosts)) {
            val up = h.ssdp.firstOrNull { it.manufacturer.isNotBlank() || it.model.isNotBlank() }
            append(listOf(
                h.ip, v.camera.toString(), v.score.toString(), nameOf(h), servicesOf(h),
                h.openPorts.sorted().joinToString(" "), h.httpServer, h.httpTitle, h.rtspServer,
                h.onvif?.name.orEmpty(), h.onvif?.hardware.orEmpty(), up?.manufacturer.orEmpty(), up?.model.orEmpty(),
                h.isGateway.toString(), info?.ssid.orEmpty(),
            ).joinToString(",") { cell(it) }).append('\n')
        }
    }
}
