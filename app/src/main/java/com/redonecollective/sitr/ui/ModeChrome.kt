package com.redonecollective.sitr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.redonecollective.sitr.ui.component.SitrDropdownField
import com.redonecollective.sitr.domain.ReceiverSource
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.redonecollective.sitr.domain.MacUtil
import com.redonecollective.sitr.domain.OperatingMode
import com.redonecollective.sitr.domain.Rotations
import com.redonecollective.sitr.domain.SitSummary
import com.redonecollective.sitr.ui.theme.BrandBlue

private data class ModeCard(
    val mode: OperatingMode,
    val subtitle: String,
    val points: List<String>,
)

private val modeCards = listOf(
    ModeCard(
        OperatingMode.STATIC,
        "One room or site",
        listOf(
            "Strength list and Hunt, strongest signal first",
            "Optional baseline outside or in the hallway, then the room",
            "Compare the room to the baseline for the client report",
        ),
    ),
    ModeCard(
        OperatingMode.MOBILE,
        "Walking or driving an area, route or vehicle",
        listOf(
            "GPS path with radios on the live map",
            "Trackers and radios moving with you",
            "Map exports: KML, GPX, GeoJSON, WiGLE CSV",
        ),
    ),
)

/** Shown at every launch after the disclaimer and permissions. */
@Composable
fun ModePicker(
    receiver: ReceiverSource,
    onReceiver: (ReceiverSource) -> Unit,
    onChoose: (OperatingMode) -> Unit,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            "TSCM FIELD TOOL",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Text("Signals in the Room", style = MaterialTheme.typography.headlineLarge, color = ink)
        Box(
            Modifier
                .width(56.dp)
                .height(4.dp)
                .background(BrandBlue),
        )
        ReceiverPicker(receiver, onReceiver)
        Text("Choose a mode", style = MaterialTheme.typography.titleMedium, color = muted)
        for (card in modeCards) {
            ModeCardView(card, onClick = { onChoose(card.mode) })
        }
        Text(
            "You can switch modes from the header at any time. An open session keeps recording.",
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
    }
}

