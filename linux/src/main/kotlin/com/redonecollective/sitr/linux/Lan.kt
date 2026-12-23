package com.redonecollective.sitr.linux

import com.redonecollective.sitr.domain.MacUtil
import com.redonecollective.sitr.domain.OuiLookup
import com.redonecollective.sitr.domain.net.NetworkCheck
import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.StandardSocketOptions
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** A network this laptop has joined, by Wi-Fi or by cable. */
data class JoinedNetwork(val iface: String, val wifi: Boolean, val ssid: String, val ip: String, val prefix: Int, val gateway: String?, val mac: String) {
    val label: String get() = ssid.ifEmpty { if (wifi) "Joined Wi-Fi" else "Wired network" }
}

/** One device found on the client's network. */
@Serializable
data class LanHost(
    val ip: String,
    val mac: String = "",
    val vendor: String? = null,
    val random: Boolean = false,
    val name: String = "",
    val services: String = "",
    val ports: List<Int> = emptyList(),
    val camera: Boolean = false,
    val score: Int = 0,
    val reasons: List<String> = emptyList(),
    val gateway: Boolean = false,
)

/** A finished scan of one network. */
@Serializable
data class LanScan(
    val network: String,
    val wifi: Boolean,
    val iface: String,
    val ip: String,
    val prefix: Int,
    val gateway: String? = null,
    /** This laptop's own address on it, so its traffic is not mistaken for a client's. */
    val ownMac: String = "",
    val at: Long,
    val seconds: Int = 0,
    val hosts: List<LanHost> = emptyList(),
) {
    /** A later scan of the same network takes the place of this one. */
    fun sameNetwork(o: LanScan) = network == o.network && gateway == o.gateway
}

object Networks {
    private const val SYS = "/sys/class/net"

    /** Joined networks on real adapters. Virtual ones, such as a VPN or containers, are left out. */
    fun joined(): List<JoinedNetwork> = NetworkInterface.getNetworkInterfaces().asSequence()
        .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) && File("$SYS/${it.name}/device").exists() }
        .mapNotNull { n ->
            val at = n.interfaceAddresses.firstOrNull { it.address is Inet4Address } ?: return@mapNotNull null
            val wifi = File("$SYS/${n.name}/phy80211").exists()
            JoinedNetwork(n.name, wifi, if (wifi) ssid(n.name) else "", at.address.hostAddress, at.networkPrefixLength.toInt(), gateway(read("/proc/net/route"), n.name), mac(n))
        }.sortedBy { it.iface }.toList()

    private fun mac(n: NetworkInterface) = n.hardwareAddress?.joinToString(":") { "%02X".format(it) }.orEmpty()

    fun read(path: String): String = runCatching { File(path).readText() }.getOrDefault("")

    /** The default route's gateway in `/proc/net/route`, where addresses are little-endian hex. */
    fun gateway(table: String, iface: String): String? = table.lines().drop(1).map { it.trim().split(Regex("\\s+")) }
        .firstOrNull { it.size > 3 && it[0] == iface && it[1] == "00000000" && it[2] != "00000000" }
        ?.get(2)?.toLongOrNull(16)?.let { v -> (0..3).joinToString(".") { "${v shr (8 * it) and 255}" } }

    /** Addresses that answered at the hardware level, from `/proc/net/arp`. This finds devices that answer nothing else. */
    fun neighbours(table: String, iface: String): Map<String, String> = table.lines().drop(1).map { it.trim().split(Regex("\\s+")) }
        .filter { it.size >= 6 && it[5] == iface && (it[2].removePrefix("0x").toIntOrNull(16) ?: 0) and 2 != 0 && it[3] != "00:00:00:00:00:00" }
        .associate { it[0] to it[3].uppercase() }

    private fun ssid(iface: String): String {
        val iw = Hardware.onPath("iw") ?: return ""
        return runCatching {
            val p = ProcessBuilder(iw, "dev", iface, "link").redirectErrorStream(true).start()
            if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly()
            ssidOf(p.inputStream.bufferedReader().readText())
        }.getOrDefault("")
    }

    /** `iw` writes bytes outside plain ASCII as \xNN. */
    fun ssidOf(text: String): String {
        val raw = Regex("^\\s*SSID: (.*)$", RegexOption.MULTILINE).find(text)?.groupValues?.get(1) ?: return ""
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < raw.length) {
            val hex = if (raw.startsWith("\\x", i) && i + 4 <= raw.length) raw.substring(i + 2, i + 4).toIntOrNull(16) else null
            if (hex != null) { out.write(hex); i += 4 } else { out.write(raw[i].toString().toByteArray()); i++ }
        }
        return out.toByteArray().decodeToString().map { if (it.isISOControl()) '\uFFFD' else it }.joinToString("")
    }
}

