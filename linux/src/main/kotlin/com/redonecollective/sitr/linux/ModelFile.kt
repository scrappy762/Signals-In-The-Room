package com.redonecollective.sitr.linux

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

/**
 * The language model's file. It is fetched only when the operator asks, or copied in by hand for a laptop that is
 * never online. Either way it must be exactly the file SITR was tested with.
 */
class ModelFile(val dir: File, private val size: Long = SIZE, private val sha256: String = SHA256, private val from: String = URL) {
    val file = File(dir, NAME)
    private val part = File(dir, "$NAME.part")
    private val passed = File(dir, "$NAME.ok")

    /** Reading 2.6 GB takes a while, so a file that passed is not read again until it changes. */
    private fun stamp() = "$sha256 ${file.length()} ${file.lastModified()}"
    val ready: Boolean get() = file.isFile && passed.isFile && passed.readText() == stamp()
    /** There, but not looked at yet. */
    val unchecked: Boolean get() = file.isFile && !ready

    fun check(stopped: () -> Boolean = { false }, progress: (Int) -> Unit = {}) {
        if (file.length() != size || digest(file, stopped, progress) != sha256) throw IOException("${file.path} is not the model file SITR needs. Delete it and get it again.")
        passed.writeText(stamp())
    }

    fun fetch(stopped: () -> Boolean, progress: (Int) -> Unit) {
        dir.mkdirs()
        if (dir.usableSpace < size - part.length() + SPARE) throw IOException("The model needs ${gb(size)} GB of free space.")
        if (part.length() > size) part.delete()
        if (part.length() < size) {
            val had = part.length()
            val c = URI(from).toURL().openConnection() as HttpURLConnection
            c.connectTimeout = 20_000
            c.readTimeout = 60_000
            // A plain name, so the site learns nothing about the operator or SITR.
            c.setRequestProperty("User-Agent", "Mozilla/5.0")
            if (had > 0) c.setRequestProperty("Range", "bytes=$had-")
            try {
                if (c.responseCode !in 200..299) throw IOException("The download site answered ${c.responseCode}. Try again later.")
                val more = c.responseCode == 206
                FileOutputStream(part, more).use { out ->
                    c.inputStream.use { input ->
                        val buf = ByteArray(1 shl 20)
                        var got = if (more) had else 0L
                        while (true) {
                            if (stopped()) return
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            got += n
                            if (got > size) throw IOException("The download was larger than expected.")
                            progress((got * 100 / size).toInt())
                        }
                    }
                }
            } catch (e: java.net.UnknownHostException) {
                throw IOException("The laptop is not online.")
            } finally {
                c.disconnect()
            }
        }
        if (part.length() < size) throw IOException("The download stopped early. Press Download to carry on from there.")
        if (digest(part, stopped, {}) != sha256) {
            if (stopped()) return
            part.delete()
            throw IOException("The download was damaged and has been deleted. Try again.")
        }
        file.delete()
        if (!part.renameTo(file)) throw IOException("The model could not be saved in ${dir.path}.")
        passed.writeText(stamp())
    }

    private fun digest(f: File, stopped: () -> Boolean, progress: (Int) -> Unit): String {
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(1 shl 20)
            var got = 0L
            while (!stopped()) {
                val n = input.read(buf)
                if (n < 0) break
                d.update(buf, 0, n)
                got += n
                progress((got * 100 / size).toInt())
            }
        }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val NAME = "gemma-4-E2B-it.litertlm"
        const val SIZE = 2_588_147_712L
        const val SHA256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c"
        /** One fixed version. Later versions of this file do not load in the library SITR uses. */
        const val URL = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/0cf3bf1bda4b23e529296ca85ea8ba97807e027c/$NAME"
        private const val SPARE = 500_000_000L
        fun gb(bytes: Long) = "%.1f".format(java.util.Locale.US, bytes / 1e9)
    }
}
