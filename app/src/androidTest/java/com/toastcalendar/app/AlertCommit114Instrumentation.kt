package com.toastcalendar.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.text.TextPaint
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.toastcalendar.app.data.AlertAnchor
import com.toastcalendar.app.data.AlertSettings
import com.toastcalendar.app.data.Bake
import com.toastcalendar.app.data.OrderAlert
import com.toastcalendar.app.data.ToastTask
import com.toastcalendar.app.data.Urgency
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking

/** Short isolated regressions. Argument case: null_direct, existing_edit, clock, visibility, or all. */
class AlertCommit114Instrumentation : RepeatUiInstrumentation() {
    private var caseName = "all"
    private var outputReady = false

    override fun onCreate(arguments: Bundle?) {
        caseName = arguments?.getString("case", "all") ?: "all"
        super.onCreate(arguments)
    }

    override fun onStart() {
        try {
            requireEmulator()
            check(caseName in setOf("all", "null_direct", "existing_edit", "clock", "visibility")) { "Unknown alert commit case: $caseName" }
            directory = File(checkNotNull(targetContext.getExternalFilesDir(null)), "verification-1.1.4/commit-$caseName")
                .apply { check(isDirectory || mkdirs()) }
            outputReady = true
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            if (caseName == "all" || caseName == "null_direct") verifyNullDirectSave()
            if (caseName == "all" || caseName == "existing_edit") verifyExistingReplacementAndImmediateSave()
            if (caseName == "all" || caseName == "clock") verifyRepeatedNativeClockCallbacks()
            if (caseName == "all" || caseName == "visibility") verifyEntryAndAppliedFeedbackVisibility()
            report.appendLine("PASS: every write used disposable cache/ui-check-* databases and isolated preferences; no production database or actual alarm was opened")
            closeFixture(); writeCommitReport()
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", report.toString()) })
        } catch (failure: Throwable) {
            report.appendLine("FAIL: ${failure.stackTraceToString()}")
            if (outputReady) {
                runCatching { screenshot("alert-commit-failure") }
                runCatching { File(directory, "alert-commit-windows.txt").writeText(dumpWindows()) }
                runCatching { writeCommitReport() }
            }
            runCatching { closeFixture() }
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", report.toString()) })
        }
    }

    private fun verifyNullDirectSave() {
        startCase(0)
        val original = legacy("commit-null-114", "旧订单选提醒后直接保存", null)
        seed(original); openEditor(original)
        press("提醒快捷选项 提前 5 分钟")
        check(task(original.id) == original) { "Selecting a staged preset changed SQLite before the order Save action" }
        // Deliberately omit the nested confirmation. Save must collect the staged value.
        saveImmediately()
        val expected = original.copy(alertSettings = AlertSettings(listOf(OrderAlert(AlertAnchor.DEADLINE, 5))))
        assertSavedAndReopened(expected)
        openEditor(expected)
        ensureNode("Saved five-minute reminder") { findText("提前 5 分钟", false) }
        report.appendLine("PASS null_direct: legacy NULL order selected 5 minutes and tapped only the fixed order Save button; reopening preserved exactly DEADLINE/5 with every unrelated task field unchanged")
    }

    private fun verifyExistingReplacementAndImmediateSave() {
        startCase(1)
        val original = legacy("commit-existing-114", "现有提醒替换与快速确认保存", AlertSettings(listOf(OrderAlert(AlertAnchor.DEADLINE, 30))))
        seed(original); openEditor(original)
        press("编辑提醒 1")
        press("提醒快捷选项 提前 10 分钟", settleMs = 0)
        saveImmediately()
        val ten = original.copy(alertSettings = AlertSettings(listOf(OrderAlert(AlertAnchor.DEADLINE, 10))))
        assertSavedAndReopened(ten)

        openEditor(ten)
        press("编辑提醒 1")
        press("自定义", descriptionOnly = false)
        setAmount("3")
        press("自定义提醒单位 小时")
        setAmount("4")
        // Every value stays valid: no enabled/disabled transition can refresh a stale callback.
        press("提醒快捷选项 准时")
        press("自定义", descriptionOnly = false)
        ensureNode("Retained custom amount") { description(targetContext.getString(R.string.loc_alert_editor_a0508290), false) }
        check(input(targetContext.getString(R.string.loc_alert_editor_a0508290)).text?.toString() == "4")
        val confirmation = confirmationLabel(editing = true)
        press(confirmation, settleMs = 0)
        check(task(original.id) == ten) { "Nested confirmation committed the whole order before its Save action" }
        awaitListFeedback("已修改为提前 4 小时 · 保存订单后生效")
        check(task(original.id) == ten) { "Displaying the 4-hour draft result committed the order before Save" }
        saveImmediately()
        val fourHours = original.copy(alertSettings = AlertSettings(listOf(OrderAlert(AlertAnchor.DEADLINE, 240))))
        assertSavedAndReopened(fourHours)
        report.appendLine("PASS existing_edit: clicking the existing 30-minute row replaced it with only 10 minutes through direct order Save; editing it through custom 3→4 hours and preset/custom switching, then nested confirmation→Save without an inserted idle, persisted only 240 minutes")
    }

