package com.redonecollective.sitr.ui.screen

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.redonecollective.sitr.domain.MacUtil
import com.redonecollective.sitr.domain.Sit
import com.redonecollective.sitr.domain.project.Heard
import com.redonecollective.sitr.domain.project.HeardKind
import com.redonecollective.sitr.domain.project.Project
import com.redonecollective.sitr.domain.project.ProjectCompare
import com.redonecollective.sitr.domain.project.SweepView
import com.redonecollective.sitr.ui.ProjectPage
import com.redonecollective.sitr.ui.ProjectsUi
import com.redonecollective.sitr.ui.ShareChoice
import com.redonecollective.sitr.ui.SitrUi
import com.redonecollective.sitr.ui.SitrViewModel
import com.redonecollective.sitr.ui.component.SectionCard
import com.redonecollective.sitr.ui.component.SitrActionButton
import com.redonecollective.sitr.ui.component.SitrDropdownField
import com.redonecollective.sitr.ui.component.SitrOutlinedField
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What is about to be shared: a project, some of its sweeps, or a loose sweep. */
private data class Sharing(val project: String?, val sweeps: List<String>, val name: String)

private const val SHOWN = 30

private fun day(ms: Long): String = SimpleDateFormat("d MMM yyyy HH:mm", Locale.getDefault()).format(Date(ms))
private fun shortDay(ms: Long): String = SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(ms))

/** Folders of sweeps, under Reports. [openId] is the folder on screen, or null for the list. */
@Composable
fun ProjectsPage(state: SitrUi, vm: SitrViewModel, openId: String?, onOpen: (String?) -> Unit) {
    val projects = vm.projects
    val ui by projects.ui.collectAsStateWithLifecycle()
    var naming by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf<Sharing?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { projects.import(it, openId) } }
    val import = { pick.launch(arrayOf("*/*")) }

    ui.busy?.let {
        SectionCard(it) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
    }
    val page = ui.page?.takeIf { it.project.id == openId }
    when {
        openId == null -> {
            SectionCard("Projects") {
                Muted("A project holds every sweep of one client or site, from this phone, from the laptop or from another operator. Its report is built from all of them.")
                SitrActionButton(onClick = { naming = true }, modifier = Modifier.fillMaxWidth()) { Text("New project") }
                SitrActionButton(onClick = import, enabled = ui.busy == null, modifier = Modifier.fillMaxWidth()) { Text("Import sweeps") }
                if (ui.projects.isEmpty()) Muted("No projects yet.")
                ui.projects.forEach { p ->
                    Line(
                        p.name,
                        (if (p.sweeps.size == 1) "1 sweep" else "${p.sweeps.size} sweeps") + if (p.id == ui.current) ". New sweeps go in here." else "",
                    ) { onOpen(p.id) }
                }
            }
            val loose = state.sit.closed.filter { ui.folderOf(it.id) == null }
            if (loose.isNotEmpty()) SectionCard("Sweeps not in a project") {
                Muted("The phone keeps the newest ${Sit.CLOSED_CAP} of these. Sweeps in a project are kept until you delete them.")
                loose.forEach { s -> key(s.id) { LooseSweep(s.name, day(s.startAt), ui, onAdd = { projects.add(it, s.id) }, onShare = { sharing = Sharing(null, listOf(s.id), s.name) }) } }
            }
        }
        page == null -> SectionCard("Project", showTitle = false) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        else -> OpenProject(state, vm, ui, page, import, onShare = { sharing = it }, onClose = { onOpen(null) })
    }

    if (naming) NameDialog("New project", "Client or site", "", "Create", onDone = { projects.create(it) }, onClose = { naming = false })
    sharing?.let { ShareDialog(it, vm) { sharing = null } }
    if (ui.locked) PasswordDialog(ui.wrongPassword, projects::unlock, projects::cancelUnlock)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LooseSweep(name: String, at: String, ui: ProjectsUi, onAdd: (String) -> Unit, onShare: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Line(name, at) { open = !open }
    if (!open) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (ui.projects.isNotEmpty()) {
            var menu by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(menu, { menu = it }, Modifier.weight(1f)) {
                SitrDropdownField("Add to", "Pick a project", menu)
                ExposedDropdownMenu(menu, { menu = false }) {
                    ui.projects.forEach { p -> DropdownMenuItem(text = { Text(p.name) }, onClick = { menu = false; onAdd(p.id) }) }
                }
            }
        }
        SitrActionButton(onClick = onShare, enabled = ui.busy == null, modifier = Modifier.weight(1f)) { Text("Share") }
    }
}

