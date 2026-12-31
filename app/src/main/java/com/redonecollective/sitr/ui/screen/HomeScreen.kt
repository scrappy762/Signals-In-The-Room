package com.redonecollective.sitr.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.GpsFixed
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Hearing
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.redonecollective.sitr.domain.OperatingMode
import com.redonecollective.sitr.domain.ReceiverSource
import com.redonecollective.sitr.domain.SitSummary
import com.redonecollective.sitr.ui.SitrUi
import com.redonecollective.sitr.ui.theme.BrandBlue

/** The tools on Home, in order. A new tool is one entry here and a screen at its [route]. */
enum class HomeTile(
    val title: String,
    val about: String,
    val icon: ImageVector,
    val route: String,
    /** The sweep this tile starts, or null for a tool of its own. */
    val mode: OperatingMode? = null,
) {
    STATIC("Static Sweep", "One room, against a baseline", Icons.Outlined.Wifi, "live", OperatingMode.STATIC),
    MOBILE("Mobile Survey", "Walking or driving, with alerts", Icons.Outlined.GpsFixed, "live", OperatingMode.MOBILE),
    NETWORK("Network Check", "Network, Wi-Fi and Bluetooth devices", Icons.Outlined.Lan, "net"),
    SPECTRUM("Spectrum", "Radio signals, with an external SDR", Icons.Outlined.GraphicEq, "sdr"),
    ULTRASOUND("Ultrasound", "Sound too high to hear", Icons.Outlined.Hearing, "ultrasound"),
    REPORTS("Reports", "Saved sweeps, PDF and exports", Icons.Outlined.Description, "reports"),
    SETTINGS("Settings", "Alerts, scanning and privacy", Icons.Outlined.Settings, "settings"),
}

/** The first screen at every launch. A sweep that is recording keeps recording behind it. */
@Composable
fun HomeScreen(
    state: SitrUi,
    onOpen: (HomeTile) -> Unit,
    onReceiver: (ReceiverSource) -> Unit,
    onOpenSweep: () -> Unit,
    onStopSweep: () -> Unit,
) {
    var pickSdr by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("TSCM FIELD TOOL", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text("Signals in the Room", style = MaterialTheme.typography.headlineLarge)
        Box(Modifier.width(56.dp).height(4.dp).background(BrandBlue))
        state.sit.open?.let { RecordingBar(it, onOpenSweep, onStopSweep) }
        HomeTile.entries.chunked(2).forEach { pair ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { tile ->
                    TileCard(tile, Modifier.weight(1f).fillMaxHeight()) {
                        if (tile == HomeTile.SPECTRUM && !state.settings.receiver.isSdr) pickSdr = true else onOpen(tile)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
    if (pickSdr) AlertDialog(
        onDismissRequest = { pickSdr = false },
        title = { Text("Which receiver?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ReceiverSource.entries.filter { it.isSdr }.forEach { sdr ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                pickSdr = false
                                onReceiver(sdr)
                                onOpen(HomeTile.SPECTRUM)
                            }
                            .padding(vertical = 6.dp),
                    ) {
                        Text(sdr.label(), style = MaterialTheme.typography.titleSmall)
                        Text(
                            sdr.detail(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text("You can change this later in Settings, under Scanning.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { pickSdr = false }) { Text("Cancel") } },
    )
}

@Composable
private fun RecordingBar(sweep: SitSummary, onOpen: () -> Unit, onStop: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Recording", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(sweep.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onOpen, modifier = Modifier.weight(1f)) { Text("Open") }
                OutlinedButton(onClick = onStop, modifier = Modifier.weight(1f)) { Text("Stop") }
            }
        }
    }
}

@Composable
private fun TileCard(tile: HomeTile, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.heightIn(min = 112.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(tile.icon, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(28.dp))
            Text(tile.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(tile.about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