/** Asking one address for its own name, the way Apple, Linux and Windows computers answer it. */
object NameQueries {
    const val MDNS_PORT = 5353
    const val NETBIOS_PORT = 137

    fun mdns(ip: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        for (label in ip.split('.').reversed() + listOf("in-addr", "arpa")) { out.write(label.length); out.write(label.toByteArray()) }
        // Pointer record, with the bit that asks for the reply to come straight back.
        out.write(byteArrayOf(0, 0, 12, 0x80.toByte(), 1))
        return out.toByteArray()
    }

    /** The name in a pointer answer, without its ".local". */
    fun mdnsName(b: ByteArray): String = runCatching {
        if (u16(b, 2) and 0x8000 == 0) return ""
        var at = 12
        repeat(u16(b, 4)) { at = name(b, at).second + 4 }
        repeat(u16(b, 6)) {
            at = name(b, at).second
            val type = u16(b, at)
            val size = u16(b, at + 8)
            at += 10
            if (type == 12) return clean(name(b, at).first.removeSuffix(".local"))
            at += size
        }
        ""
    }.getOrDefault("")

    /** A name and where the next field starts. Names can jump back to an earlier one, so jumps are counted. */
    private fun name(b: ByteArray, start: Int): Pair<String, Int> {
        val labels = ArrayList<String>()
        var at = start
        var end = -1
        var jumps = 0
        while (true) {
            val n = b[at].toInt() and 255
            if (n == 0) { if (end < 0) end = at + 1; break }
            if (n and 0xC0 == 0xC0) {
                if (end < 0) end = at + 2
                require(++jumps < 20)
                at = u16(b, at) and 0x3FFF
            } else {
                labels += String(b, at + 1, n, Charsets.UTF_8)
                at += n + 1
            }
        }
        return labels.joinToString(".") to end
    }

    fun netbios(): ByteArray = byteArrayOf(0x53, 0x49, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0x20) + "CK".toByteArray() + ByteArray(30) { 'A'.code.toByte() } + byteArrayOf(0, 0, 0x21, 0, 1)

    /** The computer's name from a NetBIOS status reply: the first entry that is not a workgroup. */
    fun netbiosName(b: ByteArray): String {
        if (b.size < 57 || u16(b, 2) and 0x8000 == 0) return ""
        for (i in 0 until (b[56].toInt() and 255)) {
            val at = 57 + 18 * i
            if (at + 18 > b.size) break
            if (b[at + 15].toInt() == 0 && u16(b, at + 16) and 0x8000 == 0) return clean(String(b, at, 15, Charsets.ISO_8859_1))
        }
        return ""
    }

    private fun clean(s: String) = s.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim().take(60)
    private fun u16(b: ByteArray, i: Int) = (b[i].toInt() and 255 shl 8) or (b[i + 1].toInt() and 255)
}

data class LanState(val running: Boolean = false, val progress: Float = 0f, val phase: String = "", val message: String = "")

/**
 * Lists the devices on a network this laptop has joined. The questions asked and the camera scoring are the phone
 * app's Network Check. Linux also shows hardware addresses, so what is found here can be matched to what was heard
 * on the air. This sends packets, unlike everything else in the app. It never logs in or reads traffic.
 */