@Composable
private fun OpenProject(state: SitrUi, vm: SitrViewModel, ui: ProjectsUi, page: ProjectPage, import: () -> Unit, onShare: (Sharing) -> Unit, onClose: () -> Unit) {
    val projects = vm.projects
    val p = page.project
    val demo = state.settings.demoMode
    var renaming by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val free = ui.busy == null
    SectionCard(p.name) {
        val flagged = page.sweeps.flatMap { s -> s.heard.filter { it.flag }.map { it.key } }.toSet().size
        Text(
            "${page.sweeps.size} ${if (page.sweeps.size == 1) "sweep" else "sweeps"}. " +
                if (flagged == 0) "No device in them needs a closer look." else "$flagged ${if (flagged == 1) "device needs" else "devices need"} a closer look.",
            style = MaterialTheme.typography.bodyMedium,
        )
        SitrActionButton(onClick = { projects.setCurrent(if (ui.current == p.id) null else p.id) }, modifier = Modifier.fillMaxWidth()) {
            Text(if (ui.current == p.id) "New sweeps go in here. Tap to stop" else "Put new sweeps in here")
        }
        SitrActionButton(onClick = { projects.report(p.id) }, enabled = free && page.sweeps.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text("Project report (PDF)") }
        TwoButtons("Import sweeps" to import, "Share project" to { onShare(Sharing(p.id, emptyList(), p.name)) }, free, free && page.sweeps.isNotEmpty())
        TwoButtons("Rename" to { renaming = true }, "Remove" to { deleting = true }, free, free)
    }
    SectionCard("Sweeps") {
        if (page.sweeps.isEmpty()) Muted("No sweeps yet. Start one, import one, or add a saved one.")
        else Muted("Give sweeps of the same place the same name under Place, and the project shows what changed there from visit to visit.")
        page.sweeps.forEach { key(it.id) { SweepRow(it, p, vm, free, onShare) } }
        val loose = state.sit.closed.filter { ui.folderOf(it.id) == null }
        if (loose.isNotEmpty()) SitrActionButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) { Text("Add a saved sweep") }
        if (adding) PickDialog("Add a saved sweep", loose.map { it.id to "${it.name}, ${day(it.startAt)}" }, { projects.add(p.id, it) }) { adding = false }
    }
    if (page.sweeps.size > 1) Compared(page, vm, demo)
    page.timelines.forEach { OverTime(it, demo) }

    if (renaming) NameDialog("Rename project", "Name", p.name, "Save", onDone = { projects.rename(p.id, it) }, onClose = { renaming = false })
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Remove ${p.name}?") },
        text = { Text("Remove only the folder, or delete its sweeps from this phone as well. Outside a project the phone keeps only the newest ${Sit.CLOSED_CAP} sweeps, so older ones will go when the next sweep ends.") },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { deleting = false; projects.delete(p.id, sweeps = false); onClose() }) { Text("Remove the folder only") }
                if (page.sweeps.isNotEmpty()) TextButton(onClick = { deleting = false; projects.delete(p.id, sweeps = true); onClose() }) { Text("Delete the sweeps too") }
                TextButton(onClick = { deleting = false }) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun SweepRow(s: SweepView, p: Project, vm: SitrViewModel, free: Boolean, onShare: (Sharing) -> Unit) {
    var open by remember(s.id) { mutableStateOf(false) }
    var placing by remember(s.id) { mutableStateOf(false) }
    var removing by remember(s.id) { mutableStateOf(false) }
    val counts = HeardKind.entries.mapNotNull { k -> s.heard.count { it.kind == k }.takeIf { it > 0 }?.let { "$it ${ProjectCompare.plural(k).lowercase()}" } }.joinToString().ifEmpty { "Nothing heard" }
    val flagged = s.heard.count { it.flag }
    Line(
        s.name,
        listOf(if (s.outside) "Outside reference" else s.room.ifEmpty { "Place not named" }, day(s.start), s.source.label + if (s.operator.isBlank()) "" else ", ${s.operator}").joinToString(" \u00b7 ") +
            "\n$counts" + if (flagged > 0) ". $flagged to check" else "",
    ) { open = !open }
    if (open) {
        TwoButtons("Set place" to { placing = true }, "Share" to { onShare(Sharing(p.id, listOf(s.id), s.name)) }, free && !s.outside, free)
        SitrActionButton(onClick = { removing = true }, enabled = free, modifier = Modifier.fillMaxWidth()) { Text("Take out or delete") }
    }
    if (placing) NameDialog("Place", "Room or area", s.room, "Save", max = Project.ROOM_MAX, onDone = { vm.projects.setRoom(p.id, s.id, it) }, onClose = { placing = false })
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text(s.name) },
        text = { Text("Take it out of the project, or delete it from this phone. Outside a project the phone keeps only the newest ${Sit.CLOSED_CAP} sweeps.") },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { removing = false; vm.projects.remove(s.id) }) { Text("Take out of the project") }
                TextButton(onClick = { removing = false; vm.deleteSit(s.id) }) { Text("Delete the sweep") }
                TextButton(onClick = { removing = false }) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun Compared(page: ProjectPage, vm: SitrViewModel, demo: Boolean) {
    val c = page.compared ?: return
    fun label(s: SweepView) = "${if (s.outside) "Outside" else s.room.ifEmpty { s.name }}, ${day(s.start)}"
    SectionCard("Compare two sweeps") {
        val rows = page.sweeps.map { it.id to label(it) }
        PickField("Before", label(c.earlier), rows.filter { it.first != c.later.id }) { vm.projects.compare(it, c.later.id) }
        PickField("After", label(c.later), rows.filter { it.first != c.earlier.id }) { vm.projects.compare(c.earlier.id, it) }
        Text("${c.new.size} new, ${c.gone.size} no longer heard, ${c.both.size} in both", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        c.limits.forEach { Muted(it) }
        if (c.changing.first + c.changing.second > 0) Muted("Left out: ${c.changing.first} changing addresses before and ${c.changing.second} after, which cannot be matched.")
        Devices("New", c.new.map { it.device to level(it.after) }, demo)
        Devices("Stronger by ${ProjectCompare.STRONGER_DB} dB or more", c.both.filter { it.stronger }.map { it.device to "${level(it.before)} to ${level(it.after)}" }, demo)
        Devices("No longer heard", c.gone.map { it.device to level(it.before) }, demo)
        c.signals.filter { it.new.isNotEmpty() }.forEach { s ->
            Text("New radio signals", style = MaterialTheme.typography.titleSmall)
            Muted(s.new.take(SHOWN).joinToString { "${it.mhz} MHz" })
        }
    }
}

private fun level(h: Heard?): String = h?.level?.let { "$it dBm" } ?: "not measured"

@Composable
private fun Devices(title: String, rows: List<Pair<Heard, String>>, demo: Boolean) {
    if (rows.isEmpty()) return
    var all by remember(title, rows) { mutableStateOf(false) }
    Text("$title (${rows.size})", style = MaterialTheme.typography.titleSmall)
    (if (all) rows else rows.take(SHOWN)).forEach { (d, note) -> Device(d, note, demo) }
    if (!all && rows.size > SHOWN) TextButton(onClick = { all = true }) { Text("Show all ${rows.size}") }
}

@Composable
private fun Device(d: Heard, note: String, demo: Boolean) {
    Column {
        Text(
            (if (d.flag) "Check: " else "") + d.title,
            style = MaterialTheme.typography.bodyMedium,
            color = if (d.flag) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        Muted("${MacUtil.screenMac(d.mac, demo)} \u00b7 ${d.kind.label} \u00b7 $note")
    }
}

@Composable
private fun OverTime(t: ProjectCompare.Timeline, demo: Boolean) {
    val rows = remember(t) { t.rows.filter { r -> r.device.flag || t.repeated || r.heard.count { it != null } > 1 } }
    var all by remember(t) { mutableStateOf(false) }
    SectionCard(if (t.repeated) "${t.room} over time" else "Heard in more than one sweep") {
        Muted("Strongest signal in dBm: " + t.sweeps.joinToString(", ") { if (t.repeated) shortDay(it.start) else "${it.room.ifEmpty { it.name }} ${shortDay(it.start)}" } + ". A dash means not heard. Devices that change their address are left out.")
        if (rows.isEmpty()) Muted("No device with a fixed address was heard more than once.")
        (if (all) rows else rows.take(SHOWN)).forEach { r ->
            val levels = r.heard.mapIndexed { i, h -> h?.level?.toString() ?: if (h != null) "heard" else if (r.device.kind in t.sweeps[i].kinds) "\u2013" else "not checked" }.joinToString(" / ")
            Device(r.device, levels + if (t.repeated) " \u00b7 ${r.trend.label}" else "", demo)
        }
        if (!all && rows.size > SHOWN) TextButton(onClick = { all = true }) { Text("Show all ${rows.size}") }
    }
}

// ---------- pieces ----------

@Composable
private fun Muted(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Line(title: String, below: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        Muted(below)
    }
}

@Composable
private fun TwoButtons(a: Pair<String, () -> Unit>, b: Pair<String, () -> Unit>, aOn: Boolean, bOn: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SitrActionButton(onClick = a.second, enabled = aOn, modifier = Modifier.weight(1f)) { Text(a.first) }
        SitrActionButton(onClick = b.second, enabled = bOn, modifier = Modifier.weight(1f)) { Text(b.first) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickField(label: String, value: String, rows: List<Pair<String, String>>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(open, { open = it }, Modifier.fillMaxWidth()) {
        SitrDropdownField(label, value, open)
        ExposedDropdownMenu(open, { open = false }) {
            rows.forEach { (id, text) -> DropdownMenuItem(text = { Text(text) }, onClick = { open = false; onPick(id) }) }
        }
    }
}

@Composable
private fun PickDialog(title: String, rows: List<Pair<String, String>>, onPick: (String) -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                rows.forEach { (id, text) ->
                    Text(text, Modifier.fillMaxWidth().clickable { onPick(id); onClose() }.padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable
private fun NameDialog(title: String, label: String, start: String, go: String, max: Int = Project.NAME_MAX, onDone: (String) -> Unit, onClose: () -> Unit) {
    var text by remember { mutableStateOf(start) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { SitrOutlinedField(value = text, onValueChange = { text = it.take(max) }, label = label) },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onDone(text); onClose() }) { Text(go) } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable
private fun PasswordDialog(wrong: Boolean, onOpen: (String) -> Unit, onClose: () -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("This file has a password") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SitrOutlinedField(value = text, onValueChange = { text = it }, label = "Password", keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                if (wrong) Text("That password does not open it. Try again, or ask the person who sent it.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(enabled = text.isNotEmpty(), onClick = { onOpen(text) }) { Text("Open") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable
private fun ShareDialog(what: Sharing, vm: SitrViewModel, onClose: () -> Unit) {
    var choice by remember { mutableStateOf(ShareChoice()) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        if (uri != null) vm.projects.save(uri, what.project, what.sweeps, choice)
        onClose()
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Share ${what.name}") },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Muted("Makes one file that SITR on a laptop or another phone can import. It holds every address and network name that was heard, and the names of the sweeps and rooms.")
                Tick("Include my notes and friendly marks", choice.notes) { choice = choice.copy(notes = it) }
                Tick("Include GPS positions and cell towers", choice.location) { choice = choice.copy(location = it) }
                SitrOutlinedField(
                    value = choice.password, onValueChange = { choice = choice.copy(password = it) }, label = "Password (optional)",
                    supportingText = if (choice.password.isEmpty()) "Without one, anyone who gets the file can read it." else "Tell them the password some other way than you send the file.",
                )
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { save.launch(vm.projects.suggestedName(what.name)) }) { Text("Save") }
                TextButton(onClick = { vm.projects.share(what.project, what.sweeps, choice); onClose() }) { Text("Send") }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable
private fun Tick(text: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!on) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(on, onCheckedChange = onChange)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
