package com.toastcalendar.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.toastcalendar.app.calendar.CalendarView
import com.toastcalendar.app.data.*
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Real OS input, actual product UI/repository, and cache-only legacy databases. Emulator only. */
class Span106Instrumentation : Instrumentation() {
    private val report = StringBuilder()
    private lateinit var directory: File
    private var fixture: UiFixtureActivity? = null
    private var run = SystemClock.uptimeMillis()
    private val today = LocalDate.now()
    private val density get() = targetContext.resources.displayMetrics.density
    private val startTitle = "只记开始 · 不替我补结束"
    private val spanTitle = "跨夜订单 · 22点至次日1点"
    private val longId = "span-106-three-day"
    private val allDayId = "span-106-dates"
    private val midnightId = "span-106-midnight"
    private val shortId = "span-106-short-midnight"

    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    override fun onStart() {
        try {
            requireEmulator()
            directory = File(checkNotNull(targetContext.getExternalFilesDir(null)), "verification-${BuildConfig.VERSION_NAME}").apply { check(isDirectory || mkdirs()) }
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            openFixture()
            optionalStartUi()
            spanUi()
            calendarSlicesAndDrag()
            closeFixture()
            for (schema in listOf(2, 1)) { run += 1; legacyMigration(schema); closeFixture() }
            report.appendLine("PASS: all order mutations used cache/ui-check-<run>/toast-calendar.db and isolated preferences; this runner never opened the production database")
            report.appendLine("Scope: emulator functional, real input and persistence verification; no physical-device performance claim")
            writeReport()
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", report.toString()) })
        } catch (failure: Throwable) {
            report.appendLine("FAIL: ${failure.stackTraceToString()}")
            if (::directory.isInitialized) {
                runCatching { screenshot("span-failure") }
                runCatching { File(directory, "span-windows.txt").writeText(dumpWindows()) }
                runCatching { writeReport() }
            }
            runCatching { closeFixture() }
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", report.toString()) })
        }
    }

    private fun optionalStartUi() {
        newTitle("仍然只填名称 · 日期时间可选")
        saveEditor()
        val quick = tasks().single()
        check(quick.scheduleDate == null && quick.scheduleEndDate == null && quick.startMinute == null && quick.endMinute == null && !quick.isScheduled) {
            "Title-only capture silently acquired a schedule: $quick"
        }
        check(quick.quantity == null && quick.bake == null && quick.urgency == null)
        assertSqlSchedule(quick)
        check(sqlTasks().single { it["id"] == quick.id }.let { it["quantity"] == null && it["bake"] == null && it["urgency"] == null })
        screenshot("span-01-title-only")
        report.appendLine("PASS: the actual new-order form still saves only a title with all date/time and optional attribute SQL fields unset")

        newTitle(startTitle)
        chooseDate("开始日期", today)
        screenshot("span-02-date-only-form")
        saveEditor()
        var saved = tasks().single { it.title == startTitle }
        check(saved.scheduleDate == today && saved.startMinute == null && saved.endMinute == null && saved.scheduleEndDate == null && saved.isScheduled) {
            "Choosing a start date invented a time/end: $saved"
        }
        openDetail(saved.id)
        click("编辑")
        chooseTime("开始时间", 9, 30)
        screenshot("span-03-start-only-form")
        saveEditor()
        await("Start-only UI save did not persist") { task(saved.id).startMinute == 570 && findText("编辑订单") == null }
        saved = task(saved.id)
        check(saved.scheduleDate == today && saved.scheduleEndDate == null && saved.endMinute == null && saved.isScheduled && !saved.allDay) {
            "Start-only capture invented an end or stayed all-day: $saved"
        }
        assertSqlSchedule(saved)
        val snapshot = tasks()
        closeFixture(); openFixture()
        check(tasks() == snapshot) { "Start-only fields changed after Activity/repository reopen" }
        openDetail(saved.id)
        click("编辑")
        ensureDescription("开始时间")
        check(nodeDescription("开始时间") != null) { "Saved start time did not restore in editor" }
        screenshot("span-04-start-only-restored")
        click("关闭")
        await("Pristine editor failed to close") { findText("编辑订单") == null }
        click("返回")
        report.appendLine("PASS: actual date picker created a date-only order; actual time picker added only 09:30 without a hidden finish time; the exact persisted model/SQL schedule survived closing and reopening")
    }

