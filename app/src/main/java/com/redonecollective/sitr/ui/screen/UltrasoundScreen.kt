package com.redonecollective.sitr.ui.screen

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.redonecollective.sitr.domain.sound.ComparedTone
import com.redonecollective.sitr.domain.sound.SoundResults
import com.redonecollective.sitr.domain.sound.SoundTrack
import com.redonecollective.sitr.domain.sound.SoundVersus
import com.redonecollective.sitr.domain.sound.SoundView
import com.redonecollective.sitr.domain.sound.Ultrasound
import com.redonecollective.sitr.ui.UltrasoundController
import com.redonecollective.sitr.ui.theme.Amber
import com.redonecollective.sitr.ui.theme.BrandSky
import com.redonecollective.sitr.ui.theme.SignalRed
import java.util.Locale
import kotlin.math.roundToInt

/** Sound above hearing, found with the microphone and followed to its source. */
@Composable
fun UltrasoundScreen(sound: UltrasoundController, savedWith: String?, saveFailed: Boolean) {
    val ui by sound.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refused = !granted
        if (granted) sound.start()
    }
    val start = {
        val allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (allowed) refused = false
        if (allowed) sound.start() else ask.launch(Manifest.permission.RECORD_AUDIO)
    }
    // Android sends silence to an app that is out of sight, and the microphone should not stay on unseen.
    LifecycleResumeEffect(sound) { onPauseOrDispose { sound.stop() } }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val results = ui.results
    val rows = results.compared()

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Ultrasound", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Finds sounds too high to hear, from 17 kHz up, such as tracking beacons and motion sensors. " +
                        "Only frequencies and levels are kept. No sound is recorded.",
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                )
                if (ui.listening) {
                    Text("Listening · ${ui.mic.ifBlank { "opening the microphone…" }}", style = MaterialTheme.typography.bodyMedium)
                }
                val v = ui.view
                val warning = when {
                    refused -> "The microphone is not allowed. Turn it on in Android Settings, under this app's permissions."
                    ui.silenced -> "Another app is using the microphone, so nothing can be heard. Close it, then start again."
                    v?.silent == true -> "The microphone sends only silence. Check that microphone access is on in Quick Settings."
                    v?.clipped == true -> "Too loud for the microphone. Move away from the noise."
                    v != null && v.topHz in 1 until Ultrasound.LOW_HZ + 1_000 -> "This microphone stops near ${SoundResults.kHz(v.topHz)} kHz, so it cannot check for ultrasound. Use a USB microphone."
                    else -> ui.message
                }
                warning?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary) }
                if (ui.listening) Button(onClick = sound::stop) { Text("Stop listening") } else Button(onClick = start) { Text("Start listening") }
            }
        }
        ui.view?.let { view ->
            item { SoundPlot(view) }
            view.track?.let { track -> item { TrackCard(track) { sound.track(null) } } }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (results.baseline == null) {
                        OutlinedButton(onClick = sound::setBaseline, enabled = results.used) { Text("Use as baseline") }
                    } else {
                        OutlinedButton(onClick = sound::clearBaseline) { Text("Clear baseline") }
                    }
                    OutlinedButton(onClick = sound::clearResults, enabled = results.used) { Text("Clear") }
                }
                Text(
                    if (results.baseline != null) {
                        "Baseline set. NEW was not heard in the baseline. STRONGER is at least 6 dB louder here."
                    } else {
                        "Optional: listen outside or in the hallway, tap Use as baseline, then listen in the room."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                )
            }
        }
        item {
            Text("Sounds (${rows.size})", style = MaterialTheme.typography.titleMedium)
            if (results.used) {
                Text(
                    "Listened for ${SoundResults.duration(results.seconds)}. ${results.reach()} " + when {
                        saveFailed -> "Could not save on the phone. Free up storage."
                        savedWith != null -> "Saved with sweep \u201c$savedWith\u201d and included in its report."
                        else -> "Not part of a sweep. Starting a sweep clears it."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (saveFailed) SignalRed else muted,
                )
            }
        }
        items(rows, key = { "${it.tone.hz}${it.tone.wide}" }) { row -> ToneRow(row, ui.listening) { sound.track(row.tone.hz, row.tone.wide) } }
        item {
            Text(
                "Most ultrasound is harmless. A sound here is a lead to walk to and identify, not proof of a device. " + SoundResults.LIMITS,
                style = MaterialTheme.typography.bodySmall,
                color = muted,
                modifier = Modifier.padding(vertical = 16.dp),
            )
        }
    }
}

