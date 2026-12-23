package com.redonecollective.sitr.linux

import com.redonecollective.sitr.domain.sound.SoundPeak
import com.redonecollective.sitr.domain.sound.Ultrasound
import java.io.IOException
import java.io.InputStream
import java.util.Random
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/** A microphone as ALSA names it. */
data class Mic(val device: String, val name: String, val usb: Boolean = false)

data class MicFormat(val format: String, val channels: Int, val rate: Int) {
    val bytes: Int get() = when (format) { "S16_LE" -> 2; "S24_3LE" -> 3; else -> 4 }

    /** Turns [n] whole samples into numbers between -1 and 1. */
    fun decode(b: ByteArray, n: Int, out: FloatArray) {
        for (i in 0 until n) {
            val p = i * bytes
            out[i] = when (format) {
                "S16_LE" -> ((b[p].toInt() and 0xFF) or (b[p + 1].toInt() shl 8)) / 32_768f
                "S24_3LE" -> ((b[p].toInt() and 0xFF) or ((b[p + 1].toInt() and 0xFF) shl 8) or (b[p + 2].toInt() shl 16)) / 8_388_608f
                else -> ((b[p].toInt() and 0xFF) or ((b[p + 1].toInt() and 0xFF) shl 8) or ((b[p + 2].toInt() and 0xFF) shl 16) or (b[p + 3].toInt() shl 24)) / 2_147_483_648f
            }
        }
    }
}

/** Finds microphones and what they can really do, with `arecord` from alsa-utils. */
object Mics {
    private val CARD = Regex("""^card \d+: (\S+) \[(.*?)], device (\d+): (.*?) \[(.*?)]""")
    private const val TOP_RATE = 384_000

    fun list(): List<Mic> {
        val exe = Hardware.onPath("arecord") ?: return emptyList()
        return parse(run(listOf(exe, "-l")))
    }

    /** USB microphones first, since one is plugged in for a reason, then the laptop's own. */
    fun parse(text: String): List<Mic> = text.lines().mapNotNull { line ->
        val (id, card, dev, short, long) = CARD.find(line)?.destructured ?: return@mapNotNull null
        val what = long.ifBlank { short }.removeSuffix("(*)").trim()
        val usb = "usb" in "$id $card $short $long".lowercase()
        Mic("hw:CARD=$id,DEV=$dev", if (what.isEmpty() || what.equals(card, true)) card else "$card, $what", usb)
    }.sortedWith(compareBy<Mic> { !it.usb }.thenBy { "dmic" !in it.name.lowercase() })

    /** Asks the hardware itself. Going through the sound server would hide the real rate behind a conversion. */
    fun probe(mic: Mic): MicFormat? {
        val exe = Hardware.onPath("arecord") ?: return null
        return parseParams(run(listOf(exe, "-D", mic.device, "--dump-hw-params", "-t", "raw", "-d", "1", "/dev/null")))
    }

    fun parseParams(text: String): MicFormat? {
        fun line(k: String) = text.lines().firstOrNull { it.startsWith("$k:") }?.substringAfter(':')?.trim()
        fun numbers(k: String): List<Int> = Regex("\\d+").findAll(line(k).orEmpty()).map { it.value.toInt() }.toList()
        val formats = line("FORMAT")?.split(Regex("\\s+")).orEmpty()
        // The deeper formats first: faint sound is lost in 16 bits.
        val format = listOf("S32_LE", "S24_3LE", "S16_LE").firstOrNull { it in formats } ?: return null
        val rates = numbers("RATE")
        val rate = if (rates.isEmpty()) return null else if (rates.last() <= TOP_RATE) rates.last() else maxOf(TOP_RATE, rates.first())
        return MicFormat(format, numbers("CHANNELS").firstOrNull() ?: return null, rate)
    }

    private fun run(cmd: List<String>): String {
        val p = ProcessBuilder(cmd).redirectErrorStream(true).apply { environment()["LC_ALL"] = "C" }.start()
        val said = StringBuilder()
        val reader = Thread { runCatching { p.inputStream.bufferedReader().forEachLine { synchronized(said) { said.appendLine(it) } } } }.apply { isDaemon = true; start() }
        if (!p.waitFor(6, TimeUnit.SECONDS)) p.destroyForcibly()
        reader.join(1_000)
        return synchronized(said) { said.toString() }
    }
}

data class ListenState(val running: Boolean = false, val mic: String = "", val message: String = "", val phase: Phase = Phase.ROOM, val zone: String = "")

/** Listens for sound above hearing. The sound goes from the microphone through memory and is gone: nothing writes it down. */
class Listener(private val survey: () -> Survey) {
    @Volatile var state = ListenState()
        private set
    @Volatile var sound: Ultrasound? = null
        private set
    @Volatile private var stop = false
    @Volatile private var process: Process? = null
    private var worker: Thread? = null
    @Volatile private var following: Pair<Int, Boolean>? = null

    fun track(hz: Int?, wide: Boolean) {
        following = hz?.let { it to wide }
        sound?.track(hz, wide)
    }