class LanScanner {
    @Volatile var state = LanState()
        private set
    @Volatile private var stop = false

    private class Stopped : Exception()

    /** Starts a scan. [done] gets the result, on another thread, only when it ran to the end. */
    @Synchronized
    fun start(net: JoinedNetwork, done: (LanScan) -> Unit) {
        if (state.running) return
        stop = false
        state = LanState(running = true, phase = "Starting\u2026")
        Thread({
            state = try {
                val scan = scan(net)
                done(scan)
                LanState(message = if (scan.hosts.none { !it.gateway }) "No other devices answered. The network may keep guests apart." else "")
            } catch (e: Stopped) {
                LanState(message = "The network scan was stopped. Nothing from it was saved.")
            } catch (e: Exception) {
                LanState(message = "The network scan failed: ${e.message ?: e.javaClass.simpleName}")
            }
        }, "lan").apply { isDaemon = true; start() }
    }

    fun stop() { stop = true }

    private fun check() { if (stop) throw Stopped() }
    private fun at(progress: Float, phase: String) { check(); state = state.copy(progress = progress, phase = phase) }

    fun scan(net: JoinedNetwork): LanScan {
        val began = System.currentTimeMillis()
        val pool = Executors.newFixedThreadPool(48) { r -> Thread(r, "lan-worker").apply { isDaemon = true } }
        fun <T> all(work: List<() -> T>): List<T> = pool.invokeAll(work.map { Callable { it() } }).map { it.get() }
        try {
            at(0.02f, "Asking devices to announce themselves")
            val ssdp = ConcurrentHashMap<String, MutableList<NetworkCheck.SsdpReply>>()
            val onvif = ConcurrentHashMap<String, NetworkCheck.OnvifReply>()
            all(listOf<() -> Unit>(
                { for ((ip, b) in ask(net, group(NetworkCheck.SSDP_PORT, NetworkCheck.SSDP_SEARCH))) NetworkCheck.parseSsdp(b.decodeToString())?.let { ssdp.getOrPut(ip) { mutableListOf() } += it } },
                { for ((ip, b) in ask(net, group(NetworkCheck.WSD_PORT, NetworkCheck.onvifProbe(UUID.randomUUID().toString())))) NetworkCheck.parseOnvifProbeMatch(b.decodeToString())?.let { onvif[ip] = it } },
            ))

            val targets = NetworkCheck.sweepTargets(net.ip, net.prefix)
            val open = ConcurrentHashMap<String, Set<Int>>()
            val count = AtomicInteger()
            all(targets.map { ip ->
                {
                    val found = HashSet<Int>()
                    var seen = false
                    for ((i, port) in NetworkCheck.PORTS.withIndex()) {
                        if (stop) break
                        val answer = probe(net, ip, port)
                        if (answer != null) seen = true
                        if (answer == true) found += port
                        // An address silent on the first ports is either empty or, if the hardware answered, checked below.
                        if (!seen && i == QUICK - 1) break
                    }
                    if (seen) open[ip] = found
                    val n = count.incrementAndGet()
                    if (!stop) state = state.copy(progress = 0.15f + 0.55f * n / targets.size, phase = "Checking addresses, $n of ${targets.size}")
                }
            })
            check()
            val macs = Networks.neighbours(Networks.read("/proc/net/arp"), net.iface).filterKeys { it in targets || it == net.gateway }
            at(0.72f, "Checking quiet devices")
            all((macs.keys - open.keys).map { ip -> { open[ip] = NetworkCheck.PORTS.drop(QUICK).filter { !stop && probe(net, ip, it) == true }.toSet() } })

            at(0.8f, "Reading device names")
            val found = (open.keys + macs.keys + ssdp.keys + onvif.keys + listOfNotNull(net.gateway)).filter { NetworkCheck.isPrivate(it) || it in targets || it == net.gateway }.filter { it != net.ip }.distinct()
            val names = names(net, found)
            check()
            val hosts = all(found.map { ip -> { describe(net, ip, open[ip].orEmpty(), ssdp[ip].orEmpty(), onvif[ip]) } })
            check()
            return LanScan(
                net.label, net.wifi, net.iface, net.ip, net.prefix, net.gateway, net.mac, began, ((System.currentTimeMillis() - began) / 1000).toInt(),
                rank(hosts.map { host(it, macs[it.ip].orEmpty(), names[it.ip].orEmpty()) }),
            )
        } finally {
            pool.shutdownNow()
        }
    }

