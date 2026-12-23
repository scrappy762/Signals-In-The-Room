package com.redonecollective.sitr.linux

import com.redonecollective.sitr.domain.RadioDb
import java.io.File
import java.io.RandomAccessFile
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
    val lock = RandomAccessFile(File(root, "lock"), "rw").channel.tryLock()
    if (lock == null) {
        // Already running: bring up another window on it.
        window(door)
        return
    }
    loadLookups()
    val helper = System.getProperty("sitr.helper") ?: HELPER
    val command = if (System.getProperty("user.name") == "root") listOf(helper) else listOf("pkexec", helper)
    val app = App(store, command, demoOnly = "--demo" in args)
    val done = CountDownLatch(1)
    val server = Server(app) { done.countDown() }
    server.start()
    // The address holds the key. In a private file, it does not show up in the list of running commands.
    door.writeText("<!DOCTYPE html><meta charset=\"utf-8\"><meta http-equiv=\"refresh\" content=\"0;url=${server.url}\"><title>SITR</title>")
    runCatching { java.nio.file.Files.setPosixFilePermissions(door.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")) }
    Runtime.getRuntime().addShutdownHook(Thread { app.shutdown() })
    if ("--no-window" in args) println(server.url)
    else window(door)?.let { w -> Thread({ w.waitFor(); done.countDown() }, "window").apply { isDaemon = true; start() } }
    done.await()
    exitProcess(0)
}

fun loadLookups() = RadioDb.init { App::class.java.getResourceAsStream("/lookups/radiodb.bin") ?: error("lookups missing from this build") }

/**
 * Opens the app in its own window when a Chromium-type browser is installed. The returned process ends with that
 * window. Otherwise it opens a tab in the default browser, and the Quit button ends the app.
 */
private fun window(door: File): Process? {
    val url = door.toURI().toString().replace("file:/", "file:///")
    val exe = Report.browser()
    if (exe != null) {
        val profile = File(System.getProperty("user.home"), ".cache/sitr-window")
        return ProcessBuilder(listOf(exe, "--app=$url", "--user-data-dir=$profile", "--class=sitr", "--window-size=1320,860") + Report.QUIET)
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
    }
    val open = Hardware.onPath("xdg-open")
    if (open != null) ProcessBuilder(open, url).start() else println(url)
    return null
}
