package com.redonecollective.sitr.data

import com.redonecollective.sitr.domain.FlockApproach
import com.redonecollective.sitr.domain.FlockCamera
import com.redonecollective.sitr.domain.FlockParseException
import com.redonecollective.sitr.domain.SensorKind
import com.redonecollective.sitr.domain.parseFlock
import kotlinx.coroutines.CancellationException
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream

/**
 * One downloaded list. Plate readers and the other sensors are separate files.
 * A published name may end in .gz. The bytes are often plain JSON.
 * A real gzip stream is unpacked. Neither list ships inside the app.
 * A bad parse never replaces a list that already passed the check.
 */
enum class SensorList(
    val url: String,
    val fileName: String,
    val expectedBytes: Long,
    /** Version 1 of the plate file saved Flock only and must be fetched again. */
    val refillFlockOnly: Boolean,
) {
    PLATES(
        "https://data.dontgetflocked.com/cameras.geojson.gz",
        "flock-cameras.bin",
        37_748_018L,
        true,
    ),
    /**
     * Speed cameras, red lights, gunshot detectors, and other cameras.
     * Published from dist/ on GitHub. Plate readers stay on [PLATES].
     */
    OTHER(
        "https://raw.githubusercontent.com/OffGridPete/Fieldwatch/main/dist/fieldwatch-sensors.geojson.gz",
        "road-sensors.bin",
        627_143L,
        false,
    ),
}

object FlockFiles {
    val URL_ADDRESS = SensorList.PLATES.url
    val NAME = SensorList.PLATES.fileName
    /** Version 1 saved Flock only. Version 2 and later saved every plate reader. */
    const val ALL_PLATES: Int = 2
    const val MAX_BYTES = 80L * 1024L * 1024L
    /**
     * Version 1 is Flock only. Version 2 is every plate reader.
     * Version 3 adds a type byte after the brand.
     */
    const val FORMAT: Int = 3
    private const val VERSION_FLOCK_ONLY: Short = 1
    private val MAGIC = byteArrayOf('F'.code.toByte(), 'W'.code.toByte(), 'F'.code.toByte(), 'C'.code.toByte())

    data class Header(val count: Int, val savedAt: Long, val etag: String, val version: Int = FORMAT)

    data class Saved(val header: Header, val cameras: List<FlockCamera>)

    /** Why a download or an update check stopped. The settings row names this. */
    enum class Reason {
        REACH,
        TRUST,
        SERVER,
        SPACE,
        LARGE,
        EMPTY,
        READ,
        SAVE,
        OTHER,
    }

    sealed class Probe {
        data object Same : Probe()
        data object Changed : Probe()
        data class Failed(val reason: Reason, val code: Int = 0) : Probe()
    }

    sealed class Fetch {
        data class Saved(val savedAt: Long) : Fetch()
        data object Current : Fetch()
        data class Failed(val reason: Reason, val code: Int = 0) : Fetch()
    }

    @Suppress("UNUSED_PARAMETER")
    fun failReason(error: Exception): Reason = Reason.READ

    fun file(dir: File, list: SensorList = SensorList.PLATES): File = File(dir, list.fileName)

    fun peek(dir: File, list: SensorList = SensorList.PLATES): Header? = peekFile(file(dir, list))

    fun camerasFrom(bytes: ByteArray): List<FlockCamera> = parseStream(bytes)

    fun read(dir: File, list: SensorList = SensorList.PLATES): Saved? =
        runCatching { readFile(file(dir, list)) }.getOrNull()

    /**
     * Writes [cameras] only when there are at least [FlockApproach.MIN_COUNT].
     * Returns false and leaves any existing file in place otherwise.
     */
    fun install(
        dir: File,
        cameras: List<FlockCamera>,
        etag: String,
        savedAt: Long,
        list: SensorList = SensorList.PLATES,
    ): Boolean {
        if (cameras.size < FlockApproach.MIN_COUNT || cameras.size > 400_000) return false
        val dest = file(dir, list)
        val tmp = File(dir, "${list.fileName}.write")
        return try {
            write(tmp, cameras, etag, savedAt)
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            true
        } catch (e: CancellationException) {
            tmp.delete()
            throw e
        } catch (_: Exception) {
            tmp.delete()
            false
        }
    }

    /**
     * Parse [bytes] and install. A short list, or a parse error, leaves the saved file alone.
     */
    fun commitParsed(
        dir: File,
        bytes: ByteArray,
        etag: String,
        savedAt: Long,
        list: SensorList = SensorList.PLATES,
    ): Boolean {
        val cameras = try {
            parseStream(bytes)
        } catch (_: FlockParseException) {
            return false
        } catch (_: Exception) {
            return false
        }
        if (cameras.size < FlockApproach.MIN_COUNT) return false
        return install(dir, cameras, etag, savedAt, list)
    }

    /** Offline-only: lists are imported from files, never checked online. */
    @Suppress("UNUSED_PARAMETER")
    fun probe(dir: File, list: SensorList = SensorList.PLATES): Probe = Probe.Failed(Reason.REACH)

    /** Offline-only: no download. Use [importFile]. */
    @Suppress("UNUSED_PARAMETER")
    fun download(
        dir: File,
        list: SensorList = SensorList.PLATES,
        onPercent: (Int) -> Unit,
    ): Fetch = Fetch.Failed(Reason.REACH)

