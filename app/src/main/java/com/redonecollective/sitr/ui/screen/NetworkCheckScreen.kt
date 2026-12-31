package com.redonecollective.sitr.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.redonecollective.sitr.domain.MacUtil
import com.redonecollective.sitr.domain.RadioKind
import com.redonecollective.sitr.domain.Sighting
import com.redonecollective.sitr.domain.net.NetworkCheck
import com.redonecollective.sitr.ui.NetworkCheckController
import com.redonecollective.sitr.ui.SitrUi
import com.redonecollective.sitr.ui.component.SitrFilterChip
import com.redonecollective.sitr.ui.theme.SignalRed

/** Text of the one-time notice shown before the first Network Check. */
object NetworkCheckNotice {
    const val TITLE = "Before you run Network Check"
    const val BODY =
        "Network Check is an active check. Unlike the rest of the app, it sends discovery requests on the " +
            "Wi-Fi network you have joined and tries a short list of camera and web ports on each device. " +
            "It does not log in, guess passwords or read anyone's traffic.\n\n" +
            "Only run it on networks you are allowed to use, such as your own room's guest Wi-Fi or a " +
            "client's network with their permission. Some networks forbid scanning in their terms of use."
    const val ACCEPT = "I understand"
}

private enum class Show(val label: String) { ALL("All"), NETWORK("Network"), WIFI("Wi-Fi"), BLUETOOTH("Bluetooth") }

/**
 * Every device this phone can find, in one list: those on the joined Wi-Fi network, camera-like first,
 * then the Wi-Fi and Bluetooth radios on the air, strongest first.
 */
@Composable
fun NetworkCheckScreen(
    net: NetworkCheckController,
    state: SitrUi,
    onStartScan: () -> Unit,
    onOpen: (Sighting) -> Unit,
    acknowledged: Boolean,
    onAcknowledge: () -> Unit,
) {
    LaunchedEffect(Unit) { net.refresh() }
    val ui by net.ui.collectAsStateWithLifecycle()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var askNotice by remember { mutableStateOf(false) }
    var show by rememberSaveable { mutableStateOf(Show.ALL) }
    val air = remember(state.devices) { state.devices.filter { !it.gone }.sortedByDescending { it.rssi } }
    val wifi = remember(air) { air.filter { it.kind == RadioKind.WIFI } }
    val ble = remember(air) { air.filter { it.kind == RadioKind.BLE } }
    val listening = state.scanning && !state.scanHeld

    if (askNotice) {
        AlertDialog(
            onDismissRequest = { askNotice = false },
            title = { Text(NetworkCheckNotice.TITLE) },
            text = { Text(NetworkCheckNotice.BODY) },
            confirmButton = {
                TextButton(onClick = {
                    askNotice = false
                    onAcknowledge()
                    net.start()
                }) { Text(NetworkCheckNotice.ACCEPT) }
            },
            dismissButton = { TextButton(onClick = { askNotice = false }) { Text("Cancel") } },
        )
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Network Check", style = MaterialTheme.typography.titleLarge)
                val joined = ui.joined
                Text(
                    if (joined == null) {
                        "Not on Wi-Fi. Join the site's network (hotel, office) first."
                    } else {
                        "${joined.ssid ?: "Joined Wi-Fi"} · ${joined.ip}/${joined.prefix}"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted,
                )
                Text(
                    "Run check lists the devices on this network and flags camera-like ones. It is an active check: " +
                        "it sends discovery requests on the network. Results go into the current Sweep's report. " +
                        "Wi-Fi and Bluetooth devices are heard over the air and need no network.",
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                )
                ui.message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (ui.running) {
                        Button(onClick = net::stop) { Text("Stop check") }
                    } else {
                        Button(onClick = {
                            if (acknowledged) net.start() else askNotice = true
                        }) { Text(if (ui.ranOn == null) "Run check" else "Run again") }
                        TextButton(onClick = net::refresh) { Text("Refresh network") }
                    }
                }
                if (ui.running) {
                    LinearProgressIndicator(progress = { ui.progress }, modifier = Modifier.fillMaxWidth())
                    Text(ui.phase, style = MaterialTheme.typography.labelSmall, color = muted)
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Show.entries.forEach { s ->
                        val n = when (s) {
                            Show.ALL -> ui.results.size + air.size
                            Show.NETWORK -> ui.results.size
                            Show.WIFI -> wifi.size
                            Show.BLUETOOTH -> ble.size
                        }
                        SitrFilterChip(selected = show == s, onClick = { show = s }, label = { Text("${s.label} $n") })
                    }
                }
                if (!listening) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (state.scanHeld) "The Wi-Fi and Bluetooth scan is stopped. These are the devices it had found."
                            else "Not scanning for Wi-Fi and Bluetooth.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onStartScan) { Text("Start scan") }
                    }
                }
            }
        }
        val network = show == Show.ALL || show == Show.NETWORK
        if (network) item { SectionTitle("On this network") }
        if (network && ui.ranOn == null) {
            item { Text("Tap Run check to list them.", style = MaterialTheme.typography.bodySmall, color = muted) }
        }
        if (network && ui.ranOn != null) {
            item {
                val flagged = ui.results.count { it.second.camera }
                Text(
                    "${ui.results.size} device${if (ui.results.size == 1) "" else "s"} · $flagged camera-like · ${ui.seconds}s",
                    style = MaterialTheme.typography.titleSmall,
                )
            }
        }
        if (network) items(ui.results, key = { "net:" + it.first.ip }) { (host, verdict) -> DeviceRow(host, verdict) }
        if (network && ui.ranOn != null) {
            item {
                Text(
                    NetworkCheck.LIMITS,
                    style = MaterialTheme.typography.labelSmall,
                    color = muted,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            }
        }
        if (show == Show.ALL || show == Show.WIFI) {
            airSection("Wi-Fi access points", wifi, state, onOpen)
            item {
                Text(
                    "A phone hears access points and hotspots. Phones and laptops that use Wi-Fi show up only " +
                        "under On this network, or not at all.",
                    style = MaterialTheme.typography.labelSmall,
                    color = muted,
                )
            }
        }
        if (show == Show.ALL || show == Show.BLUETOOTH) airSection("Bluetooth", ble, state, onOpen)
    }
}

