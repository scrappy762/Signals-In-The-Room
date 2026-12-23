package com.redonecollective.sitr.domain.project

import com.redonecollective.sitr.domain.Sit
import com.redonecollective.sitr.domain.SitFile
import com.redonecollective.sitr.domain.sdr.SdrReceiverResults
import com.redonecollective.sitr.domain.sdr.SdrResults
import com.redonecollective.sitr.domain.sdr.SdrSweep
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** One sweep on its way to another device. */
data class PackedSweep(
    val sit: SitFile,
    val extra: SweepExtra = SweepExtra(),
    val sdr: SdrResults = SdrResults(),
    /** The laptop's own file, kept whole so that another laptop loses nothing. A phone only passes it on. */
    val laptop: String? = null,
)

/**
 * The file that carries a project, or one sweep, between SITR apps: a zip with one folder per sweep, encrypted when
 * a password is given. A file may come from anyone, so everything read is checked before an app uses it.
 */
object ProjectFile {
    const val EXTENSION = "sitr"
    const val VERSION = 1
    /** Whole file, on disk or in memory. A sweep of thousands of radios is under one megabyte here. */
    const val MAX_BYTES = 96 * 1024 * 1024
    private const val MAX_ENTRY = 64 * 1024 * 1024
    private const val MAX_TOTAL = 1024L * 1024 * 1024
    const val MAX_SWEEPS = 1_000
    private const val MAX_RADIOS = 20_000

    class Unreadable(message: String) : Exception(message)
    class PasswordNeeded(val wrong: Boolean) : Exception(if (wrong) "That password does not open this file." else "This file has a password.")

    @Serializable
    data class Header(
        val format: String = FORMAT,
        val version: Int = VERSION,
        val id: String = "",
        val name: String = "",
        val createdAt: Long = 0,
        val madeAt: Long = 0,
        val sweeps: Int = 0,
    )