@Composable
private fun ModeCardView(card: ModeCard, onClick: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        Row(Modifier.height(IntrinsicSize.Min)) {
            // Blue spine, like the field guide cover.
            Box(
                Modifier
                    .width(6.dp)
                    .fillMaxHeight()
                    .background(BrandBlue),
            )
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(card.mode.title(), style = MaterialTheme.typography.headlineSmall, color = ink)
                Text(card.subtitle, style = MaterialTheme.typography.bodyMedium, color = muted)
                for (point in card.points) {
                    Row {
                        Text("•", color = MaterialTheme.colorScheme.primary)
                        Text(
                            point,
                            style = MaterialTheme.typography.bodyMedium,
                            color = ink,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Static Sweep strip above the live list: optional baseline, room sweep, then compare.
 * Uses ordinary sessions, so everything also shows under Reports.
 */
@Composable
fun StaticSweepBar(state: SitrUi, vm: SitrViewModel) {
    val open = state.sit.open
    val projects by vm.projects.ui.collectAsStateWithLifecycle()
    // Another client's baseline says nothing about this room.
    val closed = state.sit.closed.filter { projects.folderOf(it.id)?.id == projects.current }
    val baseline: SitSummary? = closed
        .filter { isBaseline(it) }
        .maxByOrNull { it.startAt }
    val room: SitSummary? = closed
        .filter { !isBaseline(it) && (baseline == null || it.startAt > baseline.startAt) }
        .maxByOrNull { it.startAt }
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            projects.projects.firstOrNull { it.id == projects.current }?.let { BarLine("Project: ${it.name}") }
            when {
                open != null && isBaseline(open) -> {
                    BarLine("Recording baseline. Stand outside the room or in the hallway.")
                    Button(onClick = vm::endSit, modifier = Modifier.fillMaxWidth()) { Text("Stop baseline") }
                }
                open != null -> {
                    BarLine("Room sweep recording · ${open.name}")
                    if (open.stationary) RotationLine(state)
                    Button(onClick = vm::endSit, modifier = Modifier.fillMaxWidth()) { Text("Stop room sweep") }
                }
                room != null && baseline != null -> {
                    BarLine("Sweep done. Compare the room to the baseline to see what is new or stronger.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { vm.compareRoomToBaseline(room.id, baseline.id) },
                            modifier = Modifier.weight(1f),
                        ) { Text("Compare (PDF)") }
                        OutlinedButton(onClick = vm::startRoomSweep, modifier = Modifier.weight(1f)) {
                            Text("New sweep")
                        }
                    }
                }
                else -> {
                    BarLine(
                        if (baseline != null) {
                            "Baseline saved. Go into the room and start the sweep."
                        } else {
                            "Optional: record a baseline outside or in the hallway first."
                        },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = vm::startBaseline, modifier = Modifier.weight(1f)) {
                            Text(if (baseline != null) "Redo baseline" else "Baseline")
                        }
                        Button(onClick = vm::startRoomSweep, modifier = Modifier.weight(1f)) {
                            Text("Start room sweep")
                        }
                    }
                }
            }
        }
    }
}

/** How many changed Bluetooth addresses this sweep has matched, and the list behind it. */
@Composable
private fun RotationLine(state: SitrUi) {
    var showing by remember { mutableStateOf(false) }
    val links = state.sit.rotations
    if (links.isEmpty()) {
        BarLine("Leave the phone still for about 45 minutes to match Bluetooth devices that change address.")
        return
    }
    val chains = Rotations.chains(links)
    val unclear = links.count { !it.likely }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "${chains.size} device${if (chains.size == 1) "" else "s"} matched after an address change",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { showing = true }) { Text("View") }
    }
    if (!showing) return
    val names = state.devices.associate { it.key to it.name }
    fun mac(key: String) = MacUtil.screenMac(key.substringAfter(':'), state.settings.demoMode)
    AlertDialog(
        onDismissRequest = { showing = false },
        confirmButton = { TextButton(onClick = { showing = false }) { Text("Close") } },
        title = { Text("Changed Bluetooth addresses") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Likely matches, not proof. Every address stays on the list as its own device.",
                    style = MaterialTheme.typography.bodySmall,
                )
                chains.asReversed().forEach { chain ->
                    val keys = listOf(chain.first().fromKey) + chain.map { it.toKey }
                    Column {
                        keys.firstNotNullOfOrNull { k -> names[k]?.takeIf { it.isNotBlank() } }?.let {
                            Text(it, style = MaterialTheme.typography.labelLarge)
                        }
                        Text(keys.joinToString(" → ") { mac(it) }, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${Rotations.weakest(chain).label} confidence. ${chain.last().why()}.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (unclear > 0) {
                    Text(
                        "$unclear more could not be matched, because several devices fit about as well.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
    )
}

@Composable
private fun BarLine(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun isBaseline(sit: SitSummary): Boolean = sit.name.startsWith(SitrViewModel.BASELINE_PREFIX)

/** Receiver dropdown. Same setting on the mode screen and in Settings → Scanning. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceiverPicker(selected: ReceiverSource, onSelect: (ReceiverSource) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ExposedDropdownMenuBox(
            expanded = open,
            onExpandedChange = { open = it },
            modifier = Modifier.fillMaxWidth(),
        ) {
            SitrDropdownField(
                label = "Receiver",
                value = selected.label(),
                expanded = open,
            )
            ExposedDropdownMenu(open, { open = false }) {
                ReceiverSource.entries.forEach { choice ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                open = false
                                if (choice != selected) onSelect(choice)
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(choice.label(), style = MaterialTheme.typography.labelLarge)
                            Text(
                                if (choice.available) choice.detail() else "${choice.detail()} Coming in a later build.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (choice == selected) {
                            Icon(
                                Icons.Outlined.Check,
                                contentDescription = null,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                }
            }
        }
        if (selected == ReceiverSource.NETWORK) {
            Text(
                "Join the site's Wi-Fi network, then open Network Check from the header.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        if (selected == ReceiverSource.MICROPHONE) {
            Text(
                "Open Ultrasound from the header, then tap Start listening.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        if (selected.isSdr) {
            Text(
                "Plug the receiver in with a USB-C OTG adapter, then open Spectrum from the header.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        if (!selected.available) {
            Text(
                "External SDR support is coming in a later build. Until then, scanning uses this " +
                    "phone's Wi-Fi and Bluetooth.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
    }
}
