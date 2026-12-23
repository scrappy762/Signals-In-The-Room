package com.redonecollective.sitr.data

import com.redonecollective.sitr.domain.ReceiverSource
import com.redonecollective.sitr.domain.sdr.SdrReceiverResults
import com.redonecollective.sitr.domain.sdr.SdrResults
import com.redonecollective.sitr.domain.sound.SoundResults
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * External SDR results, kept on the phone so they outlive the app. The current results are in
 * [LIVE] and belong to the sweep started last. When another sweep starts they move to that
 * sweep's own file, so an older sweep still prints its own signals.
 */
class SdrStore(private val dir: File, private val scope: CoroutineScope) {
    /** [resets] goes up whenever the results were replaced rather than added to. */
    data class Status(val sitId: String? = null, val resets: Int = 0, val saveFailed: Boolean = false)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        allowSpecialFloatingPointValues = true
    }
    private val lock = Any()
    /** Held for file work. Taken before [lock], never inside it. */
    private val fileLock = Any()
    private var live = SdrResults()
    private var dirty = false
    private var loaded = false
    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    fun results(): SdrResults = synchronized(lock) { live }

    /** Reads the last results. [openSitId] is the sweep still recording, if any. */
    fun load(openSitId: String?) {
        synchronized(fileLock) {
            loadLocked()
            if (openSitId != null && results().sitId != openSitId) {
                // Results with no sweep were taken just before it was saved. Keep them with it.
                if (results().sitId == null) replace(results().copy(sitId = openSitId)) else beginLocked(openSitId)
            }
            flushLocked()
        }
    }

    fun update(r: ReceiverSource, change: (SdrReceiverResults) -> SdrReceiverResults): SdrResults = synchronized(lock) {
        live = live.with(r, change(live.of(r)))
        dirty = true
        live
    }

    fun updateSound(change: (SoundResults) -> SoundResults): SoundResults = synchronized(lock) {
        live = live.copy(sound = change(live.sound))
        dirty = true
        live.sound
    }

    /** A new sweep is recording. Earlier results stay with their own sweep; baselines carry over. */
    fun begin(sitId: String) = synchronized(fileLock) {
        loadLocked()
        if (results().sitId != sitId) beginLocked(sitId)
    }

    /**
     * A scan is starting. Long after an ended sweep it is new work, often another site, so it does
     * not add to that sweep's results. Results that belong to no sweep are never dropped here.
     */
    fun beginScan(now: Long, openSitId: String?) = synchronized(fileLock) {
        loadLocked()
        val held = results()
        val last = held.lastHeardAt ?: return@synchronized
        if (held.sitId != null && held.sitId != openSitId && now - last > SdrResults.SAME_JOB_MS) beginLocked(null)
    }

    /** Results for a report. Null means no saved sweep is picked, so it takes the current ones. */
    fun forSit(sitId: String?): SdrResults = synchronized(fileLock) {
        val held = results()
        if (sitId == null || held.sitId == sitId) held else read(archive(sitId)) ?: SdrResults(sitId = sitId)
    }

    /** Results that came with a sweep from another device. */
    fun put(sitId: String, incoming: SdrResults): Boolean = synchronized(fileLock) {
        val held = results()
        if (held.sitId == sitId) return@synchronized !held.used && run { replace(incoming.copy(sitId = sitId)); flushLocked() }
        write(archive(sitId), incoming.copy(sitId = sitId))
    }

    /** Drops results whose sweep was deleted. */
    fun prune(sitExists: (String) -> Boolean) = synchronized(fileLock) {
        if (!loaded) return@synchronized
        dir.listFiles().orEmpty().forEach { f ->
            val id = f.name.removePrefix(PREFIX).removeSuffix(SUFFIX)
            if (f.name.startsWith(PREFIX) && f.name.endsWith(SUFFIX) && !sitExists(id)) f.delete()
        }
        val owner = results().sitId
        if (owner != null && !sitExists(owner)) {
            replace(results().cleared(null))
            flushLocked()
        }
    }

    fun flush(): Boolean = synchronized(fileLock) { flushLocked() }

    /** Saves off the caller's thread. Used at the points where losing results would hurt. */
    fun saveSoon() {
        scope.launch(Dispatchers.IO) { flush() }
    }

    fun startFlusher() {
        scope.launch(Dispatchers.IO) {
            while (true) {
                delay(FLUSH_MS)
                flush()
            }
        }
    }

    private fun loadLocked() {
        if (loaded) return
        val saved = read(File(dir, LIVE))
        synchronized(lock) {
            // A scan that beat the load keeps what it heard.
            if (saved != null) {
                live = saved.copy(
                    receivers = saved.receivers + live.receivers.filterValues { it.used },
                    sound = live.sound.takeIf { it.used || it.baseline != null } ?: saved.sound,
                )
            }
        }
        loaded = true
        reset()
    }

    private fun beginLocked(sitId: String?) {
        val old = results()
        val owner = old.sitId
        if (owner != null && old.used) {
            // Moved, not copied, so a full phone still keeps what was last saved.
            flushLocked()
            File(dir, LIVE).renameTo(archive(owner))
        }
        replace(results().cleared(sitId))
        flushLocked()
    }

    private fun replace(next: SdrResults) {
        synchronized(lock) {
            live = next
            dirty = true
        }
        reset()
    }

    private fun reset() {
        _status.value = _status.value.let { it.copy(sitId = results().sitId, resets = it.resets + 1) }
    }

    private fun flushLocked(): Boolean {
        if (!loaded) return false
        val snap = synchronized(lock) {
            if (!dirty) return true
            dirty = false
            live
        }
        val ok = write(File(dir, LIVE), snap)
        if (!ok) synchronized(lock) { dirty = true }
        _status.value = _status.value.copy(saveFailed = !ok)
        return ok
    }

    private fun archive(sitId: String) = File(dir, "$PREFIX$sitId$SUFFIX")

    private fun read(file: File): SdrResults? =
        runCatching { json.decodeFromString<SdrResults>(file.readText()) }.getOrNull()

    /** Written beside the old file, then swapped in, so a kill part-way leaves the old one whole. */
    private fun write(file: File, results: SdrResults): Boolean = runCatching {
        dir.mkdirs()
        val part = File(dir, "${file.name}.part")
        part.writeText(json.encodeToString(results))
        part.renameTo(file)
    }.getOrDefault(false)

    companion object {
        const val FLUSH_MS = 5_000L
        const val LIVE = "live.json"
        private const val PREFIX = "sweep-"
        private const val SUFFIX = ".json"
    }
}
