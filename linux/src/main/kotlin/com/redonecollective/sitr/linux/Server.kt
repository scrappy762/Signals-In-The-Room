package com.redonecollective.sitr.linux

import com.redonecollective.sitr.domain.project.ProjectFile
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
import java.util.concurrent.Executors

/**
 * Serves the screens to this laptop only. It listens on 127.0.0.1, and every request for data needs a key made
 * at startup, so other users and web pages open in a browser cannot reach it.
 */
class Server(private val app: App, port: Int = 0, private val onQuit: () -> Unit = {}) {
    private val key: String = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private val http = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 0)
    private val host = "127.0.0.1:${http.address.port}"
    @Volatile private var lastAsked = System.nanoTime()

    /** How long the window has asked for nothing. An open one asks every second, or every minute when hidden. */
    val quietSeconds: Long get() = (System.nanoTime() - lastAsked) / 1_000_000_000L
    val url: String get() = "http://$host/#$key"

    fun start() {
        http.executor = Executors.newFixedThreadPool(6) { r -> Thread(r, "http").apply { isDaemon = true } }
        http.createContext("/", ::handle)
        http.start()
    }

    fun stop() = http.stop(0)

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
                what.startsWith("project/") -> json(x, app.project(what.removePrefix("project/")))
                what.startsWith("compare/") -> what.split('/').let { json(x, app.compare(it[1], it.getOrElse(2) { "" }, it.getOrElse(3) { "" })) }
                what.startsWith("drawing/") -> send(x, 200, "image/svg+xml", app.drawing(what.removePrefix("drawing/")).toByteArray())
                what.startsWith("history/") -> json(x, app.history(what.removePrefix("history/")))
                else -> send(x, 404, "text/plain", "".toByteArray())
            }
        }
        if (what == "import" || what.startsWith("import/")) {
            val data = x.requestBody.readNBytes(ProjectFile.MAX_BYTES + 1)
            if (data.size > ProjectFile.MAX_BYTES) throw App.Refused("This file is too large to open.")
            return json(x, app.import(data, what.removePrefix("import").removePrefix("/"), ""))
        }
        val raw = x.requestBody.readNBytes(1_000_000).decodeToString()
        val b = if (raw.isBlank()) JsonObject(emptyMap()) else Json.parseToJsonElement(raw).jsonObject
        fun text(k: String) = b[k]?.jsonPrimitive?.contentOrNull.orEmpty()
        fun flag(k: String) = b[k]?.jsonPrimitive?.booleanOrNull == true
        fun mark() = Mark(Resolution.valueOf(text("resolution")), text("note").trim().take(500), System.currentTimeMillis())
        when (what) {
            "new" -> app.create(text("title"), flag("demo"), text("project"))
            "unlock" -> return json(x, app.import(null, text("project"), text("password")))
            "projectnew" -> return send(x, 200, "text/plain", app.newProject(text("name")).toByteArray())
            "projectname" -> app.renameProject(text("project"), text("name"))
            "projectdelete" -> app.deleteProject(text("project"), flag("sweeps"))
            "projectmove" -> app.move(text("sweep"), text("project"))
            "projectroom" -> app.setRoom(text("project"), text("sweep"), text("room"))
            "projectmark" -> app.markProject(text("project"), text("key"), mark())
            "projectreport" -> return send(x, 200, "text/plain", app.projectReport(text("project")).toByteArray())
            "projectfolder" -> show(app.projectReportDir(text("project")))
            "share" -> return send(x, 200, "text/plain", app.share(text("project"), (b["sweeps"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty(), flag("notes"), text("password")).path.toByteArray())
            "downloads" -> show(Hardware.downloads())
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
                val mark = mark()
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
            "report" -> return send(x, 200, "text/plain", app.report().toByteArray())
            "folder" -> show(app.reportDir())
            "quit" -> {
                send(x, 200, "text/plain", "ok".toByteArray())
                return onQuit()
            }
            else -> return send(x, 404, "text/plain", "".toByteArray())
        }
        send(x, 200, "text/plain", "ok".toByteArray())
    }

    private fun show(folder: File) {
        Hardware.onPath("xdg-open")?.let { ProcessBuilder(it, folder.path).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start() }
    }

    /** `name` for the open sweep's report, `project/id/name` for a project's. */
    private fun report(x: HttpExchange, path: String) {
        val name = path.substringAfterLast('/')
        val dir = if (path.startsWith("project/")) app.projectReportDir(path.split('/')[1]) else app.reportDir()
        val file = File(dir, name)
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