    private fun verifyRepeatedNativeClockCallbacks() {
        startCase(2)
        val original = legacy("commit-clock-114", "原生时间回调保留最新提醒", AlertSettings(listOf(
            OrderAlert(AlertAnchor.DEADLINE, 30), OrderAlert(AlertAnchor.DEADLINE, 5))))
        seed(original); openEditor(original)
        press("编辑提醒 1")
        press("提醒快捷选项 提前 10 分钟")
        press(confirmationLabel(editing = true))
        setNativeDateOnlyTime(14, 15)

        press("编辑提醒 2")
        press("提醒快捷选项 提前 1 小时")
        press(confirmationLabel(editing = true))
        setNativeDateOnlyTime(16, 45)
        check(task(original.id) == original) { "Native time or nested edit confirmation saved the order before final Save" }
        saveImmediately()
        val expected = original.copy(alertSettings = AlertSettings(listOf(
            OrderAlert(AlertAnchor.DEADLINE, 10), OrderAlert(AlertAnchor.DEADLINE, 60)), dateOnlyMinute = 1005))
        assertSavedAndReopened(expected)
        report.appendLine("PASS clock: two existing rows were edited between two native TimePicker callbacks (14:15 then 16:45); final Save/reopen retained precisely 10+60 minutes and minute 1005 without restoring an older reminder list or changing other fields")
    }

