package com.redonecollective.sitr.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import com.redonecollective.sitr.domain.net.NetworkCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Android side of Network Check. Works only on the Wi-Fi network the phone has joined, and every
 * socket is bound to that network. Sends SSDP and ONVIF discovery, then a short TCP port check per
 * address, then reads one web banner and one RTSP OPTIONS reply where those ports are open.
 * No logins, no password guesses, no traffic capture.
 */
class NetworkScanner(private val context: Context) {

    data class Joined(val info: NetworkCheck.NetInfo, val network: Network)

    /** The joined Wi-Fi network with an IPv4 address, or null. */
    fun joinedWifi(): Joined? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        @Suppress("DEPRECATION")
        val nets = cm.allNetworks
        for (n in nets) {
            val caps = cm.getNetworkCapabilities(n) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
            val lp: LinkProperties = cm.getLinkProperties(n) ?: continue
            val la = lp.linkAddresses.firstOrNull { it.address is Inet4Address } ?: continue
            val gw = lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
            return Joined(
                NetworkCheck.NetInfo(ssid = ssid(), ip = la.address.hostAddress ?: continue, prefix = la.prefixLength, gateway = gw),
                n,
            )
        }
        return null
    }

    private fun ssid(): String? {
        val wm = context.applicationContext.getSystemService(WifiManager::class.java) ?: return null
        @Suppress("DEPRECATION")
        val raw = runCatching { wm.connectionInfo?.ssid }.getOrNull() ?: return null
        val s = raw.trim().removePrefix("\"").removeSuffix("\"")
        return s.takeUnless { it.isBlank() || it == "<unknown ssid>" }
    }

    /**
     * Runs the whole check. [progress] gets a 0–1 fraction and a short phase line.
     * Cancelling the calling coroutine stops it between steps.
     */
    suspend fun scan(joined: Joined, progress: (Float, String) -> Unit): List<NetworkCheck.Host> = withContext(Dispatchers.IO) {
        val net = joined.network
        val info = joined.info
        val ssdp = ConcurrentHashMap<String, MutableList<NetworkCheck.SsdpReply>>()
        val onvif = ConcurrentHashMap<String, NetworkCheck.OnvifReply>()

        val wm = context.applicationContext.getSystemService(WifiManager::class.java)
        val lock = wm?.createMulticastLock("sitr-network-check")?.apply { setReferenceCounted(false) }
        try {
            runCatching { lock?.acquire() }
            progress(0.02f, "Asking devices to announce themselves…")
            coroutineScope {
                val a = async { multicast(net, NetworkCheck.SSDP_PORT, NetworkCheck.SSDP_SEARCH) }
                val b = async { multicast(net, NetworkCheck.WSD_PORT, NetworkCheck.onvifProbe(UUID.randomUUID().toString())) }
                for ((ip, text) in a.await()) {
                    NetworkCheck.parseSsdp(text)?.let { ssdp.getOrPut(ip) { mutableListOf() }.add(it) }
                }
                for ((ip, text) in b.await()) {
                    NetworkCheck.parseOnvifProbeMatch(text)?.let { onvif[ip] = it }
                }
            }
        } finally {
            runCatching { lock?.release() }
        }
        coroutineContext.ensureActive()

        // Port check across the subnet. A refused connection still proves the address is in use.
        val targets = NetworkCheck.sweepTargets(info.ip, info.prefix)
        val alive = ConcurrentHashMap<String, MutableSet<Int>>()
        val gate = Semaphore(48)
        var done = 0
        val total = targets.size.coerceAtLeast(1)
        coroutineScope {
            targets.map { ip ->
                async {
                    gate.withPermit {
                        coroutineContext.ensureActive()
                        var seen = false
                        val open = HashSet<Int>()
                        for (port in NetworkCheck.PORTS) {
                            when (probe(net, ip, port)) {
                                Probe.OPEN -> { open += port; seen = true }
                                Probe.REFUSED -> seen = true
                                Probe.SILENT -> Unit
                            }
                            // An address that stays silent on the first ports is very likely empty.
                            if (!seen && port == NetworkCheck.PORTS[2]) break
                        }
                        if (seen) alive[ip] = open
                        synchronized(this@NetworkScanner) {
                            done++
                            if (done % 8 == 0 || done == total) {
                                progress(0.10f + 0.70f * done / total, "Checking addresses $done of $total…")
                            }
                        }
                    }
                }
            }.awaitAll()
        }
        coroutineContext.ensureActive()

        val all = LinkedHashSet<String>()
        all += alive.keys
        all += ssdp.keys.filter { NetworkCheck.isPrivate(it) && it != info.ip }
        all += onvif.keys.filter { NetworkCheck.isPrivate(it) && it != info.ip }
        val gw = info.gateway
        if (gw != null && gw != info.ip) all += gw

        progress(0.82f, "Reading device names…")
        val hosts = coroutineScope {
            all.map { ip ->
                async {
                    gate.withPermit {
                        val open = alive[ip].orEmpty()
                        var server = ""
                        var title = ""
                        for (port in listOf(80, 8080)) {
                            if (port !in open || title.isNotBlank()) continue
                            val (sv, tt) = NetworkCheck.parseHttp(request(net, ip, port, NetworkCheck.httpGet(ip, port, "/")))
                            if (server.isBlank()) server = sv
                            title = tt
                        }
                        var rtsp = ""
                        for (port in listOf(554, 8554)) {
                            if (port !in open || rtsp.isNotBlank()) continue
                            rtsp = NetworkCheck.parseRtsp(request(net, ip, port, NetworkCheck.rtspOptions(ip, port)))
                        }
                        val described = ssdp[ip].orEmpty().distinctBy { it.location }.take(3).map { reply ->
                            val u = NetworkCheck.splitHttpUrl(reply.location)
                            if (u == null || u.first != ip) reply
                            else NetworkCheck.withDescription(reply, request(net, u.first, u.second, NetworkCheck.httpGet(u.first, u.second, u.third), max = 64 * 1024))
                        }
                        NetworkCheck.Host(
                            ip = ip,
                            openPorts = open,
                            httpServer = server,
                            httpTitle = title,
                            rtspServer = rtsp,
                            ssdp = described,
                            onvif = onvif[ip],
                            isGateway = ip == info.gateway,
                        )
                    }
                }
            }.awaitAll()
        }
        progress(1f, "Done")
        hosts
    }

    private enum class Probe { OPEN, REFUSED, SILENT }

    private fun probe(net: Network, ip: String, port: Int): Probe {
        val s: Socket = runCatching { net.socketFactory.createSocket() }.getOrNull() ?: return Probe.SILENT
        return try {
            s.connect(InetSocketAddress(InetAddress.getByName(ip), port), CONNECT_MS)
            Probe.OPEN
        } catch (e: ConnectException) {
            // ECONNREFUSED means something is at that address. Unreachable hosts also throw
            // ConnectException on some phones, so only a "refused" message counts.
            if (e.message?.contains("refused", ignoreCase = true) == true) Probe.REFUSED else Probe.SILENT
        } catch (_: Exception) {
            Probe.SILENT
        } finally {
            runCatching { s.close() }
        }
    }

    /** One request on a fresh socket; returns up to [max] bytes of the reply as text, or "". */
    private fun request(net: Network, ip: String, port: Int, text: String, max: Int = 8 * 1024): String {
        val s: Socket = runCatching { net.socketFactory.createSocket() }.getOrNull() ?: return ""
        return try {
            s.connect(InetSocketAddress(InetAddress.getByName(ip), port), CONNECT_MS * 4)
            s.soTimeout = READ_MS
            s.getOutputStream().apply { write(text.toByteArray(Charsets.ISO_8859_1)); flush() }
            val input = s.getInputStream()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (out.size() < max) {
                val n = try { input.read(buf) } catch (_: SocketTimeoutException) { -1 }
                if (n <= 0) break
                out.write(buf, 0, minOf(n, max - out.size()))
            }
            out.toString(Charsets.ISO_8859_1.name())
        } catch (_: Exception) {
            ""
        } finally {
            runCatching { s.close() }
        }
    }

    /** Sends [message] to the discovery group twice and collects replies for a few seconds. */
    private fun multicast(net: Network, port: Int, message: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val sock = runCatching { DatagramSocket(null as java.net.SocketAddress?) }.getOrNull() ?: return out
        try {
            sock.reuseAddress = true
            sock.bind(InetSocketAddress(0))
            runCatching { net.bindSocket(sock) }
            sock.soTimeout = 250
            val group = InetAddress.getByName(NetworkCheck.SSDP_ADDR)
            val bytes = message.toByteArray(Charsets.UTF_8)
            repeat(2) { runCatching { sock.send(DatagramPacket(bytes, bytes.size, group, port)) } }
            val buf = ByteArray(16 * 1024)
            val end = System.currentTimeMillis() + LISTEN_MS
            while (System.currentTimeMillis() < end && out.size < 512) {
                val pkt = DatagramPacket(buf, buf.size)
                try {
                    sock.receive(pkt)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                val ip = pkt.address?.hostAddress ?: continue
                out += ip to String(pkt.data, 0, pkt.length, Charsets.UTF_8)
            }
        } catch (_: Exception) {
            // Discovery is best effort; the port check still runs.
        } finally {
            runCatching { sock.close() }
        }
        return out
    }

    private companion object {
        const val CONNECT_MS = 300
        const val READ_MS = 1500
        const val LISTEN_MS = 3000L
    }
}