private fun LazyListScope.airSection(title: String, devices: List<Sighting>, state: SitrUi, onOpen: (Sighting) -> Unit) {
    item { SectionTitle("$title · ${devices.size}") }
    if (devices.isEmpty()) {
        item {
            Text(
                "None heard yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    items(devices, key = { "air:" + it.key }) { d -> RadioRow(d, d.key in state.friendlyKeys, state.settings.demoMode) { onOpen(d) } }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 6.dp),
    )
}

/** A radio heard over the air. Tapping it opens the same page as on the live list. */
@Composable
private fun RadioRow(device: Sighting, friendly: Boolean, demoMode: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val mac = MacUtil.screenMac(device.mac, demoMode)
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = scheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    MacUtil.redactMacIn(device.displayName, device.mac, demoMode),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    listOfNotNull(mac, device.vendor?.takeIf { it.isNotBlank() }, "Mine or friendly".takeIf { friendly })
                        .joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
            Text("${device.rssi} dBm", style = MaterialTheme.typography.labelLarge, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun DeviceRow(host: NetworkCheck.Host, verdict: NetworkCheck.Verdict) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = scheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (verdict.camera) {
                    Text(
                        "CAMERA-LIKE",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = scheme.surface,
                        modifier = Modifier
                            .background(SignalRed, RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Text(host.ip, style = MaterialTheme.typography.labelLarge, fontFamily = FontFamily.Monospace)
            }
            Text(NetworkCheck.nameOf(host), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(NetworkCheck.servicesOf(host), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            if (verdict.reasons.isNotEmpty()) {
                Text(
                    verdict.reasons.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (verdict.camera) SignalRed else scheme.onSurfaceVariant,
                )
            }
        }
    }
}
