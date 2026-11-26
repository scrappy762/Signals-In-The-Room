package com.redonecollective.sitr.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import java.io.File

/**
 * Offline street map from an MBTiles file the operator copies onto the phone.
 * MBTiles is one SQLite file of map pictures (PNG or JPEG) by zoom, column and row.
 * Nothing is downloaded: the live path, Hunt and reports draw from this file only.
 */
object OfflineMap {
    data class Info(
        val name: String,
        val minZoom: Int,
        val maxZoom: Int,
        val format: String,
        val sizeBytes: Long,
        /** west, south, east, north when the file says. */
        val bounds: List<Double>? = null,
    ) {
        fun summary(): String {
            val mb = sizeBytes / (1024.0 * 1024.0)
            val zoom = "zoom $minZoom–$maxZoom"
            return "$name · ${format.uppercase()} · $zoom · ${"%.0f".format(mb)} MB"
        }
    }

    private const val FILE_NAME = "offline-map.mbtiles"
    private val lock = Any()
    @Volatile private var db: SQLiteDatabase? = null
    @Volatile private var info: Info? = null

    private fun file(context: Context): File = File(context.filesDir, FILE_NAME)

    /** Opens the saved map once. Null when none is imported or it cannot be read. */
    fun info(context: Context): Info? {
        info?.let { return it }
        synchronized(lock) {
            info?.let { return it }
            open(context) ?: return null
            return info
        }
    }

    /** Highest zoom the file holds, or [fallback] with no map. */
    fun maxZoomOr(fallback: Int): Int = info?.maxZoom ?: fallback

    fun minZoomOr(fallback: Int): Int = info?.minZoom ?: fallback

    /** One picture. [y] is the usual top-down row; MBTiles stores rows bottom-up. */
    fun tile(context: Context, z: Int, x: Int, y: Int): ByteArray? {
        val database = db ?: synchronized(lock) { db ?: open(context) } ?: return null
        val row = (1 shl z) - 1 - y
        return runCatching {
            database.rawQuery(
                "SELECT tile_data FROM tiles WHERE zoom_level = ? AND tile_column = ? AND tile_row = ? LIMIT 1",
                arrayOf(z.toString(), x.toString(), row.toString()),
            ).use { c -> if (c.moveToFirst()) c.getBlob(0) else null }
        }.getOrNull()
    }

    /**
     * Copy a picked file in and check it is a readable MBTiles map.
     * A bad file leaves the current map alone. Returns the new map, or null.
     */
    fun import(context: Context, uri: Uri): Info? {
        val target = file(context)
        val incoming = File(context.filesDir, "$FILE_NAME.incoming")
        incoming.delete()
        val copied = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                incoming.outputStream().use { out -> input.copyTo(out, 256 * 1024) }
            } != null
        }.getOrDefault(false)
        if (!copied || incoming.length() < 1024) {
            incoming.delete()
            return null
        }
        val check = readInfo(incoming)
        if (check == null) {
            incoming.delete()
            return null
        }
        synchronized(lock) {
            close()
            target.delete()
            if (!incoming.renameTo(target)) {
                runCatching { incoming.copyTo(target, overwrite = true) }
                incoming.delete()
            }
            open(context)
        }
        return info
    }

    fun remove(context: Context) {
        synchronized(lock) {
            close()
            file(context).delete()
        }
    }

    private fun close() {
        runCatching { db?.close() }
        db = null
        info = null
    }

    private fun open(context: Context): SQLiteDatabase? {
        val f = file(context)
        if (!f.isFile) return null
        val read = readInfo(f) ?: return null
        val opened = runCatching {
            SQLiteDatabase.openDatabase(f.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        }.getOrNull() ?: return null
        db = opened
        info = read
        return opened
    }

    private fun readInfo(f: File): Info? = runCatching {
        SQLiteDatabase.openDatabase(f.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { d ->
            val meta = HashMap<String, String>()
            runCatching {
                d.rawQuery("SELECT name, value FROM metadata", null).use { c ->
                    while (c.moveToNext()) meta[c.getString(0)] = c.getString(1)
                }
            }
            val (lo, hi) = d.rawQuery("SELECT MIN(zoom_level), MAX(zoom_level) FROM tiles", null).use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getInt(0) to c.getInt(1) else return@runCatching null
            }
            val format = meta["format"]?.lowercase() ?: "png"
            if (format == "pbf") return@runCatching null // vector tiles need a renderer this app does not have
            Info(
                name = meta["name"]?.takeIf { it.isNotBlank() } ?: f.nameWithoutExtension,
                minZoom = meta["minzoom"]?.toIntOrNull() ?: lo,
                maxZoom = meta["maxzoom"]?.toIntOrNull() ?: hi,
                format = format,
                sizeBytes = f.length(),
                bounds = meta["bounds"]?.split(',')?.mapNotNull { it.trim().toDoubleOrNull() }?.takeIf { it.size == 4 },
            )
        }
    }.getOrNull()
}
