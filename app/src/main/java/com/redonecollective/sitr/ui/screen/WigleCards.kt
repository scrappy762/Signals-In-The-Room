package com.redonecollective.sitr.ui.screen

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.redonecollective.sitr.domain.Geo
import com.redonecollective.sitr.domain.Sighting
import com.redonecollective.sitr.domain.net.Wigle
import com.redonecollective.sitr.ui.WigleController
import com.redonecollective.sitr.ui.component.SectionCard
import com.redonecollective.sitr.ui.component.SitrActionButton
import java.util.Locale

/** Settings → WiGLE lookup: each user's own key. */
@Composable
fun WigleSettings(wigle: WigleController) {
    val ui by wigle.ui.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    SectionCard("Your WiGLE key") {
        Small("Shows where else a Wi-Fi access point, or its network name, has been seen. It needs internet and a free wigle.net account.")
        Small("On wigle.net, open your account page, press \"Show my token\" and copy the API Name and API Token.")
        if (ui.keySet) Text("A key is saved on this phone.", style = MaterialTheme.typography.bodyMedium)
        // Not remembered by the keyboard, and the token stays covered.
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("API Name") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            label = { Text("API Token") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        SitrActionButton(
            onClick = { if (wigle.saveKey(name, token)) { name = ""; token = "" } },
            modifier = Modifier.fillMaxWidth(),
            enabled = name.isNotBlank() && token.isNotBlank(),
        ) { Text(if (ui.keySet) "Replace key" else "Save key") }
        if (ui.keySet) {
            SitrActionButton(onClick = wigle::test, modifier = Modifier.fillMaxWidth(), enabled = !ui.testing) { Text("Test key") }
            SitrActionButton(onClick = wigle::removeKey, modifier = Modifier.fillMaxWidth()) { Text("Remove key") }
        }
        if (ui.note.isNotEmpty()) Text(ui.note, style = MaterialTheme.typography.bodyMedium)
    }
    SectionCard("Before you use it") {
        Small(Wigle.PRIVACY)
        Small(Wigle.LICENSE)
        Small("The key stays on this phone. It is not in settings backups, reports or exports.")
    }
}

/** On an access point's page: where else its address and its name have been seen. */
@Composable
fun WigleCard(device: Sighting, wigle: WigleController, privacy: Boolean, lat: Double?, lon: Double?) {
    val ui by wigle.ui.collectAsStateWithLifecycle()
    val asks = listOfNotNull(
        Wigle.address(device.mac)?.let { it to "Look up this address" },
        Wigle.name(device.name)?.takeIf { !device.hiddenSsid }?.let { it to "Look up this name" },
    )
    if (asks.isEmpty()) return
    SectionCard("Seen elsewhere (WiGLE)") {
        if (privacy) {
            Small("Off while Privacy mode is on.")
            return@SectionCard
        }
        if (!ui.keySet) {
            Small("Add your WiGLE key under Settings \u2192 WiGLE lookup to see where else this network has been reported.")
            return@SectionCard
        }
        Small(Wigle.PRIVACY)
        for ((query, label) in asks) {
            when (val a = ui.answers[query]) {
                null, is WigleController.Answer.Failed, WigleController.Answer.Asking -> {
                    SitrActionButton(
                        onClick = { wigle.look(query) },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = a != WigleController.Answer.Asking,
                    ) { Text(if (a == WigleController.Answer.Asking) "Asking WiGLE\u2026" else label) }
                    if (a is WigleController.Answer.Failed) {
                        Text(a.why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
                is WigleController.Answer.Got -> Places(query, a.found, lat, lon)
            }
        }
    }
}

@Composable
private fun Places(query: Wigle.Query, found: Wigle.Found, lat: Double?, lon: Double?) {
    val context = LocalContext.current
    var all by remember(query) { mutableStateOf(false) }
    val rows = found.from(lat, lon)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(if (query.kind == Wigle.Kind.ADDRESS) "This address" else "The name \u201c${query.text}\u201d", style = MaterialTheme.typography.labelMedium)
        Text(found.headline(), style = MaterialTheme.typography.titleSmall)
        Small(found.meaning())
        for ((place, away) in if (all) rows else rows.take(SHOWN)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable { openMap(context, place) }
                    .padding(vertical = 6.dp),
            ) {
                Text(place.area.ifEmpty { place.coordinates }, style = MaterialTheme.typography.bodyMedium)
                Small(
                    listOfNotNull(
                        away?.let { "${Geo.distanceText(it)} from here" },
                        place.seen().ifEmpty { null },
                        if (place.networks > 1) "${place.networks} access points" else null,
                    ).joinToString(" \u00b7 "),
                )
            }
        }
        if (rows.isNotEmpty()) Small("Tap a place to open it in your maps app.")
        if (rows.size > SHOWN && !all) {
            SitrActionButton(onClick = { all = true }, modifier = Modifier.fillMaxWidth()) { Text("Show all ${rows.size} places") }
        }
    }
}

private const val SHOWN = 8

private fun openMap(context: Context, place: Wigle.Place) {
    val at = String.format(Locale.US, "%.6f,%.6f", place.lat, place.lon)
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$at?q=$at"))) }
        .onFailure { Toast.makeText(context, "No maps app found. ${place.coordinates}", Toast.LENGTH_LONG).show() }
}

@Composable
private fun Small(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
