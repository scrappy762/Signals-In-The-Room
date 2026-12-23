package com.redonecollective.sitr.ui

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.redonecollective.sitr.SitrApp
import com.redonecollective.sitr.data.DebriefPdf
import com.redonecollective.sitr.data.ImportFiles
import com.redonecollective.sitr.data.ProjectStore
import com.redonecollective.sitr.domain.DebriefReport
import com.redonecollective.sitr.domain.DebriefWindow
import com.redonecollective.sitr.domain.OuiLookup
import com.redonecollective.sitr.domain.PathCameras
import com.redonecollective.sitr.domain.RadioBookmarks
import com.redonecollective.sitr.domain.SitFile
import com.redonecollective.sitr.domain.project.PackedSweep
import com.redonecollective.sitr.domain.project.PhoneSweep
import com.redonecollective.sitr.domain.project.Project
import com.redonecollective.sitr.domain.project.ProjectCompare
import com.redonecollective.sitr.domain.project.ProjectFile
import com.redonecollective.sitr.domain.project.ProjectReport
import com.redonecollective.sitr.domain.project.SweepExtra
import com.redonecollective.sitr.domain.project.SweepView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the operator chose to put in a file for someone else. */
data class ShareChoice(val notes: Boolean = true, val location: Boolean = false, val password: String = "")

data class ProjectPage(
    val project: Project,
    /** Newest first. */
    val sweeps: List<SweepView>,
    val timelines: List<ProjectCompare.Timeline>,
    val compared: ProjectCompare.Between? = null,
)

data class ProjectsUi(
    val projects: List<Project> = emptyList(),
    /** New sweeps go in here. */
    val current: String? = null,
    val page: ProjectPage? = null,
    /** What is running, or null. */
    val busy: String? = null,
    /** An opened file waits for its password. */
    val locked: Boolean = false,
    val wrongPassword: Boolean = false,
) {
    fun folderOf(sweep: String): Project? = projects.firstOrNull { sweep in it.sweeps }
}

