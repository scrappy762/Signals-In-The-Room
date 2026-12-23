package com.redonecollective.sitr.ui.screen

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.redonecollective.sitr.domain.sdr.Locate
import com.redonecollective.sitr.domain.sdr.LocateTrend
import com.redonecollective.sitr.domain.sdr.LocateView
import com.redonecollective.sitr.domain.sdr.SdrSweep
import com.redonecollective.sitr.domain.sdr.SignalLocator
import com.redonecollective.sitr.ui.SdrController
import com.redonecollective.sitr.ui.component.SitrSwitch
import com.redonecollective.sitr.ui.theme.Amber
import com.redonecollective.sitr.ui.theme.BrandSky
import kotlinx.coroutines.delay
import java.util.Locale

/** Clicks that come faster as the signal gets stronger, so eyes can stay on the room. */
@Composable
internal fun LocateClicks(sdr: SdrController, on: Boolean, onTick: () -> Unit) {
    val tick by rememberUpdatedState(onTick)
    LaunchedEffect(sdr, on) {
        if (!on) return@LaunchedEffect
        var last = 0L
        while (true) {
            val every = sdr.located.value?.tickMs
            val wait = if (every == null) 100L else every - (System.currentTimeMillis() - last)
            if (wait > 0) {
                delay(wait.coerceAtMost(80L))
                continue
            }
            tick()
            last = System.currentTimeMillis()
        }
    }
}

/** The live strength of one signal, for walking to its source. [view] is null until the first reading. */
@Composable
internal fun LocateCard(
    view: LocateView?,
    wide: Boolean,
    beep: Boolean,
    onBeep: (Boolean) -> Unit,
    onFollow: (Long) -> Unit,
    onStop: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (view == null) "Tuning\u2026" else "Locating ${view.mhz} MHz", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Button(onClick = onStop) { Text("Stop locating") }
            }
            if (view == null) return@Column
            val notes = SdrSweep.classify(SdrSweep.Detection(view.hz, 0f, 0f, 0, 0, 1, view.widthHz), if (wide) null else SdrSweep.CRYSTAL_HZ).notes()
            if (notes.isNotBlank()) Text(notes, style = MaterialTheme.typography.bodySmall, color = muted)
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (view.heard) "${view.overDb}" else "\u2013", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 56.sp)
                Column(Modifier.padding(bottom = 10.dp)) {
                    Text(
                        when {
                            view.overloaded -> "Too strong to measure"
                            !view.found -> "Nothing found here yet"
                            else -> view.trend.label
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = when {
                            view.trend == LocateTrend.STRONGER -> BrandSky
                            !view.found || view.trend == LocateTrend.WEAKER || view.trend == LocateTrend.LOST -> Amber
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                    )
                    Text("dB over noise" + if (view.best > 0) " \u00b7 strongest ${view.best}" else "", style = MaterialTheme.typography.bodySmall, color = muted)
                }
            }
            LinearProgressIndicator(progress = { (view.overDb / Locate.FULL_DB.toFloat()).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            LivePlot(view, onFollow)
            Canvas(Modifier.fillMaxWidth().height(56.dp)) {
                val rows = view.history
                if (rows.size < 2) return@Canvas
                val path = Path()
                rows.forEachIndexed { i, db ->
                    val x = (i + Locate.HISTORY - rows.size) / (Locate.HISTORY - 1f) * size.width
                    val y = size.height * (1f - (db / Locate.FULL_DB.toFloat()).coerceIn(0f, 1f))
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, BrandSky, style = Stroke(width = 2f))
            }
            Text("Strength over the last minute", style = MaterialTheme.typography.labelSmall, color = muted)
            Text(
                when {
                    view.overloaded -> "The receiver is at its limit, so the source is probably within arm's reach. Take the antenna off, or search by hand."
                    view.found -> Locate.HINT
                    else -> "No signal stands out at this place. It may only transmit now and then. Tap a peak on the live view, or wait."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Beep faster as it gets stronger", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                SitrSwitch(beep, onBeep)
            }
        }
    }
}

@Composable
private fun LivePlot(view: LocateView, onFollow: (Long) -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column {
        Canvas(
            Modifier.fillMaxWidth().height(130.dp).pointerInput(view.lowHz, view.highHz, onFollow) {
                detectTapGestures { at -> onFollow(view.lowHz + (at.x.toDouble() / size.width * (view.highHz - view.lowHz)).toLong()) }
            },
        ) {
            val shown = view.columns.filter { it > SignalLocator.NONE }.sorted()
            if (shown.isEmpty()) return@Canvas
            // The middle of the noise near the bottom, so the picture holds still.
            val lo = shown[shown.size / 2] - 10f
            val hi = maxOf(shown.last() + 6f, lo + 45f)
            fun x(hz: Long) = ((hz - view.lowHz).toDouble() / (view.highHz - view.lowHz) * size.width).toFloat().coerceIn(0f, size.width)
            val from = x(view.hz - view.widthHz / 2)
            drawRect(BrandSky.copy(alpha = 0.25f), Offset(from, 0f), Size((x(view.hz + view.widthHz / 2) - from).coerceAtLeast(3f), size.height))
            val path = Path()
            var started = false
            view.columns.forEachIndexed { i, db ->
                if (db <= SignalLocator.NONE) return@forEachIndexed
                val px = i.toFloat() / (view.columns.size - 1) * size.width
                val py = size.height * (hi - db.coerceIn(lo, hi)) / (hi - lo)
                if (started) path.lineTo(px, py) else path.moveTo(px, py)
                started = true
            }
            drawPath(path, BrandSky, style = Stroke(width = 1.5f))
        }
        Row(Modifier.fillMaxWidth()) {
            Text(String.format(Locale.US, "%.2f MHz", view.lowHz / 1e6), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = muted)
            Text(String.format(Locale.US, "%.2f MHz", view.highHz / 1e6), style = MaterialTheme.typography.labelSmall, color = muted)
        }
        Text("Live. Tap another peak to switch to it.", style = MaterialTheme.typography.labelSmall, color = muted)
    }
}
