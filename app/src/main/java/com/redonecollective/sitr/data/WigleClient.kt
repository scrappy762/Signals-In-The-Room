package com.redonecollective.sitr.data

import com.redonecollective.sitr.domain.net.Wigle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.Base64

/** The operator's own WiGLE key, in a file only this app's user can read. Not part of exported settings. */
class WigleKeyStore(private val file: File) {
    @Volatile private var held: Wigle.Key? = runCatching {
        val o = Json.parseToJsonElement(file.readText()) as JsonObject
        fun text(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        Wigle.key(text("name"), text("token"))
    }.getOrNull()

    fun read(): Wigle.Key? = held

    @Synchronized
    fun save(key: Wigle.Key) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.delete()
        tmp.createNewFile()
        // Closed to other users before the key goes in.
        tmp.setReadable(false, false); tmp.setWritable(false, false)
        tmp.setReadable(true, true); tmp.setWritable(true, true)
        tmp.writeText(buildJsonObject { put("name", key.name); put("token", key.token) }.toString())
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw IOException("The key could not be saved.")
        }
        held = key
    }

    @Synchronized
    fun clear() {
        file.delete()
        held = null
    }
}

/**
 * Asks wigle.net, one question per press of a button. Answers are kept in memory until the app closes, so asking
 * again does not use up the day's lookups.
 */
class WigleClient(private val keys: WigleKeyStore, private val host: String = Wigle.HOST) {
    private val answers = object : LinkedHashMap<Wigle.Query, Wigle.Found>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Wigle.Query, Wigle.Found>?) = size > 200
    }

    fun known(query: Wigle.Query): Wigle.Found? = synchronized(answers) { answers[query] }

    /** Blocks. Throws [Wigle.Problem] with a line to show. */
    fun look(query: Wigle.Query): Wigle.Found {
        known(query)?.let { return it }
        val found = get(query.path, query)?.let { Wigle.parse(query, it) } ?: Wigle.nothing(query)
        synchronized(answers) { answers[query] = found }
        return found
    }

    /** Blocks. The name of the account the saved key belongs to. */
    fun test(): String = Wigle.account(get(Wigle.PROFILE, null).orEmpty())

    private fun get(path: String, query: Wigle.Query?): String? {
        val key = keys.read() ?: throw Wigle.Problem("Add your WiGLE key in Settings first.")
        try {
            val c = URI(host + path).toURL().openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                // The key must not follow a redirect to another site, such as a hotel's sign-in page.
                c.instanceFollowRedirects = false
                c.setRequestProperty("Accept", "application/json")
                c.setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString("${key.name}:${key.token}".toByteArray()))
                val code = c.responseCode
                Wigle.status(code, query)?.let { throw Wigle.Problem(it) }
                if (code == 404) return null
                val body = c.inputStream.use { s ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16_384)
                    while (true) {
                        val n = s.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > MAX) throw Wigle.Problem("WiGLE's answer was too large to read.")
                    }
                    out.toByteArray()
                }
                return body.decodeToString()
            } finally {
                c.disconnect()
            }
        } catch (e: IOException) {
            throw Wigle.Problem("WiGLE could not be reached. Check that this device has internet.", offline = true)
        }
    }

    private companion object {
        const val MAX = 8_000_000
    }
}