    /**
     * Import a camera list the operator copied onto the phone (GeoJSON, plain or .gz).
     * A bad or short file leaves the saved list alone.
     */
    fun importFile(dir: File, bytes: ByteArray, list: SensorList, savedAt: Long = System.currentTimeMillis()): Fetch {
        if (bytes.isEmpty()) return Fetch.Failed(Reason.EMPTY)
        if (bytes.size > MAX_BYTES) return Fetch.Failed(Reason.LARGE)
        return if (commitParsed(dir, bytes, etag = "file", savedAt = savedAt, list = list)) {
            Fetch.Saved(savedAt)
        } else {
            Fetch.Failed(Reason.READ)
        }
    }

    private fun parseFile(file: File): List<FlockCamera> {
        return reader(FileInputStream(file)).use { parseFlock(it) }
    }

    private fun parseStream(bytes: ByteArray): List<FlockCamera> {
        return reader(bytes.inputStream()).use { parseFlock(it) }
    }

    private fun reader(raw: java.io.InputStream): InputStreamReader {
        val input = BufferedInputStream(raw)
        input.mark(4)
        val b0 = input.read()
        val b1 = input.read()
        input.reset()
        val stream = if (b0 == 0x1f && b1 == 0x8b) GZIPInputStream(input) else input
        return InputStreamReader(stream, Charsets.UTF_8)
    }

    private fun peekFile(file: File): Header? {
        if (!file.isFile || file.length() < 20) return null
        return try {
            DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
                val magic = ByteArray(4)
                input.readFully(magic)
                if (!magic.contentEquals(MAGIC)) return null
                val version = input.readShort()
                if (!knownVersion(version)) return null
                val count = input.readInt()
                if (count < FlockApproach.MIN_COUNT || count > 400_000) return null
                val savedAt = input.readLong()
                val etagLen = input.readUnsignedShort()
                if (etagLen > 512) return null
                val etagBytes = ByteArray(etagLen)
                input.readFully(etagBytes)
                Header(count, savedAt, etagBytes.toString(Charsets.UTF_8), version.toInt())
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readFile(file: File): Saved {
        DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
            val magic = ByteArray(4)
            input.readFully(magic)
            if (!magic.contentEquals(MAGIC)) error("bad flock file")
            val version = input.readShort()
            if (!knownVersion(version)) error("bad flock version")
            val count = input.readInt()
            if (count < FlockApproach.MIN_COUNT || count > 400_000) error("bad flock count")
            val savedAt = input.readLong()
            val etagLen = input.readUnsignedShort()
            if (etagLen > 512) error("bad flock etag")
            val etagBytes = ByteArray(etagLen)
            input.readFully(etagBytes)
            val cameras = ArrayList<FlockCamera>(count)
            repeat(count) {
                val key = input.readLong()
                val lat = input.readInt() / 1_000_000.0
                val lon = input.readInt() / 1_000_000.0
                val versionInt = version.toInt()
                val legacy = versionInt == VERSION_FLOCK_ONLY.toInt()
                val flock = if (legacy) true else input.readUnsignedByte() == 1
                val brand = if (legacy) {
                    "Flock"
                } else {
                    val len = input.readUnsignedByte()
                    if (len > 48) error("bad flock brand")
                    val bytes = ByteArray(len)
                    if (len > 0) input.readFully(bytes)
                    bytes.toString(Charsets.UTF_8)
                }
                val kind = if (versionInt >= FORMAT) {
                    val raw = input.readUnsignedByte()
                    if (raw >= SensorKind.entries.size) error("bad sensor kind")
                    SensorKind.entries[raw]
                } else {
                    SensorKind.PLATE
                }
                val n = input.readUnsignedByte()
                if (n > FlockApproach.MAX_FACINGS) error("bad flock facing")
                val facings = List(n) {
                    val deg = input.readUnsignedShort()
                    if (deg > 359) error("bad flock degree")
                    deg
                }
                cameras.add(FlockCamera(key, lat, lon, facings, brand, flock, kind).forStore())
            }
            return Saved(Header(count, savedAt, etagBytes.toString(Charsets.UTF_8), version.toInt()), cameras)
        }
    }

    private fun knownVersion(version: Short): Boolean = version.toInt() in 1..FORMAT

    private fun write(file: File, cameras: List<FlockCamera>, etag: String, savedAt: Long) {
        val sorted = cameras.map { it.forStore() }.sortedWith(compareBy({ it.lat }, { it.lon }, { it.key }))
        val etagBytes = etag.encodeToByteArray().let { if (it.size > 512) it.copyOf(512) else it }
        DataOutputStream(BufferedOutputStream(FileOutputStream(file))).use { out ->
            out.write(MAGIC)
            out.writeShort(FORMAT)
            out.writeInt(sorted.size)
            out.writeLong(savedAt)
            out.writeShort(etagBytes.size)
            out.write(etagBytes)
            for (cam in sorted) {
                out.writeLong(cam.key)
                out.writeInt(micro(cam.lat))
                out.writeInt(micro(cam.lon))
                val faces = cam.facings.take(FlockApproach.MAX_FACINGS)
                val brandBytes = cam.brand.encodeToByteArray().let { if (it.size > 48) it.copyOf(48) else it }
                out.writeByte(if (cam.flock) 1 else 0)
                out.writeByte(brandBytes.size)
                out.write(brandBytes)
                out.writeByte(cam.kind.ordinal)
                out.writeByte(faces.size)
                for (deg in faces) out.writeShort(deg.coerceIn(0, 359))
            }
        }
    }

    private fun micro(deg: Double): Int = kotlin.math.round(deg * 1_000_000.0).toInt()
}
