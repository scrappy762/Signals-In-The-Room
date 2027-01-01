package com.redonecollective.sitr.linux

import com.redonecollective.sitr.domain.RadioDb
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.util.concurrent.CountDownLatch
import kotlin.system.exitProcess

private const val HELPER = "/opt/sitr/helper/sitr-radio"

fun main(args: Array<String>) {
    if ("--version" in args) return println("SITR for Linux ${App.VERSION}")
    if ("--help" in args) return println("sitr [--demo] [--no-window]\n  --demo       new jobs use made-up signals\n  --no-window  print the address instead of opening a window")
    val base = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: (System.getProperty("user.home") + "/.local/share")
    val root = File(base, "sitr")
    val store = JobStore(File(root, "jobs"))
    val door = File(root, "open.html")
    val channel = RandomAccessFile(File(root, "lock"), "rw").channel
    var lock = channel.tryLock()
    if (lock == null && Running.retire(door.takeIf { it.isFile }?.readText().orEmpty(), App.VERSION)) {
        val until = System.currentTimeMillis() + 15_000
        while (lock == null && System.currentTimeMillis() < until) {
            Thread.sleep(200)
            lock = channel.tryLock()
        }
    }
    if (lock == null) {
        // Already running: bring up another window on it.
        val left = door.takeIf { it.isFile }?.readText().orEmpty()
        if ("--no-window" in args) println(Running.address(left) ?: "SITR is already running, but its address was not found.")
        // A busy copy from before one-time links has only the file to offer.
        else window(Running.link(left) ?: door.toURI().toString().replace("file:/", "file:///"))
        return
    }
    loadLookups()
    val helper = System.getProperty("sitr.helper") ?: HELPER
    val command = if (System.getProperty("user.name") == "root") listOf(helper) else listOf("pkexec", helper)
    val app = App(store, command, demoOnly = "--demo" in args, assistant = Assistant(ModelFile(File(root, "model"))))
    val done = CountDownLatch(1)
    val server = Server(app) { done.countDown() }
    server.start()
    // How the next start finds this copy. The address holds the key, so the file is private. No browser is sent here:
    // one from a Snap or Flatpak may not read hidden folders.
    door.writeText("<!DOCTYPE html><meta charset=\"utf-8\"><meta http-equiv=\"refresh\" content=\"0;url=${server.url}\"><title>SITR</title>")
    runCatching { java.nio.file.Files.setPosixFilePermissions(door.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")) }
    Runtime.getRuntime().addShutdownHook(Thread { app.shutdown() })
    if ("--no-window" in args) println(server.url)
    else {
        val opened = System.nanoTime()
        val shown = window(server.link())
        Thread({
            shown?.waitFor()
            // A browser that was already open takes the window over and this process ends at once. Then, as with a
            // plain browser tab, the page going quiet is the sign that it was closed.
            if (shown == null || System.nanoTime() - opened < 5_000_000_000L) while (app.busy || server.quietSeconds < 180) Thread.sleep(1_000)
            done.countDown()
        }, "window").apply { isDaemon = true; start() }
    }
    done.await()
    exitProcess(0)
}

/** The copy of the app that is already running, reached through the address it left in its private file. */
object Running {
    private val ADDRESS = Regex("(http://127\\.0\\.0\\.1:\\d+)/#([0-9a-f]+)")

    fun address(door: String): String? = ADDRESS.find(door)?.value

    /** A fresh one-time link into the running copy, or null when it is too old to make one. */
    fun link(door: String): String? = runCatching { Caller(door).call("link", post = true).takeIf { it.startsWith("http://127.0.0.1:") } }.getOrNull()

    private class Caller(door: String) {
        private val parts = ADDRESS.find(door)!!.destructured
        fun call(path: String, post: Boolean = false): String = (URI("${parts.component1()}/api/$path").toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection).run {
            connectTimeout = 2_000
            readTimeout = 5_000
            setRequestProperty("X-Sitr-Key", parts.component2())
            if (post) { requestMethod = "POST"; doOutput = true; outputStream.close() }
            inputStream.use { it.readBytes().decodeToString() }
        }
    }

    /** Asks a copy from before an update to close, so the new version opens. One in the middle of a capture or scan is left alone. */
    fun retire(door: String, version: String): Boolean = runCatching {
        val copy = Caller(door)
        if (Json.parseToJsonElement(copy.call("jobs")).jsonObject["version"]?.jsonPrimitive?.content == version) return false
        val state = Json.parseToJsonElement(copy.call("state")).jsonObject
        fun on(part: String) = state[part]?.jsonObject?.get("running")?.jsonPrimitive?.booleanOrNull == true
        val busy = state["capturing"]?.jsonPrimitive?.booleanOrNull == true || on("lan") || on("sound") || on("locate")
        if (busy) return false
        copy.call("quit", post = true)
        true
    }.getOrDefault(false)
}

fun loadLookups() = RadioDb.init { App::class.java.getResourceAsStream("/lookups/radiodb.bin") ?: error("lookups missing from this build") }

/**
 * Opens the app in its own window when a Chromium-type browser is installed. The returned process ends with that
 * window. Otherwise it opens a tab in the default browser, and the Quit button ends the app.
 */
private fun window(url: String): Process? {
    val exe = Report.browser()
    if (exe != null) {
        val profile = Report.snapFolder(exe)?.let { File(it, "sitr-window") } ?: File(System.getProperty("user.home"), ".cache/sitr-window")
        return ProcessBuilder(listOf(exe, "--app=$url", "--user-data-dir=$profile", "--class=sitr", "--window-size=1320,860") + Report.QUIET)
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
    }
    val open = Hardware.onPath("xdg-open")
    if (open != null) ProcessBuilder(open, url).start() else println(url)
    return null
}
