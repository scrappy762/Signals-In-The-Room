package com.redonecollective.sitr.data

import com.redonecollective.sitr.domain.project.Project
import com.redonecollective.sitr.domain.project.ProjectFile
import com.redonecollective.sitr.domain.project.SweepExtra
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Project folders on disk, one small file each. A project holds the names of its sweeps, never the sweeps, so nothing
 * that happens here can damage one. A sweep is in one project at most.
 */
class ProjectStore(val dir: File) {
    /** What came with a sweep from another device and has no place in the phone's sweep file. */
    @Serializable
    data class Kept(val extra: SweepExtra, val laptop: String? = null)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val kept = File(dir, "kept")

    @Synchronized
    fun list(): List<Project> = files().mapNotNull(::read).sortedByDescending { it.createdAt }

    @Synchronized
    fun load(id: String): Project? = if (ProjectFile.safeId(id)) read(File(dir, "$id.json")) else null

    /**
     * Sweeps that belong to a project, which no clean-up may delete. Null when a project file cannot be read: then
     * nobody knows, and nothing should be cleaned up.
     */
    @Synchronized
    fun members(): Set<String>? = files().map { read(it) ?: return null }.flatMap { it.sweeps }.toSet()

    @Synchronized
    fun create(name: String, now: Long, id: String = UUID.randomUUID().toString()): Project =
        Project(id = id, name = Project.clip(name).ifEmpty { "Project" }, createdAt = now).also(::save)

    @Synchronized
    fun rename(id: String, name: String) = change(id) { it.copy(name = Project.clip(name).ifEmpty { it.name }) }

    /** Puts a sweep in a project, taking it out of any other. */
    @Synchronized
    fun add(id: String, sweep: String, room: String = "") {
        val target = load(id) ?: return
        for (p in list()) if (p.id != id && sweep in p.sweeps) save(p.copy(sweeps = p.sweeps - sweep, rooms = p.rooms - sweep))
        val named = Project.clip(room, Project.ROOM_MAX)
        save(target.copy(sweeps = (target.sweeps - sweep) + sweep, rooms = if (named.isEmpty()) target.rooms else target.rooms + (sweep to named)))
    }

    /** Takes a sweep out of its project. The sweep itself stays. */
    @Synchronized
    fun remove(sweep: String) {
        for (p in list()) if (sweep in p.sweeps) save(p.copy(sweeps = p.sweeps - sweep, rooms = p.rooms - sweep))
    }

    @Synchronized
    fun setRoom(id: String, sweep: String, room: String) = change(id) {
        val name = Project.clip(room, Project.ROOM_MAX)
        it.copy(rooms = if (name.isEmpty()) it.rooms - sweep else it.rooms + (sweep to name))
    }

    @Synchronized
    fun of(sweep: String): Project? = list().firstOrNull { sweep in it.sweeps }

    @Synchronized
    fun delete(id: String) {
        if (!ProjectFile.safeId(id)) return
        File(dir, "$id.json").delete()
        if (current() == id) setCurrent(null)
    }

    /** The project new sweeps go into, until the operator picks another. */
    @Synchronized
    fun current(): String? = runCatching { File(dir, CURRENT).readText().trim() }.getOrNull()?.takeIf { load(it) != null }

    @Synchronized
    fun setCurrent(id: String?) {
        dir.mkdirs()
        if (id == null) File(dir, CURRENT).delete() else File(dir, CURRENT).writeText(id)
    }

    @Synchronized
    fun kept(sweep: String): Kept? =
        if (!ProjectFile.safeId(sweep)) null else runCatching { json.decodeFromString<Kept>(File(kept, "$sweep.json").readText()) }.getOrNull()

    @Synchronized
    fun keep(sweep: String, what: Kept) {
        require(ProjectFile.safeId(sweep))
        kept.mkdirs()
        write(File(kept, "$sweep.json"), json.encodeToString(what))
    }

    /** A deleted sweep leaves its project and takes along what was kept for it. */
    @Synchronized
    fun forget(exists: (String) -> Boolean) {
        for (p in list()) {
            val left = p.sweeps.filter(exists)
            if (left.size != p.sweeps.size) save(p.copy(sweeps = left, rooms = p.rooms.filterKeys { it in left }))
        }
        kept.listFiles().orEmpty().forEach { if (it.name.endsWith(".json") && !exists(it.name.removeSuffix(".json"))) it.delete() }
    }

    private fun change(id: String, how: (Project) -> Project) {
        load(id)?.let { save(how(it)) }
    }

    private fun files() = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty().toList()
    private fun read(f: File): Project? = runCatching { json.decodeFromString<Project>(f.readText()) }.getOrNull()

    private fun save(p: Project) {
        require(ProjectFile.safeId(p.id))
        dir.mkdirs()
        write(File(dir, "${p.id}.json"), json.encodeToString(p))
    }

    /** Written beside the old file, then swapped in, so a kill part-way leaves the old one whole. */
    private fun write(to: File, text: String) {
        val part = File(to.parentFile, "${to.name}.part")
        part.writeText(text)
        if (!part.renameTo(to)) throw java.io.IOException("Could not save ${to.name}")
    }

    private companion object {
        const val CURRENT = "current.txt"
    }
}