@Composable
private fun TrackCard(track: SoundTrack, onStop: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(String.format(Locale.US, "Following %.1f kHz", track.hz / 1000.0), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                OutlinedButton(onClick = onStop) { Text("Stop following") }
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (track.overDb > 0) "${track.overDb}" else "–", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 48.sp)
                Text("dB over noise · strongest ${track.best}", Modifier.padding(bottom = 10.dp), color = muted, style = MaterialTheme.typography.bodySmall)
            }
            LinearProgressIndicator(progress = { (track.overDb / 60f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            Canvas(Modifier.fillMaxWidth().height(56.dp)) {
                val rows = track.history
                if (rows.size < 2) return@Canvas
                val path = Path()
                rows.forEachIndexed { i, db ->
                    val x = (i + Ultrasound.HISTORY - rows.size) / (Ultrasound.HISTORY - 1f) * size.width
                    val y = size.height * (1f - (db / 60f).coerceIn(0f, 1f))
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, BrandSky, style = Stroke(width = 2f))
            }
            Text("Last minute. Turn slowly and point the microphone around, then walk the way the number rises.", style = MaterialTheme.typography.bodySmall, color = muted)
        }
    }
}

@Composable
private fun SoundPlot(view: SoundView) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val top = view.rate / 2
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(8.dp)) {
        Column(Modifier.padding(8.dp)) {
            Canvas(Modifier.fillMaxWidth().height(140.dp)) {
                val shown = view.columns.filter { it > Ultrasound.FLOOR_DB }
                if (shown.isEmpty()) return@Canvas
                val lo = shown.min() - 3f
                val hi = maxOf(shown.max() + 5f, lo + 40f)
                fun x(hz: Int) = (hz - Ultrasound.LOW_HZ).toFloat() / (top - Ultrasound.LOW_HZ) * size.width
                if (view.topHz in 1 until top - 1_500) {
                    val from = x(maxOf(view.topHz, Ultrasound.LOW_HZ))
                    drawRect(muted.copy(alpha = 0.15f), Offset(from, 0f), Size(size.width - from, size.height))
                }
                view.track?.let { drawLine(SignalRed, Offset(x(it.hz), 0f), Offset(x(it.hz), size.height), strokeWidth = 2f) }
                val path = Path()
                view.columns.forEachIndexed { i, db ->
                    val px = i.toFloat() / (view.columns.size - 1) * size.width
                    val py = size.height * (hi - db.coerceIn(lo, hi)) / (hi - lo)
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                drawPath(path, BrandSky, style = Stroke(width = 1.5f))
            }
            Row(Modifier.fillMaxWidth()) {
                Text("${Ultrasound.LOW_HZ / 1000} kHz", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = muted)
                Text("${top / 1000} kHz", style = MaterialTheme.typography.labelSmall, color = muted)
            }
            if (view.topHz in 1 until top - 1_500) {
                Text("Grey: this microphone hears little or nothing here.", style = MaterialTheme.typography.labelSmall, color = muted)
            }
        }
    }
}

@Composable
private fun ToneRow(row: ComparedTone, listening: Boolean, onFind: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val tone = row.tone
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${tone.khz} kHz" + if (tone.wide) " (broad)" else "", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                    if (row.versus == SoundVersus.NEW || row.versus == SoundVersus.STRONGER) {
                        Text(row.versus.name, style = MaterialTheme.typography.labelMedium, color = Amber)
                    }
                }
                Text(
                    "${tone.overDb.roundToInt()} dB over noise · heard for ${SoundResults.duration(tone.heardSec)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = muted,
                )
                Text(tone.usual(), style = MaterialTheme.typography.bodySmall)
            }
            if (listening) OutlinedButton(onClick = onFind, modifier = Modifier.padding(start = 8.dp)) { Text("Find") }
        }
    }
}