    private fun spanUi() {
        newTitle(spanTitle)
        chooseDate("开始日期", today)
        chooseTime("开始时间", 22, 0)
        setEndEnabled(true)
        chooseDate("结束日期", today.plusDays(1))
        chooseTime("结束时间", 1, 0)
        screenshot("span-05-overnight-form")
        saveEditor()
        val saved = tasks().single { it.title == spanTitle }
        check(saved.scheduleDate == today && saved.startMinute == 1320 && saved.scheduleEndDate == today.plusDays(1) && saved.endMinute == 60 && saved.durationMinutes == 180) {
            "Actual UI did not create the requested overnight range: $saved"
        }
        assertSqlSchedule(saved)
        openDetail(saved.id)
        screenshot("span-06-overnight-detail")
        click("编辑")
        ensureDescription("结束日期")
        ensureDescription("结束时间")
        screenshot("span-07-overnight-restored-editor")
        chooseTime("结束时间", 2, 0)
        saveEditor()
        await("Edited overnight finish was not persisted") { task(saved.id).endMinute == 120 && findText("编辑订单") == null }
        check(task(saved.id) == saved.copy(endMinute = 120)) { "Editing finish changed unrelated overnight fields" }
        click("编辑")
        chooseTime("结束时间", 1, 0)
        saveEditor()
        await("Restoring overnight finish did not persist") { task(saved.id) == saved && findText("编辑订单") == null }
        click("编辑")
        setEndEnabled(false)
        saveEditor()
        await("Clearing optional finish did not persist") {
            task(saved.id) == saved.copy(scheduleEndDate = null, endMinute = null) && findText("编辑订单") == null
        }
        assertSqlSchedule(task(saved.id))
        click("编辑")
        setEndEnabled(true)
        chooseDate("结束日期", today.plusDays(1))
        chooseTime("结束时间", 1, 0)
        saveEditor()
        await("Optional finish did not restore after clearing") { task(saved.id) == saved && findText("编辑订单") == null }
        val all = tasks()
        closeFixture(); openFixture()
        check(tasks() == all) { "Overnight schedule changed after Activity/repository reopen" }
        report.appendLine("PASS: the actual start/end pickers created 22:00 -> next-day 01:00 (180 minutes); editing the finish to 02:00 and back changed only endMinute; disabling finish cleared both finish fields to SQL NULL; re-enabling restored the chosen range and all schedule dates/attributes survived reopening")
    }

