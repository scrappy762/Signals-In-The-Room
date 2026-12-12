package com.redonecollective.sitr.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.redonecollective.sitr.domain.LanguageText
import com.redonecollective.sitr.domain.Sighting
import com.redonecollective.sitr.domain.TrackerRing
import com.redonecollective.sitr.radio.TrackerRinger
import com.redonecollective.sitr.ui.SitrViewModel
import com.redonecollective.sitr.ui.component.SitrActionButton

fun TrackerRing.Family.label(): String = LanguageText.text(
    when (this) {
        TrackerRing.Family.APPLE_FIND_MY -> "ring.family.apple"
        TrackerRing.Family.GOOGLE_FIND_HUB -> "ring.family.google"
        TrackerRing.Family.DULT -> "ring.family.dult"
        TrackerRing.Family.SMARTTAG -> "ring.family.smarttag"
        TrackerRing.Family.TILE -> "ring.family.tile"
        TrackerRing.Family.CHIPOLO -> "ring.family.chipolo"
        TrackerRing.Family.PEBBLEBEE -> "ring.family.pebblebee"
    },
)

/**
 * Locate card for a tracker: says whether this phone can make it ring, and rings it
 * after a confirm. Nothing shows for a radio that is not a known tracker.
 */
@Composable
fun TrackerRingCard(device: Sighting, vm: SitrViewModel) {
    val verdict = remember(device.facts, device.serviceUuids, device.manufacturerDataHex) {
        TrackerRing.verdict(device)
    } ?: return
    val family = mapOf("family" to verdict.family.label())
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(LanguageText.text("ring.title"), style = MaterialTheme.typography.titleSmall)
        Text(
            when {
                verdict.protocols.isEmpty() -> LanguageText.text("ring.owner.only", family)
                verdict.nearOwner -> LanguageText.text("ring.near.owner", family)
                else -> LanguageText.text("ring.can", family)
            },
            style = MaterialTheme.typography.bodySmall,
        )
        TrackerRingButton(device, vm, verdict)
        Text(
            LanguageText.text("ring.hunt.note"),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Ring / Stop button with its confirm and status line. Nothing shows for a radio
 * this phone cannot ring. Used on the radio's detail and on Hunt.
 */
@Composable
fun TrackerRingButton(
    device: Sighting,
    vm: SitrViewModel,
    known: TrackerRing.Verdict? = null,
) {
    val verdict = known ?: remember(device.facts, device.serviceUuids, device.manufacturerDataHex) {
        TrackerRing.verdict(device)
    }
    if (verdict == null || verdict.protocols.isEmpty()) return
    val ring by vm.ringState.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf(false) }
    val mine = ring.key == device.key
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (mine && ring.busy) {
            SitrActionButton(onClick = vm::stopRing, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.NotificationsOff, null)
                Spacer(Modifier.padding(4.dp))
                Text(LanguageText.text("ring.stop"))
            }
        } else {
            // Near-owner tags still get the button: the advert can be stale, and the tag says no itself.
            SitrActionButton(
                onClick = { confirm = true },
                modifier = Modifier.fillMaxWidth(),
                enabled = !ring.busy,
            ) {
                Icon(Icons.Outlined.NotificationsActive, null)
                Spacer(Modifier.padding(4.dp))
                Text(LanguageText.text("ring.button"))
            }
        }
        if (mine) {
            ringLine(ring.phase)?.let { line ->
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    color = when (ring.phase) {
                        TrackerRinger.Phase.RINGING, TrackerRinger.Phase.DONE -> MaterialTheme.colorScheme.primary
                        TrackerRinger.Phase.CONNECTING -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> MaterialTheme.colorScheme.error
                    },
                )
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(LanguageText.text("ring.confirm.title")) },
            text = { Text(LanguageText.text("ring.confirm.body")) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirm = false
                        vm.ringTracker(device)
                    },
                ) { Text(LanguageText.text("ring.button")) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text(LanguageText.text("language.cancel")) }
            },
        )
    }
}

private fun ringLine(phase: TrackerRinger.Phase): String? = when (phase) {
    TrackerRinger.Phase.IDLE -> null
    TrackerRinger.Phase.CONNECTING -> LanguageText.text("ring.connecting")
    TrackerRinger.Phase.RINGING -> LanguageText.text("ring.ringing")
    TrackerRinger.Phase.DONE -> LanguageText.text("ring.done")
    TrackerRinger.Phase.REFUSED -> LanguageText.text("ring.refused")
    TrackerRinger.Phase.NO_SERVICE -> LanguageText.text("ring.no.service")
    TrackerRinger.Phase.FAILED -> LanguageText.text("ring.failed")
    TrackerRinger.Phase.NO_PERMISSION -> LanguageText.text("ring.no.permission")
}