    private const val FORMAT = "sitr-project"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; allowSpecialFloatingPointValues = true }

    /** Ids become file names on the device that opens the file. */
    fun safeId(id: String): Boolean = ID.matches(id)
    private val ID = Regex("[A-Za-z0-9][A-Za-z0-9-]{7,63}")
    private val MAC = Regex("[0-9A-F]{2}(:[0-9A-F]{2}){5}")
    fun isMac(s: String): Boolean = MAC.matches(s)

    fun suggestedName(name: String, now: Long): String {
        val slug = name.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifBlank { "project" }
        val day = java.text.SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(java.util.Date(now))
        return "$slug-$day.$EXTENSION"
    }

    // ---------- writing ----------

    /** Asks for one sweep at a time, so a long project does not have to fit in memory. */
    fun write(id: String, name: String, createdAt: Long, now: Long, sweeps: List<() -> PackedSweep>, password: String = ""): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun put(path: String, text: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(text.toByteArray())
                zip.closeEntry()
                if (out.size() > MAX_BYTES - 64) throw Unreadable("This project is too large for one file. Share fewer sweeps at a time.")
            }
            put("project.json", json.encodeToString(Header(id = id, name = name, createdAt = createdAt, madeAt = now, sweeps = sweeps.size)))
            sweeps.forEachIndexed { i, get ->
                val s = get()
                put("sweeps/$i/sweep.json", json.encodeToString(s.sit))
                put("sweeps/$i/extra.json", json.encodeToString(s.extra))
                put("sweeps/$i/sdr.json", json.encodeToString(s.sdr))
                s.laptop?.let { put("sweeps/$i/laptop.json", it) }
            }
        }
        return if (password.isEmpty()) out.toByteArray() else lock(out.toByteArray(), password)
    }

    /** Takes out what says where a sweep was made. Radio names and addresses stay, since the sweep is made of them. */
    fun withoutLocation(f: SitFile): SitFile = f.copy(
        radios = f.radios.map {
            it.copy(
                gpsTrail = emptyList(), payloadLat = null, payloadLon = null, payloadAlt = null, payloadHeading = null, payloadSpeed = null,
                payloadOpLat = null, payloadOpLon = null, payloadOpKind = null, payloadOpAlt = null, payloadTrail = emptyList(),
                payloadPhoneLat = null, payloadPhoneLon = null, payloadOpPhoneLat = null, payloadOpPhoneLon = null, payloadAt = null, payloadOpAt = null,
            )
        },
        operatorPath = emptyList(), cells = emptyList(), pathCameras = emptyList(), cameraKept = null, droneNear = emptyList(),
    )

    /** Takes out what the operator wrote and decided, for someone who should form their own view. */
    fun withoutNotes(s: PackedSweep): PackedSweep = s.copy(
        sit = s.sit.copy(notes = emptyMap(), friendly = emptySet()), extra = s.extra.copy(operator = "", notes = ""),
        laptop = s.laptop?.let { text -> JsonObject(json.parseToJsonElement(text).jsonObject.filterKeys { it !in setOf("notes", "marks", "operator") }).toString() },
    )

    // ---------- reading ----------

    fun isLocked(data: ByteArray): Boolean = data.size > MAGIC.size && MAGIC.indices.all { data[it] == MAGIC[it] }

    /**
     * Reads a file twice: once to be sure that all of it is good, then handing each sweep to [take]. A damaged file
     * therefore changes nothing on the device.
     */
    fun read(data: ByteArray, password: String = "", take: (Header, PackedSweep) -> Unit): Header {
        val plain = when {
            !isLocked(data) -> data
            password.isEmpty() -> throw PasswordNeeded(wrong = false)
            else -> unlock(data, password)
        }
        pass(plain) { _, _ -> }
        return pass(plain, take)
    }

    private fun pass(plain: ByteArray, take: (Header, PackedSweep) -> Unit): Header {
        try {
            ZipInputStream(ByteArrayInputStream(plain)).use { zip ->
                var total = 0L
                fun text(): String {
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16_384)
                    while (true) {
                        val n = zip.read(buf)
                        if (n < 0) break
                        total += n
                        if (out.size() + n > MAX_ENTRY || total > MAX_TOTAL) throw Unreadable("This file is too large to open.")
                        out.write(buf, 0, n)
                    }
                    return out.toByteArray().decodeToString()
                }
                val first = zip.nextEntry
                if (first?.name != "project.json") throw Unreadable("This is not a SITR project or sweep file.")
                val header = json.decodeFromString<Header>(text())
                if (header.format != FORMAT) throw Unreadable("This is not a SITR project or sweep file.")
                if (header.version > VERSION) throw Unreadable("This file was made by a newer version of SITR. Update this one, then open it again.")
                if (header.sweeps !in 0..MAX_SWEEPS || header.id.isNotEmpty() && !safeId(header.id)) throw Unreadable("This file is damaged.")
                var parts = HashMap<String, String>()
                var at = 0
                fun finish() {
                    if (parts.isEmpty()) return
                    take(header, sweep(parts))
                    parts = HashMap()
                    at++
                }
                while (true) {
                    val e = zip.nextEntry ?: break
                    val m = ENTRY.matchEntire(e.name) ?: continue
                    val n = m.groupValues[1].toInt()
                    if (n != at) finish()
                    if (n != at) throw Unreadable("This file is damaged.")
                    parts[m.groupValues[2]] = text()
                }
                finish()
                if (at != header.sweeps) throw Unreadable("This file is not complete. Copy it again.")
                return header.copy(name = Project.clip(header.name))
            }
        } catch (e: IOException) {
            throw Unreadable("This file is damaged. Copy it again.")
        } catch (e: SerializationException) {
            throw Unreadable("This file is damaged, or was made by a newer version of SITR.")
        } catch (e: IllegalArgumentException) {
            throw Unreadable("This file is damaged.")
        }
    }

    private val ENTRY = Regex("sweeps/(\\d{1,4})/(sweep|extra|sdr|laptop)\\.json")

    private fun sweep(parts: Map<String, String>): PackedSweep {
        val sit = json.decodeFromString<SitFile>(parts["sweep"] ?: throw Unreadable("This file is damaged."))
        if (sit.format != Sit.FORMAT || !safeId(sit.summary.id) || sit.summary.endAt == null) throw Unreadable("This file is damaged.")
        val extra = parts["extra"]?.let { json.decodeFromString<SweepExtra>(it) } ?: SweepExtra()
        val sdr = parts["sdr"]?.let { json.decodeFromString<SdrResults>(it) } ?: SdrResults()
        val radios = sit.radios.asSequence().filter { isMac(it.mac) && it.key == "${it.kind.name}:${it.mac}" }.distinctBy { it.key }.take(MAX_RADIOS).toList()
        return PackedSweep(
            sit.copy(summary = sit.summary.copy(name = Sit.clipName(sit.summary.name).ifEmpty { "Sweep" }, radioCount = radios.size), radios = radios),
            extra.copy(room = Project.clip(extra.room, Project.ROOM_MAX), operator = Project.clip(extra.operator), notes = extra.notes.take(20_000), clients = extra.clients.filter { isMac(it.mac) }.take(MAX_RADIOS)),
            finite(sdr).copy(sitId = sit.summary.id),
            parts["laptop"],
        )
    }

    /** Numbers that are not numbers would break drawing and saving. */
    fun finite(sdr: SdrResults): SdrResults {
        fun ok(d: SdrSweep.Detection) = d.peakDb.isFinite() && d.floorDb.isFinite() && d.hz > 0 && d.widthHz >= 0
        fun clean(r: SdrReceiverResults) = r.copy(raw = r.raw.filter(::ok), baseline = r.baseline?.filter(::ok), spectrum = r.spectrum.map { if (it.isFinite()) it else -120f })
        fun ok(t: com.redonecollective.sitr.domain.sound.Tone) = t.db.isFinite() && t.overDb.isFinite() && t.heardSec.isFinite() && t.hz > 0
        val s = sdr.sound
        return sdr.copy(
            receivers = sdr.receivers.mapValues { clean(it.value) },
            sound = if (!s.seconds.isFinite() || !s.baselineSeconds.isFinite()) com.redonecollective.sitr.domain.sound.SoundResults() else s.copy(raw = s.raw.filter(::ok), baseline = s.baseline?.filter(::ok)),
        )
    }

    // ---------- password ----------

    private val MAGIC = "SITRLOCK1".toByteArray()
    private const val SALT = 16
    private const val IV = 12
    private const val ROUNDS = 310_000

    private fun key(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, ROUNDS, 256)
        return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
    }

    private fun lock(plain: ByteArray, password: String): ByteArray {
        val salt = ByteArray(SALT).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv)) }
        return MAGIC + salt + iv + c.doFinal(plain)
    }

    private fun unlock(data: ByteArray, password: String): ByteArray {
        val body = MAGIC.size + SALT + IV
        if (data.size <= body) throw Unreadable("This file is damaged.")
        val salt = data.copyOfRange(MAGIC.size, MAGIC.size + SALT)
        val iv = data.copyOfRange(MAGIC.size + SALT, body)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv)) }
        return try {
            c.doFinal(data, body, data.size - body)
        } catch (e: GeneralSecurityException) {
            throw PasswordNeeded(wrong = true)
        }
    }
}
