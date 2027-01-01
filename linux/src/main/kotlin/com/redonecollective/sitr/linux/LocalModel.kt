package com.redonecollective.sitr.linux

import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A language model in a process of its own (src/model). Starting it reads about 2.5 GB, so one stays up for the
 * tries of a draft and is closed after it, which gives the memory back to the survey.
 */
class LocalModel(java: String, lib: File, file: File, cache: File, threads: Int? = null, private val limitSeconds: Long = 600) : Writer, Closeable {
    private val timedOut = AtomicBoolean(false)
    private val errors = File(cache.also { it.mkdirs() }, "model.log")
    private val process: Process = ProcessBuilder(
        listOf(java, "-Xmx512m", "-cp", File(lib, "*").path, "com.redonecollective.sitr.model.Main", file.path, cache.path) + listOfNotNull(threads?.toString()),
    ).redirectError(errors).start()
    private val out = DataOutputStream(process.outputStream)
    private val input = DataInputStream(process.inputStream)

    init {
        try {
            within { read() }
        } catch (e: IOException) {
            close()
            throw e
        }
    }

    override fun write(system: String, prompt: String): String = within {
        send(system)
        send(prompt)
        out.flush()
        read()
    }

    /** A model that hangs is stopped, which ends the read. */
    private fun <T> within(work: () -> T): T {
        val done = AtomicBoolean(false)
        val guard = Thread({
            val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(limitSeconds)
            while (!done.get() && System.nanoTime() < until) try { Thread.sleep(500) } catch (e: InterruptedException) { break }
            if (!done.get()) { timedOut.set(true); process.destroyForcibly() }
        }, "model-limit").apply { isDaemon = true; start() }
        try {
            return work()
        } catch (e: IOException) {
            throw IOException(if (timedOut.get()) "The model took too long." else "The model stopped. It may need more memory than this laptop has free.", e)
        } finally {
            done.set(true)
            guard.interrupt()
        }
    }

    private fun send(s: String) = s.toByteArray().let { out.writeInt(it.size); out.write(it) }
    private fun read(): String = ByteArray(input.readInt()).also { input.readFully(it) }.decodeToString()

    override fun close() {
        process.destroyForcibly()
    }
}
