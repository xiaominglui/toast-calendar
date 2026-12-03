package com.toastcalendar.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.text.TextPaint
import android.view.InputDevice
import android.view.MotionEvent
import com.toastcalendar.app.data.AlertAnchor
import com.toastcalendar.app.data.AlertSettings
import com.toastcalendar.app.data.Bake
import com.toastcalendar.app.data.Guest
import com.toastcalendar.app.data.OrderAlert
import com.toastcalendar.app.data.RepeatRule
import com.toastcalendar.app.data.RepeatUnit
import com.toastcalendar.app.data.ToastTask
import com.toastcalendar.app.data.Urgency
import com.toastcalendar.app.data.occurrenceId
import com.toastcalendar.app.data.resolveOccurrence
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking

/** Regression for explicitly enabling reminders on pre-alert NULL orders, without other edits. */
class AlertLegacy113Instrumentation : AlertUi112Instrumentation() {
    private var outputReady = false

    override fun onStart() {
        try {
            requireEmulator()
            directory = File(checkNotNull(targetContext.getExternalFilesDir(null)), "verification-1.1.3/ui")
                .apply { check(isDirectory || mkdirs()) }
            outputReady = true
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            verifyLegacyDeadlineEnableAndSubsequentChanges()
            verifyLegacyUnscheduledEnable()
            verifyLegacyRepeatingInstanceEnable()
            verifyFreshEmptyAndCancelledLegacyAcrossEditors()
            report.appendLine("PASS: every fixture used disposable cache/ui-check-* databases and isolated preferences; no production database, real alarm or system notification was touched")
            closeFixture(); writeLegacyReport()
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", report.toString()) })
        } catch (failure: Throwable) {
            report.appendLine("FAIL: ${failure.stackTraceToString()}")
            if (outputReady) {
                runCatching { screenshot("legacy-alert-failure") }
                runCatching { File(directory, "legacy-alert-windows.txt").writeText(dumpWindows()) }
                runCatching { writeLegacyReport() }
            }
            runCatching { closeFixture() }
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", report.toString()) })
        }
    }

