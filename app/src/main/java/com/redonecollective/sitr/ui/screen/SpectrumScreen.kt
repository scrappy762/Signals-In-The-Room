package com.redonecollective.sitr.ui.screen

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.redonecollective.sitr.domain.ReceiverSource
import com.redonecollective.sitr.domain.TscmFrequencyPlan
import com.redonecollective.sitr.domain.sdr.SdrSweep
import com.redonecollective.sitr.ui.SdrController
import com.redonecollective.sitr.ui.rememberSdrConnect
import com.redonecollective.sitr.ui.component.SitrDropdownField
import com.redonecollective.sitr.ui.component.SitrSlider
import com.redonecollective.sitr.ui.component.SitrSwitch
import com.redonecollective.sitr.ui.theme.Amber
import com.redonecollective.sitr.ui.theme.BrandBlue
import com.redonecollective.sitr.ui.theme.BrandSky
import com.redonecollective.sitr.ui.theme.SignalRed
import java.util.Locale

/** External SDR sweep for the receiver picked in Settings. Receive-only. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpectrumScreen(
    sdr: SdrController,
    receiver: ReceiverSource,
    /** Name of the sweep these results are saved with, or null with no sweep. */
    savedWith: String? = null,
    saveFailed: Boolean = false,
    beep: Boolean = true,
    onBeep: (Boolean) -> Unit = {},
    /** One click, sooner after the last the stronger the signal is. */
    onTick: () -> Unit = {},
) {
    LaunchedEffect(receiver) { sdr.setReceiver(receiver) }
    val ui by sdr.ui.collectAsStateWithLifecycle()
    val wide = ui.receiver == ReceiverSource.SDR_1M_6G
    val rangeText = if (wide) "1 MHz \u2013 6 GHz" else "24 MHz \u2013 1.7 GHz"
    val connect = rememberSdrConnect(sdr, ui.receiver)
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri?.let(sdr::writeCsv)
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val located by sdr.located.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    LaunchedEffect(ui.locating) { if (ui.locating) list.animateScrollToItem(1) }
    LocateClicks(sdr, beep && ui.locating, onTick)
    // Nobody is watching once the screen is left, so the scan gets its receiver back.
    DisposableEffect(sdr) { onDispose { sdr.stopLocating() } }
    var presetMenu by remember { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 14.dp),
        state = list,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("External SDR · $rangeText", style = MaterialTheme.typography.titleLarge)
                Text(
                    when {
                        ui.connected -> "Connected · ${ui.tuner}" + if (ui.sweeping) " · scan ${ui.sweeps + 1}" else ""
                        ui.connecting -> "Starting the receiver driver…"
                        else -> "Not connected"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted,
                )
                ui.message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!ui.connected) {
                        Button(onClick = connect) { Text("Connect receiver") }
                    } else {
                        if (ui.sweeping) {
                            Button(onClick = sdr::stop) { Text("Stop scan") }
                        } else {
                            Button(onClick = sdr::start) { Text("Start scan") }
                        }
                        OutlinedButton(onClick = sdr::disconnect) { Text("Disconnect") }
                    }
                }
            }
        }
        if (ui.locating) item { LocateCard(located, wide, beep, onBeep, sdr::follow, sdr::stopLocating) }
        item {
            ExposedDropdownMenuBox(expanded = presetMenu, onExpandedChange = { presetMenu = it }) {
                SitrDropdownField(label = "Sweep", value = ui.preset.label, expanded = presetMenu)
                ExposedDropdownMenu(presetMenu, { presetMenu = false }) {
                    SdrSweep.Preset.entries.forEach { p ->
                        DropdownMenuItem(
                            text = { Text(p.label) },
                            onClick = { presetMenu = false; sdr.setPreset(p) },
                        )
                    }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Automatic gain", Modifier.weight(1f))
                    SitrSwitch(ui.gainAuto, { on -> sdr.setGain(on, ui.gainTenthDb) })
                }
                if (!ui.gainAuto) {
                    Text(String.format(Locale.US, "Gain %.1f dB", ui.gainTenthDb / 10.0), color = muted)
                    SitrSlider(
                        value = ui.gainTenthDb.toFloat(),
                        onValueChange = { v -> sdr.setGain(false, v.toInt()) },
                        valueRange = 0f..496f,
                    )
                }
                Text(String.format(Locale.US, "Flag signals %.0f dB above the noise floor", ui.snrDb), color = muted)
                SitrSlider(value = ui.snrDb, onValueChange = sdr::setThreshold, valueRange = 6f..30f)
            }
        }
        item {
            SpectrumPlot(ui, onPick = sdr::locateAt)
            if (ui.spectrum.isNotEmpty()) {
                Text(
                    "Tap a signal on the chart, or Locate in the list, to walk it down by its strength.",
                    Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                )
            }
            if (ui.sweeping) {
                LinearProgressIndicator(
                    progress = { ui.progress },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
                Text(
                    String.format(Locale.US, "Tuned to %.3f MHz", ui.currentHz / 1_000_000.0),
                    style = MaterialTheme.typography.labelSmall,
                    color = muted,
                )
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!ui.baselineSet) {
                    OutlinedButton(onClick = sdr::setBaseline, enabled = ui.detections.isNotEmpty()) { Text("Use as baseline") }
                } else {
                    OutlinedButton(onClick = sdr::clearBaseline) { Text("Clear baseline") }
                }
                OutlinedButton(onClick = sdr::clearResults) { Text("Clear") }
                OutlinedButton(onClick = { saveCsv.launch(sdr.suggestedCsvName()) }, enabled = ui.detections.isNotEmpty()) {
                    Text("Save CSV")
                }
            }
            Text(
                if (ui.baselineSet) {
                    "Baseline set. Signals marked NEW or STRONGER were not in the baseline, or are 6 dB stronger here."
                } else {
                    "Optional: scan outside or in the hallway, tap Use as baseline, then scan the room."
                },
                style = MaterialTheme.typography.bodySmall,
                color = muted,
            )
        }
        item {
            Text(
                "Signals (${ui.detections.size}) · highest priority first",
                style = MaterialTheme.typography.titleMedium,
            )
            if (ui.detections.isNotEmpty()) {
                Text(
                    savedLine(savedWith, saveFailed, ui.detections.maxOf { it.lastSeen }),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (saveFailed) SignalRed else muted,
                )
            }
        }
        val ranked = ui.detections.map { it to SdrSweep.classify(it, if (wide) null else SdrSweep.CRYSTAL_HZ) }.sortedByDescending { it.second.score }
        items(ranked, key = { it.first.hz }) { (d, v) -> DetectionRow(d, v, onLocate = { sdr.locate(d) }.takeIf { ui.connected }) }
        item {
            Text(
                "A listed channel or high-threat band is a lead to confirm, not an identification. " +
                    "Most hits are legitimate devices. Signals that hop, burst or sweep outside $rangeText " +
                    "will not appear. Results do not constitute a full TSCM sweep.",
                style = MaterialTheme.typography.bodySmall,
                color = muted,
                modifier = Modifier.padding(vertical = 16.dp),
            )
        }
    }
}

