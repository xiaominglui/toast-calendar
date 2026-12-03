package com.toastcalendar.app

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import com.toastcalendar.app.data.*
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Cache-isolated migration, JSON and repository callback verification; no system alarms. */
class AlertStorageInstrumentation : Instrumentation() {
    private val report = StringBuilder()
    private val stamp = SystemClock.uptimeMillis()
    private var repository: ToastRepository? = null
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    override fun onStart() {
        try {
            check(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk_gphone") || Build.HARDWARE.contains("ranchu")) { "Emulator-only verifier" }
            runBlocking {
                for (schema in 1..4) migration(schema)
                roundTripAndExceptions()
                jsonValidation()
            }
            report.appendLine("PASS: every verification database was cache/alert-storage-$stamp-*; production data, preferences, alarms and notifications were untouched")
            finishWith(Activity.RESULT_OK)
        } catch (failure: Throwable) {
            report.appendLine("FAIL: ${failure.stackTraceToString()}")
            finishWith(Activity.RESULT_CANCELED)
        } finally { repository?.close(); repository = null }
    }

    private fun finishWith(result: Int) {
        val directory = File(checkNotNull(targetContext.getExternalFilesDir(null)), "verification-${BuildConfig.VERSION_NAME}").apply { mkdirs() }
        File(directory, "alert-storage-report.txt").writeText(report.toString())
        finish(result, Bundle().apply { putString("stream", report.toString()) })
    }

    private fun isolated(name: String): Context {
        val directory = File(targetContext.cacheDir, "alert-storage-$stamp-$name").apply { check(mkdirs() || isDirectory) }
        return object : ContextWrapper(targetContext) {
            override fun getApplicationContext(): Context = this
            override fun getDatabasePath(name: String): File = File(directory, name)
            override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name), factory)
            override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?, errorHandler: DatabaseErrorHandler?): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name).path, factory, errorHandler)
        }
    }

    private suspend fun open(context: Context, callback: (List<ToastTask>) -> Unit = {}): ToastRepository = ToastRepository(context, callback).also {
        repository = it
        withTimeout(10_000) { it.ready.first { ready -> ready } }
        check(it.error.value == null) { it.error.value.orEmpty() }
    }

    private fun rows(path: File, table: String): Pair<List<String>, List<List<String?>>> = SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
        db.rawQuery("SELECT * FROM $table ORDER BY " + if (table == "preferences") "key" else "position", null).use { cursor ->
            cursor.columnNames.toList() to buildList {
                while (cursor.moveToNext()) add((0 until cursor.columnCount).map { if (cursor.isNull(it)) null else cursor.getString(it) })
            }
        }
    }

    private suspend fun migration(schema: Int) {
        val context = isolated("schema-$schema")
        val path = context.getDatabasePath("toast-calendar.db")
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            db.execSQL("""CREATE TABLE tasks (
                id TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL, quantity INTEGER,
                bake TEXT, urgency TEXT, guest TEXT NOT NULL, deadline TEXT, notes TEXT NOT NULL,
                parent_id TEXT, status TEXT NOT NULL, schedule_date TEXT, start_minute INTEGER, end_minute INTEGER,
                all_day INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL, completed_at INTEGER, position INTEGER NOT NULL
                ${if (schema >= 3) ", schedule_end_date TEXT" else ""}
                ${if (schema == 4) ", repeat_rule TEXT, repeat_series_id TEXT, repeat_occurrence_date TEXT, repeat_cancelled INTEGER NOT NULL DEFAULT 0" else ""}
            )""")
            db.execSQL("CREATE INDEX tasks_parent ON tasks(parent_id)")
            db.execSQL("CREATE INDEX tasks_date ON tasks(schedule_date)")
            db.execSQL("""INSERT INTO tasks VALUES ('legacy-parent','父订单旧数据',2,'${if (schema == 1) "FULL" else "DEEP"}','MONTH','FAMILY','2026-12-31','备注与换行\n第二行',NULL,'PENDING','2026-10-18',1320,${if (schema >= 3) "60" else "1440"},0,1000,NULL,9${if (schema >= 3) ",'2026-10-19'" else ""}${if (schema == 4) ",'${RepeatRule(RepeatUnit.DAY, 2, count = 5).toStorageJson()}',NULL,NULL,0" else ""})""")
            db.execSQL("""INSERT INTO tasks VALUES ('legacy-child','已完成的子订单',${if (schema == 1) "1,'LIGHT','LATER'" else "NULL,NULL,NULL"},'WORK',NULL,'历史记录','legacy-parent','DONE',NULL,NULL,NULL,0,1001,1002,4${if (schema >= 3) ",NULL" else ""}${if (schema == 4) ",NULL,NULL,NULL,0" else ""})""")
            db.execSQL("CREATE TABLE furnace (id TEXT PRIMARY KEY NOT NULL,date TEXT,day_of_week INTEGER,start_minute INTEGER NOT NULL,end_minute INTEGER NOT NULL,level TEXT NOT NULL,position INTEGER NOT NULL)")
            db.execSQL("INSERT INTO furnace VALUES ('furnace','2026-10-18',NULL,300,420,'MEDIUM_LOW',7)")
            db.execSQL("CREATE TABLE preferences (key TEXT PRIMARY KEY NOT NULL,value TEXT NOT NULL)")
            db.execSQL("INSERT INTO preferences VALUES ('demo_loaded','true')")
            db.execSQL("INSERT INTO preferences VALUES ('custom_value','保留用户偏好')")
            db.version = schema
        }
        val beforeTasks = rows(path, "tasks")
        val beforeFurnace = rows(path, "furnace")
        val beforePreferences = rows(path, "preferences")
        val callbacks = AtomicInteger()
        val repo = open(context) { callbacks.incrementAndGet() }
        check(repo.tasks.value.size == 2 && callbacks.get() == 1)
        val afterTasks = rows(path, "tasks")
        val expectedColumns = beforeTasks.first + (if (schema < 3) listOf("schedule_end_date") else emptyList()) +
            (if (schema < 4) listOf("repeat_rule", "repeat_series_id", "repeat_occurrence_date", "repeat_cancelled") else emptyList()) + "alert_settings"
        check(afterTasks.first == expectedColumns && afterTasks.first.size == 23) { "Migration changed column order: ${afterTasks.first}" }
        val expectedRows = beforeTasks.second.map { row -> row.toMutableList().apply {
            if (schema == 1 && this[3] == "FULL") this[3] = "DEEP"
            if (schema < 3) add(null)
            if (schema < 4) addAll(listOf(null, null, null, "0"))
            add(null)
        }.toList() }
        check(afterTasks.second == expectedRows) { "Schema $schema changed existing task values or ordering" }
        check(rows(path, "furnace") == beforeFurnace && rows(path, "preferences") == beforePreferences)
        SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READONLY).use { check(it.version == 5) }
        check(repo.tasks.value.all { it.alertSettings == null })
        check(upcomingAlerts(repo.tasks.value, Instant.parse("2026-10-18T00:00:00Z"), ZoneId.of("UTC")).isEmpty())
        repo.close(); repository = null
        report.appendLine("PASS: handwritten schema $schema → 5 preserves every existing column/value/position (FULL → DEEP only for v1), repeat rules, furnace and preferences; exactly 23 columns; migrated NULL settings produce no reminders")
    }

    private suspend fun roundTripAndExceptions() {
        val context = isolated("round-trip")
        val callbacks = AtomicInteger()
        var repo = open(context) { callbacks.incrementAndGet() }
        val day = LocalDate.of(2026, 10, 21)
        val all = AlertSettings(listOf(OrderAlert(), OrderAlert(AlertAnchor.END, 0), OrderAlert(AlertAnchor.DEADLINE, 10080), OrderAlert(AlertAnchor.DEADLINE, 1_234_567_890_123L)), dateOnlyMinute = 1439)
        val templates = listOf(
            ToastTask(id = "legacy", title = "无提醒", deadline = day),
            ToastTask(id = "empty", title = "明确移除提醒", deadline = day, alertSettings = AlertSettings(emptyList())),
            ToastTask(id = "default", title = "默认30分钟", deadline = day, alertSettings = AlertSettings()),
            ToastTask(id = "custom", title = "多个锚点与自定义", deadline = day.plusDays(2), scheduleDate = day, startMinute = 540, endMinute = 600, alertSettings = all),
            ToastTask(id = "date", title = "日期基准可调整", deadline = day, alertSettings = AlertSettings(listOf(OrderAlert(minutesBefore = 60)), 540)),
        )
        templates.forEach { repo.save(it).getOrThrow() }
        check(callbacks.get() == templates.size + 1)
        val source = ToastTask(id = "series", title = "重复提醒", scheduleDate = day, startMinute = 540, endMinute = 600,
            repeatRule = RepeatRule(RepeatUnit.DAY), alertSettings = AlertSettings(), createdAt = 77)
        repo.saveSeries(source).getOrThrow()
        val firstId = occurrenceId(source.id, day)
        val first = resolveOccurrence(repo.tasks.value, firstId)!!
        repo.saveOccurrence(first.copy(alertSettings = AlertSettings(listOf(OrderAlert(minutesBefore = 5))))).getOrThrow()
        repo.toggleComplete(occurrenceId(source.id, day.plusDays(1))).getOrThrow()
        repo.delete(occurrenceId(source.id, day.plusDays(2))).getOrThrow()
        val expected = repo.tasks.value
        check(expected.first { it.id == source.id }.alertSettings == AlertSettings())
        check(expected.first { it.id == firstId }.alertSettings == AlertSettings(listOf(OrderAlert(minutesBefore = 5))))
        val beforeInvalid = callbacks.get()
        check(repo.save(ToastTask(title = "不应存入", alertSettings = AlertSettings(listOf(OrderAlert(minutesBefore = -1))))).isFailure)
        check(repo.tasks.value == expected && callbacks.get() == beforeInvalid)
        repo.close(); repository = null
        repo = open(context)
        check(repo.tasks.value == expected) { "Alert JSON/NULL/empty or occurrence settings failed SQLite reopen" }
        repo.saveSeries(source.copy(alertSettings = all)).getOrThrow()
        check(repo.tasks.value.filter { it.repeatSeriesId == source.id } == expected.filter { it.repeatSeriesId == source.id })
        check(resolveOccurrence(repo.tasks.value, occurrenceId(source.id, day.plusDays(3)))!!.alertSettings == all)
        repo.close(); repository = null
        report.appendLine("PASS: SQLite round trip preserves NULL, explicit no-alerts, default 30 minutes, all anchors, large Long offsets and date-only base minute; successful refresh callbacks publish snapshots, rejected edits do not")
        report.appendLine("PASS: one occurrence can change its reminders independently; completion/skip survive reopen and whole-series reminder edits preserve stored history while future dates inherit new settings")
    }

    private fun jsonValidation() {
        val settings = AlertSettings(listOf(OrderAlert(), OrderAlert(), OrderAlert(AlertAnchor.DEADLINE, 0)))
        check(alertSettingsFromJson(alertSettingsToJson(settings)) == settings.normalized())
        check(alertSettingsFromJson(alertSettingsToJson(AlertSettings(emptyList()))).alerts.isEmpty())
        val invalid = listOf(
            """{"version":2,"dateOnlyMinute":1439,"alerts":[]}""",
            """{"version":1,"dateOnlyMinute":1440,"alerts":[]}""",
            """{"version":1,"dateOnlyMinute":1439,"alerts":[{"anchor":"END","minutesBefore":-1}]}""",
            """{"version":1,"dateOnlyMinute":1439,"alerts":[{"anchor":"OTHER","minutesBefore":30}]}""",
            """{"version":1,"dateOnlyMinute":1439,"alerts":[{"anchor":"END","minutesBefore":9223372036854775807}]}""",
        )
        for (value in invalid) check(runCatching { alertSettingsFromJson(value) }.isFailure) { "Invalid reminder JSON was accepted: $value" }
        report.appendLine("PASS: versioned JSON deduplicates anchor/offset pairs and rejects unsupported versions, unknown anchors, negative/overflow offsets and invalid date minutes")
    }
}
