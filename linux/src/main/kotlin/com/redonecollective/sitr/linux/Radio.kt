package com.redonecollective.sitr.linux

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.io.InputStream

/** What the laptop has to listen with. */
data class Hardware(val wifi: List<String>, val bluetooth: List<Int>, val rtlTcp: Boolean, val hackrf: Boolean) {
    companion object {
        fun find(): Hardware {
            val net = File("/sys/class/net").list().orEmpty().filter { File("/sys/class/net/$it/phy80211").exists() }.sorted()
            val bt = File("/sys/class/bluetooth").list().orEmpty().mapNotNull { Regex("hci(\\d+)").matchEntire(it)?.groupValues?.get(1)?.toInt() }.sorted()
            return Hardware(net, bt, onPath("rtl_tcp") != null, onPath("hackrf_sweep") != null)
        }

        fun onPath(name: String): String? = (System.getenv("PATH").orEmpty().split(':') + listOf("/usr/bin", "/usr/local/bin", "/usr/sbin"))
            .map { File(it, name) }.firstOrNull { it.canExecute() && it.isFile }?.path

        /** The desktop's own downloads folder, which has another name in other languages. */
        fun downloads(): File {
            val home = System.getProperty("user.home")
            val named = onPath("xdg-user-dir")?.let { exe ->
                runCatching { ProcessBuilder(exe, "DOWNLOAD").redirectErrorStream(true).start().inputStream.bufferedReader().readText().trim() }.getOrNull()
            }
            return named?.takeIf { it.startsWith("/") && it != home }?.let(::File) ?: File(home, "Downloads")
        }

        /** Readable by this user only, from the moment the file exists. */
        fun writePrivate(file: File, data: ByteArray) {
            val owner = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
            runCatching { Files.createFile(file.toPath(), owner) }.getOrElse { file.createNewFile() }
            file.writeBytes(data)
        }
    }
}

/** Live state of the radio helper, for the screen. */
data class RadioState(
    val running: Boolean = false,
    val wifi: Boolean = false,
    val bt: Boolean = false,
    val freqMhz: Int = 0,
    val locked: Boolean = false,
    val freqs: List<Int> = emptyList(),
    val wifiQuietSec: Int = -1,
    val btQuietSec: Int = -1,
    val message: String = "",
)

/** Something that feeds the survey: the laptop's radios, or the demo. */
interface RadioFeed {
    val state: RadioState
    fun start(wifi: String?, bt: Int?)
    fun stop()

    /** Hold one frequency, or go back to hopping with null. */
    fun lock(freq: Int?)
}

/** Runs the root helper and feeds what it hears into [survey]. */
class Radio(
    private val command: List<String>,
    private val survey: () -> Survey,
) : RadioFeed {
    @Volatile override var state = RadioState()
        private set
    private var process: Process? = null
    @Volatile private var stopping = false

    @Synchronized
    override fun start(wifi: String?, bt: Int?) {
        if (process?.isAlive == true) return
        stopping = false
        val cmd = command + buildList {
            if (wifi != null) { add("--wifi"); add(wifi) }
            if (bt != null) { add("--bt"); add(bt.toString()) }
        }
        val p = try {
            ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.PIPE).start()
        } catch (e: Exception) {
            state = RadioState(message = "Could not start the radio helper: ${e.message}")
            return
        }
        process = p
        state = RadioState(running = true, message = WAITING)
        val errors = StringBuilder()
        Thread({ p.errorStream.bufferedReader().forEachLine { synchronized(errors) { if (errors.length < 2000) errors.appendLine(it) } } }, "radio-errors").apply { isDaemon = true }.start()
        Thread({
            runCatching { read(p.inputStream) }.onFailure { if (it !is EOFException && !stopping) System.err.println("radio: $it") }
            val code = p.waitFor()
            val said = synchronized(errors) { errors.toString().trim() }
            state = RadioState(
                message = when {
                    code == 126 || code == 127 -> "Permission was not given, so the radios were not started."
                    state.message.isNotEmpty() && state.message != WAITING -> state.message
                    code != 0 && !stopping -> "The radio helper stopped. ${said.lines().lastOrNull().orEmpty()}".trim()
                    else -> ""
                },
            )
        }, "radio").apply { isDaemon = true }.start()
    }

    private fun read(input: InputStream) {
        val data = DataInputStream(input.buffered(256 * 1024))
        while (true) {
            val kind = data.read()
            if (kind < 0) return
            val size = data.readInt()
            if (size !in 0..MAX_RECORD) return
            val body = ByteArray(size)
            data.readFully(body)
            val now = System.currentTimeMillis()
            when (kind.toChar()) {
                'W' -> Dot11Parser.parse(body)?.let { survey().onWifi(it, now) }
                'B' -> BleAdvert.parse(body, now)?.let { survey().onBle(it, now) }
                'S' -> runCatching { onStatus(Json.parseToJsonElement(body.decodeToString()).jsonObject) }
            }
        }
    }

    private fun onStatus(o: JsonObject) {
        fun text(k: String) = o[k]?.jsonPrimitive?.contentOrNull.orEmpty()
        fun num(k: String) = o[k]?.jsonPrimitive?.intOrNull
        val was = state.let { if (it.message == WAITING) it.copy(message = "") else it }
        state = when (text("t")) {
            "wifi" -> was.copy(wifi = true, freqs = o["freqs"]?.jsonArray?.mapNotNull { it.jsonPrimitive.intOrNull }.orEmpty())
            "bt" -> was.copy(bt = true)
            "tick" -> was.copy(
                freqMhz = num("freq") ?: 0,
                locked = o["locked"]?.jsonPrimitive?.booleanOrNull == true,
                wifiQuietSec = num("wifi_quiet") ?: -1,
                btQuietSec = num("bt_quiet") ?: -1,
            )
            "error" -> was.copy(
                message = listOf(was.message, text("msg")).filter { it.isNotEmpty() }.distinct().joinToString(" "),
                wifi = was.wifi && text("part") != "wifi",
                bt = was.bt && text("part") != "bt",
            )
            else -> was
        }
    }

    override fun lock(freq: Int?) = send(if (freq == null) """{"c":"lock"}""" else """{"c":"lock","freq":$freq}""")

    private fun send(line: String) {
        runCatching { process?.outputStream?.apply { write((line + "\n").toByteArray()); flush() } }
    }

    /** Asks the helper to stop, then waits while it puts the Wi-Fi card back. */
    @Synchronized
    override fun stop() {
        val p = process ?: return
        stopping = true
        send("""{"c":"stop"}""")
        runCatching { p.outputStream.close() }
        p.waitFor(8, java.util.concurrent.TimeUnit.SECONDS)
        process = null
    }

    private companion object {
        const val MAX_RECORD = 65_536
        const val WAITING = "Waiting for your password\u2026"
    }
}
