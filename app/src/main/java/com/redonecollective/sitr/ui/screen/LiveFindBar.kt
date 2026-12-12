package com.redonecollective.sitr.ui.screen

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.redonecollective.sitr.domain.LanguageText
import com.redonecollective.sitr.domain.MacQuery
import com.redonecollective.sitr.ui.SitrUi
import com.redonecollective.sitr.ui.SitrViewModel
import com.redonecollective.sitr.ui.component.SitrFilterChip
import com.redonecollective.sitr.ui.component.SitrOutlinedField

/**
 * Live find bar. Search by full or partial MAC (any separators), name, vendor or
 * signature, and narrow to the devices that called out (raised an alert) this session.
 */
@Composable
fun LiveFindBar(state: SitrUi, vm: SitrViewModel) {
    val find = state.find
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SitrOutlinedField(
                value = find.query,
                onValueChange = vm::setLiveQuery,
                label = LanguageText.text("find.search"),
                placeholder = LanguageText.text("find.hint"),
                modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Search,
                ),
            )
            IconButton(onClick = vm::toggleLiveFind) {
                Icon(Icons.Outlined.Close, LanguageText.text("find.close"))
            }
        }
        if (MacQuery.looksLikeMac(find.query)) {
            Text(
                LanguageText.text("find.mac.note"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val total = state.calledOut.sumOf { it.count }
            SitrFilterChip(
                selected = find.calledOutOnly && find.label == null,
                onClick = {
                    if (find.calledOutOnly && find.label == null) {
                        vm.setCalledOutOnly(false)
                    } else {
                        vm.setCalledOutLabel(null)
                        vm.setCalledOutOnly(true)
                    }
                },
                label = {
                    Text(LanguageText.text("find.called.out", mapOf("n" to total.toString())))
                },
            )
            for (group in state.calledOut) {
                val picked = find.label == group.label
                SitrFilterChip(
                    selected = picked,
                    onClick = { vm.setCalledOutLabel(if (picked) null else group.label) },
                    label = {
                        Text(
                            if (group.count > 1) "${group.label} ×${group.count}" else group.label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        }
        if (state.calledOut.isEmpty()) {
            Text(
                LanguageText.text("find.called.out.none"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        if (find.active()) {
            Text(
                LanguageText.text("find.showing", mapOf("n" to state.filtered.size.toString())),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}
