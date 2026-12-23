package com.redonecollective.sitr.linux

import java.io.Closeable
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Runs the model for the screens, one piece of work at a time and out of the way of everything else. */
class Assistant(val model: ModelFile, private val open: (File) -> Writer = ::start) {
    data class State(val running: Boolean = false, val doing: String = "", val percent: Int = 0, val message: String = "")

    @Volatile var state = State()
        private set
    @Volatile private var stop = false
    @Volatile private var writer: Writer? = null

    /** Advice on items, by what was flagged and why. Kept only while SITR is open. */
    val advice = ConcurrentHashMap<String, String>()
    fun advice(l: Lead): String? = advice[l.key + l.why]

    fun fetch() = run("Downloading the model") { step -> if (model.unchecked) model.check({ stop }, step) else model.fetch({ stop }, step) }

    fun summarize(job: Job, done: (Assist.Draft) -> Unit) = write("Writing the client summary") { w, step ->
        val d = Assist.summary(job, { s, p -> halt(); w.write(s, p) }) { i, n -> step(i * 100 / n) }
        if (!stop) done(d)
    }

    fun advise(job: Job, lead: Lead) = write("Working out how to check it") { w, _ ->
        val p = Assist.advise(lead, Assist.labels(job), w)
        if (!stop) advice[lead.key + lead.why] = p.text
    }

    fun stop() {
        stop = true
        (writer as? Closeable)?.close()
    }

    private class Halted : Exception()
    private fun halt() { if (stop) throw Halted() }

    private fun write(doing: String, work: (Writer, (Int) -> Unit) -> Unit) = run(doing) { step ->
        if (!model.ready) throw App.Refused("Get the writing model first, under Job and report.")
        val w = open(model.file)
        writer = w
        try {
            halt()
            work(w, step)
        } finally {
            writer = null
            (w as? Closeable)?.close()
        }
    }

    @Synchronized
    private fun run(doing: String, work: ((Int) -> Unit) -> Unit) {
        if (state.running) throw App.Refused("The writing model is busy. Wait for it to finish, or stop it.")
        stop = false
        state = State(running = true, doing = doing)
        Thread({
            val message = try {
                work { state = state.copy(percent = it.coerceIn(0, 100)) }
                ""
            } catch (e: Exception) {
                if (stop) "" else e.message ?: "The writing model stopped."
            }
            state = State(message = message)
        }, "assistant").apply { isDaemon = true; start() }
    }

    companion object {
        /** What the model takes while it writes, with some to spare. */
        private const val NEEDS_KB = 3_000_000L

        private fun start(file: File): Writer {
            val free = File("/proc/meminfo").takeIf { it.canRead() }?.readLines()?.firstOrNull { it.startsWith("MemAvailable") }?.filter { it.isDigit() }?.toLongOrNull()
            if (free != null && free < NEEDS_KB) throw App.Refused("The writing model needs about 3 GB of free memory, and this laptop has ${ModelFile.gb(free * 1000)} GB. Close other programs and try again.")
            val lib = System.getProperty("sitr.model.lib")?.let(::File) ?: File(App::class.java.protectionDomain.codeSource.location.toURI()).parentFile.let { here -> listOf(File(here, "model"), File(here.parentFile, "model")).firstOrNull { it.isDirectory } ?: File(here, "model") }
            if (!lib.isDirectory) throw App.Refused("This copy of SITR was built without the writing model's program.")
            return LocalModel(File(System.getProperty("java.home"), "bin/java").path, lib, file, File(file.parentFile, "cache"))
        }
    }
}
