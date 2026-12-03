package com.toastcalendar.app.alerts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.toastcalendar.app.ToastApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** The global daily review works without opening or waiting for the orders database. */
class DailyReviewReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val wake = intent.action == DailyReviewScheduler.ACTION_WAKE
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeout(8_000) {
                    val app = context.applicationContext as ToastApp
                    for (space in reminderSpaces(app, intent, wake)) {
                        val scoped = space.context(app)
                        if (wake) DailyReviewScheduler.onAlarm(scoped, intent)
                        else DailyReviewScheduler.reconcile(scoped, force = true,
                            reset = intent.action in setOf(Intent.ACTION_BOOT_COMPLETED,Intent.ACTION_MY_PACKAGE_REPLACED,
                                Intent.ACTION_TIME_CHANGED,Intent.ACTION_TIMEZONE_CHANGED))
                    }
                }
            } catch (_: Exception) {
                // A later foreground resume or system broadcast retries the durable settings.
            } finally { pending.finish() }
        }
    }
}
