package com.redonecollective.sitr.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.redonecollective.sitr.domain.ReceiverSource
import com.redonecollective.sitr.domain.Sighting
import com.redonecollective.sitr.domain.sdr.SdrSweep
import com.redonecollective.sitr.ui.screen.SpectrumPlot
import com.redonecollective.sitr.ui.theme.LocalNightMode
import com.redonecollective.sitr.ui.theme.PhosphorActive
import com.redonecollective.sitr.ui.theme.nightIf
import java.util.Locale

/** Opens Hunt with the beep on for one Live row. Null outside Live, and then the row has no buttons. */
val LocalFindBySound = staticCompositionLocalOf<((Sighting) -> Unit)?> { null }

/** Connects the receiver picked in Settings. Shared by Spectrum and the RF capture on Live. */
@Composable
fun rememberSdrConnect(sdr: SdrController, receiver: ReceiverSource): () -> Unit {
    val driver = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            sdr.connect()
        } else {
            sdr.noteDriverFailed(result.data?.getStringExtra("detailed_exception_message"))
        }
    }
    return {
        if (receiver == ReceiverSource.SDR_1M_6G) {
            sdr.connectHackRf()
        } else {
            sdr.noteConnecting()
            try {
                driver.launch(Intent(Intent.ACTION_VIEW).setData(Uri.parse(sdr.driverUri())))
            } catch (_: ActivityNotFoundException) {
                sdr.noteDriverMissing()
            }
        }
    }
}

/** RF capture at the top of Live: the spectrum, its scan button and the strongest leads. */
@Composable
fun RfCapturePanel(
    sdr: SdrController,
    receiver: ReceiverSource,
    locked: Boolean,
    onOpenSpectrum: () -> Unit,
) {
    LaunchedEffect(receiver) { sdr.setReceiver(receiver) }
    val ui by sdr.ui.collectAsStateWithLifecycle()
    val connect = rememberSdrConnect(sdr, receiver)
    var open by rememberSaveable { mutableStateOf(true) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable(onClick = onOpenSpectrum)) {
                    Text("RF capture", style = MaterialTheme.typography.titleSmall)
                    Text(
                        when {
                            locked -> "Needs an active subscription"
                            ui.sweeping -> String.format(
                                Locale.US, "Scan %d · %.1f MHz · %d signals",
                                ui.sweeps + 1, ui.currentHz / 1e6, ui.detections.size,
                            )
                            ui.connecting -> "Connecting…"
                            ui.connected -> "Ready · ${ui.detections.size} signals"
                            else -> "Receiver not connected"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!locked) {
                    when {
                        ui.sweeping -> OutlinedButton(onClick = sdr::stop) { Text("Stop RF") }
                        ui.connected -> Button(onClick = sdr::start) { Text("Start RF") }
                        else -> Button(onClick = connect, enabled = !ui.connecting) { Text("Connect") }
                    }
                }
                IconButton(onClick = { open = !open }) {
                    Icon(
                        if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        if (open) "Collapse RF capture" else "Expand RF capture",
                    )
                }
            }
            ui.message?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
            }
            if (open && !locked && ui.spectrum.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth().padding(end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(Modifier.clickable(onClick = onOpenSpectrum)) { SpectrumPlot(ui, height = 90.dp) }
                    if (ui.sweeping) {
                        LinearProgressIndicator(progress = { ui.progress }, modifier = Modifier.fillMaxWidth())
                    }
                    val leads = remember(ui.detections, ui.receiver) {
                        val crystal = if (ui.receiver == ReceiverSource.SDR_1M_6G) null else SdrSweep.CRYSTAL_HZ
                        ui.detections.map { it to SdrSweep.classify(it, crystal) }
                            .filterNot { it.second.spur }
                            .sortedByDescending { it.second.score }
                            .take(2)
                    }
                    for ((signal, verdict) in leads) {
                        val notes = verdict.notes()
                        Text(
                            "${signal.mhz} MHz" + if (notes.isNotBlank()) " · $notes" else "",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** Start and stop for the Wi-Fi and Bluetooth scan, and the friendly devices left off the list. */
@Composable
fun LiveScanBar(state: SitrUi, vm: SitrViewModel) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    when {
                        state.scanHeld -> "Scan stopped · ${state.filtered.size} devices"
                        state.scanning -> "Scanning Wi-Fi and Bluetooth · ${state.filtered.size} devices"
                        else -> "Not scanning"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    when {
                        state.scanHeld && state.sit.open != null ->
                            "The open sweep is not recording new devices until you start again."
                        state.scanHeld -> "Tap the speaker on a device to find it by sound."
                        else -> "Stop to hold the list, then find each device by sound."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = muted,
                )
            }
            if (state.scanning && !state.scanHeld) {
                OutlinedButton(onClick = vm::stopLiveScan) { Text("Stop scan") }
            } else {
                Button(onClick = vm::startLiveScan) { Text("Start scan") }
            }
        }
        if (state.friendlyNow > 0) {
            val hidden = state.filter.hideMine
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${state.friendlyNow} mine or friendly " + if (hidden) "hidden" else "shown",
                    style = MaterialTheme.typography.labelSmall,
                    color = muted,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { vm.setFriendlyHidden(!hidden) }) { Text(if (hidden) "Show" else "Hide") }
            }
        }
    }
}

/** Find by sound and Friendly, at the end of a Live row. */
@Composable
fun LiveRowActions(device: Sighting, friendly: Boolean, vm: SitrViewModel) {
    val find = LocalFindBySound.current ?: return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(36.dp).clip(CircleShape).clickable { find(device) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.AutoMirrored.Outlined.VolumeUp,
                "Find by sound",
                Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Box(
            Modifier.size(36.dp).clip(CircleShape).clickable { vm.setFriendly(device, !friendly) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.CheckCircle,
                if (friendly) "Remove friendly mark" else "Mark friendly",
                Modifier.size(20.dp),
                tint = if (friendly) {
                    PhosphorActive.nightIf(LocalNightMode.current)
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}