    private fun calendarSlicesAndDrag() {
        val activity = checkNotNull(fixture)
        val long = ToastTask(id = longId, title = "贯穿三天 · 拖动整张订单", scheduleDate = today, startMinute = 540,
            scheduleEndDate = today.plusDays(2), endMinute = 600, notes = "续片仍是同一订单", status = TaskStatus.IN_PROGRESS, createdAt = 1770000000010L)
        val dates = ToastTask(id = allDayId, title = "三天按日订单", scheduleDate = today, scheduleEndDate = today.plusDays(2), allDay = true,
            status = TaskStatus.IN_PROGRESS, createdAt = 1770000000020L)
        val midnight = ToastTask(id = midnightId, title = "午夜结束 · 不占次日", scheduleDate = today, startMinute = 1080,
            scheduleEndDate = today.plusDays(1), endMinute = 0, status = TaskStatus.IN_PROGRESS, createdAt = 1770000000030L)
        val short = ToastTask(id = shortId, title = "跨午夜两分钟 · 两天都能点击", scheduleDate = today, startMinute = 1439,
            scheduleEndDate = today.plusDays(1), endMinute = 1, status = TaskStatus.IN_PROGRESS, createdAt = 1770000000040L)
        runBlocking { listOf(long, dates, midnight, short).forEach { activity.repository.save(it).getOrThrow() } }
        // These are isolated fixture preferences, set before constructing its real calendar.
        activity.getSharedPreferences("calendar_viewport", Context.MODE_PRIVATE).edit().putFloat("hourOffset", 360 * density).commit()
        click("日历")
        var view = calendar()
        main { view.geometry.zoom = 3.0; view.geometry.topTime = today.toEpochDay() - .2; view.invalidate() }
        idle(350)
        main {
            val first = view.eventSlicesForTesting(today).single { it.task.id == longId }
            val middle = view.eventSlicesForTesting(today.plusDays(1)).single { it.task.id == longId }
            val last = view.eventSlicesForTesting(today.plusDays(2)).single { it.task.id == longId }
            check(first.startMinute == 540 && first.endMinute == 1440 && !first.continuesBefore && first.continuesAfter)
            check(middle.startMinute == 0 && middle.endMinute == 1440 && middle.continuesBefore && middle.continuesAfter)
            check(last.startMinute == 0 && last.endMinute == 600 && last.continuesBefore && !last.continuesAfter)
            check(view.eventSlicesForTesting(today.plusDays(1)).none { it.task.id == midnightId }) { "Half-open midnight endpoint duplicated into the next day" }
            for (offset in 0L..2L) check(view.eventSlicesForTesting(today.plusDays(offset)).count { it.task.id == allDayId } == 1)
            check(view.eventSlicesForTesting(today.plusDays(3)).none { it.task.id == allDayId })
            val marker = view.eventSlicesForTesting(today).single { it.task.title == startTitle }
            check(marker.isStartMarker && marker.startMinute == 570 && marker.endMinute == null && !marker.continuesAfter)
        }
        screenshot("span-08-week-slices")
        val beforeTap = tasks()
        tapEvent(view, longId, today.plusDays(1))
        assertDetail(longId)
        check(tasks() == beforeTap) { "Tapping a continuation mutated order data" }
        screenshot("span-09-continuation-opens-same-order")
        click("返回")
        view = calendar()
        main { view.geometry.zoom = 3.0; view.geometry.topTime = today.toEpochDay() - .2; view.invalidate() }
        idle(250)
        val beforeDrag = tasks()
        val start = task(longId)
        val rect = eventRect(view, longId, today.plusDays(1))
        val origin = screenOrigin(view)
        val x = origin[0] + rect.centerX(); val y = origin[1] + rect.centerY()
        val shift = view.geometry.rowHeight().toFloat()
        val down = SystemClock.uptimeMillis()
        touch(down, MotionEvent.ACTION_DOWN, x, y)
        SystemClock.sleep(480)
        for (i in 1..24) { touch(down, MotionEvent.ACTION_MOVE, x, y + shift * i / 24); SystemClock.sleep(12) }
        touch(down, MotionEvent.ACTION_UP, x, y + shift)
        await("Dragging the middle continuation did not shift the original start date") { task(longId).scheduleDate == today.plusDays(1) }
        val moved = task(longId)
        check(moved == start.copy(scheduleDate = today.plusDays(1), scheduleEndDate = today.plusDays(3))) {
            "Dragging continuation changed duration, start time or unrelated fields: $moved"
        }
        check(moved.durationMinutes == start.durationMinutes && tasks().size == beforeDrag.size && tasks().filter { it.id != longId } == beforeDrag.filter { it.id != longId })
        assertSqlSchedule(moved)
        screenshot("span-10-whole-span-moved")
        report.appendLine("PASS: week scale slices each covered day once, including full middle days, date-only inclusive ends, start markers and a half-open midnight finish; a real continuation tap opened the original id; a real long-press drag from its middle day shifted both dates by one day with unchanged total duration, identity, fields and unrelated orders")

        val overnight = tasks().single { it.title == spanTitle }
        main { view.geometry.zoom = 5.0; view.geometry.topTime = today.toEpochDay() + 21.0 / 24; view.invalidate() }
        idle(250)
        screenshot("span-11-day-midnight-slices")
        check(eventRect(view, overnight.id, today).height() > 0)
        check(eventRect(view, overnight.id, today.plusDays(1)).height() > 0)
        val daySnapshot = tasks()
        tapEvent(view, overnight.id, today.plusDays(1))
        assertDetail(overnight.id)
        check(tasks() == daySnapshot)
        click("返回")
        view = calendar()
        main { view.geometry.zoom = 5.0; view.geometry.topTime = today.toEpochDay() + 21.0 / 24; view.invalidate() }
        idle(250)
        val shortFirst = eventRect(view, shortId, today)
        val shortNext = eventRect(view, shortId, today.plusDays(1))
        val boundary = 38 * density + view.geometry.y(today.plusDays(1).toEpochDay().toDouble()).toFloat()
        check(shortFirst.bottom <= boundary + 1f && shortNext.top >= boundary - 1f && !RectF.intersects(shortFirst, shortNext)) {
            "Minimum visible pieces leaked across midnight instead of staying in their own day: $shortFirst / $shortNext / $boundary"
        }
        screenshot("span-11b-two-minute-midnight-pieces")
        tapEvent(view, shortId, today)
        assertDetail(shortId)
        check(tasks() == daySnapshot) { "Tapping a short first-day piece changed task data" }
        click("返回")
        view = calendar()
        main { view.geometry.zoom = 5.0; view.geometry.topTime = today.toEpochDay() + 21.0 / 24; view.invalidate() }
        idle(250)
        tapEvent(view, shortId, today.plusDays(1))
        assertDetail(shortId)
        check(tasks() == daySnapshot) { "Tapping a short next-day piece changed task data" }
        click("返回")
        view = calendar()
        for (level in 0..5) {
            main { view.geometry.zoom = level.toDouble(); view.geometry.topTime = today.toEpochDay().toDouble(); view.invalidate() }
            idle(180)
            screenshot("span-12-scale-$level")
        }
        val persisted = tasks()
        closeFixture(); openFixture()
        check(tasks() == persisted) { "Calendar browsing/drag fields did not survive repository reopen" }
        check(tasks().map { it.id }.toSet().size == tasks().size)
        assertSqlSchedule(task(longId))
        report.appendLine("PASS: day scale displayed both sides of midnight and tapping its next-day piece opened the same overnight order; the 23:59 -> next-day 00:01 minimum-sized pieces stayed inside their own dates and real taps on either day opened the same original id; all six scales rendered and the moved whole-span survived reopen with no duplicated tasks")
    }

