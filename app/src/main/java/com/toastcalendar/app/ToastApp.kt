package com.toastcalendar.app

import android.app.Application
import com.toastcalendar.app.localization.AppLanguage
import com.toastcalendar.app.alerts.AlertScheduler
import com.toastcalendar.app.alerts.DailyReviewScheduler
import com.toastcalendar.app.data.PrivateKeys
import com.toastcalendar.app.data.ToastRepository
import com.toastcalendar.app.data.ToastSpace

/** Repositories are shared by the UI and background reminder receivers, one per space. */
class ToastApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLanguage.initialize(this)
    }

    // Lazy: a read-only upgrade probe must not open/migrate the database before UI launch.
    val repository: ToastRepository by lazy { createRepository(ToastSpace.ORDINARY) }
    val privateRepository: ToastRepository by lazy { createRepository(ToastSpace.PRIVATE) }
    internal val hasPrivateSpace get() = getDatabasePath(PrivateKeys.DATABASE).exists()

    internal fun repository(space: ToastSpace) = if (space.isPrivate) privateRepository else repository

    private fun createRepository(space: ToastSpace): ToastRepository {
        val scoped = space.context(this)
        return ToastRepository(this, onTasksChanged = { tasks ->
            AlertScheduler.reconcile(scoped, tasks)
            DailyReviewScheduler.reconcile(scoped)
        }, space = space)
    }
}
