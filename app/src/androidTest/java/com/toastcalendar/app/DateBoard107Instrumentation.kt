package com.toastcalendar.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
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

/** Scheduling is independent of progress. All writes use disposable fixture data. */
class DateBoard107Instrumentation : Instrumentation() {
    private val report = StringBuilder()
    private lateinit var directory: File
    private var fixture: UiFixtureActivity? = null
    private val run = SystemClock.uptimeMillis()
    private val today = LocalDate.now()
    private val density get() = targetContext.resources.displayMetrics.density
    private val pendingTitle = "明天开始的订单 · 仍在收件箱"

    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    override fun onStart() {
        try {
            requireEmulator()
            directory = File(checkNotNull(targetContext.getExternalFilesDir(null)), "verification-1.0.7").apply { check(isDirectory || mkdirs()) }
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            openFixture()
            val pendingId = captureAndEditFutureOrder()
            editExistingStatuses()
            repositorySchedulingPreservesStatuses()
            dragPendingOrder(pendingId)
            val snapshot = tasks()
            closeFixture(); openFixture()
            check(tasks() == snapshot) { "Order fields/status changed after Activity/repository reopen" }
            assertSqlStatuses()
            check(findText(pendingTitle) != null) { "Scheduled pending order disappeared from the default board after reopen" }
            screenshot("date-board-05-persisted-default-board")
            report.appendLine("PASS: every model, completion timestamp and SQL status survived closing/reopening; the future pending order remained visible on the default board")
            report.appendLine("PASS: all writes used cache/ui-check-$run/toast-calendar.db and isolated preferences; production database was never opened by this runner")
            report.appendLine("Scope: emulator functional verification with real picker/touch input; no physical-device performance claim")
            closeFixture()
            writeReport()
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", report.toString()) })
        } catch (failure: Throwable) {
            report.appendLine("FAIL: ${failure.stackTraceToString()}")
            if (::directory.isInitialized) {
                runCatching { screenshot("date-board-failure") }
                runCatching { File(directory, "date-board-windows.txt").writeText(dumpWindows()) }
                runCatching { writeReport() }
            }
            runCatching { closeFixture() }
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", report.toString()) })
        }
    }

