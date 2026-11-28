package com.redonecollective.sitr.data

import android.location.LocationManager
import android.provider.Settings
import com.redonecollective.sitr.BuildConfig
import com.redonecollective.sitr.SitrApp
import com.redonecollective.sitr.domain.license.Activation
import com.redonecollective.sitr.domain.license.ActivationKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Activation state shared by the screens and the daily background job: the device code, the stored
 * code's status, saving codes, and the online check-in with the Red One Collective website.
 */
class ActivationManager(private val app: SitrApp) {

    val deviceHash: ByteArray by lazy {
        val id = runCatching { Settings.Secure.getString(app.contentResolver, Settings.Secure.ANDROID_ID) }.getOrNull()
        Activation.deviceHash(id ?: "unknown-device")
    }

    /** What the customer registers on the website, e.g. "K7Q2-9XMA-B4D1R". */
    val deviceCode: String get() = Activation.deviceCode(deviceHash)

    fun today(): Int = LocalDate.now().toEpochDay().toInt()

    private fun gpsDay(): Int? = runCatching {
        app.getSystemService(LocationManager::class.java)
            ?.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.time
            ?.let { (it / 86_400_000L).toInt() }
    }.getOrNull()

    /** Latest day seen: stored, or GPS time when that is later. */
    fun seenDay(): Int = maxOf(app.config.settings.activationSeenDay, gpsDay() ?: 0)

    /** Any-device test codes count only when a development key signed them. */
    private fun masterAllowed(code: String): Boolean = Activation.verify(code, ActivationKeys.masterCapable) != null

    fun statusOf(code: String): Activation.Status =
        Activation.status(code, ActivationKeys.trusted, deviceHash, today(), seenDay(), allowAnyDevice = masterAllowed(code))

    fun status(): Activation.Status = statusOf(app.config.settings.activationCode)

    fun dayText(day: Int): String =
        LocalDate.ofEpochDay(day.toLong()).format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US))

    private suspend fun updateSettings(transform: (com.redonecollective.sitr.domain.AppSettings) -> com.redonecollective.sitr.domain.AppSettings) {
        app.config.update { cfg -> cfg.copy(settings = transform(cfg.settings)) }
    }

    /** Remembers today as seen, unless the clock has gone backwards. */
    suspend fun recordSeen(status: Activation.Status) {
        val seen = seenDay()
        val next = if (status.state == Activation.State.CLOCK_BACK) seen else maxOf(seen, today())
        if (next > app.config.settings.activationSeenDay) updateSettings { it.copy(activationSeenDay = next) }
    }

    /** True for a genuine code for this phone, current or not. */
    fun acceptable(status: Activation.Status): Boolean = when (status.state) {
        Activation.State.NONE, Activation.State.INVALID, Activation.State.OTHER_DEVICE -> false
        else -> true
    }

    /** Saves [code] when it is genuine and for this phone. Returns its status either way. */
    suspend fun store(code: String): Activation.Status {
        val clean = code.trim()
        val status = statusOf(clean)
        if (acceptable(status)) updateSettings { it.copy(activationCode = clean) }
        return status
    }

    suspend fun setAutoCheckIn(on: Boolean) = updateSettings { it.copy(activationAutoCheckIn = on) }

    suspend fun markReminderShown(key: String) = updateSettings { it.copy(activationLastReminder = key) }

    data class CheckIn(val http: Int, val message: String, val status: Activation.Status?)

    /**
     * Asks the website for this phone's current code. The website's answer wins, including an earlier
     * date an admin has set. http = -1 when the server can't be reached.
     */
    suspend fun checkIn(): CheckIn {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val conn = URL(ActivationKeys.CHECK_IN_URL).openConnection() as HttpURLConnection
                try {
                    conn.requestMethod = "POST"
                    conn.connectTimeout = 15_000
                    conn.readTimeout = 15_000
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/json")
                    conn.setRequestProperty("User-Agent", "Signals in the Room/${BuildConfig.VERSION_NAME}")
                    val body = "{\"device\":\"$deviceCode\",\"app\":\"${BuildConfig.VERSION_NAME}\"}"
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    val http = conn.responseCode
                    val text = (if (http in 200..299) conn.inputStream else conn.errorStream)
                        ?.bufferedReader()?.use { it.readText().take(4096) }.orEmpty().trim()
                    http to text
                } finally {
                    conn.disconnect()
                }
            }
        }
        val (http, text) = result.getOrNull() ?: (-1 to "")
        if (http != -1) updateSettings { it.copy(activationLastCheckMs = System.currentTimeMillis()) }
        if (http in 200..299) {
            val status = store(text)
            val message = if (acceptable(status)) {
                "Checked in. " + Activation.describe(status, ::dayText)
            } else {
                "The server sent a code this phone can't use. Contact support."
            }
            return CheckIn(http, message, status)
        }
        val message = when (http) {
            -1 -> "Couldn't reach the server. Connect to the internet for a moment, or use Scan QR from your account page."
            402 -> "No active subscription for this phone. Renew at redonecollective.com, then check in again."
            404 -> "This phone isn't registered yet. Add device code $deviceCode to your account at redonecollective.com."
            else -> "Check-in failed (server answered $http). Try again, or use Scan QR."
        }
        return CheckIn(http, message, null)
    }
}
