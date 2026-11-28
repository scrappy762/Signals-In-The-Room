package com.redonecollective.sitr.ui.screen

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import com.redonecollective.sitr.ui.component.SitrFilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.redonecollective.sitr.ui.component.SitrActionButton
import com.redonecollective.sitr.ui.component.SitrDropdownField
import com.redonecollective.sitr.ui.component.SitrOutlinedField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.redonecollective.sitr.domain.license.Activation
import androidx.compose.material3.Scaffold
import com.redonecollective.sitr.ui.component.SitrSlider
import androidx.compose.material3.Surface
import com.redonecollective.sitr.ui.component.SitrSwitch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import com.redonecollective.sitr.R
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.redonecollective.sitr.domain.AlertVoiceWhat
import com.redonecollective.sitr.domain.BatteryFloor
import com.redonecollective.sitr.domain.DroneNear
import com.redonecollective.sitr.domain.RemoteIdSwarm
import com.redonecollective.sitr.domain.LanguageText
import com.redonecollective.sitr.domain.AppSettings
import com.redonecollective.sitr.domain.MapBasemap
import com.redonecollective.sitr.domain.MapFooter
import com.redonecollective.sitr.domain.MapOverlay
import com.redonecollective.sitr.domain.MapKey
import com.redonecollective.sitr.domain.GnssAlertFloor
import com.redonecollective.sitr.domain.GnssSensitivity
import com.redonecollective.sitr.domain.ScanIntensity
import com.redonecollective.sitr.domain.TakDefaults
import com.redonecollective.sitr.domain.TakInstall
import com.redonecollective.sitr.domain.TakFeedStatus
import com.redonecollective.sitr.domain.TakFloodSend
import com.redonecollective.sitr.domain.TakGnssHold
import com.redonecollective.sitr.domain.TakGnssSend
import com.redonecollective.sitr.domain.TakPublish
import com.redonecollective.sitr.domain.TakUdpPreset
import com.redonecollective.sitr.radio.WifiRadio
import com.redonecollective.sitr.ui.NestedTabInsets
import com.redonecollective.sitr.ui.NestedTopBar
import com.redonecollective.sitr.ui.SitrUi
import com.redonecollective.sitr.ui.SitrViewModel
import com.redonecollective.sitr.ui.ReceiverPicker
import com.redonecollective.sitr.ui.FlockLayerUi
import com.redonecollective.sitr.ui.component.SectionCard
import com.redonecollective.sitr.ui.component.WarningReachCard
import com.redonecollective.sitr.ui.component.StableCaption
import com.redonecollective.sitr.ui.component.StickyHeight
import java.net.Inet4Address
import java.net.NetworkInterface

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    state: SitrUi,
    vm: SitrViewModel,
    onRadioBookmarks: () -> Unit,
    onSpokenNames: () -> Unit,
    onScanStatus: () -> Unit,
    onShowLiveTour: () -> Unit = {},
) {
    val context = LocalContext.current
    val settings = state.settings
    val flock by vm.flockLayerUi.collectAsStateWithLifecycle()
    val activationStatus by vm.activation.collectAsStateWithLifecycle()
    val sensors by vm.sensorLayerUi.collectAsStateWithLifecycle()
    val saveSignatures = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*"),
    ) { uri -> uri?.let(vm::saveSignaturesToUri) }
    val importOfflineMap = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(vm::importOfflineMap) }
    val importFlockList = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(vm::importFlockFile) }
    val importOtherList = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(vm::importOtherSensorFile) }
    val importSignatures = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(vm::importSignaturesFromUri) }
    val saveSettings = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> uri?.let(vm::saveSettingsToUri) }
    val importSettings = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(vm::importSettingsFromUri) }
    val importLanguage = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> uri?.let(vm::importLanguageFromUri) }
    val language by vm.language.collectAsStateWithLifecycle()
    var confirmRestore by remember { mutableStateOf(false) }
    val pendingSettingsImport by vm.pendingSettingsImport.collectAsStateWithLifecycle()
    val gnssProfile by vm.gnssProfile.collectAsStateWithLifecycle()
    val gnssCal by vm.gnssCalibration.collectAsStateWithLifecycle()
    val gnssRecordings by vm.gnssRecordings.collectAsStateWithLifecycle()
    val gnssReady = gnssProfile != null
    var topicName by rememberSaveable { mutableStateOf<String?>(null) }
    var closeCellPlace by remember { mutableStateOf<(() -> Unit)?>(null) }
    var mapMenu by rememberSaveable { mutableStateOf(false) }
    var positionMenu by rememberSaveable { mutableStateOf(false) }
    var confirmClearMaps by rememberSaveable { mutableStateOf(false) }
    val topic = topicName?.let { name -> SettingsTopic.entries.firstOrNull { it.name == name } }
    val leaveTopic = {
        val close = closeCellPlace
        if (close != null) close() else topicName = null
    }
    BackHandler(enabled = topic != null, onBack = leaveTopic)
    val scroll = rememberScrollState()
    LaunchedEffect(topicName) { scroll.scrollTo(0) }
    LaunchedEffect(settings.onlineLookup) {
        if (!settings.onlineLookup) mapMenu = false
    }
    Scaffold(
        contentWindowInsets = NestedTabInsets,
        topBar = {
            NestedTopBar(
                title = topic?.title() ?: LanguageText.text("tab.settings"),
                navigationIcon = {
                    if (topic != null) {
                        IconButton(onClick = leaveTopic) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, LanguageText.text("chrome.back"))
                        }
                    }
                },
            )
        },
    ) { pad ->
        if (topic == SettingsTopic.CELL) {
            CellWatchPage(
                vm,
                settings,
                state.phoneLat,
                state.phoneLon,
                onPlaceBack = { closeCellPlace = it },
                modifier = Modifier
                    .padding(pad)
                    .fillMaxSize(),
            )
        } else Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (topic == null) {
                SettingsTopicList(
                    settings = settings,
                    catalogVersion = state.catalogVersion,
                    takInstallTag = state.takInstallTag,
                    gnssReady = gnssReady,
                    languageName = language.snap.activeName,
                    namedRadioCount = state.watchlist.count { it.deviceKey != null },
                    onNamedRadios = onRadioBookmarks,
                    onOpen = { topicName = it.name },
                    activationSummary = when (activationStatus.state) {
                        Activation.State.ACTIVE, Activation.State.EXPIRING ->
                            "Active until ${vm.activationDayText(activationStatus.license!!.expiresDay)}"
                        Activation.State.GRACE -> "Expired \u00b7 grace period"
                        Activation.State.EXPIRED -> "Expired"
                        Activation.State.CLOCK_BACK -> "Check the phone's date"
                        else -> "Not activated"
                    },
                )
            }
            if (topic == SettingsTopic.APPEARANCE) {
            SectionCard(LanguageText.text("settings.topic.appearance"), showTitle = false) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.night.mode"), Modifier.weight(1f))
                SitrSwitch(settings.nightMode, { on -> vm.updateSettings { it.copy(nightMode = on) } })
            }
            Text(
                LanguageText.text("ui.red.black.so.dark"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.keep.screen"), Modifier.weight(1f))
                SitrSwitch(settings.keepScreenOn, { on -> vm.updateSettings { it.copy(keepScreenOn = on) } })
            }
            Text(
                LanguageText.text("ui.screen.stays.awake.while"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.privacy.mode"), Modifier.weight(1f))
                SitrSwitch(settings.demoMode, { on -> vm.updateSettings { it.copy(demoMode = on) } })
            }
            Text(
                LanguageText.text("ui.hides.last.half.each"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            }
            }

            if (topic == SettingsTopic.SCANNING) {
            SectionCard(LanguageText.text("settings.topic.scanning"), showTitle = false) {
            ReceiverPicker(settings.receiver, vm::setReceiver, locked = !activationStatus.unlocked)
            val label = when (settings.intensity) {
                ScanIntensity.SAVER -> LanguageText.text("ui.battery.saver")
                ScanIntensity.BALANCED -> LanguageText.text("ui.balanced.label")
                ScanIntensity.PERFORMANCE -> LanguageText.text("ui.high.performance")
            }
            Text("Scan intensity  ·  $label")
            SitrSlider(
                value = settings.intensity.ordinal.toFloat(),
                onValueChange = { v ->
                    val next = ScanIntensity.entries[v.toInt().coerceIn(0, 2)]
                    vm.updateSettings { it.copy(intensity = next) }
                },
                valueRange = 0f..2f,
                steps = 1,
            )
            Text(
                LanguageText.text("ui.wi.fi.reads.every"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                LanguageText.text("ui.battery.icons.yellow"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val slowPct = BatteryFloor.nearest(settings.batterySlowPct, BatteryFloor.SLOW_CHOICES)
            val stopPct = BatteryFloor.nearest(settings.batteryStopPct, BatteryFloor.STOP_CHOICES)
            val slowDim = settings.batteryFloor && stopPct > 0 && slowPct > 0 && stopPct >= slowPct
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.battery.floor"), Modifier.weight(1f))
                SitrSwitch(settings.batteryFloor, { on ->
                    vm.updateSettings { it.copy(batteryFloor = on) }
                })
            }
            Text(
                LanguageText.text("ui.battery.floor.note"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                LanguageText.text("ui.battery.slow.at") + "  ·  " + BatteryFloor.choiceLabel(slowPct),
                color = if (settings.batteryFloor && !slowDim) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BatteryFloor.SLOW_CHOICES.forEach { choice ->
                    SitrFilterChip(
                        selected = slowPct == choice,
                        onClick = { vm.updateSettings { it.copy(batterySlowPct = choice) } },
                        enabled = settings.batteryFloor && !slowDim,
                        label = { Text(BatteryFloor.choiceLabel(choice)) },
                    )
                }
            }
            Text(
                LanguageText.text("ui.battery.stop.at") + "  ·  " + BatteryFloor.choiceLabel(stopPct),
                color = if (settings.batteryFloor) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BatteryFloor.STOP_CHOICES.forEach { choice ->
                    SitrFilterChip(
                        selected = stopPct == choice,
                        onClick = { vm.updateSettings { it.copy(batteryStopPct = choice) } },
                        enabled = settings.batteryFloor,
                        label = { Text(BatteryFloor.choiceLabel(choice)) },
                    )
                }
            }
            StableCaption(
                state.throttleHint.ifBlank { " " },
                LanguageText.text("ui.wi.fi.waiting.os"),
                LanguageText.text("ui.wi.fi.scanning"),
                LanguageText.text("ui.wi.fi.next.99s"),
                " ",
            )

            val lifecycleOwner = LocalLifecycleOwner.current
            var osThrottled by remember { mutableStateOf(WifiRadio.osScanThrottled(context)) }
            var backgroundAllowed by remember { mutableStateOf(isBackgroundUsageAllowed(context)) }
            var unrestricted by remember { mutableStateOf(isIgnoringBatteryOptimizations(context)) }
            var needDevOptions by remember { mutableStateOf(false) }
            var batteryGate by remember { mutableStateOf<BatteryAndroidGate?>(null) }
            DisposableEffect(lifecycleOwner) {
                val obs = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        osThrottled = WifiRadio.osScanThrottled(context)
                        backgroundAllowed = isBackgroundUsageAllowed(context)
                        unrestricted = isIgnoringBatteryOptimizations(context)
                    }
                }
                lifecycleOwner.lifecycle.addObserver(obs)
                onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.faster.wi.fi.ap"), Modifier.weight(1f))
                SitrSwitch(
                    checked = !osThrottled,
                    onCheckedChange = { needDevOptions = true },
                )
            }
            StableCaption(
                when {
                    Build.VERSION.SDK_INT < 30 ->
                        LanguageText.text("ui.phone.older.than.android")
                    !osThrottled ->
                        LanguageText.text("ui.new.access.point.list")
                    else ->
                        LanguageText.text("ui.off.android.limiting.wi")
                },
                LanguageText.text("ui.phone.older.than.android"),
                LanguageText.text("ui.new.access.point.list"),
                LanguageText.text("ui.off.android.limiting.wi"),
            )
            if (needDevOptions) {
                AlertDialog(
                    onDismissRequest = { needDevOptions = false },
                    title = { Text(LanguageText.text("ui.faster.wi.fi.ap")) },
                    text = {
                        Text(
                            if (Build.VERSION.SDK_INT < 30) {
                                LanguageText.text("ui.phone.older.than.android.2")
                            } else if (osThrottled) {
                                LanguageText.text("ui.opens.developer.options.turn")
                            } else {
                                LanguageText.text("ui.opens.developer.options.turn.2")
                            },
                        )
                    },
                    confirmButton = {
                        if (Build.VERSION.SDK_INT >= 30) {
                            TextButton(
                                onClick = {
                                    needDevOptions = false
                                    runCatching {
                                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
                                    }
                                },
                            ) { Text(LanguageText.text("ui.open.developer.options")) }
                        } else {
                            TextButton(onClick = { needDevOptions = false }) { Text(LanguageText.text("ui.ok.label")) }
                        }
                    },
                    dismissButton = {
                        if (Build.VERSION.SDK_INT >= 30) {
                            TextButton(onClick = { needDevOptions = false }) { Text(LanguageText.text("ui.not.now")) }
                        }
                    },
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.allow.background.usage"), Modifier.weight(1f))
                SitrSwitch(
                    checked = backgroundAllowed,
                    onCheckedChange = { batteryGate = BatteryAndroidGate.BACKGROUND },
                )
            }
            Text(
                LanguageText.text("ui.opens.app.s.battery"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.unrestricted.battery"), Modifier.weight(1f))
                SitrSwitch(
                    checked = unrestricted,
                    onCheckedChange = { batteryGate = BatteryAndroidGate.UNRESTRICTED },
                )
            }
            Text(
                LanguageText.text("ui.opens.same.battery.page"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (batteryGate != null) {
                val background = batteryGate == BatteryAndroidGate.BACKGROUND
                AlertDialog(
                    onDismissRequest = { batteryGate = null },
                    title = {
                        Text(if (background) LanguageText.text("ui.allow.background.usage") else LanguageText.text("ui.unrestricted.battery"))
                    },
                    text = {
                        Text(
                            if (background) {
                                LanguageText.text("ui.opens.fieldwatch.s.battery")
                            } else {
                                LanguageText.text("ui.choose.unrestricted.some.phones")
                            },
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                val gate = batteryGate
                                batteryGate = null
                                openAppBatteryPage(
                                    context,
                                    highlightBackground = gate == BatteryAndroidGate.BACKGROUND,
                                )
                            },
                        ) { Text(LanguageText.text("ui.open.android.settings")) }
                    },
                    dismissButton = {
                        TextButton(onClick = { batteryGate = null }) { Text(LanguageText.text("ui.not.now")) }
                    },
                )
            }
            }
            }

            if (topic == SettingsTopic.WATCHLIST) {
            SectionCard(LanguageText.text("settings.topic.alerts"), showTitle = false) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.watchlist.alerts"), Modifier.weight(1f))
                SitrSwitch(settings.alertsEnabled, { on -> vm.updateSettings { it.copy(alertsEnabled = on) } })
            }
            Text(
                LanguageText.text("ui.beep.voice.flash.jump"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.beep.watched.signature"), Modifier.weight(1f))
                SitrSwitch(
                    settings.alertBeep,
                    { on -> vm.updateSettings { it.copy(alertBeep = on) } },
                    enabled = settings.alertsEnabled,
                )
            }
            Text(
                LanguageText.text("ui.double.pip.media.volume"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.voice.watched.signature"), Modifier.weight(1f))
                SitrSwitch(
                    settings.alertVoice,
                    { on -> vm.updateSettings { it.copy(alertVoice = on) } },
                    enabled = settings.alertsEnabled,
                )
            }
            Text(
                LanguageText.text("ui.says.class.signature.same"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(LanguageText.text("ui.what.say"), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AlertVoiceWhat.entries.forEach { item ->
                    SitrFilterChip(
                        selected = settings.alertVoiceWhat == item,
                        onClick = { vm.updateSettings { it.copy(alertVoiceWhat = item) } },
                        enabled = settings.alertsEnabled && settings.alertVoice,
                        label = { Text(item.label()) },
                    )
                }
            }
            Text(
                LanguageText.text("ui.class.group.live.such"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            }
            SettingsTopicRow(
                LanguageText.text("settings.spoken.names"),
                spokenNamesValue(settings),
                onSpokenNames,
            )
            Text(
                LanguageText.text("alerts.signature.note"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 14.dp),
            )
            SectionCard(LanguageText.text("settings.topic.alerts"), showTitle = false) {
            SitrActionButton(
                onClick = vm::testWatchBeep,
                modifier = Modifier.fillMaxWidth(),
                enabled = settings.alertsEnabled && (settings.alertBeep || settings.alertVoice),
            ) { Text(LanguageText.text("ui.test.alert")) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.jump.new.watched.detection"), Modifier.weight(1f))
                SitrSwitch(
                    settings.snapToBeep,
                    { on -> vm.updateSettings { it.copy(snapToBeep = on) } },
                    enabled = settings.alertsEnabled && (settings.alertBeep || settings.alertVoice),
                )
            }
            Text(
                LanguageText.text("ui.live.scrolls.new.watched"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.system.notification"), Modifier.weight(1f))
                SitrSwitch(
                    settings.alertShade,
                    { on -> vm.updateSettings { it.copy(alertShade = on) } },
                    enabled = settings.alertsEnabled,
                )
            }
            Text(
                LanguageText.text("ui.silent.notification.when.watched"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            }
            }

            if (topic == SettingsTopic.LOCATION) {
            SectionCard(LanguageText.text("settings.topic.location")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.tag.detections.gps"), Modifier.weight(1f))
                SitrSwitch(settings.tagLocation, { on -> vm.updateSettings { it.copy(tagLocation = on) } })
            }
            Note(
                LanguageText.text(
                    "ui.stamps.phone.s.position",
                    mapOf(
                        "live" to LanguageText.text("tab.live"),
                        "moving" to LanguageText.text("ui.moving.label"),
                        "places" to LanguageText.text("ui.places.label"),
                        "debrief" to LanguageText.text("reports.debrief"),
                    ),
                ),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.places.label"), Modifier.weight(1f))
                SitrSwitch(settings.placeWatch, { on -> vm.updateSettings { it.copy(placeWatch = on) } })
            }
            Note(
                LanguageText.text(
                    "ui.finder.tag.keeps.its",
                    mapOf("gps" to LanguageText.text("ui.tag.detections.gps")),
                ),
            )
            }
            SectionCard(LanguageText.text("settings.topic.maps")) {
            val offline by vm.offlineMap.collectAsStateWithLifecycle()
            val offlineNote by vm.offlineMapNote.collectAsStateWithLifecycle()
            LaunchedEffect(Unit) { vm.refreshOfflineMap() }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Show offline map", Modifier.weight(1f))
                SitrSwitch(settings.onlineLookup, { on -> vm.updateSettings { it.copy(onlineLookup = on) } })
            }
            Note(
                "Street map under the live path, Hunt, places and reports, drawn from a map file " +
                    "stored on this phone. Nothing is downloaded.",
            )
            Text(
                offline?.summary() ?: "No offline map imported.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
            offlineNote?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SitrActionButton(onClick = { importOfflineMap.launch(arrayOf("*/*")) }) {
                    Text(if (offline == null) "Import map file" else "Replace map file")
                }
                if (offline != null) {
                    SitrActionButton(onClick = vm::removeOfflineMap) { Text("Remove map") }
                }
            }
            Note(
                "Use an MBTiles file (.mbtiles) with PNG or JPEG map pictures covering your area, " +
                    "copied onto the phone by USB or SD card. Build one on a computer with QGIS or " +
                    "Mobile Atlas Creator, from a map source whose terms allow offline use. Larger " +
                    "areas and higher zoom levels make bigger files.",
            )
            }
            SectionCard(LanguageText.text("settings.layer.heading")) {
            SensorLayerBlock(
                title = LanguageText.text("settings.layer.flock"),
                note = LanguageText.text("settings.layer.note"),
                state = flock,
                checked = settings.flockLayer,
                onChecked = vm::setFlockLayer,
                onUpdate = vm::updateFlockLayer,
                more = if (!flock.fullList && flock.savedAt > 0L && !flock.busy) {
                    LanguageText.text("settings.layer.more")
                } else {
                    null
                },
            ) {
                SensorAlertRow(
                    LanguageText.text("settings.layer.alert.plate"),
                    settings.flockAlert,
                    !flock.busy,
                ) { on -> vm.updateSettings { it.copy(flockAlert = on) } }
            }
            Spacer(Modifier.height(8.dp))
            SensorLayerBlock(
                title = LanguageText.text("settings.layer.other"),
                note = LanguageText.text("settings.layer.other.note"),
                state = sensors,
                checked = settings.sensorLayer,
                onChecked = vm::setSensorLayer,
                onUpdate = vm::updateSensorLayer,
            ) {
                SensorAlertRow(
                    LanguageText.text("settings.layer.alert.speed"),
                    settings.speedAlert,
                    !sensors.busy,
                ) { on -> vm.updateSettings { it.copy(speedAlert = on) } }
                SensorAlertRow(
                    LanguageText.text("settings.layer.alert.red"),
                    settings.redAlert,
                    !sensors.busy,
                ) { on -> vm.updateSettings { it.copy(redAlert = on) } }
                SensorAlertRow(
                    LanguageText.text("settings.layer.alert.gun"),
                    settings.gunshotAlert,
                    !sensors.busy,
                ) { on -> vm.updateSettings { it.copy(gunshotAlert = on) } }
                SensorAlertRow(
                    LanguageText.text("settings.layer.alert.camera"),
                    settings.cameraAlert,
                    !sensors.busy,
                ) { on -> vm.updateSettings { it.copy(cameraAlert = on) } }
            }
            if (settings.flockLayer || settings.sensorLayer) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            LanguageText.text("settings.layer.alert.group"),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(
                            LanguageText.text("settings.layer.alert.group.note"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    SitrSwitch(
                        settings.groupCameraAlerts,
                        { on -> vm.updateSettings { it.copy(groupCameraAlerts = on) } },
                    )
                }
            }
            }
            SectionCard(LanguageText.text("settings.map.display")) {
            ExposedDropdownMenuBox(
                expanded = positionMenu,
                onExpandedChange = { want ->
                    positionMenu = want
                    if (want) mapMenu = false
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                SitrDropdownField(
                    label = LanguageText.text("settings.map.position"),
                    value = LanguageText.text(settings.mapFooter.labelKey),
                    expanded = positionMenu,
                )
                ExposedDropdownMenu(positionMenu, { positionMenu = false }) {
                    MapFooter.entries.forEach { choice ->
                        val selected = choice == settings.mapFooter
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 32.dp)
                                .clickable {
                                    positionMenu = false
                                    if (choice != settings.mapFooter) {
                                        vm.updateSettings { it.copy(mapFooter = choice) }
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                LanguageText.text(choice.labelKey),
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.weight(1f),
                            )
                            if (selected) {
                                Icon(Icons.Outlined.Check, contentDescription = null)
                            }
                        }
                    }
                }
            }
            Note(
                LanguageText.text(
                    "settings.map.position.about",
                    mapOf(
                        "gps" to LanguageText.text("map.position.gps"),
                        "grid" to LanguageText.text("ui.grid"),
                        "off" to LanguageText.text("ui.off.label"),
                    ),
                ),
            )
            }
            }

            if (topic == SettingsTopic.GNSS) {
            SectionCard(LanguageText.text("settings.topic.gnss"), showTitle = false) {
            Note(LanguageText.text("ui.detects.interference.spoofing.gnss"))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.gnss.interference.check"), Modifier.weight(1f))
                SitrSwitch(
                    checked = settings.gnssMonitor && gnssReady,
                    onCheckedChange = { on ->
                        if (gnssReady) vm.updateSettings { it.copy(gnssMonitor = on) }
                    },
                    enabled = gnssReady && !gnssCal.running,
                )
            }
            Note(LanguageText.text("ui.hit.opens.popup.after"))
            if (!gnssReady) {
                Text(
                    LanguageText.text("ui.calibrate.phone.before.turning"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            }
            SectionCard(LanguageText.text("gnss.section.calibration")) {
            SitrActionButton(
                onClick = { if (gnssCal.running) vm.stopGnssCalibration() else vm.startGnssCalibration() },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (gnssCal.running) LanguageText.text("ui.stop.calibration") else LanguageText.text("ui.calibrate.phone")) }
            Note(
                LanguageText.text(
                    "ui.stand.outside.hold.still",
                    mapOf("export" to LanguageText.text("ui.export.settings")),
                ),
            )
            if (gnssCal.running) {
                Text(
                    LanguageText.text("gnss.calibrating", mapOf("n" to gnssCal.leftSec.toString())),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (gnssCal.rejection.isNotBlank()) {
                Text(
                    gnssCal.rejection,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            gnssProfile?.let { profile ->
                Text(
                    profile.summary(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Note(LanguageText.text("gnss.calibrated", mapOf("when" to profile.calibratedLabel())))
            }
            }
            SectionCard(LanguageText.text("trusted.warnings")) {
            Text(LanguageText.text("ui.sensitivity.label"), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GnssSensitivity.entries.forEach { item ->
                    SitrFilterChip(
                        selected = settings.gnssSensitivity == item,
                        onClick = { vm.updateSettings { it.copy(gnssSensitivity = item) } },
                        label = { Text(item.label()) },
                    )
                }
            }
            Note(LanguageText.text("ui.low.waits.deeper.drop"))
            Text(LanguageText.text("ui.alert.label.2"), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GnssAlertFloor.entries.forEach { item ->
                    SitrFilterChip(
                        selected = settings.gnssAlertFloor == item,
                        onClick = { vm.updateSettings { it.copy(gnssAlertFloor = item) } },
                        label = { Text(item.label()) },
                    )
                }
            }
            Note(
                LanguageText.text(
                    "ui.popup.red.line.beep",
                    mapOf("diag" to LanguageText.text("ui.diagnostics.label")),
                ),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.spoofing.checks"), Modifier.weight(1f))
                SitrSwitch(settings.gnssSpoofChecks, { on -> vm.updateSettings { it.copy(gnssSpoofChecks = on) } })
            }
            Note(LanguageText.text("ui.warns.when.gain.falls"))
            }
            WarningReachCard(
                intro = LanguageText.text("gnss.reach.note"),
                beep = settings.gnssBeep,
                onBeep = { on -> vm.updateSettings { it.copy(gnssBeep = on) } },
                voice = settings.gnssVoice,
                onVoice = { on -> vm.updateSettings { it.copy(gnssVoice = on) } },
                voiceNote = LanguageText.text("ui.says.possible.gps.interference"),
                shade = settings.gnssShade,
                onShade = { on -> vm.updateSettings { it.copy(gnssShade = on) } },
            )
            SectionCard(LanguageText.text("gnss.section.recording")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.record.raw.gnss.during"), Modifier.weight(1f))
                SitrSwitch(
                    checked = settings.gnssRawLog,
                    onCheckedChange = { on -> vm.updateSettings { it.copy(gnssRawLog = on) } },
                    enabled = gnssReady && settings.gnssMonitor && !settings.demoMode && !gnssCal.running,
                )
            }
            Note(
                LanguageText.text(
                    "ui.saves.phone.s.raw",
                    mapOf("privacy" to LanguageText.text("ui.privacy.mode")),
                ),
            )
            SitrActionButton(
                onClick = { gnssRecordings.firstOrNull()?.let { vm.shareGnssRecording(it.name) } },
                modifier = Modifier.fillMaxWidth(),
                enabled = gnssRecordings.isNotEmpty(),
            ) { Text(LanguageText.text("ui.share.last.recording")) }
            if (gnssRecordings.size > 1) {
                gnssRecordings.drop(1).forEach { recording ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            recording.label(),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { vm.shareGnssRecording(recording.name) }) { Text(LanguageText.text("ui.share.label")) }
                    }
                }
            }
            }
            SectionCard(LanguageText.text("gnss.section.receiver")) {
            Note(LanguageText.text("gnss.receiver.note"))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.full.tracking"), Modifier.weight(1f))
                SitrSwitch(settings.gnssFullTracking, { on -> vm.updateSettings { it.copy(gnssFullTracking = on) } })
            }
            Note(LanguageText.text("ui.keeps.gps.receiver.awake"))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.fading.together.check"), Modifier.weight(1f))
                SitrSwitch(settings.gnssCorrelation, { on -> vm.updateSettings { it.copy(gnssCorrelation = on) } })
            }
            Note(LanguageText.text("ui.watches.satellites.fading.same"))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.invert.gain"), Modifier.weight(1f))
                SitrSwitch(settings.gnssInvertAgc, { on -> vm.updateSettings { it.copy(gnssInvertAgc = on) } })
            }
            Note(
                LanguageText.text(
                    "ui.few.phones.report.gain",
                    mapOf("diag" to LanguageText.text("ui.diagnostics.label")),
                ),
            )
            }
            }

            if (topic == SettingsTopic.TRUSTED) {
                TrustedNetworksPage(vm, settings)
            }

            if (topic == SettingsTopic.TRACKER) {
                SectionCard(LanguageText.text("settings.topic.tracker"), showTitle = false) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(LanguageText.text("tracker.follow"), Modifier.weight(1f))
                        SitrSwitch(
                            settings.trackerFollow,
                            { on -> vm.updateSettings { it.copy(trackerFollow = on) } },
                        )
                    }
                    Note(LanguageText.text("tracker.follow.note"))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(LanguageText.text("tracker.places"), Modifier.weight(1f))
                        SitrSwitch(
                            settings.trackerPlaces,
                            { on -> vm.updateSettings { it.copy(trackerPlaces = on) } },
                        )
                    }
                    Note(LanguageText.text("tracker.places.note"))
                }
                WarningReachCard(
                    intro = LanguageText.text("trusted.reach.note"),
                    beep = settings.trackerBeep,
                    onBeep = { on -> vm.updateSettings { it.copy(trackerBeep = on) } },
                    voice = settings.trackerVoice,
                    onVoice = { on -> vm.updateSettings { it.copy(trackerVoice = on) } },
                    voiceNote = LanguageText.text("tracker.voice.note"),
                    shade = settings.trackerShade,
                    onShade = { on -> vm.updateSettings { it.copy(trackerShade = on) } },
                )
            }

            if (topic == SettingsTopic.SWARM) {
                SwarmMonitoringPage(settings, vm)
            }

            if (topic == SettingsTopic.TAK) {
            SectionCard(LanguageText.text("settings.topic.tak"), showTitle = false) {
            Note(
                LanguageText.text(
                    "ui.radios.hear.pinned.phone",
                    mapOf("privacy" to LanguageText.text("ui.privacy.mode")),
                ),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.tak.cot.feed"), Modifier.weight(1f))
                SitrSwitch(settings.takEnabled, { on -> vm.updateSettings { it.copy(takEnabled = on) } })
            }
            if (settings.takEnabled && settings.demoMode) {
                Text(
                    LanguageText.text("ui.privacy.mode.so.feed"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            }
            if (settings.takEnabled) {
                TakFeedSettings(settings, vm, state.takStatus, state.takInstallTag)
            }
            }

            if (topic == SettingsTopic.LOGGING) {
            SectionCard(LanguageText.text("settings.topic.logging"), showTitle = false) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(LanguageText.text("ui.write.detections.disk"), Modifier.weight(1f))
                SitrSwitch(settings.loggingEnabled, { on -> vm.updateSettings { it.copy(loggingEnabled = on) } })
            }
            StableCaption(
                if (settings.loggingEnabled) {
                    LanguageText.text("ui.logging.new.detections.added")
                } else {
                    LanguageText.text("ui.logging.off.scanning.still")
                },
                LanguageText.text("ui.logging.new.detections.added"),
                LanguageText.text("ui.logging.off.scanning.still"),
            )
            Text(
                LanguageText.text("ui.file.disk.one.detection"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            var rotateDrag by remember { mutableIntStateOf(settings.logRotateKb) }
            var rotateDragging by remember { mutableStateOf(false) }
            LaunchedEffect(settings.logRotateKb) {
                if (!rotateDragging) rotateDrag = settings.logRotateKb
            }
            Text("Rotate at $rotateDrag KB")
            SitrSlider(
                value = rotateDrag.toFloat(),
                onValueChange = {
                    rotateDragging = true
                    rotateDrag = it.toInt().coerceIn(128, 4096)
                },
                onValueChangeFinished = {
                    vm.updateSettings { s -> s.copy(logRotateKb = rotateDrag) }
                    rotateDragging = false
                },
                valueRange = 128f..4096f,
            )
            Text(
                LanguageText.text("ui.when.log.file.reaches"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            var staleDrag by remember { mutableIntStateOf(settings.staleSec) }
            var staleDragging by remember { mutableStateOf(false) }
            LaunchedEffect(settings.staleSec) {
                if (!staleDragging) staleDrag = settings.staleSec
            }
            Text(LanguageText.text("settings.stale", mapOf("n" to staleDrag.toString())))
            SitrSlider(
                value = staleDrag.toFloat(),
                onValueChange = {
                    staleDragging = true
                    staleDrag = it.toInt().coerceIn(15, 180)
                },
                onValueChangeFinished = {
                    vm.updateSettings { s -> s.copy(staleSec = staleDrag) }
                    staleDragging = false
                },
                valueRange = 15f..180f,
            )
            Text(
                LanguageText.text("ui.radio.marked.gone.live"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            StickyHeight("log-stats") {
                Text(
                    LanguageText.text(
                        "reports.log",
                        mapOf(
                            "n" to state.logLines.toString(),
                            "kb" to (vm.logBytes() / 1024).toString(),
                        ),
                    ) + ". " + LanguageText.text("ui.share.save.reset.clear"),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            }
            }

            if (topic == SettingsTopic.SIGNATURES) {
            SectionCard(LanguageText.text("settings.topic.signatures"), showTitle = false) {
            Text(
                LanguageText.text("ui.export.shares.catalog.including"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SitrActionButton(
                onClick = vm::startSignatureShare,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(LanguageText.text("ui.export.signatures")) }
            SitrActionButton(
                onClick = { saveSignatures.launch(vm.suggestedSignaturesName()) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(LanguageText.text("ui.save.signatures.sd.card")) }
            SitrActionButton(
                onClick = {
                    importSignatures.launch(arrayOf("application/json", "text/plain", "*/*"))
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(LanguageText.text("ui.import.signatures")) }

            SitrActionButton(
                onClick = { confirmRestore = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(LanguageText.text("ui.restore.default.signatures.presets"))
            }
            }
            }

            if (topic == SettingsTopic.LANGUAGE) {
                LanguagePage(
                    state = language,
                    onChoose = vm::chooseLanguage,
                    onImport = { importLanguage.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    onExport = vm::startLanguageTemplateShare,
                    onRemove = vm::removeLanguagePack,
                )
            }
            if (topic == SettingsTopic.DELETE) {
                DeleteDataPage(vm)
            }
            if (topic == SettingsTopic.ACTIVATION) {
                ActivationPage(vm, settings)
            }
            if (topic == SettingsTopic.BACKUP) {
            SectionCard(LanguageText.text("settings.topic.backup"), showTitle = false) {
            Text(
                (LanguageText.text("ui.saves.switches.filters.presets") + " ") +
                    (LanguageText.text("ui.catalog.signatures.import.replaces") + " ") +
                    LanguageText.text("ui.fieldwatch.asks.before.file"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SitrActionButton(
                onClick = vm::startSettingsShare,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(LanguageText.text("ui.export.settings")) }
            SitrActionButton(
                onClick = { saveSettings.launch(vm.suggestedSettingsName()) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(LanguageText.text("ui.save.settings.sd.card")) }
            SitrActionButton(
                onClick = {
                    importSettings.launch(arrayOf("application/json", "text/plain", "*/*"))
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(LanguageText.text("ui.import.settings")) }
            }
            }

            if (topic == null) {
            SitrActionButton(
                onClick = onShowLiveTour,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(LanguageText.text("ui.show.live.tour")) }
            Text(
                LanguageText.text("ui.shows.live.tour.again"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SitrActionButton(
                onClick = onScanStatus,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(LanguageText.text("ui.diagnostics.label")) }
            Text(
                LanguageText.text("ui.shows.whether.scanning.running"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "This app works offline. New versions are installed from an SITR APK file.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text(
                "Signals in the Room ${com.redonecollective.sitr.BuildConfig.VERSION_NAME}  ·  Catalog ${state.catalogVersion}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val footerLifecycle = LocalLifecycleOwner.current
            var ipv4 by remember { mutableStateOf(localIpv4Addresses()) }
            DisposableEffect(footerLifecycle) {
                val obs = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) ipv4 = localIpv4Addresses()
                }
                footerLifecycle.lifecycle.addObserver(obs)
                onDispose { footerLifecycle.lifecycle.removeObserver(obs) }
            }
            Text(
                if (ipv4.isEmpty()) {
                    LanguageText.text("ui.phone.s.ipv4.none")
                } else {
                    "This phone’s IPv4  ·  ${ipv4.joinToString("  ·  ")}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
            CreditFooter()
            }
        }
    }
    pendingSettingsImport?.let { pending ->
        AlertDialog(
            onDismissRequest = vm::dismissPendingSettingsImport,
            title = { Text(LanguageText.text("ui.import.settings.2")) },
            text = { Text(pending.message) },
            confirmButton = {
                TextButton(onClick = vm::confirmPendingSettingsImport) { Text(LanguageText.text("language.import.action")) }
            },
            dismissButton = {
                TextButton(onClick = vm::dismissPendingSettingsImport) { Text(LanguageText.text("language.cancel")) }
            },
        )
    }
    if (confirmClearMaps) {
        AlertDialog(
            onDismissRequest = { confirmClearMaps = false },
            title = { Text(LanguageText.text("settings.map.clear")) },
            text = { Text(LanguageText.text("settings.map.clear.body")) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearMaps = false
                        vm.clearSavedMaps()
                    },
                ) { Text(LanguageText.text("settings.map.clear")) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearMaps = false }) {
                    Text(LanguageText.text("language.cancel"))
                }
            },
        )
    }
    if (flock.confirm) {
        AlertDialog(
            onDismissRequest = vm::dismissFlockDownload,
            title = { Text(LanguageText.text("settings.layer.download.title")) },
            text = { Text(LanguageText.text("settings.layer.download.body")) },
            confirmButton = {
                TextButton(onClick = {
                    vm.dismissFlockDownload()
                    importFlockList.launch(arrayOf("*/*"))
                }) {
                    Text(LanguageText.text("settings.layer.download.action"))
                }
            },
            dismissButton = {
                TextButton(onClick = vm::dismissFlockDownload) {
                    Text(LanguageText.text("language.cancel"))
                }
            },
        )
    }
    if (sensors.confirm) {
        AlertDialog(
            onDismissRequest = vm::dismissSensorDownload,
            title = { Text(LanguageText.text("settings.layer.other.download.title")) },
            text = { Text(LanguageText.text("settings.layer.other.download.body")) },
            confirmButton = {
                TextButton(onClick = {
                    vm.dismissSensorDownload()
                    importOtherList.launch(arrayOf("*/*"))
                }) {
                    Text(LanguageText.text("settings.layer.download.action"))
                }
            },
            dismissButton = {
                TextButton(onClick = vm::dismissSensorDownload) {
                    Text(LanguageText.text("language.cancel"))
                }
            },
        )
    }
    if (confirmRestore) {
        AlertDialog(
            onDismissRequest = { confirmRestore = false },
            title = { Text(LanguageText.text("ui.restore.defaults")) },
            text = {
                Text(
                    (LanguageText.text("ui.replaces.stock.catalog.colors") + " ") +
                        (LanguageText.text("ui.signatures.filters.added.deleted") + " ") +
                        LanguageText.text("ui.cannot.undone"),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRestore = false
                        vm.restoreDefaults()
                    },
                ) { Text(LanguageText.text("ui.restore.label")) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRestore = false }) { Text(LanguageText.text("language.cancel")) }
            },
        )
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun SwarmMonitoringPage(settings: AppSettings, vm: SitrViewModel) {
    val on = settings.remoteIdSwarm
    SectionCard(LanguageText.text("settings.topic.swarm"), showTitle = false) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(LanguageText.text("ui.swarm.warn"), Modifier.weight(1f))
            SitrSwitch(on, vm::setRemoteIdSwarm)
        }
        Note(LanguageText.text("ui.swarm.note"))
    }
    SectionCard(LanguageText.text("ui.swarm.trigger")) {
        Column(Modifier.alpha(if (on) 1f else 0.38f)) {
            SwarmSlider(
                label = { n -> LanguageText.text("ui.swarm.min", mapOf("n" to n.toString())) },
                value = settings.swarmMinIds,
                enabled = on,
                range = RemoteIdSwarm.MIN_IDS_LO..RemoteIdSwarm.MIN_IDS_HI,
                step = 1,
            ) { next -> vm.updateSettings { it.copy(swarmMinIds = next) } }
            SwarmSlider(
                label = { s -> LanguageText.text("ui.swarm.window", mapOf("s" to s.toString())) },
                value = settings.swarmWindowSec,
                enabled = on,
                range = RemoteIdSwarm.WINDOW_LO..RemoteIdSwarm.WINDOW_HI,
                step = RemoteIdSwarm.WINDOW_STEP,
            ) { next -> vm.updateSettings { it.copy(swarmWindowSec = next) } }
            SwarmSlider(
                label = { min -> LanguageText.text("ui.swarm.quiet", mapOf("min" to min.toString())) },
                value = settings.swarmQuietMin,
                enabled = on,
                range = RemoteIdSwarm.QUIET_LO..RemoteIdSwarm.QUIET_HI,
                step = 1,
            ) { next -> vm.updateSettings { it.copy(swarmQuietMin = next) } }
            Note(LanguageText.text("ui.swarm.help"))
            TextButton(
                onClick = {
                    vm.updateSettings {
                        it.copy(
                            swarmMinIds = RemoteIdSwarm.DEFAULT_MIN_IDS,
                            swarmWindowSec = RemoteIdSwarm.DEFAULT_WINDOW_SEC,
                            swarmQuietMin = RemoteIdSwarm.DEFAULT_QUIET_MIN,
                        )
                    }
                },
                enabled = on,
            ) { Text(LanguageText.text("ui.swarm.reset")) }
        }
    }
    val tagged = settings.tagLocation
    val armed = settings.droneNearM > 0
    val selected = if (armed) settings.droneNearM else settings.droneNearPick
    SectionCard(LanguageText.text("ui.near.row"), showTitle = false) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(LanguageText.text("ui.near.row"), Modifier.weight(1f))
            SitrSwitch(
                checked = armed,
                onCheckedChange = { next -> vm.updateSettings { DroneNear.armed(it, next) } },
                enabled = tagged,
            )
        }
        Note(LanguageText.text("ui.near.lead"))
        Column(Modifier.alpha(if (armed && tagged) 1f else 0.38f)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DroneNear.DISTANCES.sorted().forEach { meters ->
                    SitrFilterChip(
                        selected = selected == meters,
                        onClick = { vm.updateSettings { DroneNear.pick(it, meters) } },
                        enabled = tagged && armed,
                        label = { Text(DroneNear.settingLabel(meters)) },
                    )
                }
            }
        }
        Note(LanguageText.text("ui.near.note"))
        if (!tagged) Note(LanguageText.text("ui.near.tag"))
    }
    SectionCard(LanguageText.text("ui.rid.emergency.row"), showTitle = false) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(LanguageText.text("ui.rid.emergency.row"), Modifier.weight(1f))
            SitrSwitch(settings.remoteIdEmergency, vm::setRemoteIdEmergency)
        }
        Note(LanguageText.text("ui.rid.emergency.note"))
    }
    WarningReachCard(
        intro = LanguageText.text("trusted.reach.note"),
        beep = settings.swarmBeep,
        onBeep = { next -> vm.updateSettings { it.copy(swarmBeep = next) } },
        voice = settings.swarmVoice,
        onVoice = { next -> vm.updateSettings { it.copy(swarmVoice = next) } },
        voiceNote = LanguageText.text("ui.swarm.voice"),
        shade = settings.swarmShade,
        onShade = { next -> vm.updateSettings { it.copy(swarmShade = next) } },
    )
}

@Composable
private fun SwarmSlider(
    label: (Int) -> String,
    value: Int,
    enabled: Boolean,
    range: IntRange,
    step: Int,
    onChange: (Int) -> Unit,
) {
    var drag by remember { mutableIntStateOf(value) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(value) {
        if (!dragging) drag = value
    }
    val stops = ((range.last - range.first) / step) - 1
    Text(label(drag), modifier = Modifier.padding(top = 8.dp))
    SitrSlider(
        value = drag.toFloat(),
        onValueChange = {
            dragging = true
            val raw = it.roundToInt().coerceIn(range.first, range.last)
            val snapped = range.first + ((raw - range.first + step / 2) / step) * step
            drag = snapped.coerceIn(range.first, range.last)
        },
        onValueChangeFinished = {
            onChange(drag)
            dragging = false
        },
        enabled = enabled,
        valueRange = range.first.toFloat()..range.last.toFloat(),
        steps = stops.coerceAtLeast(0),
    )
}

@Composable
private fun SensorLayerBlock(
    title: String,
    note: String,
    state: FlockLayerUi,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
    onUpdate: () -> Unit,
    more: String? = null,
    alerts: @Composable () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text(
                note,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val status = when {
                state.busy && state.processing -> LanguageText.text("settings.layer.processing")
                state.busy -> LanguageText.text(
                    "settings.layer.downloading",
                    mapOf("n" to state.percent.coerceIn(0, 99).toString()),
                )
                state.savedAt > 0L -> {
                    val date = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
                        .format(java.util.Date(state.savedAt))
                    LanguageText.text("settings.layer.saved", mapOf("date" to date))
                }
                else -> null
            }
            if (status != null) {
                Text(
                    status,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (more != null) {
                Text(
                    more,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val notice = state.noticeKey
            if (notice != null) {
                val line = if (state.noticeCode.isEmpty()) {
                    LanguageText.text(notice)
                } else {
                    LanguageText.text(notice, mapOf("code" to state.noticeCode))
                }
                Text(
                    line,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.noticeKeep) {
                    Text(
                        LanguageText.text("settings.layer.failed.unchanged"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        SitrSwitch(checked, onChecked, enabled = !state.busy)
    }
    if (checked && state.savedAt > 0L) {
        SitrActionButton(onClick = onUpdate, enabled = !state.busy) {
            Text(LanguageText.text("settings.layer.update"))
        }
    }
    if (checked) {
        Text(
            LanguageText.text("settings.layer.alerts"),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(top = 4.dp),
        )
        alerts()
    }
}

@Composable
private fun SensorAlertRow(
    label: String,
    on: Boolean,
    enabled: Boolean,
    set: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.labelLarge,
        )
        SitrSwitch(on, set, enabled = enabled)
    }
}

private enum class SettingsTopic(val titleKey: String) {
    APPEARANCE("settings.topic.appearance"),
    SCANNING("settings.topic.scanning"),
    WATCHLIST("settings.topic.alerts"),
    LOCATION("settings.topic.location.maps"),
    GNSS("settings.topic.gnss"),
    CELL("settings.topic.cell"),
    TRUSTED("settings.topic.trusted"),
    TRACKER("settings.topic.tracker"),
    SWARM("settings.topic.swarm"),
    TAK("settings.topic.tak"),
    LOGGING("settings.topic.logging"),
    SIGNATURES("settings.topic.signatures"),
    LANGUAGE("settings.topic.language"),
    BACKUP("settings.topic.backup"),
    ACTIVATION("settings.topic.activation"),
    DELETE("settings.topic.delete"),
    ;

    fun title(): String = LanguageText.text(titleKey)
}

@Composable
private fun SettingsTopicList(
    settings: AppSettings,
    catalogVersion: Int,
    takInstallTag: String,
    gnssReady: Boolean,
    languageName: String,
    namedRadioCount: Int,
    onNamedRadios: () -> Unit,
    onOpen: (SettingsTopic) -> Unit,
    activationSummary: String = "",
) {
    val scanLabel = when (settings.intensity) {
        ScanIntensity.SAVER -> LanguageText.text("ui.battery.saver")
        ScanIntensity.BALANCED -> LanguageText.text("ui.balanced.label")
        ScanIntensity.PERFORMANCE -> LanguageText.text("ui.high.performance")
    }
    fun onOff(on: Boolean) = if (on) LanguageText.text("ui.on.label") else LanguageText.text("ui.off.label")
    val rows: List<Pair<SettingsTopic, String>> = listOf(
        SettingsTopic.APPEARANCE to "${LanguageText.text("ui.night.mode")} ${onOff(settings.nightMode)} · ${LanguageText.text("ui.privacy.label")} ${onOff(settings.demoMode)}",
        SettingsTopic.SCANNING to "${settings.receiver.shortLabel()} · $scanLabel · ${LanguageText.text("ui.battery.protection")} ${onOff(settings.batteryFloor)}",
        SettingsTopic.WATCHLIST to onOff(settings.alertsEnabled),
        SettingsTopic.LOCATION to "GPS ${onOff(settings.tagLocation)} · ${LanguageText.text("ui.places.label")} ${onOff(settings.placeWatch)}",
        SettingsTopic.GNSS to when {
            !gnssReady -> LanguageText.text("ui.needs.calibration")
            settings.gnssMonitor -> LanguageText.text("ui.on.label")
            else -> LanguageText.text("ui.off.label")
        },
        SettingsTopic.CELL to if (settings.cellWatch) {
            LanguageText.text("ui.on.label")
        } else {
            LanguageText.text("ui.off.label")
        },
        SettingsTopic.TRUSTED to if (settings.trustedWatch) {
            LanguageText.text("ui.on.label")
        } else {
            LanguageText.text("ui.off.label")
        },
        SettingsTopic.TRACKER to if (settings.trackerFollow || settings.trackerPlaces) {
            LanguageText.text("ui.on.label")
        } else {
            LanguageText.text("ui.off.label")
        },
        SettingsTopic.SWARM to if (
            settings.remoteIdSwarm || settings.droneNearM > 0 || settings.remoteIdEmergency
        ) {
            LanguageText.text("ui.on.label")
        } else {
            LanguageText.text("ui.off.label")
        },
        SettingsTopic.TAK to when {
            settings.takEnabled && settings.demoMode -> LanguageText.text("ui.paused.label")
            settings.takEnabled -> "${LanguageText.text("ui.on.label")} · ${TakInstall.callsign(settings.takCallsign, takInstallTag)}"
            else -> LanguageText.text("ui.off.label")
        },
        SettingsTopic.LOGGING to if (settings.loggingEnabled) LanguageText.text("ui.on.label") else LanguageText.text("ui.off.label"),
        SettingsTopic.SIGNATURES to "Catalog $catalogVersion",
        SettingsTopic.BACKUP to LanguageText.text("ui.export.import"),
        SettingsTopic.ACTIVATION to activationSummary,
        SettingsTopic.DELETE to "Clear cache \u00b7 reset the app",
    )
    rows.forEach { (item, value) ->
        SettingsTopicRow(item.title(), value) { onOpen(item) }
        if (item == SettingsTopic.WATCHLIST) {
            SettingsTopicRow(
                LanguageText.text("settings.named.radios"),
                namedRadiosValue(namedRadioCount),
                onNamedRadios,
            )
        }
    }
}

@Composable
private fun namedRadiosValue(count: Int): String = when (count) {
    0 -> LanguageText.text("display.none")
    1 -> LanguageText.text("ui.1.radio")
    else -> "$count radios"
}

@Composable
private fun spokenNamesValue(settings: AppSettings): String {
    val count = settings.spokenNames.size
    return buildString {
        append(
            when (count) {
                0 -> LanguageText.text("display.none")
                1 -> LanguageText.text("spoken.one")
                else -> LanguageText.text("spoken.count", mapOf("n" to count.toString()))
            },
        )
        if (count > 0 && settings.alertVoiceWhat == AlertVoiceWhat.CLASS) {
            append(" · ")
            append(LanguageText.text("spoken.held"))
        }
    }
}

@Composable
private fun SettingsTopicRow(title: String, value: String, onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    value,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CreditFooter() {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            LanguageText.text("ui.copyright.c.2026.off"),
            style = MaterialTheme.typography.labelSmall,
            color = muted,
        )
        Text(
            "redonecollective.com",
            style = MaterialTheme.typography.labelSmall,
            color = muted,
        )
    }
}

@Composable
private fun SocialChip(
    icon: Int,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(99.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = tint)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TakFeedSettings(
    settings: AppSettings,
    vm: SitrViewModel,
    status: TakFeedStatus,
    installTag: String,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var hostText by remember { mutableStateOf(settings.takHost) }
    var portText by remember { mutableStateOf(settings.takPort.toString()) }
    LaunchedEffect(settings.takHost) { hostText = settings.takHost }
    LaunchedEffect(settings.takPort) { portText = settings.takPort.toString() }
    val preset = TakPublish.udpPreset(settings.takHost, settings.takPort)
    val phoneName = TakInstall.callsign(settings.takCallsign, installTag)
    var callsignText by remember { mutableStateOf(settings.takCallsign) }
    LaunchedEffect(settings.takCallsign) { callsignText = settings.takCallsign }
    SectionCard(LanguageText.text("ui.phone.label")) {
    SitrOutlinedField(
        value = callsignText,
        onValueChange = { value ->
            val next = TakInstall.storedCallsign(value)
            callsignText = next
            vm.updateSettings { it.copy(takCallsign = next) }
        },
        label = LanguageText.text("ui.tak.callsign"),
        placeholder = phoneName,
        supportingText = LanguageText.text("ui.tak.callsign.note", mapOf("name" to phoneName)),
        enabled = !settings.demoMode,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(LanguageText.text("ui.tak.tag") + "  " + installTag, Modifier.weight(1f))
        TextButton(
            onClick = vm::regenerateTakTag,
            enabled = !settings.demoMode && installTag.isNotEmpty(),
        ) { Text(LanguageText.text("ui.new.tag")) }
    }
    Note(LanguageText.text("ui.each.phone.has.its"))
    }
    SectionCard(LanguageText.text("ui.destination.label")) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SitrFilterChip(
            selected = preset == TakUdpPreset.THIS_PHONE,
            onClick = {
                val (host, port) = TakPublish.applyPreset(TakUdpPreset.THIS_PHONE)
                vm.updateSettings { it.copy(takHost = host, takPort = port) }
            },
            enabled = !settings.demoMode,
            label = { Text(LanguageText.text("ui.phone.label")) },
        )
        SitrFilterChip(
            selected = preset == TakUdpPreset.LAN_MULTICAST,
            onClick = {
                val (host, port) = TakPublish.applyPreset(TakUdpPreset.LAN_MULTICAST)
                vm.updateSettings { it.copy(takHost = host, takPort = port) }
            },
            enabled = !settings.demoMode,
            label = { Text(LanguageText.text("ui.lan.multicast")) },
        )
        SitrFilterChip(
            selected = preset == TakUdpPreset.CUSTOM,
            onClick = {
                if (preset != TakUdpPreset.CUSTOM) {
                    val (host, port) = TakPublish.applyPreset(TakUdpPreset.CUSTOM)
                    vm.updateSettings { it.copy(takHost = host, takPort = port) }
                }
            },
            enabled = !settings.demoMode,
            label = { Text(LanguageText.text("ui.custom.label")) },
        )
    }
    Note(
        LanguageText.text(
            "ui.custom.one.address.udp",
            mapOf(
                "loop" to TakDefaults.LOOPBACK,
                "port" to TakDefaults.PORT.toString(),
                "multi" to TakDefaults.SA_HOST,
                "mport" to TakDefaults.SA_PORT.toString(),
            ),
        ),
    )
    SitrOutlinedField(
        value = hostText,
        onValueChange = { value ->
            hostText = value
            val trimmed = value.trim()
            if (trimmed.isNotEmpty()) {
                vm.updateSettings { it.copy(takHost = trimmed) }
            }
        },
        label = LanguageText.text("ui.host.label"),
        placeholder = TakDefaults.HOST,
        enabled = !settings.demoMode,
    )
    SitrOutlinedField(
        value = portText,
        onValueChange = { value ->
            val filtered = value.filter { it.isDigit() }.take(5)
            portText = filtered
            filtered.toIntOrNull()?.let { n ->
                if (n in 1..65_535) {
                    vm.updateSettings { it.copy(takPort = n) }
                }
            }
        },
        label = LanguageText.text("ui.port.label"),
        placeholder = TakDefaults.PORT.toString(),
        supportingText = LanguageText.text(
            "ui.tak.port.note",
            mapOf(
                "port" to TakDefaults.PORT.toString(),
                "mport" to TakDefaults.SA_PORT.toString(),
            ),
        ),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        enabled = !settings.demoMode,
    )
    Text(takStatusLine(status), style = MaterialTheme.typography.bodySmall, color = muted)
    }
    SectionCard(LanguageText.text("ui.what.send")) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SitrFilterChip(
            selected = settings.takAttention,
            onClick = { vm.updateSettings { it.copy(takAttention = !it.takAttention) } },
            enabled = !settings.demoMode,
            label = { Text(LanguageText.text("chrome.extra.attention")) },
        )
        SitrFilterChip(
            selected = settings.takPayloadFix,
            onClick = { vm.updateSettings { it.copy(takPayloadFix = !it.takPayloadFix) } },
            enabled = !settings.demoMode,
            label = { Text(LanguageText.text("ui.payload.location")) },
        )
        SitrFilterChip(
            selected = settings.takWatchlist,
            onClick = { vm.updateSettings { it.copy(takWatchlist = !it.takWatchlist) } },
            enabled = !settings.demoMode,
            label = { Text(LanguageText.text("settings.topic.watchlist")) },
        )
        SitrFilterChip(
            selected = settings.takAllSignatures,
            onClick = { vm.updateSettings { it.copy(takAllSignatures = !it.takAllSignatures) } },
            enabled = !settings.demoMode,
            label = { Text(LanguageText.text("ui.all.signatures")) },
        )
    }
    Note(
        LanguageText.text(
            "ui.turn.any.combination.extra",
            mapOf("gps" to LanguageText.text("ui.tag.detections.gps")),
        ),
    )
    Note(LanguageText.text("ui.remote.id.aircraft.use"))
    }
    SectionCard(LanguageText.text("ui.how.long.spot.stays"), showTitle = false) {
    Text(LanguageText.text("ui.how.long.spot.stays"), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TakGnssHold.entries.forEach { item ->
            SitrFilterChip(
                selected = settings.takRadioHold == item,
                onClick = { vm.updateSettings { it.copy(takRadioHold = item) } },
                enabled = !settings.demoMode,
                label = { Text(item.label()) },
            )
        }
    }
    Note(LanguageText.text("ui.after.radio.leaves.spot"))
    }
    SectionCard(LanguageText.text("ui.gnss.warnings")) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TakGnssSend.entries.forEach { item ->
            SitrFilterChip(
                selected = settings.takGnss == item,
                onClick = { vm.updateSettings { it.copy(takGnss = item) } },
                enabled = !settings.demoMode,
                label = { Text(item.label()) },
            )
        }
    }
    Note(
        LanguageText.text(
            "ui.mark.map.where.phone",
            mapOf("level" to LanguageText.text("ui.alert.label.2")),
        ),
    )
    Text(LanguageText.text("ui.how.long.mark.stays"), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TakGnssHold.entries.forEach { item ->
            SitrFilterChip(
                selected = settings.takGnssHold == item,
                onClick = { vm.updateSettings { it.copy(takGnssHold = item) } },
                enabled = !settings.demoMode && settings.takGnss != TakGnssSend.OFF,
                label = { Text(item.label()) },
            )
        }
    }
    Note(LanguageText.text("ui.time.starts.last.update"))
    }
    val trustedOn = settings.trustedWatch && !settings.demoMode
    SectionCard(LanguageText.text("trusted.tak")) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(LanguageText.text("trusted.tak"), Modifier.weight(1f))
        SitrSwitch(
            settings.trustedTak,
            { on -> vm.updateSettings { it.copy(trustedTak = on) } },
            enabled = trustedOn,
        )
    }
    Note(LanguageText.text("ui.tak.trusted.note"))
    Text(LanguageText.text("trusted.stale"), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TakGnssHold.entries.forEach { item ->
            SitrFilterChip(
                selected = settings.trustedTakHold == item,
                onClick = { vm.updateSettings { it.copy(trustedTakHold = item) } },
                enabled = trustedOn,
                label = { Text(item.label()) },
            )
        }
    }
    Note(
        LanguageText.text(
            "ui.tak.trusted.hold",
            mapOf("pin" to LanguageText.text("trusted.tak")),
        ),
    )
    }
    SectionCard(LanguageText.text("ui.floods.label")) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TakFloodSend.entries.forEach { item ->
            SitrFilterChip(
                selected = settings.takFlood == item,
                onClick = { vm.updateSettings { it.copy(takFlood = item) } },
                enabled = !settings.demoMode,
                label = { Text(item.label()) },
            )
        }
    }
    Note(LanguageText.text("ui.adds.note.phone.s"))
    }
}

private fun takStatusLine(status: TakFeedStatus): String {
    if (status.paused) return LanguageText.text("ui.feed.status.paused.privacy")
    if (status.error != null) {
        val whenAt = takStatusWhen(status.at)
        return LanguageText.text("ui.feed.status") + "  ·  error: ${status.error}" +
            if (whenAt.isNotEmpty()) "  ·  $whenAt" else ""
    }
    if (status.at <= 0L) {
        return LanguageText.text("ui.feed.status.no.send")
    }
    val bits = ArrayList<String>(5)
    bits += LanguageText.text("ui.feed.on", mapOf("n" to status.onFeed.toString()))
    bits += LanguageText.text("ui.feed.sent", mapOf("n" to status.sent.toString()))
    if (status.gone > 0) {
        bits += LanguageText.text("ui.n.gone", mapOf("n" to status.gone.toString()))
    }
    if (status.dest.isNotBlank()) bits += status.dest
    val whenAt = takStatusWhen(status.at)
    if (whenAt.isNotEmpty()) bits += whenAt
    val head = LanguageText.text("ui.feed.status") + "  ·  ${bits.joinToString("  ·  ")}"
    return if (status.detail.isNotBlank() && status.sent == 0 && status.gone == 0) {
        "$head  ·  ${status.detail}"
    } else {
        head
    }
}

private fun takStatusWhen(at: Long): String {
    if (at <= 0L) return ""
    return java.time.Instant.ofEpochMilli(at)
        .atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))
}

private fun localIpv4Addresses(): List<String> {
    val found = LinkedHashSet<String>()
    val nifs = runCatching {
        java.util.Collections.list(NetworkInterface.getNetworkInterfaces())
    }.getOrDefault(emptyList())
    for (nif in nifs) {
        if (!nif.isUp || nif.isLoopback) continue
        for (addr in java.util.Collections.list(nif.inetAddresses)) {
            if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                addr.hostAddress?.let { found += it }
            }
        }
    }
    return found.toList()
}

internal fun isIgnoringBatteryOptimizations(context: Context): Boolean =
    context.getSystemService(PowerManager::class.java)
        ?.isIgnoringBatteryOptimizations(context.packageName) == true

internal fun isBackgroundUsageAllowed(context: Context): Boolean =
    context.getSystemService(ActivityManager::class.java)?.isBackgroundRestricted != true

private enum class BatteryAndroidGate { BACKGROUND, UNRESTRICTED }

/**
 * Signals in the Room’s per-app Battery page. Samsung keeps Allow background usage and
 * Unrestricted on this same screen. [highlightBackground] asks Settings to
 * focus the background-usage switch when the OEM supports it.
 */
private fun openAppBatteryPage(context: Context, highlightBackground: Boolean) {
    val pkgUri = Uri.fromParts("package", context.packageName, null)
    val attempts = listOf(
        Intent("android.settings.VIEW_ADVANCED_POWER_USAGE_DETAIL").apply {
            data = pkgUri
            addCategory(Intent.CATEGORY_DEFAULT)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra("request_ignore_background_restriction", highlightBackground)
            if (!highlightBackground) {
                putExtra(":settings:fragment_args_key", "unrestricted_pref")
            }
        },
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = pkgUri
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        },
    )
    for (intent in attempts) {
        if (intent.resolveActivity(context.packageManager) == null) continue
        if (runCatching { context.startActivity(intent) }.isSuccess) return
    }
}

private fun openUrl(context: android.content.Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
}

/** Settings → Activation: yearly subscription for the external receivers. */
@Composable
private fun ActivationPage(vm: SitrViewModel, settings: AppSettings) {
    LaunchedEffect(Unit) { vm.refreshActivation() }
    val status by vm.activation.collectAsStateWithLifecycle()
    val busy by vm.activationBusy.collectAsStateWithLifecycle()
    val message by vm.activationMessage.collectAsStateWithLifecycle()
    var typed by rememberSaveable { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    val scan = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let(vm::enterActivationCode)
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    SectionCard("Status", showTitle = true) {
        Text(
            Activation.describe(status, vm::activationDayText),
            style = MaterialTheme.typography.bodyMedium,
            color = if (status.unlocked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.secondary,
        )
        Text(
            "A subscription unlocks the external receivers (the SDRs and the SITR RX-1). Phone scanning, " +
                "Network Check, reports and your data stay free. Each code covers this one phone for a year.",
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
    }
    SectionCard("This phone's device code", showTitle = true) {
        Text(vm.deviceCode, style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Monospace)
        Text(
            "Add this code to your account at redonecollective.com once. It stays the same unless the phone is reset.",
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
        SitrActionButton(
            onClick = { clipboard.setText(AnnotatedString(vm.deviceCode)) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Copy device code") }
    }
    SectionCard("Check in", showTitle = true) {
        Text(
            "Once a year, get this year's code. Online: connect to the internet for a moment and tap Check in. " +
                "Offline: sign in on your account page from any computer and scan the QR code shown there.",
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Check in automatically when online", Modifier.weight(1f))
            SitrSwitch(settings.activationAutoCheckIn, vm::setAutoCheckIn)
        }
        Text(
            "Weekly while active and daily in the last 30 days, only when the phone already has internet. " +
                "Sends only the device code and app version. Renewal reminders appear as notifications at 30, 7 and 1 days." +
                if (settings.activationLastCheckMs > 0L) {
                    " Last check-in: " + java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.US).format(java.util.Date(settings.activationLastCheckMs)) + "."
                } else {
                    ""
                },
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
        SitrActionButton(
            onClick = vm::checkInOnline,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (busy) "Checking in\u2026" else "Check in online") }
        SitrActionButton(
            onClick = {
                scan.launch(
                    ScanOptions()
                        .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                        .setPrompt("Scan the activation QR code from your account page")
                        .setBeepEnabled(false)
                        .setOrientationLocked(false),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Scan QR code") }
        OutlinedTextField(
            value = typed,
            onValueChange = { typed = it },
            label = { Text("Or paste the code (starts with SITR1)") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
        )
        SitrActionButton(
            onClick = { vm.enterActivationCode(typed) },
            enabled = typed.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Activate") }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary) }
    }
}

/** Settings → Delete data. Clear the cache, or wipe everything back to a fresh install. */
@Composable
private fun DeleteDataPage(vm: SitrViewModel) {
    var cacheNote by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    SectionCard("Clear cache", showTitle = true) {
        Text(
            "Deletes temporary files: shared PDFs, exports waiting to be sent, and old map pictures. " +
                "Sessions, settings, signatures and imported maps stay.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SitrActionButton(
            onClick = { vm.clearCache { ok -> cacheNote = if (ok) "Cache cleared." else "Some files could not be deleted." } },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Clear cache") }
        cacheNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary) }
    }
    SectionCard("Delete all data and reset", showTitle = true) {
        Text(
            "Returns the app to a fresh install. Deletes every session and report, logs, learned cells and " +
                "places, trusted networks, your signature changes, the offline map, camera lists and all " +
                "settings. The disclaimer is shown again. This cannot be undone. Save anything you need first " +
                "(Reports, or Settings \u2192 Settings backup).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SitrActionButton(
            onClick = { typed = ""; confirmReset = true },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Delete all data and reset", color = MaterialTheme.colorScheme.error) }
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Delete all data?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Everything on this phone from Signals in the Room is erased and the app closes. Type DELETE to confirm.")
                    OutlinedTextField(value = typed, onValueChange = { typed = it }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmReset = false
                        vm.resetApp()
                    },
                    enabled = typed.trim().equals("DELETE", ignoreCase = false),
                ) { Text("Delete everything", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) { Text(LanguageText.text("language.cancel")) }
            },
        )
    }
}

