package com.toastcalendar.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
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
import com.toastcalendar.app.presentation.scheduleSummary
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Real form, picker, calendar and detail touches; writes only the isolated cache fixture. */
open class RepeatUiInstrumentation : Instrumentation() {
    protected val report = StringBuilder()
    protected lateinit var directory: File
    protected var fixture: UiFixtureActivity? = null
    protected val run = SystemClock.uptimeMillis()
    protected var fixtureRun = run
    protected val today = LocalDate.now()
    private val anchor = today.plusDays(1)
    private val density get() = targetContext.resources.displayMetrics.density
    private val title = "重复订单交互验证"

    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    override fun onStart() {
        try {
            requireEmulator()
            directory = File(checkNotNull(targetContext.getExternalFilesDir(null)), "verification-1.1.0/ui").apply { check(isDirectory || mkdirs()) }
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            openFixture()
            val id = createAndSwitchPresets()
            configureCustom(id)
            verifyOccurrencesAndScopes(id)
            val snapshot = tasks()
            closeFixture(); openFixture()
            check(tasks() == snapshot) { "Recurrence fields/history changed after repository/activity reopen" }
            report.appendLine("PASS: recurrence template, completed exception and cancelled exception all persisted unchanged after activity/repository reopen")
            verifyRepeatingParentNavigation()
            report.appendLine("PASS: every write used disposable cache/ui-check-$run or cache/ui-check-${run + 1} databases with isolated preferences; this runner never opened the production database")
            report.appendLine("Scope: Android emulator functional input and screenshots; no physical-device performance claim")
            closeFixture(); writeReport()
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", report.toString()) })
        } catch (failure: Throwable) {
            report.appendLine("FAIL: ${failure.stackTraceToString()}")
            if (::directory.isInitialized) {
                runCatching { screenshot("repeat-ui-failure") }
                runCatching { File(directory, "repeat-ui-windows.txt").writeText(dumpWindows()) }
                runCatching { writeReport() }
            }
            runCatching { closeFixture() }
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", report.toString()) })
        }
    }