    private fun captureAndEditFutureOrder(): String {
        click("新建订单")
        await("New editor/title field missing") { findText("新增订单") != null && findNode { it.isEditable && it.isVisibleToUser } != null }
        setText(checkNotNull(findNode { it.isEditable && it.isVisibleToUser }), pendingTitle)
        idle(200)
        if (uiAutomation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }) {
            sendKeyDownUpSync(KeyEvent.KEYCODE_BACK); idle(350)
        }
        chooseDate(today.plusDays(1))
        saveEditor()
        val saved = tasks().single()
        check(saved.title == pendingTitle && saved.status == TaskStatus.PENDING && saved.completedAt == null)
        check(saved.scheduleDate == today.plusDays(1) && saved.startMinute == null && saved.endMinute == null && saved.scheduleEndDate == null)
        check(saved.quantity == null && saved.bake == null && saved.urgency == null)
        await("A future start-date order is missing from the default board") { findText(pendingTitle) != null }
        screenshot("date-board-01-future-in-default-inbox")
        assertSqlStatuses()
        click("日历")
        val view = calendar()
        main { view.geometry.zoom = 3.0; view.geometry.topTime = today.toEpochDay() - .2; view.invalidate() }
        idle(300)
        val rect = eventRect(view, saved.id, today.plusDays(1))
        screenshot("date-board-02-same-order-in-calendar")
        val origin = screenOrigin(view)
        tap(origin[0] + rect.centerX(), origin[1] + rect.centerY())
        assertDetail(saved.id)
        check(tasks().single() == saved) { "Opening the calendar order changed its status/model" }
        click("编辑")
        chooseDate(today.plusDays(2))
        saveEditor()
        check(task(saved.id) == saved.copy(scheduleDate = today.plusDays(2))) { "Editing a PENDING order's start date changed unrelated fields or status" }
        click("返回")
        click("看板")
        await("Edited future order disappeared from the default board") { findText(pendingTitle) != null }
        report.appendLine("PASS: the real new-order form selected tomorrow in the native date picker; the one persisted order stayed PENDING with no completion/time/optional defaults and appeared in both the default board and calendar; calendar tap opened the same id; editing its date preserved PENDING and all unrelated fields")
        return saved.id
    }

    private fun editExistingStatuses() {
        val others = listOf(TaskStatus.IN_PROGRESS, TaskStatus.DONE).mapIndexed { index, status ->
            ToastTask(id = "date-board-107-${status.name}", title = "修改日期保留${status.label}",
                scheduleDate = today.plusDays(1), notes = "排期不代替用户改变进度", quantity = 2, bake = Bake.MEDIUM,
                urgency = Urgency.MONTH, status = status, completedAt = if (status == TaskStatus.DONE) 1770000000500L else null,
                createdAt = 1770000000100L + index)
        }
        runBlocking { others.forEach { checkNotNull(fixture).repository.save(it).getOrThrow() } }
        closeFixture(); openFixture()
        for (before in others) {
            click(before.status.label)
            await("Existing ${before.status.label} queue missing order") { findText(before.title) != null }
            click(before.title)
            assertDetail(before.id)
            click("编辑")
            chooseDate(today.plusDays(3))
            saveEditor()
            check(task(before.id) == before.copy(scheduleDate = today.plusDays(3))) {
                "Editing ${before.status} date changed status/completion timestamp/other fields: ${task(before.id)}"
            }
            click("返回")
        }
        assertSqlStatuses()
        report.appendLine("PASS: real edit forms changed IN_PROGRESS and DONE start dates while preserving status, completion timestamp, identity, notes and all other attributes")
    }

    private fun repositorySchedulingPreservesStatuses() {
        val repository = checkNotNull(fixture).repository
        for (before in tasks()) {
            runBlocking { repository.reschedule(before.id, today.plusDays(3), 540, 600).getOrThrow() }
            val scheduled = before.copy(scheduleDate = today.plusDays(3), startMinute = 540, endMinute = 600, scheduleEndDate = null, allDay = false)
            check(task(before.id) == scheduled) { "reschedule changed ${before.status} or unrelated order fields" }
            runBlocking { repository.moveScheduled(before.id, today.plusDays(4), 600).getOrThrow() }
            check(task(before.id) == scheduled.copy(scheduleDate = today.plusDays(4), startMinute = 600, endMinute = 660)) {
                "moveScheduled changed ${before.status}, completion timestamp, duration or unrelated fields"
            }
        }
        assertSqlStatuses()
        report.appendLine("PASS: both repository scheduling entry points preserved PENDING / IN_PROGRESS / DONE and completion timestamps; moving a one-hour interval preserved its duration and unrelated fields")
    }

    private fun dragPendingOrder(id: String) {
        closeFixture(); openFixture()
        fixture!!.getSharedPreferences("calendar_viewport", Context.MODE_PRIVATE).edit().putFloat("hourOffset", 360 * density).commit()
        click("日历")
        val view = calendar()
        main { view.geometry.zoom = 3.0; view.geometry.topTime = today.plusDays(3).toEpochDay() - .2; view.invalidate() }
        idle(350)
        val before = task(id)
        val others = tasks().filter { it.id != id }
        val rect = eventRect(view, id, checkNotNull(before.scheduleDate))
        val origin = screenOrigin(view)
        val x = origin[0] + rect.centerX(); val y = origin[1] + rect.centerY()
        val shift = view.geometry.rowHeight().toFloat()
        val down = SystemClock.uptimeMillis()
        touch(down, MotionEvent.ACTION_DOWN, x, y)
        SystemClock.sleep(480)
        for (step in 1..24) { touch(down, MotionEvent.ACTION_MOVE, x, y + shift * step / 24); SystemClock.sleep(12) }
        touch(down, MotionEvent.ACTION_UP, x, y + shift)
        await("Real calendar drag did not move the pending order by one day") { task(id).scheduleDate == before.scheduleDate!!.plusDays(1) }
        check(task(id) == before.copy(scheduleDate = before.scheduleDate!!.plusDays(1))) { "Calendar drag changed progress, duration or unrelated fields" }
        check(tasks().filter { it.id != id } == others) { "Calendar drag changed other orders" }
        screenshot("date-board-03-drag-keeps-pending")
        assertSqlStatuses()
        click("看板")
        await("Dragged future pending order disappeared from the default board") { findText(pendingTitle) != null }
        screenshot("date-board-04-dragged-order-in-inbox")
        report.appendLine("PASS: actual OS long-press and drag moved a PENDING calendar order by one day, kept its progress/completion/duration/identity unchanged and left other orders untouched; it remained in the default inbox")
    }

    private fun chooseDate(value: LocalDate) {
        ensureNode("开始日期") { description("开始日期", false) }
        tapSettled("开始日期") { description("开始日期")?.let(::clickableOwner) }
        await("Native start date picker missing") { findNode { it.className?.toString()?.contains("DatePicker") == true } != null }
        var selected = false
        repeat(3) {
            if (!selected) {
                val day = findDate(value)
                if (day != null) { tap(day.bounds()); selected = true }
                else {
                    val next = findNode { it.isVisibleToUser && listOf(it.text?.toString().orEmpty(), it.contentDescription?.toString().orEmpty()).any { label ->
                        label.contains("Next month", true) || label.contains("下个月") || label.contains("下一个月")
                    } } ?: error("Date $value and next-month control missing")
                    tap(next.bounds()); idle(200)
                }
            }
        }
        check(selected) { "Date cell missing: $value" }
        val positive = findNode { it.isVisibleToUser && it.viewIdResourceName == "android:id/button1" }
            ?: findText("OK") ?: findText("确定") ?: error("Native dialog positive button missing")
        tap(clickableOwner(positive).bounds())
        await("Native date picker did not close") { findNode { it.className?.toString()?.contains("DatePicker") == true } == null }
        idle(250)
    }

    private fun findDate(date: LocalDate): AccessibilityNodeInfo? {
        val month = date.format(DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH))
        val day = Regex("(?<![0-9])${date.dayOfMonth}(?![0-9])")
        return findNode { node -> node.isVisibleToUser && listOf(node.contentDescription?.toString().orEmpty(), node.text?.toString().orEmpty()).any { label ->
            (label.contains(month, true) && label.contains(date.year.toString()) && day.containsMatchIn(label)) ||
                (label.contains("${date.monthValue}月") && label.contains("${date.dayOfMonth}日") && label.contains(date.year.toString()))
        } }
    }

    private fun saveEditor() {
        val label = listOf("保存修改", "加入收件箱").firstOrNull { findText(it) != null } ?: error("Expected inbox/save action missing")
        click(label)
        await("Save did not close editor") { findText("编辑订单") == null && findText("新增订单") == null }
        check(checkNotNull(fixture).repository.error.value == null)
        idle(200)
    }

    private fun assertSqlStatuses() {
        SQLiteDatabase.openDatabase(File(targetContext.cacheDir, "ui-check-$run/toast-calendar.db").path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT id,status,completed_at FROM tasks", null).use { cursor ->
                var count = 0
                while (cursor.moveToNext()) {
                    val model = task(cursor.getString(0)); count++
                    check(cursor.getString(1) == model.status.name)
                    check((if (cursor.isNull(2)) null else cursor.getLong(2)) == model.completedAt)
                }
                check(count == tasks().size)
            }
        }
    }
    private fun assertDetail(id: String) = await("Expected original detail $id") { description("订单标题")?.text?.toString() == task(id).title }
    private fun calendar(): CalendarView { await("CalendarView callback missing") { fixture?.calendarForTesting?.isAttachedToWindow == true }; return checkNotNull(fixture!!.calendarForTesting) }
    private fun eventRect(view: CalendarView, id: String, date: LocalDate): RectF {
        var bounds: RectF? = null
        await("Visible calendar order missing for $id on $date") { main { bounds = view.eventBoundsForTesting(id, date) }; bounds?.let { !it.isEmpty && it.width() > 1 && it.height() > 1 } == true }
        return checkNotNull(bounds)
    }
    private fun screenOrigin(view: CalendarView) = IntArray(2).also { main { view.getLocationOnScreen(it) } }
    private fun tasks() = checkNotNull(fixture).repository.tasks.value.toList()
    private fun task(id: String) = tasks().single { it.id == id }
    private fun openFixture() {
        fixture = startActivitySync(Intent(targetContext, UiFixtureActivity::class.java).putExtra("run", run).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as UiFixtureActivity
        runBlocking { withTimeout(5_000) { fixture!!.repository.ready.first { it } } }
        check(fixture!!.repository.error.value == null)
        idle(450)
    }
    private fun closeFixture() { fixture?.let { main { it.finish() }; idle(300) }; fixture = null }
    private fun requireEmulator() {
        val fingerprint = Build.FINGERPRINT.lowercase(Locale.ROOT)
        check((fingerprint.contains("generic") || fingerprint.contains("emulator") || fingerprint.contains("emu64") || fingerprint.contains("sdk_gphone")) && Build.HARDWARE.lowercase(Locale.ROOT) in setOf("ranchu", "goldfish")) { "Date/board 1.0.7 regression is emulator-only" }
    }
    private fun findNodes(predicate: (AccessibilityNodeInfo) -> Boolean): List<AccessibilityNodeInfo> {
        if (Build.VERSION.SDK_INT >= 33) uiAutomation.clearCache()
        val result = mutableListOf<AccessibilityNodeInfo>()
        fun visit(node: AccessibilityNodeInfo?) { if (node == null) return; if (predicate(node)) result += node; for (index in 0 until node.childCount) visit(node.getChild(index)) }
        uiAutomation.windows.sortedByDescending { it.layer }.forEach { visit(it.root) }
        return result
    }
    private fun findNode(predicate: (AccessibilityNodeInfo) -> Boolean) = findNodes(predicate).firstOrNull()
    private fun findText(value: String, visible: Boolean = true) = findNode { (!visible || it.isVisibleToUser) && (it.text?.toString() == value || it.contentDescription?.toString() == value) }
    private fun description(value: String, visible: Boolean = true) = findNode { (!visible || it.isVisibleToUser) && it.contentDescription?.toString() == value }
    private fun ensureNode(label: String, lookup: () -> AccessibilityNodeInfo?): AccessibilityNodeInfo {
        repeat(30) {
            val node = lookup()
            if (node != null) {
                node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id); idle(130)
                val current = lookup()
                if (current?.isVisibleToUser == true && current.bounds().height() >= 12 * density) return current
            }
            val scroll = findNode { it.isVisibleToUser && it.className?.toString() == "android.widget.ScrollView" } ?: error("$label missing and no editor scroll view")
            check(scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) { "$label missing at end of form" }; idle(180)
        }
        error("Could not bring $label into view")
    }
    private fun click(value: String) { ensureNode(value) { findText(value, false) }; tapSettled(value) { findText(value)?.let(::clickableOwner) } }
    private fun tapSettled(label: String, lookup: () -> AccessibilityNodeInfo?) {
        var previous: Rect? = null; var stable = 0
        repeat(60) {
            val node = lookup(); val bounds = node?.bounds()
            if (node?.isVisibleToUser == true && node.isEnabled && bounds != null && !bounds.isEmpty) {
                stable = if (bounds == previous) stable + 1 else 0
                if (stable >= 4) { tap(bounds); idle(180); return }; previous = bounds
            }
            idle(100)
        }
        error("$label did not settle into a visible input target")
    }
    private fun clickableOwner(node: AccessibilityNodeInfo): AccessibilityNodeInfo { var current: AccessibilityNodeInfo? = node; repeat(8) { val value = current ?: return@repeat; if (value.isClickable) return value; current = value.parent }; return node }
    private fun setText(node: AccessibilityNodeInfo, value: String) = check(node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) })) { "Title input rejected" }
    private fun AccessibilityNodeInfo.bounds() = Rect().also { getBoundsInScreen(it) }
    private fun tap(rect: Rect) = tap(rect.exactCenterX(), rect.exactCenterY())
    private fun tap(x: Float, y: Float) { val down = SystemClock.uptimeMillis(); touch(down, MotionEvent.ACTION_DOWN, x, y); SystemClock.sleep(65); touch(down, MotionEvent.ACTION_UP, x, y) }
    private fun touch(down: Long, action: Int, x: Float, y: Float) {
        val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
        val coordinates = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = .1f })
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, properties, coordinates, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        try { check(uiAutomation.injectInputEvent(event, true)) { "OS touch rejected" } } finally { event.recycle() }
    }
    private fun await(message: String, predicate: () -> Boolean) { repeat(80) { if (predicate()) return; SystemClock.sleep(100) }; error(message) }
    private fun main(action: () -> Unit) = runOnMainSync(action)
    private fun idle(ms: Long) { waitForIdleSync(); SystemClock.sleep(ms); waitForIdleSync() }
    private fun screenshot(name: String) { val bitmap = checkNotNull(uiAutomation.takeScreenshot()); try { File(directory, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } } finally { bitmap.recycle() } }
    private fun writeReport() = File(directory, "date-board-report.txt").writeText(report.toString())
    private fun dumpWindows() = buildString {
        fun visit(node: AccessibilityNodeInfo?, depth: Int) { if (node == null) return; appendLine("${"  ".repeat(depth)}${node.className} text=${node.text} description=${node.contentDescription} bounds=${node.bounds()}"); for (index in 0 until node.childCount) visit(node.getChild(index), depth + 1) }
        uiAutomation.windows.forEach { appendLine("WINDOW ${it.id} ${it.type}"); visit(it.root, 0) }
    }
}
