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
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Framework-only, cache-isolated storage verification. Never opens the production database. */
class RepeatStorageInstrumentation : Instrumentation() {
    private val report = StringBuilder()
    private val stamp = SystemClock.uptimeMillis()
    private var repository: ToastRepository? = null
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    override fun onStart() {
        try {
            check(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk_gphone") || Build.HARDWARE.contains("ranchu")) { "Emulator-only verifier" }
            runBlocking {
                for (schema in 1..3) migration(schema)
                exceptionsAndRoundTrip()
            }
            report.appendLine("PASS: all databases were cache/repeat-storage-$stamp-*; production data and preferences were untouched")
            finishWith(Activity.RESULT_OK)
        } catch (failure: Throwable) {
            report.appendLine("FAIL: ${failure.stackTraceToString()}")
            finishWith(Activity.RESULT_CANCELED)
        } finally { repository?.close(); repository = null }
    }

    private fun finishWith(result: Int) {
        val directory = File(checkNotNull(targetContext.getExternalFilesDir(null)), "verification-${BuildConfig.VERSION_NAME}").apply { mkdirs() }
        File(directory, "repeat-storage-report.txt").writeText(report.toString())
        finish(result, Bundle().apply { putString("stream", report.toString()) })
    }

    private fun isolated(name: String): Context {
        val directory = File(targetContext.cacheDir, "repeat-storage-$stamp-$name").apply { check(mkdirs() || isDirectory) }
        return object : ContextWrapper(targetContext) {
            override fun getApplicationContext(): Context = this
            override fun getDatabasePath(name: String): File = File(directory, name)
            override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name), factory)
            override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?, errorHandler: DatabaseErrorHandler?): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name).path, factory, errorHandler)
        }
    }

    private suspend fun open(context: Context): ToastRepository = ToastRepository(context).also {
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
            // Hand-written pre-release schemas, including non-contiguous user ordering positions.
            db.execSQL("""CREATE TABLE tasks (
                id TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL, quantity INTEGER,
                bake TEXT, urgency TEXT, guest TEXT NOT NULL, deadline TEXT, notes TEXT NOT NULL,
                parent_id TEXT, status TEXT NOT NULL, schedule_date TEXT, start_minute INTEGER, end_minute INTEGER,
                all_day INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL, completed_at INTEGER, position INTEGER NOT NULL
                ${if (schema == 3) ", schedule_end_date TEXT" else ""}
            )""")
            db.execSQL("CREATE INDEX tasks_parent ON tasks(parent_id)")
            db.execSQL("CREATE INDEX tasks_date ON tasks(schedule_date)")
            db.execSQL("""INSERT INTO tasks VALUES ('legacy-parent','父订单旧数据',2,'${if (schema == 1) "FULL" else "DEEP"}','MONTH','FAMILY','2026-12-31','备注与换行\n第二行',NULL,'PENDING','2026-10-18',1320,${if (schema == 3) "60" else "1440"},0,1000,NULL,9${if (schema == 3) ",'2026-10-19'" else ""})""")
            db.execSQL("""INSERT INTO tasks VALUES ('legacy-child','已完成的子订单',${if (schema == 1) "1,'LIGHT','LATER'" else "NULL,NULL,NULL"},'WORK',NULL,'历史记录','legacy-parent','DONE',NULL,NULL,NULL,0,1001,1002,4${if (schema == 3) ",NULL" else ""})""")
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
        val repo = open(context)
        check(repo.tasks.value.size == 2)
        val afterTasks = rows(path, "tasks")
        val expectedColumns = beforeTasks.first + (if (schema < 3) listOf("schedule_end_date") else emptyList()) + listOf("repeat_rule", "repeat_series_id", "repeat_occurrence_date", "repeat_cancelled")
        check(afterTasks.first == expectedColumns && afterTasks.first.size == 22) { "Migration changed original column order: ${afterTasks.first}" }
        val expectedRows = beforeTasks.second.map { row -> row.toMutableList().apply {
            if (schema == 1 && this[3] == "FULL") this[3] = "DEEP"
            if (schema < 3) add(null)
            addAll(listOf(null, null, null, "0"))
        }.toList() }
        check(afterTasks.second == expectedRows) { "Schema $schema changed task values or ordering" }
        check(rows(path, "furnace") == beforeFurnace && rows(path, "preferences") == beforePreferences)
        SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READONLY).use { check(it.version == 4) }
        check(repo.tasks.value.all { it.repeatRule == null && it.repeatSeriesId == null && it.repeatOccurrenceDate == null && !it.repeatCancelled })
        repo.close(); repository = null
        report.appendLine("PASS: handwritten schema $schema → 4 preserves every legacy task column/value/position (FULL → DEEP only for v1), furnace and preferences; exactly 22 columns")
    }

    private suspend fun exceptionsAndRoundTrip() {
        val context = isolated("operations")
        var repo = open(context)
        val day = LocalDate.of(2026, 10, 18)
        val rules = listOf(
            RepeatRule(RepeatUnit.DAY),
            RepeatRule(RepeatUnit.WEEK, interval = 2, untilDate = day.plusDays(42)),
            RepeatRule(RepeatUnit.MONTH, interval = 3, count = 5),
            RepeatRule(RepeatUnit.YEAR, interval = 2, count = 3),
        )
        val templates = rules.mapIndexed { i, rule -> ToastTask(id = "rule-$i", title = "规则 $i", scheduleDate = day, repeatRule = rule, createdAt = 1234L + i) }
        for (task in templates) repo.saveSeries(task).getOrThrow()
        val span = ToastTask(id = "span", title = "每次跨夜", scheduleDate = day, startMinute = 1320, scheduleEndDate = day.plusDays(1), endMinute = 60,
            deadline = day.plusDays(20), repeatRule = RepeatRule(RepeatUnit.DAY, count = 3), notes = "不复制未来行", createdAt = 99L)
        repo.saveSeries(span).getOrThrow()
        check(repo.tasks.value.size == 5) { "Saving rules eagerly generated future rows" }
        repo.toggleComplete(occurrenceId(span.id, day)).getOrThrow()
        repo.moveScheduled(occurrenceId(span.id, day.plusDays(1)), day.plusDays(4), 1380).getOrThrow()
        repo.delete(occurrenceId(span.id, day.plusDays(2))).getOrThrow()
        val persisted = repo.tasks.value
        check(persisted.size == 8)
        check(persisted.first { it.id == span.id } == span)
        val moved = resolveOccurrence(persisted, occurrenceId(span.id, day.plusDays(1)))!!
        check(moved.scheduleDate == day.plusDays(4) && moved.scheduleEndDate == day.plusDays(5) && moved.startMinute == 1380 && moved.endMinute == 120)
        check(moved.repeatOccurrenceDate == day.plusDays(1) && moved.scheduledDurationMinutes == span.scheduledDurationMinutes)
        check(resolveOccurrence(persisted, occurrenceId(span.id, day))!!.status == TaskStatus.DONE)
        check(resolveOccurrence(persisted, occurrenceId(span.id, day.plusDays(2))) == null)
        check(expandRecurringTasks(persisted, day.plusDays(1), day.plusDays(1)).none { it.repeatSeriesId == span.id && it.repeatOccurrenceDate == day.plusDays(1) })
        val expected = persisted.toList()
        repo.close(); repository = null
        repo = open(context)
        check(repo.tasks.value == expected) { "Rules or exceptions failed SQLite round trip" }
        check(templates.all { template -> repo.tasks.value.single { it.id == template.id }.repeatRule == template.repeatRule })
        repo.saveSeries(span.copy(title = "整组改名", repeatRule = RepeatRule(RepeatUnit.WEEK))).getOrThrow()
        check(repo.tasks.value.filter { it.repeatSeriesId == span.id } == expected.filter { it.repeatSeriesId == span.id })
        repo.deleteSeries(occurrenceId(span.id, day)).getOrThrow()
        check(repo.tasks.value.none { it.id == span.id || it.repeatSeriesId == span.id })
        check(repo.tasks.value == templates)
        repo.close(); repository = null
        report.appendLine("PASS: Daily/Weekly/Monthly/Yearly custom interval, Forever/Until/Count JSON rules and exceptions survive process-style repository reopen")
        report.appendLine("PASS: completing, moving a cross-day instance and skipping a third date persist only 3 exceptions; source template/future instances remain unchanged; series edit preserves history and series deletion removes its exceptions")
    }
}