    private fun describe(net: JoinedNetwork, ip: String, open: Set<Int>, ssdp: List<NetworkCheck.SsdpReply>, onvif: NetworkCheck.OnvifReply?): NetworkCheck.Host {
        var server = ""
        var title = ""
        for (port in listOf(80, 8080)) if (port in open && title.isBlank()) {
            val (s, t) = NetworkCheck.parseHttp(request(net, ip, port, NetworkCheck.httpGet(ip, port, "/")))
            if (server.isBlank()) server = s
            title = t
        }
        val rtsp = listOf(554, 8554).filter { it in open }.firstNotNullOfOrNull { p -> NetworkCheck.parseRtsp(request(net, ip, p, NetworkCheck.rtspOptions(ip, p))).ifBlank { null } }.orEmpty()
        val described = ssdp.distinctBy { it.location }.take(3).map { reply ->
            // Only followed back to the device that sent it.
            val u = NetworkCheck.splitHttpUrl(reply.location)?.takeIf { it.first == ip } ?: return@map reply
            NetworkCheck.withDescription(reply, request(net, u.first, u.second, NetworkCheck.httpGet(u.first, u.second, u.third), 64 * 1024))
        }
        return NetworkCheck.Host(ip, open, server, title, rtsp, described, onvif, isGateway = ip == net.gateway)
    }

    private fun names(net: JoinedNetwork, ips: List<String>): Map<String, String> {
        val out = HashMap<String, String>()
        val ask = ips.flatMap { listOf(Triple(it, NameQueries.MDNS_PORT, NameQueries.mdns(it)), Triple(it, NameQueries.NETBIOS_PORT, NameQueries.netbios())) }
        for ((ip, b) in ask(net, ask, 1_500)) {
            val name = NameQueries.mdnsName(b).ifEmpty { NameQueries.netbiosName(b) }
            if (name.isNotEmpty() && ip in ips) out.putIfAbsent(ip, name)
        }
        return out
    }

    /** True for an open port, false for one refused, null for silence. A refusal still proves something is there. */
    private fun probe(net: JoinedNetwork, ip: String, port: Int): Boolean? = Socket().use { s ->
        try {
            s.bind(InetSocketAddress(net.ip, 0))
            s.connect(InetSocketAddress(ip, port), CONNECT_MS)
            true
        } catch (e: java.net.NoRouteToHostException) {
            null
        } catch (e: java.net.ConnectException) {
            if (e.message?.contains("refused", ignoreCase = true) == true) false else null
        } catch (e: java.io.IOException) {
            null
        }
    }

    private fun request(net: JoinedNetwork, ip: String, port: Int, text: String, max: Int = 8 * 1024): String = Socket().use { s ->
        val out = ByteArrayOutputStream()
        try {
            s.bind(InetSocketAddress(net.ip, 0))
            s.connect(InetSocketAddress(ip, port), CONNECT_MS * 4)
            s.soTimeout = 1_500
            s.getOutputStream().apply { write(text.toByteArray(Charsets.ISO_8859_1)); flush() }
            val buf = ByteArray(4096)
            // A device feeding one byte at a time does not hold up the scan.
            val until = System.currentTimeMillis() + 5_000
            while (out.size() < max && System.currentTimeMillis() < until && !stop) {
                val n = s.getInputStream().read(buf)
                if (n <= 0) break
                out.write(buf, 0, minOf(n, max - out.size()))
            }
        } catch (e: java.io.IOException) {
            // Whatever arrived before it stopped is still useful.
        }
        out.toString(Charsets.UTF_8)
    }

