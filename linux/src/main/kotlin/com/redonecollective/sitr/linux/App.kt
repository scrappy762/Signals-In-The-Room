package com.redonecollective.sitr.linux

import com.redonecollective.sitr.data.ProjectStore
import com.redonecollective.sitr.domain.ReceiverSource
import com.redonecollective.sitr.domain.project.Project
import com.redonecollective.sitr.domain.project.ProjectCompare
import com.redonecollective.sitr.domain.project.ProjectFile
import com.redonecollective.sitr.domain.project.SweepSource
import com.redonecollective.sitr.domain.sdr.Locate
import com.redonecollective.sitr.domain.sdr.SdrResults
import com.redonecollective.sitr.domain.sdr.SdrSweep
import com.redonecollective.sitr.domain.sound.SoundResults
import com.redonecollective.sitr.domain.sound.SoundVersus
import com.redonecollective.sitr.domain.sound.Ultrasound
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.util.UUID

/** Everything the screen can do. One job is open at a time, and one capture runs at a time. */
class App(
    private val store: JobStore,
    helper: List<String>,
    private val demoOnly: Boolean = false,
    private val projects: ProjectStore = ProjectStore(File(store.root.absoluteFile.parentFile, "projects")),
) {
    class Refused(message: String) : Exception(message)

    @Volatile private var survey: Survey? = null
    private fun current(): Survey = survey ?: throw Refused("Open or create a job first.")
    private val laptop = Radio(helper, ::current)
    private val demo = Demo(::current)
    private val sdr = SdrScanner(::current)
    private val lan = LanScanner()
    private val ear = Listener(::current)
    @Volatile private var lanIface = ""
    @Volatile private var captureIface = ""
    private val feed: RadioFeed get() = if (survey?.job()?.demo == true) demo else laptop
    @Volatile private var capturing = false
    /** A capture, a network scan, the microphone or a signal being located is on. */
    val busy: Boolean get() = capturing || lan.state.running || ear.state.running || sdr.locating.running
    private var saved: Job? = null
    @Volatile var reportStatus = ""
        private set

    init {
        Thread({
            var n = 0
            while (true) {
                Thread.sleep(1_000)
                runCatching { tick(n++) }.onFailure { System.err.println("tick: $it") }
            }
        }, "ticker").apply { isDaemon = true; start() }
    }

    @Synchronized
    private fun tick(n: Int) {
        val s = survey ?: return
        s.match()
        if (capturing) {
            val now = System.currentTimeMillis()
            val radio = feed.state
            val scan = sdr.state
            val demoing = s.job().demo
            if (demoing) demo.spectrum(now)
            s.edit { j ->
                val last = j.captures.lastOrNull() ?: return@edit j
                j.copy(captures = j.captures.dropLast(1) + last.copy(end = now, wifi = last.wifi || radio.wifi, bt = last.bt || radio.bt))
            }
            if (!radio.running && !scan.running) finish()
        }
        if (n % 5 == 0) save()
    }

    private fun save() {
        val j = survey?.job() ?: return
        if (j != saved) {
            store.save(j)
            saved = j
        }
    }

    @Synchronized
    fun create(title: String, demo: Boolean, project: String = "") {
        idle()
        save()
        val siblings = if (project.isEmpty()) emptyList() else sweepsOf(folder(project))
        if (siblings.isNotEmpty()) sameSort(demo || demoOnly, siblings)
        var job = store.create(title.trim().take(120), System.currentTimeMillis(), demo || demoOnly)
        if (job.demo) job = job.copy(clientNetworks = Demo.CLIENT_NETWORKS)
        // The next visit to a site has the same networks and usually the same operator.
        if (siblings.isNotEmpty() && !job.demo) job = job.copy(clientNetworks = siblings.flatMap { it.clientNetworks }.distinct(), operator = siblings.maxBy { it.start }.operator)
        if (project.isNotEmpty()) {
            job = job.copy(uid = UUID.randomUUID().toString(), zone = job.title)
            projects.add(project, job.id)
        }
        store.save(job)
        survey = Survey(job)
    }

    @Synchronized
    fun open(id: String) {
        idle()
        save()
        survey = Survey(store.load(id) ?: throw Refused("That job could not be read."))
        reportStatus = ""
    }

    @Synchronized
    fun close() {
        idle()
        save()
        survey = null
        reportStatus = ""
    }

    @Synchronized
    fun delete(id: String) {
        if (survey?.job()?.id == id) {
            idle()
            survey = null
        }
        store.delete(id)
        projects.remove(id)
    }

    // ---------- projects ----------

    private fun folder(id: String): Project = projects.load(id) ?: throw Refused("That project could not be read.")

    private fun sweepsOf(p: Project): List<Job> = p.sweeps.mapNotNull { store.load(it) }

    private fun sameSort(demo: Boolean, others: List<Job>) {
        if (others.any { it.demo != demo }) throw Refused("Made-up demo sweeps and real ones cannot share a project.")
    }

    private fun combined(id: String): Combined {
        save()
        return folder(id).let { Combined(it, sweepsOf(it)) }
    }

    @Synchronized
    fun newProject(name: String): String {
        if (name.isBlank()) throw Refused("Give the project a name, such as the client or the site.")
        return projects.create(name, System.currentTimeMillis()).id
    }

    @Synchronized
    fun renameProject(id: String, name: String) = projects.rename(id, name)

    /** Removes the folder. Its sweeps stay on the laptop unless the operator says otherwise. */
    @Synchronized
    fun deleteProject(id: String, sweeps: Boolean) {
        val p = folder(id)
        if (sweeps) p.sweeps.forEach { delete(it) }
        projects.delete(id)
        File(reports, id).deleteRecursively()
    }

    /** An empty [project] takes the sweep out of the one it is in. */
    @Synchronized
    fun move(sweep: String, project: String) {
        save()
        val job = store.load(sweep) ?: throw Refused("That sweep could not be read.")
        if (project.isEmpty()) return projects.remove(sweep)
        sameSort(job.demo, sweepsOf(folder(project)).filter { it.id != sweep })
        identified(job)
        projects.add(project, sweep)
    }

    @Synchronized
    fun setRoom(project: String, sweep: String, room: String) = projects.setRoom(project, sweep, room)

    /** Sweeps from before projects have no name of their own that holds on other devices. They get one when they need it. */
    private fun identified(job: Job): Job {
        if (job.uid.isNotEmpty()) return job
        val uid = UUID.randomUUID().toString()
        return change(job.id) { it.copy(uid = uid) }
    }

    /** Changes a sweep on disk, or in memory when it is the open one. */
    private fun change(id: String, how: (Job) -> Job): Job {
        val s = survey?.takeIf { it.job().id == id }
        if (s != null) {
            s.edit(how)
            save()
            return s.job()
        }
        return how(store.load(id) ?: throw Refused("A sweep could not be read.")).also(store::save)
    }

    /** Settles an item of the project in every sweep that flagged it. */
    @Synchronized
    fun markProject(id: String, key: String, mark: Mark) {
        for ((sweep, lead) in combined(id).targets(key)) change(sweep) { it.copy(marks = it.marks + (lead to mark)) }
    }

    fun projectReport(id: String): String {
        val c = synchronized(this) { combined(id) }
        if (c.parts.isEmpty()) throw Refused("Add a sweep to the project first.")
        val dir = File(reports, id)
        // The files are numbered by sweep, so ones from a longer report must not stay behind.
        dir.listFiles().orEmpty().filter { it.isFile }.forEach { it.delete() }
        return Report.write(Report(c), dir).name
    }

    private val reports = File(projects.dir, "reports")
    fun projectReportDir(id: String): File = File(reports, folder(id).id)

    /**
     * Writes a project, or some of its sweeps, or one loose sweep into a single file in Downloads. Returns the file.
     */
    @Synchronized
    fun share(project: String, sweeps: List<String>, notes: Boolean, password: String, to: File = Hardware.downloads()): File {
        save()
        val p = if (project.isEmpty()) null else folder(project)
        val ids = sweeps.ifEmpty { p?.sweeps.orEmpty() }.filter { store.exists(it) && (p == null || it in p.sweeps) }
        if (ids.isEmpty()) throw Refused("There is no sweep to share.")
        if (ids.size > ProjectFile.MAX_SWEEPS) throw Refused("Share at most ${ProjectFile.MAX_SWEEPS} sweeps at a time.")
        val now = System.currentTimeMillis()
        val jobs = ids.map { id -> { ->
            val job = identified(store.load(id) ?: throw Refused("A sweep could not be read."))
            if (job.demo) throw Refused("Demo sweeps are made up, so they are not shared.")
            // The job's name on this laptop means nothing elsewhere.
            Exchange.pack(job, store.phone(id), Exchange.room(job, p?.rooms?.get(id)), store.text(job)).let { if (notes) it else ProjectFile.withoutNotes(it) }
        } }
        val name = p?.name ?: store.load(ids[0])!!.title
        val data = try {
            ProjectFile.write(p?.id.orEmpty(), name, p?.createdAt ?: now, now, jobs, password)
        } catch (e: ProjectFile.Unreadable) {
            throw Refused(e.message!!)
        }
        to.mkdirs()
        val base = ProjectFile.suggestedName(name, now).removeSuffix(".${ProjectFile.EXTENSION}")
        val file = generateSequence(1) { it + 1 }.map { File(to, if (it == 1) "$base.${ProjectFile.EXTENSION}" else "$base-$it.${ProjectFile.EXTENSION}") }.first { !it.exists() }
        Hardware.writePrivate(file, data)
        return file
    }

    @Volatile private var waiting: ByteArray? = null

    /**
     * Adds the sweeps of a file to [project], or to the project the file names, making it if needed. A sweep that is
     * here already is brought up to date and stays where the operator put it.
     */
    @Synchronized
    fun import(data: ByteArray?, project: String, password: String): JsonObject {
        val bytes = data ?: waiting ?: throw Refused("Pick the file again.")
        save()
        var target = if (project.isEmpty()) null else folder(project)
        val here = store.list().filter { it.uid.isNotEmpty() }.associate { it.uid to it.id }.toMutableMap()
        var added = 0
        var updated = 0
        try {
            ProjectFile.read(bytes, password) { h, packed ->
                val into = target ?: (h.id.takeIf { it.isNotEmpty() }?.let { projects.load(it) ?: projects.create(h.name, System.currentTimeMillis(), it) } ?: projects.create(h.name, System.currentTimeMillis())).also { target = it }
                val old = here[packed.sit.summary.id]
                val job = Exchange.unpack(packed, old ?: store.newId(packed.sit.summary.startAt), store::parse)
                sameSort(job.demo, projects.load(into.id)!!.sweeps.take(1).mapNotNull { store.load(it) })
                if (old != null) {
                    val mine = store.load(old) ?: throw Refused("A sweep could not be read.")
                    if (survey?.job()?.id == old) throw Refused("Close the open sweep first.")
                    store.save(Exchange.update(mine, job))
                    if (packed.laptop == null && packed.extra.source == SweepSource.PHONE && job.end > mine.end) store.savePhone(old, packed.sit)
                    if (projects.of(old) == null) projects.add(into.id, old, packed.extra.room)
                    updated++
                } else {
                    if (packed.extra.source == SweepSource.PHONE) store.savePhone(job.id, packed.sit)
                    store.save(job)
                    here[job.uid] = job.id
                    projects.add(into.id, job.id, packed.extra.room)
                    added++
                }
            }
        } catch (e: ProjectFile.PasswordNeeded) {
            waiting = bytes
            return buildJsonObject { put("password", true); put("wrong", e.wrong) }
        } catch (e: ProjectFile.Unreadable) {
            throw Refused(e.message!!)
        }
        waiting = null
        return buildJsonObject { put("project", target?.id.orEmpty()); put("added", added); put("updated", updated) }
    }

    fun project(id: String): JsonObject {
        val c = synchronized(this) { combined(id) }
        val views = c.parts.map { it.view }
        return buildJsonObject {
            put("id", c.project.id); put("name", c.project.name); put("bluf", if (c.parts.isEmpty()) "No sweeps yet. Start one here, or import one from a phone or another operator." else Report(c).bottomLine())
            put("demo", c.job.demo)
            putJsonArray("sweeps") {
                for (p in c.parts.reversed()) addJsonObject {
                    put("id", p.job.id); put("title", p.job.title); put("room", c.project.rooms[p.job.id].orEmpty()); put("guess", p.room); put("outside", p.view.outside); put("start", p.job.start)
                    put("minutes", (p.job.captures.sumOf { it.end - it.start } + 30_000) / 60_000); put("source", p.view.source.label); put("operator", p.job.operator); put("captured", p.job.captures.isNotEmpty())
                    put("wifi", p.job.aps.size + p.job.stations.size); put("ble", p.job.ble.size); put("rf", com.redonecollective.sitr.domain.sdr.SdrResults.RECEIVERS.sumOf { p.job.sdr.of(it).raw.size })
                    put("flagged", p.leads.count { it.priority != Priority.LOW })
                }
            }
            putJsonArray("leads") { leads(c.leads, c.job) }
            ProjectCompare.suggested(views)?.let { (a, b) -> put("earlier", a.id); put("later", b.id) }
            putJsonArray("timelines") {
                for (t in ProjectCompare.timelines(views)) addJsonObject {
                    put("room", t.room); put("repeated", t.repeated)
                    putJsonArray("sweeps") { for (v in t.sweeps) addJsonObject { put("name", if (t.repeated) "" else v.room.ifEmpty { v.name }); put("start", v.start) } }
                    // Everything stays in the report's files. The screen takes the first few hundred.
                    putJsonArray("rows") {
                        for (r in t.rows.filter { it.device.flag || t.repeated || it.heard.count { h -> h != null } > 1 }.take(400)) addJsonObject {
                            put("mac", r.device.mac); put("name", r.device.name); put("maker", r.device.maker); put("kind", r.device.kind.label); put("flag", r.device.flag); put("cleared", r.device.cleared); put("trend", r.trend.label)
                            putJsonArray("levels") { r.heard.forEachIndexed { i, h -> add(if (h != null) h.level?.toString() ?: "heard" else if (r.device.kind in t.sweeps[i].kinds) "\u2013" else "") } }
                        }
                    }
                }
            }
        }
    }

    fun compare(id: String, a: String, b: String): JsonObject {
        val views = synchronized(this) { combined(id) }.parts.map { it.view }
        val c = ProjectCompare.between(views.firstOrNull { it.id == a } ?: throw Refused("Pick two sweeps."), views.firstOrNull { it.id == b } ?: throw Refused("Pick two sweeps."))
        return buildJsonObject {
            put("earlier", c.earlier.id); put("later", c.later.id); put("new", c.new.size); put("gone", c.gone.size); put("both", c.both.size)
            put("before", c.changing.first); put("now", c.changing.second)
            putJsonArray("limits") { c.limits.forEach { add(it) } }
            putJsonArray("rows") {
                for ((what, x) in (c.new.map { "New" to it } + c.gone.map { "Not heard" to it } + c.both.map { (if (it.stronger) "Stronger" else if (it.weaker) "Weaker" else "Same") to it })) addJsonObject {
                    put("change", what); put("mac", x.device.mac); put("name", x.device.name); put("maker", x.device.maker); put("kind", x.device.kind.label); put("flag", x.device.flag)
                    put("before", JsonPrimitive(x.before?.level)); put("after", JsonPrimitive(x.after?.level))
                }
            }
            putJsonArray("signals") {
                for (s in c.signals) addJsonObject {
                    put("range", com.redonecollective.sitr.domain.sdr.SdrResults.rangeFor(s.receiver))
                    putJsonArray("new") { s.new.take(60).forEach { add("${it.mhz} MHz, ${it.snrDb.toInt()} dB") } }
                    putJsonArray("gone") { s.gone.take(60).forEach { add("${it.mhz} MHz") } }
                }
            }
        }
    }

    private fun JsonArrayBuilder.leads(all: List<Lead>, job: Job) {
        for (l in all) addJsonObject {
            val m = job.marks[l.key] ?: Mark()
            put("key", l.key); put("rfHz", l.rfHz); put("source", l.source); put("id", l.identifier); put("maker", l.vendor); put("signal", l.signal); put("why", l.why)
            put("priority", l.priority.name); put("resolution", m.resolution.name); put("note", m.note)
        }
    }

    private fun idle() {
        if (capturing) throw Refused("Stop the capture first.")
        if (lan.state.running) throw Refused("Wait for the network scan to finish, or stop it.")
        ear.stop()
        ear.track(null, false)
        sdr.stop()
    }

    /** The microphones to choose from. The demo needs none. */
    fun mics(): JsonObject = buildJsonObject {
        val demo = survey?.job()?.demo == true
        putJsonArray("mics") {
            for (m in if (demo) listOf(Mic("demo", Listener.DEMO_MIC)) else Mics.list()) addJsonObject { put("device", m.device); put("name", m.name) }
        }
        put("missing", if (!demo && Hardware.onPath("arecord") == null) Listener.MISSING else "")
    }

    /** Runs beside a capture or by itself, since the microphone shares nothing with the radios. */
    @Synchronized
    fun listen(device: String, phase: Phase, zone: String) {
        val s = current()
        if (ear.state.running) throw Refused("The microphone is already listening.")
        val mic = if (s.job().demo) null else Mics.list().let { all -> all.firstOrNull { it.device == device } ?: all.firstOrNull() }
            ?: throw Refused(if (Hardware.onPath("arecord") == null) Listener.MISSING else "No microphone was found. Plug one in, or turn on the laptop's own.")
        val room = zone.trim().take(60)
        if (phase == Phase.ROOM && room.isNotEmpty()) s.edit { it.copy(zone = room) }
        ear.start(mic, phase, if (phase == Phase.ROOM) room else "")
    }

    @Synchronized
    fun stopListening() {
        ear.stop()
        save()
    }

    fun track(hz: Int?, wide: Boolean) = ear.track(hz, wide)

    @Synchronized
    fun clearSound(outside: Boolean) {
        if (ear.state.running) throw Refused("Stop listening first.")
        current().editSdr { it.copy(sound = if (outside) it.sound.copy(baseline = null, baselineSeconds = 0f, baselineMic = "", baselineTopHz = 0) else it.sound.cleared()) }
        save()
    }

    /** The live reading, asked for several times a second while its page is open. */
    fun sound(): JsonObject = buildJsonObject {
        val v = ear.sound?.view
        put("running", ear.state.running)
        if (v == null) return@buildJsonObject
        put("seconds", v.seconds.toInt()); put("top", v.topHz); put("silent", v.silent); put("clipped", v.clipped)
        put("svg", Charts.sound(v, v.track?.hz))
        v.track?.let { t ->
            putJsonObject("track") {
                put("hz", t.hz); put("over", t.overDb); put("best", t.best)
                put("svg", Charts.levelHistory(t.history, Ultrasound.HISTORY, "Level of the followed sound over the last minute"))
            }
        }
    }

    /**
     * Stays on the signal at or near [hz] and reads its strength. [reachHz] is how far off a click may be. With [live]
     * the click was on the close-up view of the signal already being located.
     */
    @Synchronized
    fun locate(receiver: String, hz: Long, reachHz: Long, live: Boolean) {
        val s = current()
        val r = ReceiverSource.valueOf(receiver)
        if (live) {
            val v = sdr.view ?: throw Refused("The receiver is not listening. Pick the signal again.")
            sdr.follow(Locate.near(hz.coerceIn(v.lowHz, v.highHz), v.highHz - v.lowHz))
            return
        }
        val got = s.job().sdr.of(r)
        val bin = if (r == ReceiverSource.SDR_1M_6G) HACKRF_BIN_HZ.toDouble() else SdrSweep.RTL.binHz
        val column = (got.highHz - got.lowHz) / got.spectrum.size.coerceAtLeast(1)
        sdr.locate(r, Locate.pick(got.raw + got.baseline.orEmpty(), hz, reachHz, column, bin), s.job().demo)
    }

    @Synchronized
    fun stopLocating() = sdr.stopLocating()

    /** The live reading, asked for several times a second while the spectrum page is open. */
    fun located(): JsonObject = buildJsonObject {
        val on = sdr.locating
        val v = sdr.view
        put("running", on.running); put("message", on.message); put("receiver", on.receiver.name)
        if (v == null) return@buildJsonObject
        val verdict = SdrSweep.classify(SdrSweep.Detection(v.hz, 0f, 0f, 0, 0, 1, v.widthHz), SdrResults.cfgFor(on.receiver).spurHz)
        put("mhz", v.mhz); put("found", v.found); put("notes", verdict.notes()); put("over", v.overDb); put("full", Locate.FULL_DB); put("best", v.best); put("trend", v.trend.name); put("say", v.trend.label); put("overloaded", v.overloaded)
        put("tick", JsonPrimitive(v.tickMs)); put("hint", Locate.HINT)
        put("svg", Charts.locate(v)); put("history", Charts.levelHistory(v.history, Locate.HISTORY, "Level of the signal over the last minute", top = Locate.FULL_DB))
    }

    @Synchronized
    fun edit(change: (Job) -> Job) {
        current().edit(change)
        save()
    }

    @Synchronized
    fun start(phase: Phase, zone: String, wifi: String?, bt: Int?, receiver: String, preset: String, lanOn: String = "") {
        if (capturing) throw Refused("Stop the capture first.")
        val s = current()
        if (wifi == null && bt == null && receiver.isEmpty()) throw Refused("Pick at least one radio.")
        if (wifi != null && lan.state.running && wifi == lanIface) throw Refused("That Wi-Fi adapter is scanning the client's network. Wait for it to finish.")
        // Looked up before monitor mode takes the adapter off its network.
        val alongside = lanOn.ifEmpty { null }?.let { network(it, wifi, s) }
        s.phase = phase
        captureIface = wifi.orEmpty()
        val now = System.currentTimeMillis()
        val room = zone.trim().take(60)
        s.edit { it.copy(zone = room, captures = it.captures + CaptureSpan(phase, if (phase == Phase.ROOM) room else "", now, now, sdr = receiver)) }
        capturing = true
        if (wifi != null || bt != null) feed.start(wifi, bt)
        if (!s.job().demo && receiver.isNotEmpty()) {
            sdr.start(ReceiverSource.valueOf(receiver), SdrSweep.Preset.entries.firstOrNull { it.name == preset } ?: SdrSweep.Preset.FULL)
        }
        if (alongside != null) scanLan(alongside, s)
    }

    /** Networks this laptop is on right now. */
    private fun joined(s: Survey?): List<JoinedNetwork> = if (s?.job()?.demo == true) listOf(Demo.NETWORK) else Networks.joined()

    private fun network(iface: String, capture: String?, s: Survey): JoinedNetwork {
        if (iface == capture) throw Refused("One Wi-Fi adapter cannot capture and scan the network at the same time. Scan separately, or plug in a second adapter.")
        return joined(s).firstOrNull { it.iface == iface } ?: throw Refused("This laptop is not on that network any more. Join it and try again.")
    }

    /** Scans a joined network, by itself or while another adapter captures. */
    @Synchronized
    fun scanNetwork(iface: String) {
        val s = current()
        if (lan.state.running) throw Refused("A network scan is already running.")
        scanLan(network(iface, captureIface.takeIf { capturing }, s), s)
    }

    private fun scanLan(net: JoinedNetwork, s: Survey) {
        fun keep(scan: LanScan) {
            s.edit { j -> j.copy(lan = j.lan.filterNot { it.sameNetwork(scan) } + scan) }
        }
        if (s.job().demo) return keep(Demo.lan(System.currentTimeMillis()))
        lanIface = net.iface
        lan.start(net, ::keep)
    }

    fun stopNetworkScan() = lan.stop()

    fun removeNetworkScan(at: Long) = edit { j -> j.copy(lan = j.lan.filterNot { it.at == at }) }

    /** Adapters and joined networks, asked for again and again because adapters get plugged in and networks joined. */
    fun networks(): JsonObject = buildJsonObject {
        val s = survey
        val on = joined(s)
        val wifi = if (s?.job()?.demo == true) listOf("demo0", Demo.NETWORK.iface) else Hardware.find().wifi
        putJsonArray("adapters") { for (w in wifi) addJsonObject { put("name", w); put("network", on.firstOrNull { it.iface == w }?.label.orEmpty()) } }
        putJsonArray("networks") { for (n in on) addJsonObject { put("iface", n.iface); put("wifi", n.wifi); put("label", n.label); put("ip", "${n.ip}/${n.prefix}") } }
    }

    @Synchronized
    fun stop() {
        if (!capturing) return
        feed.stop()
        sdr.stopScan()
        finish()
    }

    /** A capture in which nothing could be started leaves no trace in the report. */
    private fun finish() {
        capturing = false
        survey?.match()
        survey?.edit { j ->
            val last = j.captures.lastOrNull() ?: return@edit j
            val scanned = last.sdr.isNotEmpty() && (j.demo || sdr.state.sweeps > 0)
            if (last.wifi || last.bt || scanned) j else j.copy(captures = j.captures.dropLast(1))
        }
        save()
    }

    fun lock(freq: Int?) = feed.lock(freq)

    fun reportDir(): File = File(store.dir(current().job().id), "report")

    fun report(): String {
        val job = current().job()
        reportStatus = "Building the report\u2026"
        val file = Report.write(job, reportDir())
        reportStatus = if (file.name.endsWith(".pdf")) "Report saved in ${file.parent}" else
            "Saved as a web page in ${file.parent}. Install Chromium for a PDF: sudo dnf install chromium"
        return file.name
    }

    fun shutdown() {
        lan.stop()
        runCatching { ear.stop() }
        runCatching { sdr.stop() }
        runCatching { stop() }
        runCatching { synchronized(this) { save() } }
    }

    // ---------- what the screen shows ----------

    fun jobs(): JsonObject = buildJsonObject {
        val all = store.list()
        val folders = projects.list()
        putJsonArray("projects") {
            for (p in folders) addJsonObject {
                val of = all.filter { it.id in p.sweeps }
                put("id", p.id); put("name", p.name); put("created", p.createdAt); put("sweeps", of.size); put("last", JsonPrimitive(of.maxOfOrNull { it.start }))
            }
        }
        putJsonArray("jobs") {
            for (j in all) addJsonObject {
                put("project", folders.firstOrNull { j.id in it.sweeps }?.id.orEmpty())
                put("id", j.id); put("title", j.title); put("created", j.createdAt); put("demo", j.demo)
                put("aps", j.aps.size); put("clients", j.stations.size); put("ble", j.ble.size)
            }
        }
        val hw = Hardware.find()
        putJsonObject("hardware") {
            putJsonArray("wifi") { hw.wifi.forEach { add(it) } }
            putJsonArray("bt") { hw.bluetooth.forEach { add(it) } }
            put("rtl", hw.rtlTcp); put("hackrf", hw.hackrf); put("browser", Report.browser() != null)
        }
        put("open", survey != null)
        put("version", VERSION)
    }

    fun state(): JsonObject {
        val job = survey?.job() ?: return buildJsonObject { put("open", false) }
        val leads = Screening.leads(job)
        val flagged = leads.filter { it.priority != Priority.LOW }.flatMap { it.macs }.toSet()
        val radio = feed.state
        val scan = sdr.state
        return buildJsonObject {
            put("open", true)
            put("now", System.currentTimeMillis())
            put("capturing", capturing)
            put("phase", (survey?.phase ?: Phase.ROOM).name)
            put("bluf", Report(job).bottomLine())
            put("reportStatus", reportStatus)
            putJsonObject("job") {
                put("id", job.id); put("project", projects.of(job.id)?.id.orEmpty()); put("title", job.title); put("operator", job.operator); put("zone", job.zone); put("notes", job.notes); put("demo", job.demo)
                putJsonArray("clientNetworks") { job.clientNetworks.forEach { add(it) } }
                putJsonObject("scope") {
                    put("wholeSite", job.scope.wholeSite); put("nljd", job.scope.nljd); put("physical", job.scope.physical); put("thermal", job.scope.thermal)
                    put("wired", job.scope.wired); put("vehicle", job.scope.vehicle); put("phonesOff", job.scope.phonesOff)
                }
                putJsonArray("captures") {
                    for (c in job.captures) addJsonObject { put("phase", c.phase.name); put("zone", c.zone); put("start", c.start); put("end", c.end); put("wifi", c.wifi); put("bt", c.bt); put("sdr", c.sdr) }
                }
            }
            putJsonObject("radio") {
                put("running", radio.running); put("wifi", radio.wifi); put("bt", radio.bt); put("freq", radio.freqMhz); put("channel", Dot11Parser.channelOf(radio.freqMhz))
                put("locked", radio.locked); put("wifiQuiet", radio.wifiQuietSec); put("btQuiet", radio.btQuietSec); put("message", radio.message)
                putJsonArray("freqs") { radio.freqs.forEach { add(it) } }
            }
            putJsonObject("sdr") { put("running", scan.running); put("progress", scan.progress); put("sweeps", scan.sweeps); put("paused", scan.paused); put("message", scan.message) }
            putJsonObject("locate") { put("running", sdr.locating.running); put("message", sdr.locating.message) }
            val net = lan.state
            putJsonObject("lan") { put("running", net.running); put("progress", net.progress); put("phase", net.phase); put("message", net.message) }
            putJsonArray("scans") {
                val air = Reconciled(job).both.map { it.mac }.toSet()
                for (n in job.lan) addJsonObject {
                    put("network", n.network); put("at", n.at); put("ip", "${n.ip}/${n.prefix}")
                    putJsonArray("hosts") {
                        for (h in n.hosts) addJsonObject {
                            put("ip", h.ip); put("mac", h.mac); put("maker", if (h.random) "Changing address" else h.vendor.orEmpty()); put("name", h.name); put("services", h.services)
                            put("camera", h.camera); put("flag", h.camera || h.mac in flagged); put("gateway", h.gateway); put("why", h.reasons.joinToString("; ")); put("air", h.mac in air)
                            put("sort", (com.redonecollective.sitr.domain.net.NetworkCheck.ipToInt(h.ip) ?: 0).toLong() and 0xffffffffL)
                        }
                    }
                }
            }
            putJsonArray("leads") { leads(leads, job) }
            putJsonArray("aps") {
                for (a in job.aps.values) addJsonObject {
                    put("mac", a.bssid); put("ssid", a.ssid); put("hidden", a.hidden); put("ch", a.channel); put("band", Dot11Parser.bandOf(a.freqMhz)); put("freq", a.freqMhz)
                    put("security", a.security); put("maker", if (a.random) "Changing address" else a.vendor.orEmpty()); put("client", job.isClient(a)); put("flag", a.bssid in flagged)
                    put("members", job.stations.values.count { it.bssid == a.bssid }); common(a.rssi, a.levels, a.lastSeen, a.signatures)
                }
            }
            putJsonArray("clients") {
                for (s in job.stations.values) addJsonObject {
                    val ap = s.bssid?.let { job.aps[it] }
                    put("mac", s.mac); put("maker", if (s.random) "Changing address" else s.vendor.orEmpty()); put("bssid", s.bssid.orEmpty()); put("ssid", ap?.ssid.orEmpty())
                    put("client", ap != null && job.isClient(ap)); put("flag", s.mac in flagged); put("freq", ap?.freqMhz ?: s.freqMhz); put("frames", s.frames)
                    putJsonArray("asks") { s.probes.keys.forEach { add(it) } }
                    common(s.rssi, s.levels, s.lastSeen, s.signatures)
                }
            }
            putJsonArray("ble") {
                for (b in job.ble.values) addJsonObject {
                    put("mac", b.mac); put("name", b.name); put("type", b.type); put("maker", b.vendor.orEmpty()); put("random", b.random); put("flag", b.mac in flagged); put("count", b.adverts)
                    common(b.rssi, b.levels, b.lastSeen, b.signatures)
                }
            }
            putJsonObject("sound") {
                val got = job.sdr.sound
                val on = ear.state
                put("running", on.running); put("mic", on.mic); put("message", on.message); put("phase", on.phase.name); put("zone", on.zone)
                put("seconds", got.seconds.toInt()); put("baselineSeconds", got.baselineSeconds.toInt()); put("baseline", got.baseline != null); put("reach", if (got.used) got.reach() else "")
                putJsonArray("tones") {
                    for ((t, versus) in got.compared()) addJsonObject {
                        put("hz", t.hz); put("khz", t.khz); put("wide", t.wide); put("over", t.overDb.toInt()); put("sec", SoundResults.duration(t.heardSec)); put("heard", t.heardSec.toInt())
                        put("versus", versus.name); put("check", versus != SoundVersus.SAME); put("usual", t.usual()); put("zones", t.zones.joinToString()); put("last", t.lastSeen)
                    }
                }
            }
            putJsonArray("rf") {
                for (r in SdrResults.RECEIVERS) {
                    val spur = SdrResults.cfgFor(r).spurHz
                    job.sdr.compared(r).map { it to SdrSweep.classify(it, spur) }.sortedByDescending { it.second.score }.take(150).forEach { (d, v) ->
                        addJsonObject {
                            put("receiver", r.name); put("hz", d.hz); put("mhz", d.mhz); put("snr", d.snrDb.toInt()); put("hits", d.hits); put("band", SdrSweep.shortBand(v)); put("notes", v.notes())
                            put("versus", d.versus.name); put("check", SdrSweep.isPriority(v)); put("last", d.lastSeen)
                        }
                    }
                }
            }
        }
    }

    private fun JsonObjectBuilder.common(rssi: Int?, levels: Levels, last: Long, signatures: List<String>) {
        put("rssi", JsonPrimitive(rssi)); put("max", JsonPrimitive(levels.max)); put("outside", JsonPrimitive(levels.baseline)); put("last", last)
        put("match", Survey.names(signatures).joinToString())
    }

    /** The drawings, built only when their page is open. */
    fun drawing(name: String): String {
        val job = current().job()
        val leads = Screening.leads(job)
        val macs = leads.filter { it.priority != Priority.LOW }.flatMap { it.macs }.toSet()
        return when (name) {
            "clusters" -> Charts.clusters(job, macs)
            "looking" -> Charts.lookingFor(job, macs)
            "aps" -> Charts.accessPoints(job, macs)
            "network" -> job.lan.joinToString("") { Charts.lanMap(it, macs, it.network in job.clientNetworks) }
            "bluetooth" -> Charts.bluetooth(job, leads)
            "spectrum" -> SdrResults.RECEIVERS.joinToString("") { r ->
                Charts.spectrum(job.sdr, r, job.sdr.compared(r).filter { SdrSweep.isPriority(SdrSweep.classify(it, SdrResults.cfgFor(r).spurHz)) }.map { it.hz })
            }
            else -> throw Refused("No such drawing.")
        }
    }

    fun history(mac: String): JsonObject {
        val job = current().job()
        val rows = job.aps[mac]?.history ?: job.stations[mac]?.history ?: job.ble[mac]?.history ?: emptyList()
        return buildJsonObject { put("svg", Charts.history(rows.takeLast(120), rows.takeLast(120).firstOrNull()?.at ?: 0, rows.lastOrNull()?.at ?: 0, 350)) }
    }

    companion object {
        val VERSION: String = App::class.java.getResource("/version.txt")?.readText()?.trim() ?: "dev"
    }
}