    private fun verifyEntryAndAppliedFeedbackVisibility() {
        startCase(3)
        val quiet = legacy("commit-visible-null-114", "旧单取消后能立即找到添加提醒", null)
        seed(quiet)
        click(quiet.title); editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16))
        touchHeaderSummary("不提醒")
        touchVisibleControl("取消添加提醒")
        awaitFullControl("添加提醒", descriptionOnly = false, minimumDp = 36f)
        check(task(quiet.id) == quiet) { "Opening and cancelling the empty editor enabled a reminder" }
        screenshot("visibility-01-cancelled-null-shows-add")
        touchVisibleControl("添加提醒", descriptionOnly = false)
        touchVisibleControl("取消添加提醒")
        awaitFullControl("添加提醒", descriptionOnly = false, minimumDp = 36f)
        check(task(quiet.id) == quiet)

        startCase(4)
        val offsets = listOf(5L, 30L, 60L, 1440L, 2880L, 10080L)
        val source = legacy("commit-visible-many-114", "多条提醒确认后立即体现修改", AlertSettings(offsets.map { OrderAlert(AlertAnchor.DEADLINE, it) }))
        seed(source)
        click(source.title); editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16))
        touchHeaderSummary("6 个提醒")
        awaitFullControl("添加提醒", descriptionOnly = false, minimumDp = 36f)
        screenshot("visibility-02-six-existing-reminders-add-entry")

        // Moving through a long list before choosing a row is allowed. Once
        // confirmed, every visibility assertion below is strictly observational.
        ensureNode("Existing first reminder row") { description("编辑提醒 1", false) }
        touchVisibleControl("编辑提醒 1")
        touchVisibleControl("提醒快捷选项 提前 10 分钟")
        touchVisibleControl("确认修改提醒")
        awaitListFeedback("已修改为提前 10 分钟 · 保存订单后生效")
        check(task(source.id) == source) { "The visible modified reminder result wrote SQLite before order Save" }
        screenshot("visibility-03-modified-result-and-add-without-test-scroll")

        touchVisibleControl("添加提醒", descriptionOnly = false)
        touchVisibleControl("提醒快捷选项 准时")
        touchVisibleControl("确认添加提醒")
        awaitListFeedback("已添加准时 · 保存订单后生效")
        check(task(source.id) == source)
        saveImmediately()
        val expectedOffsets = listOf(10L) + offsets.drop(1) + 0L
        assertSavedAndReopened(source.copy(alertSettings = AlertSettings(expectedOffsets.map { OrderAlert(AlertAnchor.DEADLINE, it) })))
        report.appendLine("PASS visibility: real summary/Cancel touches left the old NULL order quiet and exposed a complete Add button; with six existing reminders, real edit/confirm touches showed the latest 10-minute result plus Add without any helper scroll, allowed another reminder, and preserved the exact seven values after Save/reopen")
    }

    private fun startCase(index: Int) {
        closeFixture(); fixtureRun = run + index; openFixture()
    }

    private fun legacy(id: String, title: String, alerts: AlertSettings?): ToastTask {
        val date = LocalDate.now()
        return ToastTask(id = id, title = title, quantity = 2, bake = Bake.MEDIUM, urgency = Urgency.WEEK,
            deadline = date.plusDays(2), notes = "只改提醒，保留备注 🍞",
            createdAt = date.minusDays(20).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
            alertSettings = alerts)
    }

    private fun seed(item: ToastTask) {
        runBlocking { checkNotNull(fixture).repository.save(item).getOrThrow() }
        await("Seeded isolated order did not appear") { tasks().any { it.id == item.id } }
        await("Seeded order card did not render in the active fixture: ${item.title}") { findText(item.title) != null }
    }

    private fun openEditor(item: ToastTask) {
        await("Order card did not render before opening its editor: ${item.title}") { findText(item.title) != null }
        click(item.title); editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16)); click("提醒")
    }

    private fun assertSavedAndReopened(expected: ToastTask) {
        check(task(expected.id) == expected) { "Saved reminder mismatch: expected=$expected actual=${task(expected.id)}" }
        closeFixture(); openFixture()
        check(task(expected.id) == expected) { "Reopened reminder mismatch: expected=$expected actual=${task(expected.id)}" }
    }

    private fun setAmount(value: String) {
        ensureNode(targetContext.getString(R.string.loc_alert_editor_a0508290)) { description(targetContext.getString(R.string.loc_alert_editor_a0508290), false) }
        setText(input(targetContext.getString(R.string.loc_alert_editor_a0508290)), value)
        await("Custom amount did not become $value") { description(targetContext.getString(R.string.loc_alert_editor_a0508290), false)?.text?.toString() == value }
    }

    private fun touchHeaderSummary(value: String) {
        ensureNode("Reminder summary before real touch") { findText(value, false) }
        val summary = checkNotNull(findText(value))
        val bounds = Rect().also(summary::getBoundsInScreen)
        val width = TextPaint().apply { textSize = 12f * targetContext.resources.displayMetrics.scaledDensity }.measureText(value)
        touchAt(bounds.left + minOf(width / 2f, bounds.width() / 2f), bounds.exactCenterY())
    }

    private fun touchVisibleControl(label: String, descriptionOnly: Boolean = true) {
        awaitFullControl(label, descriptionOnly, 36f)
        var previous: Rect? = null
        var stable = 0
        repeat(80) {
            val node = if (descriptionOnly) description(label) else findText(label)
            if (node != null && insideFormViewport(node, 36f, clickableBounds = true)) {
                val bounds = Rect().also(clickableOwner(node)::getBoundsInScreen)
                stable = if (bounds == previous) stable + 1 else 0
                previous = Rect(bounds)
                if (stable >= 3) {
                    touchAt(bounds.exactCenterX(), bounds.exactCenterY())
                    if (label.startsWith("编辑提醒 ")) {
                        await("Real touch did not enter the reminder editor: $label") {
                            description("确认修改提醒", false) != null && description("取消添加提醒", false) != null
                        }
                    }
                    return
                }
            } else {
                previous = null
                stable = 0
            }
            SystemClock.sleep(50)
        }
        error("Complete touch bounds did not settle for $label without a test scroll")
    }

    /** Read-only: never issue SHOW_ON_SCREEN, scroll actions, or a swipe here. */
    private fun awaitFullControl(label: String, descriptionOnly: Boolean, minimumDp: Float): AccessibilityNodeInfo {
        var result: AccessibilityNodeInfo? = null
        await("Control is not fully visible above the fixed Save footer without a test scroll: $label") {
            val node = if (descriptionOnly) description(label) else findText(label)
            if (node == null || !insideFormViewport(node, minimumDp, clickableBounds = true)) false
            else { result = node; true }
        }
        return checkNotNull(result)
    }

    private fun awaitListFeedback(text: String) {
        await("Latest draft feedback and Add must be visible together without a test scroll: $text") {
            val feedback = findText(text)
            val add = findText("添加提醒")
            feedback != null && add != null &&
                insideFormViewport(feedback, 18f, clickableBounds = false) && insideFormViewport(add, 36f, clickableBounds = true)
        }
    }

    private fun insideFormViewport(node: AccessibilityNodeInfo, minimumDp: Float, clickableBounds: Boolean): Boolean {
        var scroll = node.parent
        while (scroll != null && scroll.className?.toString() != "android.widget.ScrollView") scroll = scroll.parent
        val scrollNode = scroll ?: return false
        val save = findText("保存修改") ?: return false
        val viewport = Rect().also(scrollNode::getBoundsInScreen)
        val footer = Rect().also(clickableOwner(save)::getBoundsInScreen)
        viewport.bottom = minOf(viewport.bottom, footer.top)
        val bounds = Rect().also((if (clickableBounds) clickableOwner(node) else node)::getBoundsInScreen)
        return !bounds.isEmpty && bounds.height() >= minimumDp * targetContext.resources.displayMetrics.density &&
            bounds.left >= viewport.left && bounds.right <= viewport.right && bounds.top >= viewport.top && bounds.bottom <= viewport.bottom
    }

    private fun touchAt(x: Float, y: Float) {
        val downAt = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downAt, downAt, MotionEvent.ACTION_DOWN, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        val up = MotionEvent.obtain(downAt, downAt + 70, MotionEvent.ACTION_UP, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        try {
            check(uiAutomation.injectInputEvent(down, true))
            SystemClock.sleep(70)
            check(uiAutomation.injectInputEvent(up, true))
        } finally { down.recycle(); up.recycle() }
    }

    private fun confirmationLabel(editing: Boolean): String {
        val expected = if (editing) "确认修改提醒" else "确认添加提醒"
        ensureNode(expected) { description(expected, false) }
        return expected
    }

    /** No inherited hideKeyboard/idle delay: this exercises confirmation→Save ordering. */
    private fun saveImmediately() {
        val before = SystemClock.elapsedRealtime()
        val save = findText("保存修改") ?: error("Fixed order Save action was not visible")
        check(performExactClick(save)) { "Fixed order Save did not expose an enabled click action" }
        await("Direct Save did not close the order editor") { findText("编辑订单") == null }
        check(checkNotNull(fixture).repository.error.value == null)
        report.appendLine("Direct Save dispatch and completion: ${SystemClock.elapsedRealtime() - before} ms")
    }

    private fun press(label: String, descriptionOnly: Boolean = true, settleMs: Long = 100) {
        fun lookup() = if (descriptionOnly) description(label, false) else findText(label, false)
        ensureNode(label, ::lookup)
        check(performExactClick(checkNotNull(lookup()))) { "Enabled click action missing: $label" }
        if (settleMs > 0) idle(settleMs)
    }

    private fun performExactClick(labelled: AccessibilityNodeInfo): Boolean {
        fun inside(node: AccessibilityNodeInfo, depth: Int = 0): Boolean {
            if (node.isEnabled && node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK } && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            if (depth < 2) for (index in 0 until node.childCount) node.getChild(index)?.let { if (inside(it, depth + 1)) return true }
            return false
        }
        var current: AccessibilityNodeInfo? = labelled
        repeat(3) {
            val node = current ?: return@repeat
            if (inside(node)) return true
            current = node.parent
        }
        return false
    }

    private fun setNativeDateOnlyTime(hour: Int, minute: Int) {
        press(targetContext.getString(R.string.loc_alert_editor_66f12b3b))
        await("Native TimePicker missing") { findNode { it.className?.toString()?.contains("TimePicker") == true } != null }
        if (findNodes { it.isVisibleToUser && it.isEditable }.size < 2) {
            val toggle = findNode { it.isVisibleToUser && it.viewIdResourceName == "android:id/toggle_mode" }
                ?: error("Native TimePicker keyboard toggle missing")
            check(toggle.performAction(AccessibilityNodeInfo.ACTION_CLICK)); idle(100)
        }
        val fields = findNodes { it.isVisibleToUser && it.isEditable }
        val hours = fields.firstOrNull { it.viewIdResourceName == "android:id/input_hour" } ?: fields.getOrNull(0) ?: error("Native hour field missing")
        val minutes = fields.firstOrNull { it.viewIdResourceName == "android:id/input_minute" } ?: fields.getOrNull(1) ?: error("Native minute field missing")
        setText(hours, hour.toString()); setText(minutes, minute.toString())
        val positive = findNode { it.isVisibleToUser && it.viewIdResourceName == "android:id/button1" } ?: error("Native TimePicker confirmation missing")
        check(performExactClick(positive))
        await("Native TimePicker did not close") { findNode { it.className?.toString()?.contains("TimePicker") == true } == null }
        await("Native TimePicker minute was not reflected in the draft") { findText("%02d:%02d".format(hour, minute), false) != null }
    }

    private fun writeCommitReport() = File(directory, "alert-commit-report.txt").writeText(report.toString())
}