    private fun legacyMigration(schema: Int) {
        val file = databasePath()
        check(!file.exists()) { "Refusing to replace existing cache legacy fixture" }
        check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs())
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val optional = if (schema == 1) "NOT NULL" else ""
            db.execSQL("""CREATE TABLE tasks (
                id TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL, quantity INTEGER $optional CHECK(quantity > 0),
                bake TEXT $optional, urgency TEXT $optional, guest TEXT NOT NULL, deadline TEXT, notes TEXT NOT NULL,
                parent_id TEXT, status TEXT NOT NULL, schedule_date TEXT, start_minute INTEGER, end_minute INTEGER,
                all_day INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL, completed_at INTEGER, position INTEGER NOT NULL,
                CHECK(start_minute IS NULL OR (start_minute >= 0 AND start_minute < 1440)),
                CHECK(end_minute IS NULL OR (end_minute > 0 AND end_minute <= 1440)),
                CHECK(start_minute IS NULL OR end_minute IS NULL OR start_minute < end_minute))""")
            db.execSQL("CREATE INDEX tasks_parent ON tasks(parent_id)"); db.execSQL("CREATE INDEX tasks_date ON tasks(schedule_date)")
            db.execSQL("""CREATE TABLE furnace (id TEXT PRIMARY KEY NOT NULL, date TEXT, day_of_week INTEGER,
                start_minute INTEGER NOT NULL, end_minute INTEGER NOT NULL, level TEXT NOT NULL, position INTEGER NOT NULL,
                CHECK(start_minute >= 0 AND start_minute < end_minute AND end_minute <= 1440),
                CHECK(day_of_week IS NULL OR (day_of_week >= 1 AND day_of_week <= 7)))""")
            db.execSQL("CREATE TABLE preferences (key TEXT PRIMARY KEY NOT NULL,value TEXT NOT NULL)")
            fun row(id: String, position: Int, parent: String?, status: String, date: String?, start: Int?, end: Int?, allDay: Int, nullable: Boolean = false) {
                db.execSQL("INSERT INTO tasks VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", arrayOf<Any?>(id, "旧数据 $id 🍞", if (nullable) null else 2,
                    if (nullable) null else if (schema == 1 && parent == null) "FULL" else "DEEP", if (nullable) null else "WEEK", "FAMILY", "2026-12-31",
                    "备注\n包含引号 \"保留\"", parent, status, date, start, end, allDay, 1770000000000L + position, if (status == "DONE") 1770000360000L else null, position))
            }
            row("legacy-root", 40, null, "PENDING", null, null, null, 0, schema == 2)
            row("legacy-to-midnight", 10, "legacy-root", "DONE", "2026-10-15", 1410, 1440, 0)
            row("legacy-all-day", 23, null, "IN_PROGRESS", "2026-10-16", null, null, 1)
            row("legacy-unplanned", 17, "legacy-root", "PENDING", null, null, null, 0)
            db.execSQL("INSERT INTO furnace VALUES ('legacy-daily',NULL,NULL,540,660,'HIGH',17)")
            db.execSQL("INSERT INTO furnace VALUES ('legacy-weekly',NULL,3,600,720,'MEDIUM_HIGH',23)")
            db.execSQL("INSERT INTO furnace VALUES ('legacy-date','2026-10-15',NULL,0,1440,'UNSET',41)")
            db.execSQL("INSERT INTO preferences VALUES ('demo_loaded','true')")
            db.version = schema
        }
        val oldRows = sqlTasks().map { row -> row.mapValues { (key, value) -> if (key == "bake" && value == "FULL") "DEEP" else value } }
        val oldOther = otherTables()
        openFixture()
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            check(db.version == 3)
            db.rawQuery("PRAGMA table_info(tasks)", null).use { cursor ->
                val columns = buildList { while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name"))) }
                check(columns.size == 18 && columns.last() == "schedule_end_date")
            }
        }
        val migrated = sqlTasks()
        check(migrated.map { it.filterKeys { key -> key != "schedule_end_date" } } == oldRows) { "Schema $schema -> 3 changed existing typed values/positions" }
        check(migrated.all { it["schedule_end_date"] == null }) { "Migration invented end dates" }
        check(otherTables() == oldOther) { "Migration changed furnace or database preferences" }
        val loaded = tasks()
        check(loaded.size == 4 && loaded.all { it.scheduleEndDate == null })
        check(task("legacy-to-midnight").durationMinutes == 30 && task("legacy-to-midnight").status == TaskStatus.DONE && task("legacy-to-midnight").completedAt == 1770000360000L)
        check(task("legacy-all-day").allDay && task("legacy-all-day").scheduleDate == LocalDate.of(2026, 10, 16))
        if (schema == 2) check(task("legacy-root").let { it.quantity == null && it.bake == null && it.urgency == null })
        closeFixture(); openFixture()
        check(tasks() == loaded && sqlTasks() == migrated && otherTables() == oldOther) { "Migrated schema $schema data changed after reopening" }
        report.appendLine("PASS: hand-authored schema $schema upgraded through the real repository to schema 3; all original 17 typed SQL fields/positions survived${if (schema == 1) " except the existing FULL -> DEEP mapping" else " unchanged"}, every new end date stayed SQL NULL, old 24:00/all-day/unscheduled/hierarchy/completion data and furnace/preferences survived reopen")
        legacyMidnightUi(schema)
    }

    private fun legacyMidnightUi(schema: Int) {
        val models = tasks()
        val rows = sqlTasks()
        val other = otherTables()
        val original = task("legacy-to-midnight")
        check(original.endMinute == 1440 && original.scheduleEndDate == null)
        click("日历")
        val view = calendar()
        main { view.geometry.zoom = 5.0; view.geometry.topTime = original.scheduleDate!!.toEpochDay() + 23.0 / 24; view.invalidate() }
        idle(250)
        tapEvent(view, original.id, original.scheduleDate!!)
        assertDetail(original.id)
        click("编辑")
        chooseTime("结束时间", 0, 0, expectedInitialMinute = 1440)
        screenshot("span-13-schema-$schema-legacy-midnight-confirmed")
        saveEditor()
        await("Legacy 24:00 picker confirmation changed the saved model") { task(original.id) == original && findText("编辑订单") == null }
        check(tasks() == models) { "Confirming legacy midnight changed some task field" }
        val after = sqlTasks()
        check(after.map { it.filterKeys { key -> key != "position" } } == rows.map { it.filterKeys { key -> key != "position" } } &&
            after.map { it["id"] } == rows.map { it["id"] }) { "Confirming legacy midnight changed SQL fields or order" }
        check(otherTables() == other)
        closeFixture(); openFixture()
        check(tasks() == models && sqlTasks() == after && otherTables() == other)
        report.appendLine("PASS: schema-$schema migrated DONE 23:30 -> 24:00 order opened via a real calendar tap; its native finish picker initially showed 00:00 and confirming 00:00 retained endMinute=1440/endDate=NULL; every model/business SQL field, task order and other tables stayed identical after save/reopen (the existing save path may renumber raw positions without changing order)")
    }

    private fun newTitle(title: String) {
        click("新建订单")
        await("New editor missing") { findText("新增订单") != null }
        await("New title field missing") { findNode { it.isEditable && it.isVisibleToUser } != null }
        setText(checkNotNull(findNode { it.isEditable && it.isVisibleToUser }), title)
        idle(200)
        if (uiAutomation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }) {
            sendKeyDownUpSync(KeyEvent.KEYCODE_BACK); idle(350)
        }
        check(findText("新增订单") != null) { "Hiding keyboard dismissed editor" }
    }

    private fun saveEditor() {
        val label = listOf("保存修改", "加入日历", "加入收件箱").firstOrNull { findText(it) != null } ?: error("Save button missing")
        click(label)
        await("Save did not close the editor") { findText("编辑订单") == null && findText("新增订单") == null }
        check(checkNotNull(fixture).repository.error.value == null)
        idle(150)
    }

    private fun chooseDate(description: String, value: LocalDate) {
        clickDescription(description)
        await("Date picker failed to open for $description") { findNode { it.className?.toString()?.contains("DatePicker") == true } != null || findText("OK") != null || findText("确定") != null }
        if (value != today) {
            var selected = false
            repeat(3) {
                if (!selected) {
                    val day = findDate(value)
                    if (day != null) { tap(day.bounds()); selected = true }
                    else {
                        val next = findNode { it.isVisibleToUser && listOf(it.text?.toString().orEmpty(), it.contentDescription?.toString().orEmpty()).any { label ->
                            label.contains("Next month", true) || label.contains("下个月") || label.contains("下一个月")
                        } } ?: error("Date ${value} is not visible and next-month control missing")
                        tap(next.bounds()); idle(200)
                    }
                }
            }
            check(selected) { "Requested date cell not found: $value" }
        }
        clickDialogPositive()
        await("Date picker did not close") { findNode { it.className?.toString()?.contains("DatePicker") == true } == null }
        idle(200)
    }

    private fun findDate(date: LocalDate): AccessibilityNodeInfo? {
        val month = date.format(DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH))
        val day = Regex("(?<![0-9])${date.dayOfMonth}(?![0-9])")
        return findNode { node ->
            if (!node.isVisibleToUser) false else listOf(node.contentDescription?.toString().orEmpty(), node.text?.toString().orEmpty()).any { label ->
                (label.contains(month, true) && label.contains(date.year.toString()) && day.containsMatchIn(label)) ||
                    (label.contains("${date.monthValue}月") && label.contains("${date.dayOfMonth}日") && label.contains(date.year.toString()))
            }
        }
    }

    private fun chooseTime(description: String, hour: Int, minute: Int, expectedInitialMinute: Int? = null) {
        clickDescription(description)
        await("Time picker missing for $description") { findNode { it.className?.toString()?.contains("TimePicker") == true } != null || findText("OK") != null || findText("确定") != null }
        val currentFields = findNodes { it.isEditable && it.isVisibleToUser }
        if (currentFields.none { it.viewIdResourceName == "android:id/input_hour" } ||
            currentFields.none { it.viewIdResourceName == "android:id/input_minute" }) {
            val keyboard = findNode { node -> node.isVisibleToUser && listOf(node.text?.toString().orEmpty(), node.contentDescription?.toString().orEmpty()).any {
                it.contains("text input", true) || it.contains("文本") || it.contains("键盘") || it.contains("文字输入")
            } }
            if (keyboard != null) { tap(keyboard.bounds()); idle(250) }
        }
        val fields = findNodes { it.isEditable && it.isVisibleToUser }.sortedBy { it.bounds().left }
        // A visible background editor or an IME can expose another editable node.
        // Prefer the standard native dialog IDs rather than counting all windows.
        val nativeHour = fields.singleOrNull { it.viewIdResourceName == "android:id/input_hour" }
        val nativeMinute = fields.singleOrNull { it.viewIdResourceName == "android:id/input_minute" }
        val hours: AccessibilityNodeInfo
        val minutes: AccessibilityNodeInfo
        if (nativeHour != null && nativeMinute != null) {
            hours = nativeHour; minutes = nativeMinute
        } else {
            check(nativeHour == null && nativeMinute == null && fields.size == 2) { "Native TimePicker hour/minute IDs missing and editable fallback is ambiguous: ${fields.map { it.viewIdResourceName }}" }
            hours = fields[0]; minutes = fields[1]
        }
        if (expectedInitialMinute != null) check(hours.text?.toString()?.toIntOrNull() == (expectedInitialMinute / 60) % 24 &&
            minutes.text?.toString()?.toIntOrNull() == expectedInitialMinute % 60) { "Native picker did not restore the original midnight time: ${hours.text}:${minutes.text}" }
        setText(hours, hour.toString()); setText(minutes, minute.toString().padStart(2, '0'))
        clickDialogPositive()
        await("Time picker did not close") { findNode { it.className?.toString()?.contains("TimePicker") == true } == null }
        idle(200)
    }

    private fun setEndEnabled(enabled: Boolean) {
        ensureDescription("设置结束日期与时间")
        val owner = checkedOwner(checkNotNull(nodeDescription("设置结束日期与时间")))
        check(owner.isChecked != enabled) { "Finish toggle already in requested state" }
        tap(owner.bounds())
        await("Finish toggle did not change state") { nodeDescription("设置结束日期与时间")?.let { checkedOwner(it).isChecked } == enabled }
        idle(200)
    }

    private fun checkedOwner(node: AccessibilityNodeInfo): AccessibilityNodeInfo {
        var current: AccessibilityNodeInfo? = node
        repeat(8) { val value = current ?: return@repeat; if (value.isCheckable) return value; current = value.parent }
        fun child(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.isCheckable) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let { child(it)?.let { match -> return match } }
            return null
        }
        return child(node) ?: error("Described finish toggle has no checkable owner")
    }

    private fun clickDialogPositive() {
        val node = findNode { it.isVisibleToUser && it.viewIdResourceName == "android:id/button1" }
            ?: findText("OK") ?: findText("确定") ?: error("Native dialog positive button missing")
        tap(clickableOwner(node).bounds()); idle(220)
    }

    private fun openDetail(id: String) {
        val current = task(id)
        if (findText(current.title) == null) {
            // A newly scheduled order moves to IN_PROGRESS. Use the real queue
            // control before looking for its card; do not inject detail state.
            click(current.status.label)
            await("Order ${current.title} did not appear in its ${current.status.label} queue") { findText(current.title) != null }
        }
        click(current.title)
        assertDetail(id)
    }
    private fun assertDetail(id: String) = await("Expected original order detail $id") {
        findNode { it.isVisibleToUser && it.contentDescription?.toString() == "订单标题" }?.text?.toString() == task(id).title
    }
    private fun calendar(): CalendarView {
        await("CalendarView fixture callback missing") { fixture?.calendarForTesting?.isAttachedToWindow == true }
        return checkNotNull(fixture!!.calendarForTesting)
    }
    private fun eventRect(view: CalendarView, id: String, date: LocalDate): RectF {
        var bounds: RectF? = null
        await("Visible calendar piece missing for $id on $date") {
            main { bounds = view.eventBoundsForTesting(id, date) }
            bounds?.let { !it.isEmpty && it.width() > 1 && it.height() > 1 } == true
        }
        return checkNotNull(bounds)
    }
    private fun tapEvent(view: CalendarView, id: String, date: LocalDate) {
        val bounds = eventRect(view, id, date); val origin = screenOrigin(view)
        tap(origin[0] + bounds.centerX(), origin[1] + bounds.centerY()); idle(350)
    }
    private fun screenOrigin(view: CalendarView) = IntArray(2).also { main { view.getLocationOnScreen(it) } }
    private fun tasks() = checkNotNull(fixture).repository.tasks.value.toList()
    private fun task(id: String) = tasks().single { it.id == id }
    private fun databasePath() = File(targetContext.cacheDir, "ui-check-$run/toast-calendar.db")
    private fun sqlTasks() = query("SELECT * FROM tasks ORDER BY position ASC, created_at ASC")
    private fun otherTables() = listOf(query("SELECT * FROM furnace ORDER BY position ASC"), query("SELECT * FROM preferences ORDER BY key ASC"))
    private fun query(sql: String): List<Map<String, Any?>> = SQLiteDatabase.openDatabase(databasePath().path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
        db.rawQuery(sql, null).use { cursor -> buildList {
            while (cursor.moveToNext()) add(cursor.columnNames.mapIndexed { index, name -> name to when (cursor.getType(index)) {
                Cursor.FIELD_TYPE_NULL -> null; Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(index); Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(index)
                Cursor.FIELD_TYPE_STRING -> cursor.getString(index); else -> error("Unexpected SQL blob in $name")
            } }.toMap())
        } }
    }
    private fun assertSqlSchedule(task: ToastTask) {
        val row = sqlTasks().single { it["id"] == task.id }
        check(row["schedule_date"] == task.scheduleDate?.toString() && row["schedule_end_date"] == task.scheduleEndDate?.toString() &&
            row["start_minute"] == task.startMinute?.toLong() && row["end_minute"] == task.endMinute?.toLong()) { "Typed SQL schedule differs from repository: $row" }
    }
    private fun openFixture() {
        fixture = startActivitySync(Intent(targetContext, UiFixtureActivity::class.java).putExtra("run", run).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as UiFixtureActivity
        runBlocking { withTimeout(5_000) { checkNotNull(fixture).repository.ready.first { it } } }
        check(fixture!!.repository.error.value == null) { fixture!!.repository.error.value.orEmpty() }
        idle(450)
    }
    private fun closeFixture() { fixture?.let { main { it.finish() }; idle(350) }; fixture = null }
    private fun requireEmulator() {
        val fingerprint = Build.FINGERPRINT.lowercase(Locale.ROOT)
        check((fingerprint.contains("generic") || fingerprint.contains("emulator") || fingerprint.contains("emu64") || fingerprint.contains("sdk_gphone")) &&
            Build.HARDWARE.lowercase(Locale.ROOT) in setOf("ranchu", "goldfish")) { "Span 1.0.6 tests are emulator-only" }
    }
    private fun findNodes(predicate: (AccessibilityNodeInfo) -> Boolean): List<AccessibilityNodeInfo> {
        if (Build.VERSION.SDK_INT >= 33) uiAutomation.clearCache()
        val result = mutableListOf<AccessibilityNodeInfo>()
        fun visit(node: AccessibilityNodeInfo?) { if (node == null) return; if (predicate(node)) result += node; for (i in 0 until node.childCount) visit(node.getChild(i)) }
        uiAutomation.windows.sortedByDescending { it.layer }.forEach { visit(it.root) }
        return result
    }
    private fun findNode(predicate: (AccessibilityNodeInfo) -> Boolean) = findNodes(predicate).firstOrNull()
    private fun findText(text: String, visible: Boolean = true) = findNode { (!visible || it.isVisibleToUser) && (it.text?.toString() == text || it.contentDescription?.toString() == text) }
    private fun nodeDescription(description: String, visible: Boolean = true) = findNode { (!visible || it.isVisibleToUser) && it.contentDescription?.toString() == description }
    private fun ensureDescription(description: String) = ensureNode(description) { nodeDescription(description, false) }
    private fun ensureNode(label: String, lookup: () -> AccessibilityNodeInfo?): AccessibilityNodeInfo {
        repeat(30) {
            val node = lookup()
            if (node != null) {
                node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
                idle(130)
                val current = lookup()
                if (current?.isVisibleToUser == true && current.bounds().height() >= 12 * density) return current
            }
            val scroll = findNode { it.isVisibleToUser && it.className?.toString() == "android.widget.ScrollView" }
                ?: error("$label is missing and no editor ScrollView is available")
            check(scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) { "$label could not be found before the end of the form" }
            idle(180)
        }
        error("Could not bring $label into view")
    }
    private fun click(text: String) {
        ensureNode(text) { findText(text, false) }
        tapSettled(text) { findText(text)?.let(::clickableOwner) }
    }
    private fun clickDescription(description: String) {
        ensureDescription(description)
        tapSettled(description) { nodeDescription(description)?.let(::clickableOwner) }
    }
    private fun tapSettled(label: String, lookup: () -> AccessibilityNodeInfo?) {
        var previous: Rect? = null; var stable = 0
        repeat(60) {
            val node = lookup()
            val bounds = node?.bounds()
            if (node?.isVisibleToUser == true && node.isEnabled && bounds != null && !bounds.isEmpty) {
                stable = if (bounds == previous) stable + 1 else 0
                if (stable >= 4) { tap(bounds); idle(180); return }
                previous = bounds
            }
            idle(100)
        }
        error("$label did not settle into an enabled, visible input target")
    }
    private fun clickableOwner(node: AccessibilityNodeInfo): AccessibilityNodeInfo {
        var current: AccessibilityNodeInfo? = node
        repeat(8) { val value = current ?: return@repeat; if (value.isClickable) return value; current = value.parent }
        return node
    }
    private fun setText(node: AccessibilityNodeInfo, text: String) = check(node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
    })) { "Actual text input rejected '$text'" }
    private fun AccessibilityNodeInfo.bounds() = Rect().also { getBoundsInScreen(it) }
    private fun tap(bounds: Rect) = tap(bounds.exactCenterX(), bounds.exactCenterY())
    private fun tap(x: Float, y: Float) { val down = SystemClock.uptimeMillis(); touch(down, MotionEvent.ACTION_DOWN, x, y); SystemClock.sleep(65); touch(down, MotionEvent.ACTION_UP, x, y) }
    private fun touch(down: Long, action: Int, x: Float, y: Float) {
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
        val coords = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = .1f })
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        try { check(uiAutomation.injectInputEvent(event, true)) { "OS touch input was rejected" } } finally { event.recycle() }
    }
    private fun await(message: String, predicate: () -> Boolean) { repeat(80) { if (predicate()) return; SystemClock.sleep(100) }; error(message) }
    private fun main(action: () -> Unit) = runOnMainSync(action)
    private fun idle(ms: Long) { waitForIdleSync(); SystemClock.sleep(ms); waitForIdleSync() }
    private fun screenshot(name: String) {
        val bitmap = checkNotNull(uiAutomation.takeScreenshot())
        try { File(directory, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } } finally { bitmap.recycle() }
    }
    private fun writeReport() = File(directory, "span-report.txt").writeText(report.toString())
    private fun dumpWindows() = buildString {
        fun appendNode(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null) return
            appendLine("${"  ".repeat(depth)}${node.className} text=${node.text} description=${node.contentDescription} checked=${node.isChecked} checkable=${node.isCheckable} enabled=${node.isEnabled} bounds=${node.bounds()}")
            for (i in 0 until node.childCount) appendNode(node.getChild(i), depth + 1)
        }
        uiAutomation.windows.forEach { appendLine("WINDOW ${it.id} ${it.type} ${it.title}"); appendNode(it.root, 0) }
    }
}