    private fun verifyLegacyDeadlineEnableAndSubsequentChanges() {
        openFixture()
        val date = LocalDate.now()
        val source = ToastTask(id = "legacy-null-deadline-113", title = "旧订单只添加提醒不改其他字段",
            quantity = 2, bake = Bake.DEEP, urgency = Urgency.MONTH, guest = Guest.FAMILY,
            deadline = date.plusDays(2), notes = "旧版备注第一行\n第二行 🍞 \"保留\"",
            createdAt = date.minusDays(30).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
            alertSettings = null)
        seed(source)
        reopenExactly()
        click(source.title); editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16))
        verifyNoAlertHeaderTouches(source.id)
        assertEmptyAlertPanel(expectStoredNull = true)
        screenshot("legacy-alert-01-null-deadline-before-enable")
        beginLegacyAdding() // The picker starts with the 30-minute preset selected.
        confirmStaged()
        assertFirstDraftAlertPresent()
        screenshot("legacy-alert-02-first-added-deadline-draft")
        saveEditor()
        assertOnlyAlertsChanged(source, listOf(OrderAlert(AlertAnchor.DEADLINE, 30)), "first default reminder")
        reopenExactly()

        openAlertEditor(source.title)
        addPreset("提前 5 分钟")
        saveEditor()
        assertOnlyAlertsChanged(source, listOf(OrderAlert(AlertAnchor.DEADLINE, 30), OrderAlert(AlertAnchor.DEADLINE, 5)), "second reminder")
        reopenExactly()

        openAlertEditor(source.title)
        activateAlert("移除提醒 1")
        saveEditor()
        assertOnlyAlertsChanged(source, listOf(OrderAlert(AlertAnchor.DEADLINE, 5)), "remove the first reminder")
        reopenExactly()

        openAlertEditor(source.title)
        activateAlert("移除提醒 1")
        assertEmptyAlertPanel()
        saveEditor()
        assertOnlyAlertsChanged(source, emptyList(), "remove the final reminder")
        reopenExactly()
        report.appendLine("PASS: a real legacy NULL-alert deadline order enabled the default 30-minute reminder without changing title or any unrelated field; after activity/repository reopen it accepted a second 5-minute reminder, removed the first, then removed the last to an explicit empty list, preserving every other task field at every step")
    }

    private fun verifyLegacyUnscheduledEnable() {
        closeFixture(); fixtureRun = run + 1; openFixture()
        val source = ToastTask(id = "legacy-null-undated-113", title = "旧随手记可提前设置提醒", notes = "未安排，保持无日期", alertSettings = null)
        seed(source)
        reopenExactly()
        openAlertEditor(source.title)
        assertEmptyAlertPanel(expectStoredNull = true)
        beginLegacyAdding(); confirmStaged()
        assertFirstDraftAlertPresent()
        saveEditor()
        assertOnlyAlertsChanged(source, listOf(OrderAlert(AlertAnchor.AUTO, 30)), "unscheduled AUTO reminder")
        check(task(source.id).deadline == null && task(source.id).scheduleDate == null && task(source.id).endMinute == null)
        reopenExactly()
        openAlertEditor(source.title)
        addPreset("提前 5 分钟"); saveEditor()
        assertOnlyAlertsChanged(source, listOf(OrderAlert(AlertAnchor.AUTO, 30), OrderAlert(AlertAnchor.AUTO, 5)), "second unscheduled reminder")
        reopenExactly()
        report.appendLine("PASS: an untimed legacy NULL-alert note enabled AUTO reminders and accepted a second reminder while remaining unscheduled; title, notes, creation timestamp and every unrelated field stayed exact after saving/reopening")
    }

    private fun verifyLegacyRepeatingInstanceEnable() {
        closeFixture(); fixtureRun = run + 2; openFixture()
        val anchor = LocalDate.now()
        val source = ToastTask(id = "legacy-null-repeat-113", title = "旧重复订单仅本次启用提醒",
            scheduleDate = anchor, allDay = true, deadline = anchor.plusDays(2),
            repeatRule = RepeatRule(RepeatUnit.DAY, count = 3), alertSettings = null)
        seed(source)
        reopenExactly()
        val currentId = occurrenceId(source.id, anchor)
        val before = checkNotNull(resolveOccurrence(tasks(), currentId))
        click(source.title); editScope(targetContext.getString(R.string.loc_main_activity_7fcaf11b)); click("提醒")
        assertEmptyAlertPanel(expectStoredNull = true)
        beginLegacyAdding(); confirmStaged()
        assertFirstDraftAlertPresent()
        saveEditor()
        val expected = before.copy(alertSettings = AlertSettings(listOf(OrderAlert(AlertAnchor.DEADLINE, 30))))
        check(task(currentId) == expected) { "Enabling only the legacy occurrence changed unrelated fields or failed to persist: expected=$expected actual=${task(currentId)}" }
        check(task(source.id) == source) { "Enabling one old occurrence rewrote the source series" }
        check(resolveOccurrence(tasks(), occurrenceId(source.id, anchor.plusDays(1)))?.alertSettings == null)
        screenshot("legacy-alert-03-single-old-occurrence-enabled")
        reopenExactly()
        check(task(currentId) == expected && task(source.id) == source)
        report.appendLine("PASS: enabling a reminder on only today's legacy NULL-alert repeating occurrence created the exact expected exception, preserved all unrelated occurrence fields and the source master, and left tomorrow's untouched occurrence without reminders after reopening")
    }

    private fun verifyFreshEmptyAndCancelledLegacyAcrossEditors() {
        closeFixture(); fixtureRun = run + 3; openFixture()
        val legacy = ToastTask(id = "legacy-null-cancel-113", title = "取消提醒编辑保持旧单静默", deadline = LocalDate.now().plusDays(2))
        seed(legacy)
        reopenExactly()

        // Create the second order through the actual product form, then remove
        // its default reminder to produce a saved explicit-empty modern order.
        val freshTitle = "新订单移除默认提醒后再次编辑"
        click("新建订单")
        await("New order title missing") { findNode { it.isVisibleToUser && it.isEditable } != null }
        setText(checkNotNull(findNode { it.isVisibleToUser && it.isEditable }), freshTitle)
        hideKeyboard(); click("提醒")
        activateAlert("移除提醒 1")
        saveEditor()
        val fresh = tasks().single { it.title == freshTitle }
        check(fresh.alertSettings == AlertSettings(emptyList())) { "Removing the new-order default did not create an explicit-empty saved reminder list" }
        reopenExactly()
        val beforeNavigation = tasks()

        click(fresh.title); editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16))
        verifyNoAlertHeaderTouches(fresh.id, AlertSettings(emptyList()), "fresh-empty-header")
        activateAlert("取消添加提醒")
        assertEmptyAlertPanel()
        saveEditor()
        check(tasks() == beforeNavigation) { "Cancelling the explicit-empty modern editor changed stored tasks" }

        backToBoard()
        click(legacy.title); editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16))
        verifyNoAlertHeaderTouches(legacy.id, null, "cancel-legacy-header")
        activateAlert("取消添加提醒")
        assertEmptyAlertPanel()
        check(task(legacy.id).alertSettings == null)
        saveEditor()
        check(tasks() == beforeNavigation) { "Cancelling the legacy editor enabled a reminder or changed another order" }

        backToBoard()
        click(fresh.title); editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16))
        verifyNoAlertHeaderTouches(fresh.id, AlertSettings(emptyList()), "fresh-reopened-header")
        activateAlert("取消添加提醒")
        saveEditor()
        check(tasks() == beforeNavigation)
        reopenExactly()
        check(task(legacy.id) == legacy && task(fresh.id) == fresh)
        report.appendLine("PASS: a genuinely new order was saved after removing its default reminder; opening its explicit-empty editor, switching to an old NULL order and returning to the new order all exposed visible settings by real header touches. Cancelling each staged editor and saving never enabled a reminder or changed either order, including after activity/repository reopen")
    }

    private fun seed(item: ToastTask) {
        runBlocking { checkNotNull(fixture).repository.save(item).getOrThrow() }
        check(task(item.id) == item)
    }

    private fun reopenExactly() {
        val before = tasks()
        closeFixture(); openFixture()
        check(tasks() == before) { "Legacy reminder/task values changed on activity and repository reopen" }
    }

    private fun openAlertEditor(title: String) {
        click(title); editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16)); click("提醒")
    }

    /** Match the user's exact first action; do not route through the row's click action. */
    private fun verifyNoAlertHeaderTouches(id: String, expectedSettings: AlertSettings? = null, prefix: String = "legacy-header") {
        val before = tasks()
        check(task(id).alertSettings == expectedSettings)
        ensureNode("Collapsed legacy no-alert value") { findText("不提醒", false) }
        check(description("展开提醒设置", false) != null)
        screenshot("$prefix-01-before-tapping-no-alert-text")
        val value = checkNotNull(findText("不提醒"))
        val bounds = Rect().also(value::getBoundsInScreen)
        val glyphWidth = TextPaint().apply { textSize = 12f * targetContext.resources.displayMetrics.scaledDensity }.measureText("不提醒")
        tapActual(bounds.left + minOf(glyphWidth / 2f, bounds.width() / 2f), bounds.exactCenterY())
        screenshot("$prefix-02-after-tapping-no-alert-text")
        assertHeaderExpanded("Touching the literal 不提醒 text did not expand reminder settings")
        check(tasks() == before) { "Opening reminder options changed stored tasks before confirmation" }
        screenshot("$prefix-03-options-visible-without-test-scroll")

        tapArrow("收起提醒设置")
        await("Arrow did not collapse reminders") { description("展开提醒设置", false) != null }
        ensureNode("No-alert header blank region") { findText("不提醒", false) }
        val blank = Rect().also(checkNotNull(findText("不提醒"))::getBoundsInScreen)
        // The summary Text uses weight(1f); its far-right portion is visible row whitespace.
        tapActual(blank.right - 12f * targetContext.resources.displayMetrics.density, blank.exactCenterY())
        assertHeaderExpanded("Touching header whitespace did not expand reminders")
        tapArrow("收起提醒设置")
        await("Arrow did not collapse reminders a second time") { description("展开提醒设置", false) != null }
        tapArrow("展开提醒设置")
        assertHeaderExpanded("Touching the visible expand arrow did not open reminders")
        check(tasks() == before) { "Header touches changed stored reminders before confirmation" }
        report.appendLine("PASS: $prefix literal 不提醒 text, row whitespace and the right-hand arrow each opened visible 修改提醒 options and the first preset using physical touchscreen events; the test issued no scrolling after each opening touch, and stored reminders stayed unchanged before confirmation")
    }

    private fun tapArrow(label: String) {
        ensureNode(label) { description(label, false) }
        tapSettled(label) { description(label) }
    }

    private fun assertHeaderExpanded(message: String) {
        // This must remain observational. Calling ensureNode/ACTION_SHOW_ON_SCREEN
        // here would hide the user's bug by scrolling the new options into view.
        val density = targetContext.resources.displayMetrics.density
        var lastGeometry = "No controls visible"
        try {
            await(message) {
                val heading = findText("修改提醒") ?: return@await false
                val preset = description("提醒快捷选项 准时") ?: return@await false
                val confirm = description("确认添加提醒") ?: return@await false
                val save = findText("保存修改") ?: return@await false
                var scroll = heading.parent
                while (scroll != null && scroll.className?.toString() != "android.widget.ScrollView") scroll = scroll.parent
                val scrollNode = scroll ?: return@await false
                val viewport = Rect().also(scrollNode::getBoundsInScreen)
                val footer = Rect().also(clickableOwner(save)::getBoundsInScreen)
                viewport.bottom = minOf(viewport.bottom, footer.top)
                val headingBounds = Rect().also(heading::getBoundsInScreen)
                val presetBounds = Rect().also(preset::getBoundsInScreen)
                val confirmBounds = Rect().also(confirm::getBoundsInScreen)
                lastGeometry = "viewport=$viewport footer=$footer heading=$headingBounds preset=$presetBounds confirm=$confirmBounds"
                fun fullyVisible(bounds: Rect, minimumHeightDp: Float): Boolean =
                    !bounds.isEmpty && bounds.height() >= minimumHeightDp * density &&
                        bounds.left >= viewport.left && bounds.right <= viewport.right &&
                        bounds.top >= viewport.top && bounds.bottom <= viewport.bottom
                // Accessibility clips offscreen Compose descendants: an 18px
                // preset fragment must never count as a visible 44dp choice.
                fullyVisible(headingBounds, 18f) && fullyVisible(presetBounds, 36f) && fullyVisible(confirmBounds, 36f)
            }
        } catch (failure: IllegalStateException) {
            error("$message; controls must be fully inside the form viewport without a test scroll. $lastGeometry")
        }
    }

    private fun tapActual(x: Float, y: Float) {
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        val up = MotionEvent.obtain(downTime, downTime + 70, MotionEvent.ACTION_UP, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        try {
            check(uiAutomation.injectInputEvent(down, true)) { "System rejected the header DOWN event" }
            SystemClock.sleep(70)
            check(uiAutomation.injectInputEvent(up, true)) { "System rejected the header UP event" }
        } finally { down.recycle(); up.recycle() }
        idle(250)
    }

    private fun assertEmptyAlertPanel(expectStoredNull: Boolean = false) {
        check(description("移除提醒 1", false) == null) { "Legacy NULL order unexpectedly acquired a reminder before explicit confirmation" }
        if (expectStoredNull) check(tasks().all { it.alertSettings == null }) { "Opening an old empty editor changed NULL reminder settings" }
    }

    private fun beginLegacyAdding() {
        // Opening a no-reminder header now enters its empty staged editor directly.
        if (findText("修改提醒", false) != null || description("取消添加提醒", false) != null) return
        beginAdding()
    }

    private fun assertFirstDraftAlertPresent() {
        ensureNode("First explicitly added reminder") { description("移除提醒 1", false) }
        check(findText("不发送通知，可随时添加提醒。", false) == null) { "Confirmed reminder did not update the legacy order draft" }
    }

    private fun assertOnlyAlertsChanged(source: ToastTask, alerts: List<OrderAlert>, stage: String) {
        val expected = source.copy(alertSettings = AlertSettings(alerts))
        check(task(source.id) == expected) { "Legacy order after $stage: expected=$expected actual=${task(source.id)}" }
    }

    private fun writeLegacyReport() = File(directory, "legacy-alert-report.txt").writeText(report.toString())
}