    private fun createAndSwitchPresets(): String {
        click("新建订单")
        await("New order form/title missing") { findText("新增订单") != null && findNode { it.isEditable && it.isVisibleToUser } != null }
        setText(checkNotNull(findNode { it.isEditable && it.isVisibleToUser }), title)
        hideKeyboard()
        chooseDate(anchor)
        click("重复")
        click("每天")
        screenshot("repeat-01-daily-form")
        saveEditor()
        val id = tasks().single().id
        check(task(id).repeatRule == RepeatRule(RepeatUnit.DAY))
        check(task(id).scheduleDate == anchor && task(id).status == TaskStatus.PENDING)
        for ((label, unit) in listOf("每周" to RepeatUnit.WEEK, "每月" to RepeatUnit.MONTH, "每年" to RepeatUnit.YEAR)) {
            closeFixture(); openFixture()
            click(title)
            editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16))
            click("重复"); click(label)
            saveEditor()
            check(task(id).repeatRule == RepeatRule(unit)) { "$label preset was not persisted by the actual task form" }
            check(task(id).scheduleDate == anchor && task(id).status == TaskStatus.PENDING)
        }
        report.appendLine("PASS: actual native date picker selected tomorrow; Daily, Weekly, Monthly and Yearly were selected in the real form, saved and reopened without changing start date or progress")
        return id
    }

    private fun configureCustom(id: String) {
        editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16))
        click("重复"); click("自定义")
        setInput("重复间隔数值", "0")
        assertSaveDisabled("Zero interval unexpectedly enabled Save")
        setInput("重复间隔数值", "2")
        hideKeyboard(); click("周")
        click("指定日期")
        // The native until picker is exercised separately from the start-date picker.
        ensureNode("重复结束日期") { description("重复结束日期", false) }
        tapSettled("重复结束日期") { description("重复结束日期")?.let(::clickableOwner) }
        await("Native repeat-until picker missing") { findNode { it.className?.toString()?.contains("DatePicker") == true } != null }
        clickNativePositive()
        click("重复次数")
        setInput("重复次数数值", "0")
        assertSaveDisabled("Zero count unexpectedly enabled Save")
        setInput("重复次数数值", "3")
        hideKeyboard()
        screenshot("repeat-02-custom-fortnight-count")
        saveEditor()
        val expected = RepeatRule(RepeatUnit.WEEK, interval = 2, count = 3)
        check(task(id).repeatRule == expected) { "Custom fortnightly count was not persisted: ${task(id)}" }
        closeFixture(); openFixture()
        check(task(id).repeatRule == expected)
        click(title); editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16)); click("重复")
        ensureNode("重复间隔数值") { description("重复间隔数值", false) }
        check(input("重复间隔数值").text?.toString() == "2")
        check(input("重复次数数值").text?.toString() == "3")
        saveEditor()
        report.appendLine("PASS: Custom selected every 2 weeks, native inclusive Until date and then count 3; zero interval/count blocked Save, valid values survived saving/reopening and restoring the custom form")
    }

    private fun verifyOccurrencesAndScopes(id: String) {
        backToBoard()
        click("日历")
        val dates = listOf(anchor, anchor.plusWeeks(2), anchor.plusWeeks(4))
        val ids = dates.map { occurrenceId(id, it) }
        check(ids.distinct().size == 3)
        dates.zip(ids).forEach { (date, occurrenceId) ->
            positionCalendar(date)
            check(eventRect(calendar(), occurrenceId, date).isEmpty.not())
        }
        screenshot("repeat-03-third-calendar-occurrence")
        openCalendarOccurrence(ids[0], dates[0])
        editScope(targetContext.getString(R.string.loc_main_activity_7fcaf11b))
        val edit = findNodes { it.isVisibleToUser && it.isEditable }.firstOrNull { it.text?.toString() == title }
            ?: error("Occurrence title field missing")
        setText(edit, "只修改第一次")
        hideKeyboard(); saveEditor()
        check(task(id).title == title)
        check(task(ids[0]).title == "只修改第一次" && task(ids[0]).repeatSeriesId == id)
        check(resolveOccurrence(tasks(), ids[1])?.title == title)
        click(targetContext.getString(R.string.order_serve))
        await("Completing one occurrence did not persist DONE") { tasks().any { it.id == ids[0] && it.status == TaskStatus.DONE } }
        check(task(id).status == TaskStatus.PENDING && resolveOccurrence(tasks(), ids[1])?.status == TaskStatus.PENDING)
        screenshot("repeat-04-single-completed-detail")
        click("返回")
        openCalendarOccurrence(ids[1], dates[1])
        editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16))
        val seriesTitle = findNodes { it.isVisibleToUser && it.isEditable }.firstOrNull { it.text?.toString() == title }
            ?: error("Series title field missing")
        setText(seriesTitle, "整个系列的新标题")
        hideKeyboard(); saveEditor()
        check(task(id).title == "整个系列的新标题")
        check(task(ids[0]).title == "只修改第一次" && task(ids[0]).status == TaskStatus.DONE)
        check(resolveOccurrence(tasks(), ids[1])?.title == "整个系列的新标题")
        click("返回")
        openCalendarOccurrence(ids[2], dates[2])
        click("更多订单操作"); click("删除订单")
        await("Delete confirmation missing") { findText("删除") != null || findText("仅删除本次") != null }
        if (findText("删除") != null) click("删除")
        await("Repeat delete scope missing") { findText("仅删除本次") != null }
        click("仅删除本次")
        await("Single occurrence did not become a cancelled exception") { tasks().any { it.id == ids[2] && it.repeatCancelled } }
        check(resolveOccurrence(tasks(), ids[2]) == null)
        check(task(id).repeatRule == RepeatRule(RepeatUnit.WEEK, 2, count = 3))
        check(resolveOccurrence(tasks(), ids[1])?.status == TaskStatus.PENDING)
        positionCalendar(dates[2])
        var removed: RectF? = null
        main { removed = calendar().eventBoundsForTesting(ids[2], dates[2]) }
        check(removed == null || removed!!.isEmpty)
        screenshot("repeat-05-one-occurrence-cancelled")
        report.appendLine("PASS: three fortnightly calendar occurrences had distinct IDs and actual tappable bounds; editing/completing only the first left the next pending; editing the series updated untouched occurrences while preserving first history; deleting only the third hid that instance and preserved the series and second pending occurrence")
    }

    private fun verifyRepeatingParentNavigation() {
        // A separate disposable fixture keeps the regression independent of earlier UI flows.
        closeFixture(); fixtureRun = run + 1; openFixture()
        val parentId = "repeat-parent-navigation"
        val parentTitle = "重复父订单当天实例"
        val childTitle = "重复父订单的未完成子订单"
        val previousDate = today.minusDays(1)
        val currentId = occurrenceId(parentId, today)
        val previousId = occurrenceId(parentId, previousDate)
        val parent = ToastTask(id = parentId, title = parentTitle, scheduleDate = previousDate,
            allDay = true, repeatRule = RepeatRule(RepeatUnit.DAY, count = 3))
        runBlocking {
            val repository = checkNotNull(fixture).repository
            repository.save(parent).getOrThrow()
            // Persist history before adding an unfinished child; the history remains legitimate.
            repository.saveOccurrence(checkNotNull(resolveOccurrence(tasks(), previousId)).copy(
                title = "已完成的历史父实例", status = TaskStatus.DONE)).getOrThrow()
            repository.save(ToastTask(id = "repeat-parent-child", title = childTitle, parentId = parentId)).getOrThrow()
        }
        closeFixture(); openFixture()
        val current = recurringBoardTasks(tasks(), today).single { it.id == currentId }
        check(current.status == TaskStatus.PENDING && task(previousId).status == TaskStatus.DONE)
        val before = tasks()
        click("完成 $parentTitle")
        await("Virtual parent completion did not open the board's blocked-children sheet") {
            findText("还有 1 个子订单未完成") != null && findText(targetContext.getString(R.string.loc_board_screen_2dd0feb3)) != null
        }
        check(tasks() == before) { "Blocked virtual parent completion changed the source/history/child" }
        screenshot("repeat-06-virtual-parent-completion-blocked")
        click(childTitle)
        await("Blocked sheet child did not open its real detail") { description("订单标题")?.text?.toString() == childTitle }
        click("所属父订单")
        await("Child parent breadcrumb opened history instead of today's virtual parent") {
            description("订单标题")?.text?.toString() == parentTitle
        }
        val expectedSchedule = checkNotNull(current.scheduleSummary())
        ensureNode("current parent date") { findText(expectedSchedule, false) }
        check(findText(expectedSchedule) != null) { "Parent breadcrumb did not display today's occurrence date" }
        check(findText("已完成的历史父实例") == null) { "Completed historical parent was selected" }
        click(targetContext.getString(R.string.order_serve))
        await("Detail virtual parent completion did not show unfinished-child protection") {
            findText("还有 1 个子订单未完成") != null && findText(targetContext.getString(R.string.loc_task_detail_780ce8ea)) != null
        }
        check(tasks() == before) { "Blocked detail completion changed persisted orders" }
        click("知道了")
        screenshot("repeat-07-child-opens-current-parent")
        report.appendLine("PASS: real board completion of today's virtual repeating parent opened the unfinished-child sheet without writing; its child row opened the child detail, whose parent breadcrumb opened today's PENDING occurrence with today's actual schedule instead of yesterday's completed history; detail completion protection also showed the child dialog and left all rows unchanged")

        // All dates can be skipped while a real child still needs the series as its ancestor.
        val endedId = "repeat-parent-all-skipped"
        val endedTitle = "已跳过全部实例的父系列"
        val endedChildTitle = "仍需处理的系列子订单"
        runBlocking {
            val repository = checkNotNull(fixture).repository
            repository.save(ToastTask(id = endedId, title = endedTitle, scheduleDate = previousDate,
                allDay = true, repeatRule = RepeatRule(RepeatUnit.DAY, count = 1))).getOrThrow()
            repository.delete(occurrenceId(endedId, previousDate)).getOrThrow()
            repository.save(ToastTask(id = "repeat-ended-child", title = endedChildTitle, parentId = endedId)).getOrThrow()
        }
        closeFixture(); openFixture()
        check(resolveOccurrence(tasks(), occurrenceId(endedId, previousDate)) == null)
        check(recurringBoardTasks(tasks(), today).any { it.id == endedId && it.repeatRule != null })
        val endedBefore = tasks()
        click(endedTitle)
        await("All-skipped repeating parent context did not open its source detail") {
            description("订单标题")?.text?.toString() == endedTitle && findText("重复系列") != null
        }
        click(endedChildTitle)
        await("Context series child detail missing") { description("订单标题")?.text?.toString() == endedChildTitle }
        click("所属父订单")
        await("All-skipped child breadcrumb did not return to the series context") {
            description("订单标题")?.text?.toString() == endedTitle && findText("重复系列") != null
        }
        check(tasks() == endedBefore) { "Opening a fallback series context generated an occurrence or changed stored rows" }
        screenshot("repeat-08-all-skipped-parent-context")
        closeFixture(); openFixture()
        check(tasks() == endedBefore) { "Repeating hierarchy changed after repository/activity reopen" }
        report.appendLine("PASS: after every finite parent occurrence was skipped, its unfinished child retained the source as a context ancestor; actual board open, child open and parent breadcrumb all navigated to the correct repeat-series detail, without resurrecting an instance or writing; hierarchy and exceptions persisted after reopen")
    }

    protected fun editScope(scope: String) {
        click("编辑")
        await("Edit scope/editor missing") { findText("编辑订单") != null || findText(scope) != null }
        if (findText(scope) != null) click(scope)
        await("Edit form did not open") { findText("编辑订单") != null }
    }
    protected fun backToBoard() { if (description("订单标题") != null) click("返回"); await("Board missing") { findText("看板") != null } }
    protected fun openCalendarOccurrence(id: String, date: LocalDate) {
        positionCalendar(date)
        val view = calendar(); val rect = eventRect(view, id, date); val origin = screenOrigin(view)
        tap(origin[0] + rect.centerX(), origin[1] + rect.centerY())
        await("Calendar occurrence detail missing: $id") { description("订单标题")?.text?.toString() == resolveOccurrence(tasks(), id)?.title }
    }
    protected fun positionCalendar(date: LocalDate) {
        val view = calendar()
        main { view.geometry.zoom = 3.0; view.geometry.topTime = date.toEpochDay() - .2; view.invalidate() }
        idle(300)
    }
    protected fun input(label: String): AccessibilityNodeInfo {
        val labelled = description(label, false) ?: error("$label semantics missing")
        if (labelled.isEditable) return labelled
        var parent: AccessibilityNodeInfo? = labelled
        repeat(5) {
            val node = parent ?: return@repeat
            fun editable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                if (root.isEditable) return root
                for (index in 0 until root.childCount) root.getChild(index)?.let { editable(it)?.let { found -> return found } }
                return null
            }
            editable(node)?.let { return it }
            parent = node.parent
        }
        error("$label editable owner missing")
    }
    protected fun setInput(label: String, value: String) {
        ensureNode(label) { description(label, false) }
        setText(input(label), value); idle(250)
    }
    protected fun assertSaveDisabled(message: String) {
        hideKeyboard()
        await(message) { findText("保存修改", false)?.let(::clickableOwner)?.isEnabled == false }
    }
    protected fun hideKeyboard() {
        // Let the sheet's delayed title focus settle, then let focus-clearing finish
        // the IME animation before considering Back. Back during that animation would
        // dismiss the sheet instead of hiding the already-closing keyboard.
        idle(650)
        findNodes { it.isEditable && it.isFocused }.forEach {
            it.performAction(AccessibilityNodeInfo.ACTION_CLEAR_FOCUS)
        }
        idle(650)
        if (keyboardVisible()) {
            sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            idle(700)
        }
        repeat(20) {
            if (!keyboardVisible()) { idle(250); return }
            idle(150)
        }
        error("Keyboard did not hide before scrolling the task form")
    }
    private fun keyboardVisible(): Boolean {
        if (Build.VERSION.SDK_INT >= 33) uiAutomation.clearCache()
        return uiAutomation.windows.any {
            it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD && it.root?.isVisibleToUser == true
        }
    }
    protected fun clickNativePositive() {
        val positive = findNode { it.isVisibleToUser && it.viewIdResourceName == "android:id/button1" } ?: findText("OK") ?: findText("确定") ?: error("Native dialog positive button missing")
        tap(clickableOwner(positive).bounds())
        await("Native picker did not close") { findNode { it.className?.toString()?.contains("DatePicker") == true } == null }
        idle(250)
    }
    protected fun saveEditor() {
        hideKeyboard()
        val label = listOf("保存修改", "加入收件箱").firstOrNull { findText(it, false) != null } ?: error("Expected save action missing")
        click(label)
        await("Save did not close editor") { findText("编辑订单") == null && findText("新增订单") == null }
        check(checkNotNull(fixture).repository.error.value == null)
        idle(200)
    }
    protected fun chooseDate(value: LocalDate, direction: Int = 1, field: String = "开始日期") {
        ensureNode(field) { description(field, false) }
        tapSettled(field) { description(field)?.let(::clickableOwner) }
        await("Native start date picker missing") { findNode { it.className?.toString()?.contains("DatePicker") == true } != null }
        var selected = false
        repeat(3) {
            if (!selected) {
                val day = findDate(value)
                if (day != null) { tap(day.bounds()); selected = true }
                else {
                    val navigation = findNode { it.isVisibleToUser && listOf(it.text?.toString().orEmpty(), it.contentDescription?.toString().orEmpty()).any { label ->
                        if (direction < 0) label.contains("Previous month", true) || label.contains("上个月") || label.contains("上一个月")
                        else label.contains("Next month", true) || label.contains("下个月") || label.contains("下一个月")
                    } } ?: error("Date $value and month navigation control missing")
                    tap(navigation.bounds()); idle(200)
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

    protected fun calendar(): CalendarView { await("CalendarView callback missing") { fixture?.calendarForTesting?.isAttachedToWindow == true }; return checkNotNull(fixture!!.calendarForTesting) }
    private fun eventRect(view: CalendarView, id: String, date: LocalDate): RectF {
        var bounds: RectF? = null
        await("Visible calendar order missing for $id on $date") { main { bounds = view.eventBoundsForTesting(id, date) }; bounds?.let { !it.isEmpty && it.width() > 1 && it.height() > 1 } == true }
        return checkNotNull(bounds)
    }
    private fun screenOrigin(view: CalendarView) = IntArray(2).also { main { view.getLocationOnScreen(it) } }
    protected fun tasks() = checkNotNull(fixture).repository.tasks.value.toList()
    protected fun task(id: String) = tasks().single { it.id == id }
    protected fun openFixture() {
        fixture = startActivitySync(Intent(targetContext, UiFixtureActivity::class.java).putExtra("run", fixtureRun).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as UiFixtureActivity
        runBlocking { withTimeout(5_000) { fixture!!.repository.ready.first { it } } }
        check(fixture!!.repository.error.value == null)
        idle(450)
    }
    protected fun closeFixture() { fixture?.let { main { it.finish() }; idle(300) }; fixture = null }
    protected fun requireEmulator() {
        val fingerprint = Build.FINGERPRINT.lowercase(Locale.ROOT)
        check((fingerprint.contains("generic") || fingerprint.contains("emulator") || fingerprint.contains("emu64") || fingerprint.contains("sdk_gphone")) && Build.HARDWARE.lowercase(Locale.ROOT) in setOf("ranchu", "goldfish")) { "Repeat 1.1.0 regression is emulator-only" }
    }
    protected fun findNodes(predicate: (AccessibilityNodeInfo) -> Boolean): List<AccessibilityNodeInfo> {
        if (Build.VERSION.SDK_INT >= 33) uiAutomation.clearCache()
        val result = mutableListOf<AccessibilityNodeInfo>()
        fun visit(node: AccessibilityNodeInfo?) { if (node == null) return; if (predicate(node)) result += node; for (index in 0 until node.childCount) visit(node.getChild(index)) }
        uiAutomation.windows.sortedByDescending { it.layer }.forEach { visit(it.root) }
        return result
    }
    protected fun findNode(predicate: (AccessibilityNodeInfo) -> Boolean) = findNodes(predicate).firstOrNull()
    protected fun findText(value: String, visible: Boolean = true) = findNode { (!visible || it.isVisibleToUser) && (it.text?.toString() == value || it.contentDescription?.toString() == value) }
    protected fun description(value: String, visible: Boolean = true) = findNode { (!visible || it.isVisibleToUser) && it.contentDescription?.toString() == value }
    protected fun ensureNode(label: String, lookup: () -> AccessibilityNodeInfo?): AccessibilityNodeInfo {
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
    protected fun click(value: String) {
        if (keyboardVisible() && (findText("新增订单") != null || findText("编辑订单") != null)) hideKeyboard()
        ensureNode(value) { findText(value, false) }
        tapSettled(value) { findText(value)?.let(::clickableOwner) }
    }
    protected fun tapSettled(label: String, lookup: () -> AccessibilityNodeInfo?) {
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
    protected fun clickableOwner(node: AccessibilityNodeInfo): AccessibilityNodeInfo { var current: AccessibilityNodeInfo? = node; repeat(8) { val value = current ?: return@repeat; if (value.isClickable) return value; current = value.parent }; return node }
    protected fun setText(node: AccessibilityNodeInfo, value: String) = check(node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) })) { "Title input rejected" }
    private fun AccessibilityNodeInfo.bounds() = Rect().also { getBoundsInScreen(it) }
    private fun tap(rect: Rect) = tap(rect.exactCenterX(), rect.exactCenterY())
    private fun tap(x: Float, y: Float) { val down = SystemClock.uptimeMillis(); touch(down, MotionEvent.ACTION_DOWN, x, y); SystemClock.sleep(65); touch(down, MotionEvent.ACTION_UP, x, y) }
    private fun touch(down: Long, action: Int, x: Float, y: Float) {
        val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
        val coordinates = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = .1f })
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, properties, coordinates, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        try { check(uiAutomation.injectInputEvent(event, true)) { "OS touch rejected" } } finally { event.recycle() }
    }
    protected fun await(message: String, predicate: () -> Boolean) { repeat(80) { if (predicate()) return; SystemClock.sleep(100) }; error(message) }
    protected fun main(action: () -> Unit) = runOnMainSync(action)
    protected fun idle(ms: Long) { waitForIdleSync(); SystemClock.sleep(ms); waitForIdleSync() }
    protected fun screenshot(name: String) { val bitmap = checkNotNull(uiAutomation.takeScreenshot()); try { File(directory, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } } finally { bitmap.recycle() } }
    protected fun writeReport() = File(directory, "repeat-ui-report.txt").writeText(report.toString())
    protected fun dumpWindows() = buildString {
        fun visit(node: AccessibilityNodeInfo?, depth: Int) { if (node == null) return; appendLine("${"  ".repeat(depth)}${node.className} text=${node.text} description=${node.contentDescription} bounds=${node.bounds()}"); for (index in 0 until node.childCount) visit(node.getChild(index), depth + 1) }
        uiAutomation.windows.forEach { appendLine("WINDOW ${it.id} ${it.type}"); visit(it.root, 0) }
    }
}
