package com.redonecollective.sitr.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.redonecollective.sitr.MainActivity
import com.redonecollective.sitr.R
import com.redonecollective.sitr.SitrApp
import com.redonecollective.sitr.domain.license.Activation
import java.util.concurrent.TimeUnit

/**
 * Runs about once a day. Checks in silently when the phone happens to be online and a check-in is
 * due (weekly while active, daily near and after expiry, never before the first activation, and only
 * when automatic check-in is on), then shows any renewal reminder that hasn't been shown yet.
 */
class ActivationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? SitrApp ?: return Result.success()
        val settings = runCatching { app.config.settings }.getOrNull() ?: return Result.success()
        val manager = ActivationManager(app)
        var status = manager.status()
        manager.recordSeen(status)

        val interval = Activation.checkInIntervalDays(status)
        if (settings.activationAutoCheckIn && interval != null && online(app)) {
            val since = System.currentTimeMillis() - settings.activationLastCheckMs
            // A little under the interval, so a daily job that runs slightly early still counts.
            if (since >= TimeUnit.DAYS.toMillis(interval.toLong()) - TimeUnit.HOURS.toMillis(4)) {
                runCatching { manager.checkIn() }
                status = manager.status()
            }
        }

        Activation.reminderFor(status, manager::dayText)?.let { reminder ->
            if (reminder.key != app.config.settings.activationLastReminder) {
                if (notify(app, reminder)) manager.markReminderShown(reminder.key)
            }
        }
        return Result.success()
    }

    companion object {
        private const val WORK = "sitr-activation-daily"
        private const val CHANNEL = "sitr_subscription"
        private const val NOTE_ID = 7301

        /** Schedules the daily job; safe to call on every launch. */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ActivationWorker>(1, TimeUnit.DAYS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        private fun online(context: Context): Boolean {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
            val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }

        /** Shows the reminder; false when notifications are off or not allowed. */
        fun notify(context: Context, reminder: Activation.Reminder): Boolean {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return false
            val nm = NotificationManagerCompat.from(context)
            if (!nm.areNotificationsEnabled()) return false
            if (Build.VERSION.SDK_INT >= 26) {
                val sys = context.getSystemService(NotificationManager::class.java)
                if (sys != null && sys.getNotificationChannel(CHANNEL) == null) {
                    sys.createNotificationChannel(
                        NotificationChannel(CHANNEL, "Subscription", NotificationManager.IMPORTANCE_DEFAULT).apply {
                            description = "Renewal reminders for the external receivers"
                        },
                    )
                }
            }
            val open = PendingIntent.getActivity(
                context,
                NOTE_ID,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val note = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_sitr)
                .setContentTitle(reminder.title)
                .setContentText(reminder.text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(reminder.text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            return runCatching { nm.notify(NOTE_ID, note) }.isSuccess
        }
    }
}
