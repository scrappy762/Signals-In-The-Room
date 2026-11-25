package com.redonecollective.sitr.ui.screen

import com.redonecollective.sitr.domain.LanguageText

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.redonecollective.sitr.BuildConfig
import com.redonecollective.sitr.SitrApp
import com.redonecollective.sitr.radio.WifiRadio
import com.redonecollective.sitr.domain.BatteryFloor
import com.redonecollective.sitr.domain.CellWatch
import com.redonecollective.sitr.domain.DroneNear
import com.redonecollective.sitr.domain.GnssCalibration
import com.redonecollective.sitr.domain.ScanPhoneFacts
import com.redonecollective.sitr.domain.ScanStatus
import com.redonecollective.sitr.domain.TakDiagFacts
import com.redonecollective.sitr.domain.TakPublish
import com.redonecollective.sitr.ui.SitrUi
import com.redonecollective.sitr.ui.NestedTabInsets
import com.redonecollective.sitr.ui.NestedTopBar
import com.redonecollective.sitr.ui.component.SitrActionButton
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanStatusScreen(
    state: SitrUi,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            now = System.currentTimeMillis()
        }
    }
    val app = context.applicationContext as SitrApp
    val gnss by app.gnss.reading.collectAsStateWithLifecycle()
    val cell by app.cells.reading.collectAsStateWithLifecycle()
    val battery by app.batteryFloor.collectAsStateWithLifecycle()
    val gnssProfile by app.gnssProfile.profile.collectAsStateWithLifecycle()
    val nearLine = DroneNear.diag(state.settings.droneNearM, app.gpsAccFix(now), now)
    val report = ScanStatus.report(
        radio = state.scanRadio,
        phone = scanPhoneFacts(context, state, now),
        now = now,
        radiosOnAir = state.wifiNow + state.bleNow,
        gnssRows = gnss.diagRows + GnssCalibration.diagRows(gnssProfile),
        tak = takDiag(state, app),
        cellRows = CellWatch.diagRows(cell),
        extraChecks = listOfNotNull(nearLine),
    )
    Scaffold(
        contentWindowInsets = NestedTabInsets,
        topBar = {
            NestedTopBar(
                title = LanguageText.text("ui.diagnostics.label"),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, LanguageText.text("chrome.back"))
                    }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(report.verdict, style = MaterialTheme.typography.bodyLarge)
            Text(LanguageText.text("ui.what.check"), style = MaterialTheme.typography.titleSmall)
            report.checks.forEach { line ->
                Text(line, style = MaterialTheme.typography.bodyMedium)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    LanguageText.text("ui.battery.label"),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(0.42f),
                )
                Text(
                    BatteryFloor.diagValue(battery),
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(0.58f),
                )
            }
            report.rows.forEach { (label, value) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        label,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(0.42f),
                    )
                    Text(
                        value,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(0.58f),
                    )
                }
            }
            SitrActionButton(
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText(LanguageText.text("ui.fieldwatch.diagnostics"), report.text))
                    copied = true
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(LanguageText.text("ui.copy.label")) }
            if (copied) {
                Text(
                    LanguageText.text("ui.copied.label"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

internal fun takDiag(state: SitrUi, app: SitrApp): TakDiagFacts {
    val settings = state.settings
    val facts = app.tak.loopbackFacts()
    return TakDiagFacts(
        enabled = settings.takEnabled && !settings.demoMode,
        preset = TakPublish.udpPreset(settings.takHost, settings.takPort),
        port = settings.takPort,
        open = facts.open,
        birth = facts.birth,
        lastSendOk = facts.lastSendOk,
    )
}

internal fun scanPhoneFacts(context: Context, state: SitrUi, now: Long): ScanPhoneFacts {
    val app = context.applicationContext as SitrApp
    val filter = state.filter
    return ScanPhoneFacts(
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE,
        catalogVersion = state.catalogVersion,
        manufacturer = Build.MANUFACTURER.orEmpty(),
        model = Build.MODEL.orEmpty(),
        androidRelease = Build.VERSION.RELEASE.orEmpty(),
        sdkInt = Build.VERSION.SDK_INT,
        fingerprint = Build.FINGERPRINT.orEmpty(),
        locationOn = app.systemLocationOn(),
        locationPermission = app.hasFineLocation(),
        gpsFixAgeMs = app.gpsFixAgeMs(now),
        arrivalsOnly = filter.arrivalsOnly,
        watchedOnly = filter.watchedOnly,
        customNamesOnly = filter.customNamesOnly,
        showOnly = filter.namedOnly || filter.namedOnlyImplied(),
        movingWithYou = filter.movingWithYou,
        seenAtPlaces = filter.seenAtPlaces,
        showWifi = filter.showWifi,
        showBle = filter.showBle,
        nameFilter = filter.nameQuery.isNotBlank(),
        ouiFilter = filter.ouiQuery.isNotBlank(),
        wifiFastScan = state.settings.wifiFastScan,
        wifiOsThrottled = WifiRadio.osScanThrottled(context),
        backgroundUsage = isBackgroundUsageAllowed(context),
        unrestrictedBattery = isIgnoringBatteryOptimizations(context),
    )
}
