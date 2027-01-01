package com.redonecollective.sitr.linux

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Serves the screens to this laptop only. It listens on 127.0.0.1, and every request for data needs a key made
 * at startup, so other users and web pages open in a browser cannot reach it.
 */
class Server(private val app: App, port: Int = 0, private val onQuit: () -> Unit = {}) {
    private val key = secret()
    /** One-time codes that open the window, and when each runs out. */
    private val codes = ConcurrentHashMap<String, Long>()
    private val http = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 0)
    private val host = "127.0.0.1:${http.address.port}"
    @Volatile private var lastAsked = System.nanoTime()

    /** How long the window has asked for nothing. An open one asks every second, or every minute when hidden. */
    val quietSeconds: Long get() = (System.nanoTime() - lastAsked) / 1_000_000_000L
    val url: String get() = "http://$host/#$key"

    /**
     * An address to hand to a browser. Other users can see it in the list of running commands, so it does not hold the
     * key: it works once, for two minutes, and only for a browser run by the user who started the app.
     */
    fun link(): String {
        val now = System.nanoTime()
        codes.values.removeIf { it - now < 0 }
        return "http://$host/open/" + secret().also { codes[it] = now + 120_000_000_000L }
    }

    fun start() {
        http.executor = Executors.newFixedThreadPool(6) { r -> Thread(r, "http").apply { isDaemon = true } }
        http.createContext("/", ::handle)
        http.start()
    }

    fun stop() = http.stop(0)

    private fun secret() = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    private fun open(x: HttpExchange, code: String) {
        val mine = Peer.uid(x.remoteAddress.port, x.localAddress.port).let { it != null && it == Peer.own }
        val until = if (mine && x.requestMethod == "GET") codes.remove(code) else null
        if (until == null || until - System.nanoTime() < 0) {
            return send(x, 403, "text/plain; charset=utf-8", "This link no longer works. Open Signals in the Room again from your applications.".toByteArray())
        }
        x.responseHeaders.set("Location", "/#$key")
        send(x, 303, "text/plain", ByteArray(0))
    }

    private fun handle(x: HttpExchange) {
        try {
            // A page elsewhere that points its own name at this address still sends that name here.
            if (x.requestHeaders.getFirst("Host") != host) return send(x, 403, "text/plain", "no".toByteArray())
            val path = x.requestURI.path
            if (path.startsWith("/api/") || path.startsWith("/report/")) {
                val given = x.requestHeaders.getFirst("X-Sitr-Key") ?: cookie(x)
                if (!MessageDigest.isEqual(given.toByteArray(), key.toByteArray())) return send(x, 403, "text/plain", "no".toByteArray())
                lastAsked = System.nanoTime()
            }
            when {
                path.startsWith("/open/") -> open(x, path.removePrefix("/open/"))
                path.startsWith("/api/") -> api(x, path.removePrefix("/api/"))
                path.startsWith("/report/") -> report(x, path.removePrefix("/report/"))
                else -> static(x, if (path == "/") "index.html" else path.removePrefix("/"))
            }
        } catch (e: App.Refused) {
            send(x, 409, "text/plain; charset=utf-8", e.message.orEmpty().toByteArray())
        } catch (e: IllegalArgumentException) {
            send(x, 400, "text/plain; charset=utf-8", "That request was not understood.".toByteArray())
        } catch (e: java.io.IOException) {
            // The window went away mid-answer.
        } catch (e: Exception) {
            System.err.println("${x.requestURI.path}: $e")
            runCatching { send(x, 500, "text/plain; charset=utf-8", "Something went wrong: ${e.message}".toByteArray()) }
        } finally {
            x.close()
        }
    }

    /** Only links to report files use the cookie, since a link cannot carry a header. */
    private fun cookie(x: HttpExchange): String =
        if (!x.requestURI.path.startsWith("/report/")) "" else
            x.requestHeaders.getFirst("Cookie").orEmpty().split(';').map { it.trim() }.firstOrNull { it.startsWith("sitr=") }?.removePrefix("sitr=").orEmpty()

    private fun api(x: HttpExchange, what: String) {
        if (x.requestMethod == "GET") {
            return when {
                what == "jobs" -> json(x, app.jobs())
                what == "networks" -> json(x, app.networks())
                what == "state" -> json(x, app.state())
                what == "mics" -> json(x, app.mics())
                what == "locate" -> json(x, app.located())
                what == "sound" -> json(x, app.sound())
                what == "wigle" -> json(x, app.wigleSettings())
                what.startsWith("drawing/") -> send(x, 200, "image/svg+xml", app.drawing(what.removePrefix("drawing/")).toByteArray())
                what.startsWith("history/") -> json(x, app.history(what.removePrefix("history/")))
                else -> send(x, 404, "text/plain", "".toByteArray())
            }
        }
        val raw = x.requestBody.readNBytes(1_000_000).decodeToString()
        val b = if (raw.isBlank()) JsonObject(emptyMap()) else Json.parseToJsonElement(raw).jsonObject
        fun text(k: String) = b[k]?.jsonPrimitive?.contentOrNull.orEmpty()
        fun flag(k: String) = b[k]?.jsonPrimitive?.booleanOrNull == true
        when (what) {
            "new" -> app.create(text("title"), flag("demo"))
            "open" -> app.open(text("id"))
            "close" -> app.close()
            "delete" -> app.delete(text("id"))
            "job" -> app.edit { j ->
                val scope = b["scope"]?.jsonObject
                fun on(k: String, was: Boolean) = scope?.get(k)?.jsonPrimitive?.booleanOrNull ?: was
                j.copy(
                    title = if ("title" in b) text("title").trim().take(120).ifBlank { j.title } else j.title,
                    operator = if ("operator" in b) text("operator").trim().take(120) else j.operator,
                    notes = if ("notes" in b) text("notes").take(20_000) else j.notes,
                    clientNetworks = (b["clientNetworks"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull?.takeIf(String::isNotBlank) }?.distinct() ?: j.clientNetworks,
                    scope = Scope(
                        on("wholeSite", j.scope.wholeSite), on("nljd", j.scope.nljd), on("physical", j.scope.physical), on("thermal", j.scope.thermal),
                        on("wired", j.scope.wired), on("vehicle", j.scope.vehicle), on("phonesOff", j.scope.phonesOff),
                    ),
                )
            }
            "mark" -> {
                val mark = Mark(Resolution.valueOf(text("resolution")), text("note").trim().take(500))
                app.edit { it.copy(marks = it.marks + (text("key") to mark)) }
            }
            "start" -> app.start(Phase.valueOf(text("phase")), text("zone"), text("wifi").ifEmpty { null }, b["bt"]?.jsonPrimitive?.intOrNull, text("sdr"), text("preset"), text("lan"))
            "scan" -> app.scanNetwork(text("iface"))
            "scanstop" -> app.stopNetworkScan()
            "scandelete" -> app.removeNetworkScan(text("at").toLong())
            "stop" -> app.stop()
            "listen" -> app.listen(text("mic"), Phase.valueOf(text("phase")), text("zone"))
            "listenstop" -> app.stopListening()
            "track" -> app.track(b["hz"]?.jsonPrimitive?.intOrNull, flag("wide"))
            "soundclear" -> app.clearSound(flag("outside"))
            "locate" -> app.locate(text("receiver"), text("hz").toLong(), text("reach").toLongOrNull() ?: 1L, flag("live"))
            "locatestop" -> app.stopLocating()
            "lock" -> app.lock(b["freq"]?.jsonPrimitive?.intOrNull)
            "wiglekey" -> app.saveWigleKey(text("name"), text("token"))
            "wigleclear" -> app.clearWigleKey()
            "wigletest" -> return send(x, 200, "text/plain; charset=utf-8", app.testWigleKey().toByteArray())
            "wiglelook" -> return json(x, app.wigle(text("kind"), text("text")))
            "report" -> return send(x, 200, "text/plain", app.report().toByteArray())
            "folder" -> Hardware.onPath("xdg-open")?.let { ProcessBuilder(it, app.reportDir().path).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start() }
            "link" -> return send(x, 200, "text/plain", link().toByteArray())
            "quit" -> {
                send(x, 200, "text/plain", "ok".toByteArray())
                return onQuit()
            }
            else -> return send(x, 404, "text/plain", "".toByteArray())
        }
        send(x, 200, "text/plain", "ok".toByteArray())
    }

    private fun report(x: HttpExchange, name: String) {
        val file = File(app.reportDir(), name)
        if (!Regex("[A-Za-z0-9_.\\-]+").matches(name) || !file.isFile) return send(x, 404, "text/plain", "Not found".toByteArray())
        send(x, 200, type(name), file.readBytes())
    }

    private fun static(x: HttpExchange, name: String) {
        val data = if (".." in name) null else Server::class.java.getResourceAsStream("/web/$name")?.use { it.readBytes() }
        if (data == null) return send(x, 404, "text/plain", "Not found".toByteArray())
        x.responseHeaders.add("Content-Security-Policy", "default-src 'self'; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'")
        send(x, 200, type(name), data)
    }

    private fun type(name: String) = when (name.substringAfterLast('.')) {
        "html" -> "text/html; charset=utf-8"
        "css" -> "text/css"
        "js" -> "text/javascript"
        "png" -> "image/png"
        "ttf" -> "font/ttf"
        "pdf" -> "application/pdf"
        "csv" -> "text/csv; charset=utf-8"
        else -> "application/octet-stream"
    }

    private fun json(x: HttpExchange, o: JsonObject) = send(x, 200, "application/json", o.toString().toByteArray())

    private fun send(x: HttpExchange, code: Int, type: String, body: ByteArray) {
        x.responseHeaders.apply {
            set("Content-Type", type)
            set("Cache-Control", "no-store")
            set("X-Content-Type-Options", "nosniff")
            set("Referrer-Policy", "no-referrer")
        }
        x.sendResponseHeaders(code, if (body.isEmpty()) -1 else body.size.toLong())
        if (body.isNotEmpty()) x.responseBody.write(body)
    }
}

/** Which user is at the other end of a connection from this laptop, from the kernel's own table. */
object Peer {
    val own: Int? = runCatching { java.nio.file.Files.getAttribute(java.nio.file.Path.of("/proc/self"), "unix:uid") as Int }.getOrNull()

    fun uid(from: Int, to: Int): Int? = listOf("/proc/net/tcp", "/proc/net/tcp6").firstNotNullOfOrNull { table ->
        runCatching { File(table).readLines() }.getOrDefault(emptyList()).firstNotNullOfOrNull { find(it, from, to) }
    }

    /** Columns: number, local address:port, remote address:port, state, queues, timer, retries, user. Ports are in hex. */
    fun find(line: String, from: Int, to: Int): Int? {
        val f = line.trim().split(Regex("\\s+"))
        if (f.size < 8 || port(f[1]) != from || port(f[2]) != to) return null
        return f[7].toIntOrNull()
    }

    private fun port(address: String) = address.substringAfterLast(':', "").toIntOrNull(16)
}