private fun savedLine(sweep: String?, failed: Boolean, lastHeard: Long): String {
    if (failed) return "Could not save these signals on the phone. Free up storage, or tap Save CSV now."
    val at = java.text.SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(java.util.Date(lastHeard))
    val where = if (sweep != null) {
        "Saved with sweep \u201c$sweep\u201d and included in its report."
    } else {
        "Saved on this phone, but not part of a sweep. Starting a sweep clears them."
    }
    return "$where Last signal heard $at."
}

@Composable
internal fun SpectrumPlot(ui: com.redonecollective.sitr.ui.SdrUi, height: Dp = 160.dp, onPick: ((hz: Long, reachHz: Long) -> Unit)? = null) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(8.dp)) {
        Column(Modifier.padding(8.dp)) {
            Box(Modifier.fillMaxWidth().height(height)) {
                val values = ui.spectrum
                val tap = if (onPick == null) Modifier else Modifier.pointerInput(ui.spanLowHz, ui.spanHighHz, onPick) {
                    detectTapGestures { at ->
                        val span = ui.spanHighHz - ui.spanLowHz
                        if (span > 0) onPick(ui.spanLowHz + (at.x.toDouble() / size.width * span).toLong(), (20.dp.toPx().toDouble() / size.width * span).toLong())
                    }
                }
                Canvas(Modifier.fillMaxSize().then(tap)) {
                    if (values.isEmpty()) return@Canvas
                    val shown = values.filter { it > -119f }
                    if (shown.isEmpty()) return@Canvas
                    val lo = (shown.minOrNull() ?: -100f) - 2f
                    val hi = (shown.maxOrNull() ?: -20f) + 2f
                    val span = (hi - lo).coerceAtLeast(10f)
                    // Hot segments shaded so the eye goes there first.
                    if (ui.spanHighHz > ui.spanLowHz) {
                        for ((a, b) in TscmFrequencyPlan.hottest) {
                            val x0 = ((a - ui.spanLowHz).toFloat() / (ui.spanHighHz - ui.spanLowHz)) * size.width
                            val x1 = ((b - ui.spanLowHz).toFloat() / (ui.spanHighHz - ui.spanLowHz)) * size.width
                            if (x1 < 0f || x0 > size.width) continue
                            drawRect(
                                color = SignalRed.copy(alpha = 0.10f),
                                topLeft = Offset(x0.coerceAtLeast(0f), 0f),
                                size = androidx.compose.ui.geometry.Size((x1 - x0).coerceAtMost(size.width), size.height),
                            )
                        }
                    }
                    val path = Path()
                    var started = false
                    for (i in values.indices) {
                        val v = values[i]
                        if (v <= -119f) continue
                        val x = i.toFloat() / (values.size - 1) * size.width
                        val y = size.height - ((v - lo) / span) * size.height
                        if (!started) { path.moveTo(x, y); started = true } else path.lineTo(x, y)
                    }
                    drawPath(path, color = BrandSky, style = Stroke(width = 1.5f))
                }
            }
            Row(Modifier.fillMaxWidth()) {
                Text(
                    if (ui.spanLowHz > 0) String.format(Locale.US, "%.0f MHz", ui.spanLowHz / 1e6) else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = muted,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    if (ui.spanHighHz > 0) String.format(Locale.US, "%.0f MHz", ui.spanHighHz / 1e6) else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = muted,
                )
            }
        }
    }
}

