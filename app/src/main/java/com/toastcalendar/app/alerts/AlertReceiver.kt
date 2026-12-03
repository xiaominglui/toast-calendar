package com.toastcalendar.app.alerts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.toastcalendar.app.ToastApp
import com.toastcalendar.app.data.EXTRA_PRIVATE_SPACE
import com.toastcalendar.app.data.ToastSpace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

class AlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val wake = intent.action == AlertScheduler.ACTION_WAKE
        val app = context.applicationContext as ToastApp
        val spaces = reminderSpaces(app, intent, wake)
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeout(8_000) {
                    for (space in spaces) {
                        val scoped = space.context(app)
                        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED && !AlertScheduler.hasScheduleState(scoped)) continue
                        if (intent.action in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)) {
                            runCatching { AlertScheduler.discardExpiredPlans(scoped) }
                        }
                        // Capture before lazy repository initialization publishes a new future-only plan.
                        val due = if (wake) runCatching { AlertScheduler.duePlans(scoped) }.getOrDefault(emptyList()) else emptyList()
                        val repository = app.repository(space)
                        repository.ready.first { it }
                        if (repository.error.value == null) {
                            if (wake) AlertScheduler.deliverDue(scoped, due, repository.tasks.value)
                            AlertScheduler.reconcile(scoped, repository.tasks.value, force = true)
                        }
                    }
                }
            } catch (_: Exception) {
                // The next app resume or system time/boot broadcast retries from persisted data.
            } finally { pending.finish() }
        }
    }
}

internal fun reminderSpaces(app: ToastApp, intent: Intent, wake: Boolean): List<ToastSpace> =
    if (wake) {
        if (intent.getBooleanExtra(EXTRA_PRIVATE_SPACE, false)) {
            if (app.hasPrivateSpace) listOf(ToastSpace.PRIVATE) else emptyList()
        } else listOf(ToastSpace.ORDINARY)
    } else if (app.hasPrivateSpace) ToastSpace.entries else listOf(ToastSpace.ORDINARY)
