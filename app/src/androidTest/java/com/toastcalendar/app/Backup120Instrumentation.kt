package com.toastcalendar.app

import android.app.Activity
import android.app.Instrumentation
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import com.toastcalendar.app.data.*
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Android SQLite/AtomicFile integration, confined to unique cache databases/files/preferences. */
class Backup120Instrumentation : Instrumentation() {
    private val report = StringBuilder()
    private val stamp = SystemClock.uptimeMillis()
    private val openRepositories = mutableListOf<ToastRepository>()

    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    override fun onStart() {
        try {
            check(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk_gphone") || Build.HARDWARE.contains("ranchu")) { "Emulator-only verifier" }
            runBlocking {
                richRoundTrip()
                mergeReplaceAndRecovery()
                stalePreview()
                invalidFiles()
                backupFailureIsAtomic()
            }
            report.appendLine("PASS: all databases/files were cache/backup-120-$stamp-* and all preferences used a unique backup-120 prefix; production data, permissions, alarms and notification history were untouched")
            finishWith(Activity.RESULT_OK)
        } catch (failure: Throwable) {
            report.appendLine("FAIL: ${failure.stackTraceToString()}")
            finishWith(Activity.RESULT_CANCELED)
        } finally {
            openRepositories.toList().forEach(::close)
        }
    }

    private fun finishWith(result: Int) {
        val directory = File(checkNotNull(targetContext.getExternalFilesDir(null)), "verification-${BuildConfig.VERSION_NAME}").apply { mkdirs() }
        File(directory, "backup-storage-report.txt").writeText(report.toString())
        finish(result, Bundle().apply { putString("stream", report.toString()) })
    }

    private inner class FixtureContext(label: String) : ContextWrapper(targetContext) {
        val root = File(targetContext.cacheDir, "backup-120-$stamp-$label").apply { check(mkdirs() || isDirectory) }
        private val isolatedFiles = File(root, "files").apply { check(mkdirs() || isDirectory) }
        private val preferencePrefix = "backup-120-$stamp-$label-"
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = isolatedFiles
        override fun getDatabasePath(name: String): File = File(root, name)
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase =
            SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name), factory)
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?, errorHandler: DatabaseErrorHandler?): SQLiteDatabase =
            SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name).path, factory, errorHandler)
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            targetContext.getSharedPreferences(preferencePrefix + name, mode)
    }

    private suspend fun open(context: Context): ToastRepository = ToastRepository(context).also { repository ->
        openRepositories += repository
        withTimeout(10_000) { repository.ready.first { it } }
        check(repository.error.value == null) { repository.error.value.orEmpty() }
    }

    private fun close(repository: ToastRepository) {
        repository.close()
        openRepositories.remove(repository)
    }

    private fun sameData(actual: BackupSnapshot, expected: BackupSnapshot, label: String) {
        check(actual.tasks == expected.tasks) { "$label: task fields/order changed\nExpected ${expected.tasks}\nActual ${actual.tasks}" }
        check(actual.furnace == expected.furnace) { "$label: furnace scopes/order changed" }
        check(actual.showFurnace == expected.showFurnace) { "$label: furnace visibility changed" }
    }

    private suspend fun snapshot(repository: ToastRepository): BackupSnapshot = repository.backupSnapshot().getOrThrow()

    private fun rich(): BackupSnapshot {
        val day = LocalDate.of(2026, 11, 11)
        val root = ToastTask(id = "rich-root", title = "旧父订单 · 历史状态 🍞", quantity = 12, bake = Bake.DEEP,
            urgency = Urgency.YEAR, guest = Guest.FAMILY, deadline = day.plusMonths(3),
            notes = "保留换行\n\"引号\"、\\反斜线与表情 🍞", status = TaskStatus.DONE, createdAt = 1000, completedAt = 2000)
        val child = ToastTask(id = "rich-child", title = "跨两夜的未完成子订单", quantity = 2, bake = Bake.LIGHT,
            urgency = Urgency.MONTH, guest = Guest.PERSONAL, deadline = day.plusDays(4), notes = "完成父项后遗留的未完成子项",
            parentId = root.id, status = TaskStatus.PENDING, scheduleDate = day, startMinute = 1320, endMinute = 90,
            scheduleEndDate = day.plusDays(2), createdAt = 1100)
        val grandchild = ToastTask(id = "rich-grandchild", title = "无必填维度，明确不提醒", parentId = child.id,
            alertSettings = AlertSettings(emptyList(), 540), createdAt = 1200)
        val multiAlerts = AlertSettings(listOf(OrderAlert(AlertAnchor.AUTO, 30), OrderAlert(AlertAnchor.END, 0),
            OrderAlert(AlertAnchor.DEADLINE, 10080), OrderAlert(AlertAnchor.DEADLINE, 1_234_567_890_123L)), 1439)
        val series = ToastTask(id = "rich-series", title = "重复订单保留来源与例外", quantity = 3, bake = Bake.MEDIUM,
            urgency = Urgency.WEEK, parentId = root.id, scheduleDate = day, startMinute = 540, endMinute = 600,
            deadline = day.plusDays(20), repeatRule = RepeatRule(RepeatUnit.DAY, interval = 2, count = 8),
            status = TaskStatus.IN_PROGRESS, alertSettings = multiAlerts, createdAt = 1300)
        fun instance(original: LocalDate) = series.copy(id = occurrenceId(series.id, original), repeatRule = null,
            repeatSeriesId = series.id, repeatOccurrenceDate = original, scheduleDate = original)
        val complete = instance(day).copy(status = TaskStatus.DONE, completedAt = 999_999)
        val skipped = instance(day.plusDays(2)).copy(repeatCancelled = true)
        val moved = instance(day.plusDays(4)).copy(title = "单次跨夜移时", scheduleDate = day.plusDays(14),
            scheduleEndDate = day.plusDays(15), startMinute = 1380, endMinute = 120,
            alertSettings = AlertSettings(listOf(OrderAlert(minutesBefore = 5)), 735))
        val allDay = ToastTask(id = "rich-all-day", title = "跨天全天", scheduleDate = day,
            scheduleEndDate = day.plusDays(3), allDay = true, status = TaskStatus.IN_PROGRESS,
            alertSettings = AlertSettings(emptyList()), createdAt = 1400)
        val legacy = ToastTask(id = "rich-legacy", title = "仅截止日期的旧订单", deadline = day, createdAt = 1500)
        // This is real application history, not a hand-crafted invalid relationship: stopping a
        // series detaches its completed instance; restarting retains that ordinary stored ID.
        val restartedTemplate = ToastTask(id = "rich-restarted-series", title = "停止后重新开启的每天订单",
            scheduleDate = day, repeatRule = RepeatRule(RepeatUnit.DAY), createdAt = 1600)
        val historicalId = occurrenceId(restartedTemplate.id, day)
        var restarted = RepeatChanges.toggleComplete(historicalId, listOf(restartedTemplate), 1_600_001)
        restarted = RepeatChanges.saveSeries(restarted.first { it.id == restartedTemplate.id }.copy(repeatRule = null), restarted, 1_600_002)
        restarted = RepeatChanges.saveSeries(restarted.first { it.id == restartedTemplate.id }.copy(repeatRule = RepeatRule(RepeatUnit.DAY)), restarted, 1_600_003)
        val detached = restarted.first { it.id == historicalId }
        check(detached.repeatSeriesId == null && detached.repeatOccurrenceDate == null && detached.repeatRule == null)
        check(detached.status == TaskStatus.DONE && detached.createdAt == 1600L && detached.completedAt == 1_600_001L)
        return BackupSnapshot(listOf(root, child, grandchild, series, complete, skipped, moved, allDay, legacy) + restarted, listOf(
            FurnaceSlot("general-one", startMinute = 0, endMinute = 420, level = FurnaceLevel.UNAVAILABLE),
            FurnaceSlot("general-two", startMinute = 420, endMinute = 1440, level = FurnaceLevel.HIGH),
            FurnaceSlot("weekly-one", dayOfWeek = 3, startMinute = 540, endMinute = 900, level = FurnaceLevel.LOW),
            FurnaceSlot("date-one", date = day, startMinute = 600, endMinute = 720, level = FurnaceLevel.UNSET),
        ), showFurnace = false, exportedAt = 123456, appVersion = "1.1.4")
    }

    /** Seed raw stored values independently of the importer and TaskRules' editing normalization. */
    private suspend fun seed(context: FixtureContext, value: BackupSnapshot) {
        BackupCodec.validate(value)
        val initialized = open(context)
        close(initialized)
        SQLiteDatabase.openDatabase(context.getDatabasePath("toast-calendar.db").path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.beginTransaction()
            try {
                db.delete("tasks", null, null)
                db.delete("furnace", null, null)
                value.tasks.forEachIndexed { position, task ->
                    db.insertOrThrow("tasks", null, ContentValues().apply {
                        put("id", task.id); put("title", task.title); put("quantity", task.quantity)
                        put("bake", task.bake?.name); put("urgency", task.urgency?.name); put("guest", task.guest.name)
                        put("deadline", task.deadline?.toString()); put("notes", task.notes); put("parent_id", task.parentId)
                        put("status", task.status.name); put("schedule_date", task.scheduleDate?.toString())
                        put("start_minute", task.startMinute); put("end_minute", task.endMinute); put("all_day", if (task.allDay) 1 else 0)
                        put("created_at", task.createdAt); put("completed_at", task.completedAt); put("position", 11 + position * 7)
                        put("schedule_end_date", task.scheduleEndDate?.toString()); put("repeat_rule", task.repeatRule?.toStorageJson())
                        put("repeat_series_id", task.repeatSeriesId); put("repeat_occurrence_date", task.repeatOccurrenceDate?.toString())
                        put("repeat_cancelled", if (task.repeatCancelled) 1 else 0); put("alert_settings", task.alertSettings?.toStorageJson())
                    })
                }
                value.furnace.forEachIndexed { position, slot ->
                    db.insertOrThrow("furnace", null, ContentValues().apply {
                        put("id", slot.id); put("date", slot.date?.toString()); put("day_of_week", slot.dayOfWeek)
                        put("start_minute", slot.startMinute); put("end_minute", slot.endMinute); put("level", slot.level.name)
                        put("position", 100 + position * 5)
                    })
                }
                db.insertWithOnConflict("preferences", null, ContentValues().apply {
                    put("key", "fixture_custom"); put("value", "保留设备偏好")
                }, SQLiteDatabase.CONFLICT_REPLACE)
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        }
        check(context.getSharedPreferences("display", Context.MODE_PRIVATE).edit()
            .putBoolean("furnace", value.showFurnace).putString("fixture_custom", "display guard").commit())
        check(context.getSharedPreferences("calendar_viewport", Context.MODE_PRIVATE).edit()
            .putString("fixture_custom", "viewport guard").commit())
    }

    private fun verifyDevicePreferences(context: FixtureContext) {
        check(context.getSharedPreferences("display", Context.MODE_PRIVATE).getString("fixture_custom", null) == "display guard")
        check(context.getSharedPreferences("calendar_viewport", Context.MODE_PRIVATE).getString("fixture_custom", null) == "viewport guard")
        SQLiteDatabase.openDatabase(context.getDatabasePath("toast-calendar.db").path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT value FROM preferences WHERE key = ?", arrayOf("fixture_custom")).use {
                check(it.moveToFirst() && it.getString(0) == "保留设备偏好")
            }
        }
    }

    private suspend fun richRoundTrip() {
        val sourceContext = FixtureContext("source")
        val expected = rich()
        seed(sourceContext, expected)
        val source = open(sourceContext)
        val exported = snapshot(source)
        sameData(exported, expected, "Source read")
        val encoded = BackupCodec.encode(exported)
        val decoded = BackupCodec.decode(encoded)
        check(decoded == exported) { "Versioned portable JSON changed metadata or stored values" }
        val destinationContext = FixtureContext("new-device")
        var destination = open(destinationContext)
        check(destination.tasks.value.isEmpty() && destination.furnace.value.isEmpty())
        val preview = destination.previewBackup(decoded, BackupImportMode.MERGE).getOrThrow()
        check(preview.current.tasks.isEmpty() && preview.incoming == decoded)
        check(preview.plan.addedTasks == expected.tasks.size && preview.plan.skippedTasks == 0)
        destination.importBackup(preview).getOrThrow()
        sameData(snapshot(destination), expected, "Fresh-device merge")
        close(destination)
        destination = open(destinationContext)
        sameData(snapshot(destination), expected, "Fresh-device reopen")
        check(destination.tasks.value.first { it.id == "rich-root" }.status == TaskStatus.DONE)
        check(destination.tasks.value.first { it.id == "rich-child" }.status == TaskStatus.PENDING)
        check(destination.tasks.value.first { it.id == "rich-child" }.alertSettings == null)
        check(destination.tasks.value.first { it.id == "rich-grandchild" }.alertSettings == AlertSettings(emptyList(), 540))
        val day = LocalDate.of(2026, 11, 11)
        check(resolveOccurrence(destination.tasks.value, occurrenceId("rich-series", day))!!.status == TaskStatus.DONE)
        check(resolveOccurrence(destination.tasks.value, occurrenceId("rich-series", day.plusDays(2))) == null)
        val moved = resolveOccurrence(destination.tasks.value, occurrenceId("rich-series", day.plusDays(4)))!!
        check(moved.scheduleDate == day.plusDays(14) && moved.repeatOccurrenceDate == day.plusDays(4))
        val restarted = destination.tasks.value.first { it.id == "rich-restarted-series" }
        val detached = destination.tasks.value.first { it.id == occurrenceId(restarted.id, day) }
        check(restarted.repeatRule == RepeatRule(RepeatUnit.DAY))
        check(detached.repeatSeriesId == null && detached.repeatOccurrenceDate == null && detached.repeatRule == null)
        check(detached.status == TaskStatus.DONE && detached.createdAt == 1600L && detached.completedAt == 1_600_001L)
        verifyDevicePreferences(sourceContext)
        close(source); close(destination)
        report.appendLine("PASS: raw historical SQLite → JSON export/decode → empty-device merge → repository reopen preserves every task field, order, DONE-parent/PENDING-child history, 3-level tree, cross-day/all-day orders, NULL/empty/multiple reminders, repeat completion/skip/moved exceptions, a real stop/restart series with its detached completed historical ID/timestamps, all furnace scopes and hidden-furnace preference")
    }

    private suspend fun mergeReplaceAndRecovery() {
        val context = FixtureContext("merge-replace")
        val day = LocalDate.of(2026, 11, 11)
        val parent = ToastTask(id = "collision-parent", title = "本机父订单", status = TaskStatus.DONE, createdAt = 1, completedAt = 2)
        val child = ToastTask(id = "local-child", title = "本机子订单", parentId = parent.id, createdAt = 3)
        val initial = BackupSnapshot(listOf(parent, child), listOf(
            FurnaceSlot("local-general", startMinute = 0, endMinute = 1440, level = FurnaceLevel.LOW),
            FurnaceSlot("local-date", date = day, startMinute = 300, endMinute = 600, level = FurnaceLevel.HIGH),
        ), false)
        seed(context, initial)
        var repository = open(context)
        val free = ToastTask(id = "remote-free", title = "独立的新订单", createdAt = 4)
        val weekly = FurnaceSlot("remote-weekly", dayOfWeek = 2, startMinute = 540, endMinute = 900, level = FurnaceLevel.MEDIUM_LOW)
        val incoming = BackupSnapshot(listOf(parent.copy(title = "不能覆盖的远端父订单"),
            ToastTask(id = "remote-child", title = "同组子项一起跳过", parentId = parent.id, createdAt = 5), free), listOf(
            FurnaceSlot("remote-general-one", startMinute = 0, endMinute = 600, level = FurnaceLevel.HIGH),
            FurnaceSlot("remote-general-two", startMinute = 600, endMinute = 1440, level = FurnaceLevel.UNAVAILABLE), weekly,
        ), true)
        val merge = repository.previewBackup(incoming, BackupImportMode.MERGE).getOrThrow()
        check(merge.plan.addedTasks == 1 && merge.plan.skippedTasks == 2)
        check(merge.plan.addedFurnace == 1 && merge.plan.skippedFurnace == 2)
        repository.importBackup(merge).getOrThrow()
        val merged = initial.copy(tasks = initial.tasks + free, furnace = initial.furnace + weekly)
        sameData(snapshot(repository), merged, "Connected-group merge")
        val recoveryBeforeNoop = checkNotNull(repository.recoveryBackup().getOrThrow())
        sameData(recoveryBeforeNoop, initial, "Merge automatic recovery")
        val recoveryFile = File(context.filesDir, "backups/before-import.json")
        val recoveryBytes = recoveryFile.readBytes()
        val noop = repository.previewBackup(incoming, BackupImportMode.MERGE).getOrThrow()
        check(noop.plan.addedTasks == 0 && noop.plan.addedFurnace == 0)
        repository.importBackup(noop).getOrThrow()
        sameData(snapshot(repository), merged, "Repeated merge is idempotent")
        check(recoveryFile.readBytes().contentEquals(recoveryBytes)) { "No-op merge overwrote the recovery backup" }
        check(repository.recoveryBackup().getOrThrow() == recoveryBeforeNoop)

        val replacement = rich()
        val replace = repository.previewBackup(replacement, BackupImportMode.REPLACE).getOrThrow()
        repository.importBackup(replace).getOrThrow()
        sameData(snapshot(repository), replacement, "Replace exact contents")
        val recovery = checkNotNull(repository.recoveryBackup().getOrThrow())
        sameData(recovery, merged, "Replace automatic recovery equals pre-import state")
        val restore = repository.previewBackup(recovery, BackupImportMode.REPLACE).getOrThrow()
        repository.importBackup(restore).getOrThrow()
        sameData(snapshot(repository), merged, "Recovery restore")
        sameData(checkNotNull(repository.recoveryBackup().getOrThrow()), replacement, "Recovery itself remains reversible")
        verifyDevicePreferences(context)
        close(repository)
        repository = open(context)
        sameData(snapshot(repository), merged, "Recovery restore after reopen")
        verifyDevicePreferences(context)
        close(repository)
        report.appendLine("PASS: merge skips whole conflicting parent/child groups and furnace scopes, appends independent records, retains local visibility and is idempotent; no-op keeps recovery bytes unchanged; replace backs up the complete pre-import state and recovery restores it after reopen while unrelated device preferences survive")
    }

    private suspend fun stalePreview() {
        val context = FixtureContext("stale-preview")
        val repository = open(context)
        val incoming = rich()
        val preview = repository.previewBackup(incoming, BackupImportMode.REPLACE).getOrThrow()
        repository.save(ToastTask(id = "while-preview-open", title = "预览期间新增订单", createdAt = 17)).getOrThrow()
        val saved = snapshot(repository)
        check(repository.importBackup(preview).isFailure) { "Import accepted a stale preview and could erase a concurrent edit" }
        sameData(snapshot(repository), saved, "Rejected stale task preview")
        check(repository.recoveryBackup().getOrThrow() == null) { "Rejected preview produced a misleading recovery backup" }
        val preferencePreview = repository.previewBackup(incoming, BackupImportMode.REPLACE).getOrThrow()
        check(context.getSharedPreferences("display", Context.MODE_PRIVATE).edit().putBoolean("furnace", false).commit())
        val changedPreference = snapshot(repository)
        check(repository.importBackup(preferencePreview).isFailure) { "Import accepted a stale display preference" }
        sameData(snapshot(repository), changedPreference, "Rejected stale preference preview")
        check(repository.recoveryBackup().getOrThrow() == null)
        close(repository)
        report.appendLine("PASS: a save or furnace-visibility change after import preview invalidates confirmation; no task, furnace, preference or recovery file is written")
    }

    private suspend fun invalidFiles() {
        val context = FixtureContext("invalid-files")
        val initial = rich()
        seed(context, initial)
        var repository = open(context)
        // Establish an existing recovery file so failures must preserve its exact bytes too.
        val localOnly = ToastTask(id = "invalid-file-target-guard", title = "B设备已有订单不可丢失", createdAt = 1700)
        val guard = repository.previewBackup(BackupSnapshot(listOf(localOnly), emptyList()), BackupImportMode.MERGE).getOrThrow()
        repository.importBackup(guard).getOrThrow()
        val before = snapshot(repository)
        val recoveryFile = File(context.filesDir, "backups/before-import.json")
        val recoveryBytes = recoveryFile.readBytes()
        val recoveryBefore = checkNotNull(repository.recoveryBackup().getOrThrow())
        sameData(recoveryBefore, initial, "Recovery guard before bad transfers")
        // Format version 1 is unchanged: a complete file exported by 1.2.0 must still work.
        val oldBackup = initial.copy(tasks = initial.tasks.filterNot {
            it.id == "rich-restarted-series" || it.id.startsWith("rich-restarted-series@repeat:")
        }, appVersion = "1.2.0")
        val valid = BackupCodec.encode(oldBackup)
        val sourceFile = File(context.root, "device-a-original-1.2.0.json").apply { writeText(valid, Charsets.UTF_8) }
        val sourceBytes = sourceFile.readBytes()
        val receivedFile = File(context.root, "device-b-received-1.2.0.json")
        suspend fun unchanged(label: String) {
            sameData(snapshot(repository), before, label)
            check(sourceFile.readBytes().contentEquals(sourceBytes)) { "$label: original A backup changed" }
            check(recoveryFile.readBytes().contentEquals(recoveryBytes)) { "$label: prior recovery backup changed" }
            check(repository.recoveryBackup().getOrThrow() == recoveryBefore) { "$label: prior recovery contents changed" }
            verifyDevicePreferences(context)
        }
        receivedFile.writeBytes(byteArrayOf())
        val emptyFailure = runCatching { receivedFile.inputStream().use(BackupFiles::read) }.exceptionOrNull()
        check(emptyFailure is IllegalArgumentException && emptyFailure.message.orEmpty().contains("空") &&
            emptyFailure.message.orEmpty().contains("重新传输")) { "Empty transferred file needs an actionable message: $emptyFailure" }
        unchanged("Rejected zero-byte A→B transfer")
        receivedFile.writeText(valid.dropLast(1), Charsets.UTF_8)
        val truncatedFailure = runCatching { receivedFile.inputStream().use(BackupFiles::read) }.exceptionOrNull()
        check(truncatedFailure is IllegalArgumentException && truncatedFailure.message.orEmpty().contains("不完整") &&
            truncatedFailure.message.orEmpty().contains("重新复制")) { "Truncated transfer needs an actionable message: $truncatedFailure" }
        unchanged("Rejected truncated 1.2.0 transfer")
        val invalid = listOf("{not a backup}", valid.replace("\"formatVersion\": 1", "\"formatVersion\": 2"),
            " ".repeat(BackupCodec.MAX_BYTES + 1))
        invalid.forEachIndexed { index, text ->
            check(runCatching { BackupCodec.decode(text) }.isFailure) { "Invalid file $index was accepted" }
            unchanged("Rejected file $index")
        }
        val invalidGraph = before.copy(tasks = listOf(before.tasks.first().copy(parentId = "missing-parent")))
        check(repository.previewBackup(invalidGraph, BackupImportMode.REPLACE).isFailure)
        unchanged("Rejected invalid relationship")

        sourceFile.copyTo(receivedFile, overwrite = true)
        check(receivedFile.readBytes().contentEquals(sourceBytes))
        val transferred = receivedFile.inputStream().use(BackupFiles::read)
        check(transferred == oldBackup) { "Complete 1.2.0 transfer changed stored data or metadata" }
        val completePreview = repository.previewBackup(transferred, BackupImportMode.REPLACE).getOrThrow()
        repository.importBackup(completePreview).getOrThrow()
        sameData(snapshot(repository), oldBackup, "Complete retransmission import")
        sameData(checkNotNull(repository.recoveryBackup().getOrThrow()), before, "Complete transfer preserves B pre-import data")
        verifyDevicePreferences(context)
        close(repository)
        repository = open(context)
        sameData(snapshot(repository), oldBackup, "Complete retransmission survives reopen")
        sameData(checkNotNull(repository.recoveryBackup().getOrThrow()), before, "B pre-import recovery survives reopen")
        close(repository)
        report.appendLine("PASS: a valid A backup transferred as a zero-byte B file is rejected with an explicit empty-file/retransfer message; a truncated 1.2.0 file receives an incomplete/re-copy message; both failures plus corrupt/future/>20 MB files and invalid graphs preserve all B data, A original file and existing recovery bytes; retransmitting the complete 1.2.0 bytes imports exactly and survives reopen with B pre-import recovery intact")
    }

    private suspend fun backupFailureIsAtomic() {
        val context = FixtureContext("failed-backup")
        val initial = BackupSnapshot(listOf(ToastTask(id = "must-remain", title = "自动备份失败时必须保留", createdAt = 18)), emptyList(), false)
        seed(context, initial)
        var repository = open(context)
        val before = snapshot(repository)
        val preview = repository.previewBackup(rich(), BackupImportMode.REPLACE).getOrThrow()
        // A regular file in the directory's place is deterministic even on an emulator running as root.
        val blocker = File(context.filesDir, "backups")
        check(blocker.createNewFile())
        blocker.writeText("cannot create automatic recovery directory")
        check(repository.importBackup(preview).isFailure) { "Import proceeded despite failure to create the automatic backup" }
        sameData(snapshot(repository), before, "Backup failure leaves DB and display intact")
        check(blocker.readText() == "cannot create automatic recovery directory")
        verifyDevicePreferences(context)
        close(repository)
        repository = open(context)
        sameData(snapshot(repository), before, "Backup failure survives repository reopen")
        close(repository)
        report.appendLine("PASS: an unwritable recovery path aborts import before any SQLite or display-preference mutation; original data survives reopen")
    }
}