    /** [mic] null plays made-up sound through the same path. */
    @Synchronized
    fun start(mic: Mic?, phase: Phase, zone: String) {
        if (worker?.isAlive == true) return
        stop = false
        val into = survey()
        state = ListenState(running = true, mic = mic?.name ?: DEMO_MIC, message = "Opening the microphone\u2026", phase = phase, zone = zone)
        worker = Thread({
            val problem = try {
                if (mic == null) pretend(into, phase, zone) else listen(mic, into, phase, zone)
                ""
            } catch (e: Exception) {
                if (stop) "" else e.message ?: "The microphone stopped."
            } finally {
                process?.destroy()
                process = null
                sound = null
            }
            state = ListenState(message = problem)
        }, "microphone").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop() {
        stop = true
        process?.destroy()
        worker?.join(5_000)
        worker = null
    }

    private fun open(into: Survey, name: String, rate: Int, channels: Int, phase: Phase, zone: String): (FloatArray, Int) -> Unit {
        val u = Ultrasound(rate, channels)
        following?.let { (hz, wide) -> u.track(hz, wide) }
        sound = u
        state = state.copy(mic = name, message = "")
        return { x, n ->
            u.feed(x, n) { peaks: List<SoundPeak> ->
                val v = u.view
                // A muted microphone hears nothing, which must not count as listening.
                if (!v.silent && !v.clipped) into.editSdr {
                    it.copy(sound = it.sound.heard(peaks, System.currentTimeMillis(), u.blockSec, name, v.topHz, outside = phase == Phase.BASELINE, zone = zone))
                }
            }
        }
    }

    private fun listen(mic: Mic, into: Survey, phase: Phase, zone: String) {
        val exe = Hardware.onPath("arecord") ?: throw IOException(MISSING)
        val direct = Mics.probe(mic)
        if (stop) return
        val problem = if (direct == null) "in use" else record(exe, mic.device, direct, mic.name, into, phase, zone) ?: return
        // Something else, often a call, holds the microphone. The sound server can share it.
        val shared = record(exe, "default", MicFormat("S32_LE", 1, 48_000), "Shared microphone", into, phase, zone) ?: return
        throw IOException("The microphone could not be opened. Close other programs using it and try again. (${shared.ifEmpty { problem }})")
    }

    /** Returns null after a normal stop, or what went wrong when no sound ever came. */
    private fun record(exe: String, device: String, want: MicFormat, name: String, into: Survey, phase: Phase, zone: String): String? {
        val p = ProcessBuilder(exe, "-D", device, "-t", "raw", "-f", want.format, "-c", "${want.channels}", "-r", "${want.rate}").apply { environment()["LC_ALL"] = "C" }.start()
        process = p
        if (stop) p.destroy()
        val said = StringBuffer()
        val errors = Thread { runCatching { p.errorStream.bufferedReader().forEachLine { if (said.length < 4_000) said.appendLine(it) } } }.apply { isDaemon = true; start() }
        val frame = want.bytes * want.channels
        val buf = ByteArray(frame * (want.rate / 20))
        val first = p.inputStream.readNBytes(buf, 0, buf.size)
        if (stop) return null
        if (first < buf.size) {
            errors.join(500)
            return said.lines().lastOrNull { "arecord:" in it || "rror" in it }?.substringAfterLast(": ").orEmpty()
        }
        val format = want.copy(rate = realRate(said.toString()) ?: want.rate)
        val feed = open(into, name, format.rate, format.channels, phase, zone)
        val x = FloatArray(buf.size / format.bytes)
        while (true) {
            format.decode(buf, x.size, x)
            feed(x, x.size)
            if (stop) return null
            if (p.inputStream.full(buf) < buf.size) {
                if (stop) return null
                throw IOException("The microphone stopped. Was it unplugged?")
            }
        }
    }

    private fun InputStream.full(b: ByteArray): Int = readNBytes(b, 0, b.size)

    private fun pretend(into: Survey, phase: Phase, zone: String) {
        val feed = open(into, DEMO_MIC, 96_000, 1, phase, zone)
        val demo = DemoSound(96_000, room = phase == Phase.ROOM)
        val x = FloatArray(96_000 / 10)
        while (!stop) {
            demo.fill(x)
            feed(x, x.size)
            Thread.sleep(100)
        }
    }

    companion object {
        const val DEMO_MIC = "Demo microphone"
        const val MISSING = "The sound tools are not installed. Fedora: sudo dnf install alsa-utils. Debian: sudo apt install alsa-utils"

        /** arecord carries on at another rate when it cannot have the one it was asked for, and only mentions it. */
        fun realRate(said: String): Int? = Regex("""got = (\d+)\s*Hz""").find(said)?.groupValues?.get(1)?.toInt()
    }
}

/** Made-up sound: a two-tone beacon and a motion sensor in the room, and a power supply heard everywhere. */
class DemoSound(private val rate: Int, private val room: Boolean) {
    private val rnd = Random(11)
    private var n = 0L

    fun fill(x: FloatArray) {
        for (i in x.indices) {
            val t = n++.toDouble() / rate
            var v = tone(17_600.0, -78.0, t)
            if (room) {
                // Nearer and farther, as if walking about.
                val near = 9 * sin(2 * PI * t / 14)
                v += tone(if ((t * 4).toInt() % 2 == 0) 18_500.0 else 19_500.0, -66.0 + near, t) + tone(40_000.0, -72.0 - near / 2, t)
            }
            x[i] = (v + 1e-4 * rnd.nextGaussian()).toFloat()
        }
    }

    private fun tone(hz: Double, db: Double, t: Double) = 10.0.pow(db / 20) * sin(2 * PI * hz * t)
}