@Composable
private fun DetectionRow(d: SdrSweep.Detection, v: SdrSweep.Verdict, onLocate: (() -> Unit)?) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val tone = when {
        v.spur -> muted
        v.threat == TscmFrequencyPlan.Threat.EXTREME -> SignalRed
        v.threat == TscmFrequencyPlan.Threat.HIGH -> Amber
        else -> BrandBlue
    }
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.padding(top = 4.dp).width(4.dp).height(36.dp).background(tone))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${d.mhz} MHz", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    val badge = when (d.versus) {
                        SdrSweep.Versus.NEW -> "NEW"
                        SdrSweep.Versus.STRONGER -> "STRONGER"
                        else -> null
                    }
                    if (badge != null) Text(badge, style = MaterialTheme.typography.labelMedium, color = Amber)
                }
                Text(
                    String.format(Locale.US, "%.0f dB above floor · heard %d×", d.snrDb, d.hits),
                    style = MaterialTheme.typography.labelSmall,
                    color = muted,
                )
                val notes = v.notes()
                if (notes.isNotBlank()) Text(notes, style = MaterialTheme.typography.bodySmall)
            }
            if (onLocate != null) OutlinedButton(onClick = onLocate, modifier = Modifier.padding(start = 8.dp)) { Text("Locate") }
        }
    }
}