/** Project folders: what is in them, sending and receiving them, comparing sweeps and the report on all of them. */
class ProjectController(
    private val scope: CoroutineScope,
    private val app: SitrApp,
    private val exporting: () -> Boolean,
    private val show: (ExportUi) -> Unit,
) {
    private val store: ProjectStore = app.projects
    private val _ui = MutableStateFlow(ProjectsUi())
    val ui: StateFlow<ProjectsUi> = _ui.asStateFlow()

    private var openId: String? = null
    private var pageJob: Job? = null
    private var waiting: ByteArray? = null
    private var waitingFor: String? = null

    init {
        // Ending, renaming or deleting a sweep changes what a project holds.
        scope.launch { app.sits.ui.map { it.closed to it.open?.id }.distinctUntilChanged().collect { refresh() } }
    }

    fun refresh() {
        scope.launch {
            val (all, current) = withContext(Dispatchers.IO) { store.list() to store.current() }
            _ui.update { it.copy(projects = all, current = current) }
            loadPage()
        }
    }

    fun open(id: String?) {
        openId = id
        _ui.update { it.copy(page = null) }
        loadPage()
    }

    private fun loadPage() {
        pageJob?.cancel()
        val id = openId ?: return
        pageJob = scope.launch {
            val page = withContext(Dispatchers.Default) {
                val project = store.load(id) ?: return@withContext null
                val views = project.sweeps.mapNotNull { sweep -> app.sits.sitFile(sweep)?.takeIf { !it.summary.open }?.let { view(project, it) } }
                val was = _ui.value.page?.compared
                fun again(v: SweepView?) = v?.let { old -> views.firstOrNull { it.id == old.id } }
                val pair = again(was?.earlier)?.let { a -> again(was?.later)?.let { a to it } } ?: ProjectCompare.suggested(views)
                ProjectPage(project, views.sortedByDescending { it.start }, ProjectCompare.timelines(views), pair?.let { (a, b) -> ProjectCompare.between(a, b) })
            }
            if (openId == id) _ui.update { it.copy(page = page) }
        }
    }

    fun compare(a: String, b: String) {
        val page = _ui.value.page ?: return
        scope.launch {
            val x = page.sweeps.firstOrNull { it.id == a } ?: return@launch
            val y = page.sweeps.firstOrNull { it.id == b } ?: return@launch
            val got = withContext(Dispatchers.Default) { ProjectCompare.between(x, y) }
            _ui.update { u -> if (u.page?.project?.id == page.project.id) u.copy(page = u.page?.copy(compared = got)) else u }
        }
    }

    // ---------- folders ----------

    private fun change(what: suspend () -> Unit) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { what() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                show(ExportUi(errorTitle = "Not saved", error = "The project could not be saved. Check that the phone has free space."))
            }
            refresh()
        }
    }

    /** A new project is where the next sweeps go. */
    fun create(name: String) = change {
        val p = store.create(name, System.currentTimeMillis())
        store.setCurrent(p.id)
    }

    fun rename(id: String, name: String) = change { store.rename(id, name) }
    fun setCurrent(id: String?) = change { store.setCurrent(id) }
    fun add(id: String, sweep: String) = change { store.add(id, sweep) }
    fun remove(sweep: String) = change { store.remove(sweep) }
    fun setRoom(id: String, sweep: String, room: String) = change { store.setRoom(id, sweep, room) }

    /** Removes the folder. Its sweeps stay on the phone unless [sweeps] says to delete them as well. */
    fun delete(id: String, sweeps: Boolean) {
        openId = null
        _ui.update { it.copy(page = null) }
        change {
            val held = store.load(id)?.sweeps.orEmpty()
            if (sweeps) held.forEach { app.sits.delete(it) }
            store.delete(id)
            app.pruneSdrResults()
        }
    }

    // ---------- reading a sweep ----------

    private fun mine() = RadioBookmarks.mineKeys(app.config.watchlist)
    private fun friendly(f: SitFile): Set<String> = f.friendly + RadioBookmarks.friendlyKeys(app.config.watchlist)

    private fun view(project: Project, f: SitFile): SweepView {
        val id = f.summary.id
        val extra = store.kept(id)?.extra ?: SweepExtra()
        return PhoneSweep.view(f, extra, app.sdrResults.forSit(id), room(project, f), { OuiLookup.vendor(it.mac).orEmpty() }, friendly(f) + mine())
    }

    private fun room(p: Project?, f: SitFile): String = p?.rooms?.get(f.summary.id)?.takeIf { it.isNotBlank() } ?: PhoneSweep.roomOf(f.summary.name)

    // ---------- sending ----------

    /** Runs one long job at a time, with a line on screen saying what it is. */
    private fun work(what: String, block: suspend () -> Unit) {
        if (_ui.value.busy != null || exporting()) return
        _ui.update { it.copy(busy = what) }
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                show(ExportUi(errorTitle = "Too large", error = "The phone does not have enough memory for this. Try fewer sweeps at a time, or use the laptop."))
            } catch (e: ProjectFile.Unreadable) {
                show(ExportUi(errorTitle = "Could not open or make the file", error = e.message))
            } catch (e: Exception) {
                show(ExportUi(errorTitle = "That did not work", error = e.message ?: "Something went wrong."))
            } finally {
                _ui.update { it.copy(busy = null) }
            }
        }
    }

    private fun pack(p: Project?, id: String, choice: ShareChoice): PackedSweep {
        val f = app.sits.sitFile(id)?.takeIf { !it.summary.open } ?: throw ProjectFile.Unreadable("A sweep could not be read, so no file was made.")
        val keys = f.radios.map { it.key }.toSet()
        val held = store.kept(id)
        val marked = f.copy(
            // The person who gets the file has no use for the difference between my own devices and cleared ones.
            friendly = f.friendly + (friendly(f) + mine()).filter { it in keys },
            notes = f.notes + RadioBookmarks.notes(app.config.watchlist).filterKeys { it in keys },
        )
        val packed = PackedSweep(
            if (choice.location) marked else ProjectFile.withoutLocation(marked),
            (held?.extra ?: SweepExtra()).copy(room = room(p, f)), app.sdrResults.forSit(id), held?.laptop,
        )
        return if (choice.notes) packed else ProjectFile.withoutNotes(packed)
    }

    /** One project, or some of its sweeps, or a loose sweep when [project] is null. */
    private fun build(project: String?, sweeps: List<String>, choice: ShareChoice): Pair<String, ByteArray> {
        val p = project?.let { store.load(it) ?: throw ProjectFile.Unreadable("That project could not be read.") }
        val ids = sweeps.ifEmpty { p?.sweeps.orEmpty() }.filter { it != app.sits.openSitId() && app.sits.exists(it) }
        if (ids.isEmpty()) throw ProjectFile.Unreadable("There is no finished sweep to share.")
        if (ids.size > ProjectFile.MAX_SWEEPS) throw ProjectFile.Unreadable("Share at most ${ProjectFile.MAX_SWEEPS} sweeps at a time.")
        val now = System.currentTimeMillis()
        val name = p?.name ?: app.sits.sitFile(ids[0])?.summary?.name.orEmpty().ifBlank { "Sweep" }
        val data = ProjectFile.write(p?.id.orEmpty(), name, p?.createdAt ?: now, now, ids.map { id -> { pack(p, id, choice) } }, choice.password)
        return ProjectFile.suggestedName(name, now) to data
    }

    private fun masked(): Boolean {
        if (!app.config.settings.demoMode) return false
        show(ExportUi(noticeTitle = "Privacy mode is on", noticeMessage = "A shared sweep holds full addresses. Turn privacy mode off in Settings first."))
        return true
    }

    fun suggestedName(name: String): String = ProjectFile.suggestedName(name, System.currentTimeMillis())

    fun share(project: String?, sweeps: List<String>, choice: ShareChoice) {
        if (masked()) return
        work("Preparing the file\u2026") {
            val file = withContext(Dispatchers.Default) {
                val (name, data) = build(project, sweeps, choice)
                File(app.cacheDir, "export").apply { mkdirs() }.let { File(it, name) }.also { it.writeBytes(data) }
            }
            show(ExportUi(progress = 1f, share = intent(file, "application/octet-stream", file.name), shareTitle = "Share sweeps"))
        }
    }

    fun save(uri: Uri, project: String?, sweeps: List<String>, choice: ShareChoice) {
        if (masked()) return
        work("Saving the file\u2026") {
            withContext(Dispatchers.Default) {
                val (_, data) = build(project, sweeps, choice)
                app.contentResolver.openOutputStream(uri)?.use { it.write(data) } ?: throw ProjectFile.Unreadable("The file could not be saved there.")
            }
            show(ExportUi(noticeTitle = "Saved", noticeMessage = "The file was saved. In SITR on the other device, choose Import sweeps and pick it."))
        }
    }

    private fun intent(file: File, mime: String, subject: String): Intent {
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = mime
            clipData = ClipData.newRawUri("project", uri)
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    // ---------- receiving ----------

    /** Adds the sweeps to [into], or to the project the file names. */
    fun import(uri: Uri, into: String?) = work("Reading the file\u2026") {
        val data = withContext(Dispatchers.IO) {
            try {
                app.contentResolver.openInputStream(uri)?.use { ImportFiles.read(it, ProjectFile.MAX_BYTES) }
            } catch (e: Exception) {
                null
            } ?: throw ProjectFile.Unreadable("The file could not be read, or it is too large.")
        }
        take(data, into, "")
    }

    fun unlock(password: String) {
        val data = waiting ?: return cancelUnlock()
        val into = waitingFor
        _ui.update { it.copy(locked = false) }
        work("Opening the file\u2026") { take(data, into, password) }
    }

    fun cancelUnlock() {
        waiting = null
        waitingFor = null
        _ui.update { it.copy(locked = false, wrongPassword = false) }
    }

    private suspend fun take(data: ByteArray, into: String?, password: String) {
        var target = into?.let { store.load(it) }
        var added = 0
        var updated = 0
        try {
            withContext(Dispatchers.Default) {
                ProjectFile.read(data, password) { h, s ->
                    val p = target ?: (h.id.takeIf { it.isNotEmpty() }?.let { store.load(it) ?: store.create(h.name, System.currentTimeMillis(), it) } ?: store.create(h.name, System.currentTimeMillis())).also { target = it }
                    if (keep(p.id, s)) added++ else updated++
                }
            }
        } catch (e: ProjectFile.PasswordNeeded) {
            waiting = data
            waitingFor = into
            _ui.update { it.copy(locked = true, wrongPassword = e.wrong) }
            return
        }
        cancelUnlock()
        refresh()
        target?.let { open(it.id) }
        val say = listOfNotNull(
            if (added > 0) "$added ${if (added == 1) "sweep" else "sweeps"} added." else null,
            if (updated > 0) "$updated already on this phone, brought up to date." else null,
        ).joinToString(" ").ifEmpty { "The file has no sweeps." }
        show(ExportUi(noticeTitle = target?.name ?: "Import", noticeMessage = say))
    }

    /** True when the sweep is new here. One that is here already keeps its name, its folder and what was marked on it. */
    private fun keep(project: String, s: PackedSweep): Boolean {
        val id = s.sit.summary.id
        val mine = app.sits.sitFile(id)
        // In the folder first: a sweep outside one could be cleaned up at any moment.
        if (mine == null || store.of(id) == null) store.add(project, id, s.extra.room)
        if (mine?.summary?.open == true) throw ProjectFile.Unreadable("A sweep in this file is still recording on this phone. End it first.")
        val newer = mine == null || (s.sit.summary.endAt ?: 0) > (mine.summary.endAt ?: 0)
        val base = if (newer) s.sit else mine!!
        val next = if (mine == null) base else base.copy(
            summary = base.summary.copy(name = mine.summary.name), friendly = mine.friendly + s.sit.friendly, notes = s.sit.notes + mine.notes,
            // A copy sent back without its path must not erase the path recorded here.
            operatorPath = base.operatorPath.ifEmpty { mine.operatorPath }, cells = base.cells.ifEmpty { mine.cells },
        )
        runBlocking { app.sits.put(next) }
        if (s.extra != SweepExtra(room = s.extra.room) || s.laptop != null) {
            val had = store.kept(id)
            if (had == null || had.laptop == null || s.laptop != null && newer) store.keep(id, ProjectStore.Kept(s.extra, s.laptop))
        }
        if (s.sdr.used && !app.sdrResults.forSit(id).used) app.sdrResults.put(id, s.sdr)
        return mine == null
    }

    // ---------- report ----------

    fun report(id: String) = work("Building the project report\u2026") {
        val file = withContext(Dispatchers.Default) {
            val p = store.load(id) ?: throw ProjectFile.Unreadable("That project could not be read.")
            val config = app.config
            val macs = HashSet<String>()
            val drones = HashSet<String>()
            val parts = p.sweeps.mapNotNull { sweep ->
                val f = app.sits.sitFile(sweep)?.takeIf { !it.summary.open } ?: return@mapNotNull null
                val d = app.sits.debriefOf(f)
                val extra = store.kept(sweep)?.extra ?: SweepExtra()
                val keys = f.radios.map { it.key }.toSet()
                val notes = (f.notes + RadioBookmarks.notes(config.watchlist)).filterKeys { it in keys }
                f.radios.mapTo(macs) { it.mac }
                extra.clients.mapTo(macs) { it.mac }
                f.radios.mapNotNullTo(drones) { it.payloadUasId }
                val doc = DebriefReport.document(
                    devices = d.devices, fleets = config.fleets, settings = config.settings, operatorPath = d.operatorPath, now = d.endAt,
                    window = DebriefWindow(d.startAt, d.endAt, d.name), customNames = RadioBookmarks.labels(config.watchlist), observerNotes = notes,
                    bookmarkedKeys = RadioBookmarks.alertDeviceKeys(config.watchlist), watchedFleetIds = RadioBookmarks.watchedFleetIds(config.watchlist),
                    mineKeys = mine(), friendlyKeys = friendly(f) - mine(), floods = d.floods, gnss = d.gnss,
                    cameras = PathCameras.Report(plates = false, others = false) { _, _, _ -> emptyList() },
                    cells = d.cells, savedCameras = d.pathCameras, swarms = d.swarms, battery = d.battery, droneNear = d.droneNear, quiet = d.quiet, rotations = d.rotations,
                )
                ProjectReport.Part(view(p, f), doc, notes, d.cells.map { it.kind }, d.gnss.map { it.kind }, d.operatorPath.isNotEmpty(), extra.notes)
            }
            if (parts.isEmpty()) throw ProjectFile.Unreadable("Add a finished sweep to the project first.")
            val doc = ProjectReport.document(p.name, parts).withDemoMacs(macs, config.settings.demoMode, drones)
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            File(File(app.cacheDir, "debrief").apply { mkdirs() }, "TSCM-Project-report-$stamp.pdf").also { DebriefPdf.write(doc, it) }
        }
        show(ExportUi(progress = 1f, share = intent(file, "application/pdf", "TSCM project report"), shareTitle = "Project report"))
    }

}