    private fun group(port: Int, message: String) = List(2) { Triple(NetworkCheck.SSDP_ADDR, port, message.toByteArray()) }

    /** Sends each packet from this network's adapter and collects what comes back. */
    private fun ask(net: JoinedNetwork, packets: List<Triple<String, Int, ByteArray>>, listenMs: Long = 3_000): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        runCatching {
            DatagramSocket(InetSocketAddress(net.ip, 0)).use { s ->
                NetworkInterface.getByName(net.iface)?.let { s.setOption(StandardSocketOptions.IP_MULTICAST_IF, it) }
                s.soTimeout = 200
                for ((ip, port, data) in packets) runCatching { s.send(DatagramPacket(data, data.size, InetAddress.getByName(ip), port)) }
                val buf = ByteArray(16 * 1024)
                val until = System.currentTimeMillis() + listenMs
                while (System.currentTimeMillis() < until && out.size < 2_000 && !stop) {
                    val p = DatagramPacket(buf, buf.size)
                    try { s.receive(p) } catch (e: SocketTimeoutException) { continue } catch (e: java.net.PortUnreachableException) { continue }
                    out += p.address.hostAddress to p.data.copyOf(p.length)
                }
            }
        }
        return out
    }

    companion object {
        private const val CONNECT_MS = 300
        private const val QUICK = 3

        /** Puts what a device said together with who made its network hardware. */
        fun host(h: NetworkCheck.Host, mac: String, name: String): LanHost {
            val verdict = NetworkCheck.classify(h)
            val vendor = mac.ifEmpty { null }?.let(OuiLookup::vendor)
            val maker = if (NetworkCheck.makerOf(h) != null) null else NetworkCheck.CAMERA_MAKERS.firstOrNull { (k, _) -> vendor != null && Regex("\\b$k", RegexOption.IGNORE_CASE).containsMatchIn(vendor) }?.second
            val said = NetworkCheck.nameOf(h).takeIf { it != "Unnamed device" }.orEmpty()
            return LanHost(
                ip = h.ip, mac = mac, vendor = vendor, random = mac.isNotEmpty() && MacUtil.isRandomized(mac),
                name = listOf(said, name).filter { it.isNotBlank() }.distinct().joinToString(" \u00b7 "),
                services = NetworkCheck.servicesOf(h).takeIf { it != "\u2014" }.orEmpty(), ports = h.openPorts.sorted(),
                camera = verdict.camera || maker != null, score = verdict.score + if (maker != null) 40 else 0,
                reasons = verdict.reasons + listOfNotNull(maker?.let { "Network hardware made by a camera company: $it" }), gateway = h.isGateway,
            )
        }

        fun rank(hosts: List<LanHost>): List<LanHost> =
            hosts.sortedWith(compareBy<LanHost>({ !it.camera }, { -it.score }).thenBy { (NetworkCheck.ipToInt(it.ip) ?: 0).toLong() and 0xffffffffL })
    }
}

/** What was heard on the air against what answered on the client's network, matched by hardware address. */
class Reconciled(job: Job) {
    private val own = job.ownMacs
    private val hosts = job.lan.flatMap { it.hosts }.filter { it.mac.isNotEmpty() }
    private val known = hosts.map { it.mac }.toSet()
    private val air = job.stations.keys + job.aps.keys + job.stations.values.mapNotNull { it.bssid }
    val both: List<LanHost> = hosts.filter { it.mac in air }.distinctBy { it.mac }
    val wireOnly: List<LanHost> = hosts.filter { it.mac !in air }.distinctBy { it.mac }

    /** On a scanned client network by radio, but silent when asked. */
    val airOnly: List<StationRecord> = job.stations.values.filter { s ->
        val ssid = s.bssid?.let { job.aps[it]?.ssid }.orEmpty()
        ssid.isNotEmpty() && job.lan.any { it.network == ssid } && s.mac !in known && s.mac !in own
    }
}
