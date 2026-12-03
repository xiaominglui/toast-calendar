package com.toastcalendar.app.alerts

import com.toastcalendar.app.localization.uiText

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.toastcalendar.app.MainActivity
import com.toastcalendar.app.R

/** These are live system states, never persisted or included in a portable backup. */
enum class AlertNotificationAccess { RUNTIME_PERMISSION_REQUIRED, APP_NOTIFICATIONS_OFF, CHANNEL_OFF, ALLOWED }

data class AlertAccessSnapshot(
    val runtimePermissionGranted: Boolean,
    val appNotificationsEnabled: Boolean,
    val reminderChannelEnabled: Boolean,
    val exactAlarmsAllowed: Boolean,
) {
    val notificationState: AlertNotificationAccess get() = when {
        !runtimePermissionGranted -> AlertNotificationAccess.RUNTIME_PERMISSION_REQUIRED
        !appNotificationsEnabled -> AlertNotificationAccess.APP_NOTIFICATIONS_OFF
        !reminderChannelEnabled -> AlertNotificationAccess.CHANNEL_OFF
        else -> AlertNotificationAccess.ALLOWED
    }
    val notificationsAllowed: Boolean get() = notificationState == AlertNotificationAccess.ALLOWED
}

object AlertAccess {
    const val TEST_NOTIFICATION_TAG = "toast-calendar:test-reminder"
    const val TEST_NOTIFICATION_ID = 122

    fun snapshot(context: Context, channelId: String = AlertScheduler.CHANNEL_ID): AlertAccessSnapshot {
        val runtime = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(
            context, Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        val manager = context.getSystemService(NotificationManager::class.java)
        // A missing channel is created, without changing user preferences, when scheduling or testing.
        val channelEnabled = manager.getNotificationChannel(channelId)?.importance != NotificationManager.IMPORTANCE_NONE
        return AlertAccessSnapshot(runtime, NotificationManagerCompat.from(context).areNotificationsEnabled(),
            channelEnabled, AlertScheduler.exactAlarmsAllowed(context))
    }

    /** A disabled order channel must be opened directly instead of only showing the app switch. */
    fun notificationSettingsIntent(context: Context, channelId: String = AlertScheduler.CHANNEL_ID,
        access: AlertAccessSnapshot = snapshot(context, channelId)): Intent =
        if (access.notificationState == AlertNotificationAccess.CHANNEL_OFF) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
        } else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

    fun openNotificationSettings(context: Context, channelId: String = AlertScheduler.CHANNEL_ID): Boolean = openSettings(context, listOf(
        notificationSettingsIntent(context, channelId),
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
        appDetails(context),
    ))

    fun openExactAlarmSettings(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        return openSettings(context, listOf(
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")),
            appDetails(context),
        ))
    }

    /** Only called from the visible Test button. It never changes orders or the scheduler ledger. */
    @SuppressLint("MissingPermission") // Live access is checked immediately before posting; a revoke is returned as failure.
    fun sendTestNotification(context: Context): Result<Unit> = runCatching {
        AlertScheduler.ensureChannel(context)
        check(snapshot(context).notificationsAllowed) { uiText(R.string.loc_alert_access_381ca1aa, "请先开启系统通知与订单提醒，再发送测试通知。") }
        val open = Intent(context, MainActivity::class.java)
            .setAction("com.toastcalendar.app.ALERT_TEST_OPEN")
            .setData(Uri.parse("toast-calendar://alerts/test"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(context, TEST_NOTIFICATION_ID, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, AlertScheduler.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_toast_notification)
            .setContentTitle(uiText(R.string.loc_alert_access_85384456, "吐司日历 · 测试提醒"))
            .setContentText(uiText(R.string.loc_alert_access_d6d2247c, "看到这条通知，表示系统通知与订单提醒已开启。"))
            .setContentIntent(pending).setAutoCancel(true).setWhen(System.currentTimeMillis())
            .setCategory(NotificationCompat.CATEGORY_REMINDER).setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build()
        context.getSystemService(NotificationManager::class.java).notify(TEST_NOTIFICATION_TAG, TEST_NOTIFICATION_ID, notification)
    }

    private fun appDetails(context: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:${context.packageName}"))

    private fun openSettings(context: Context, intents: List<Intent>): Boolean {
        for (intent in intents) {
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { context.startActivity(intent); return true }
            catch (_: ActivityNotFoundException) { /* Try the next system entry point. */ }
            catch (_: SecurityException) { /* Some device settings pages are not exported. */ }
        }
        return false
    }
}
