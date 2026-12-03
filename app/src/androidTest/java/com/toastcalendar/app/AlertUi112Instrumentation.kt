package com.toastcalendar.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.toastcalendar.app.data.AlertAnchor
import com.toastcalendar.app.data.AlertSettings
import com.toastcalendar.app.data.OrderAlert
import com.toastcalendar.app.data.RepeatRule
import com.toastcalendar.app.data.RepeatUnit
import com.toastcalendar.app.data.ToastTask
import com.toastcalendar.app.data.occurrenceId
import com.toastcalendar.app.data.resolveOccurrence
import java.io.File
import kotlinx.coroutines.runBlocking

/** Real-touch 1.1.2 form regression; every repository write uses the disposable fixture. */
open class AlertUi112Instrumentation : RepeatUiInstrumentation() {
    private var reportDirectoryReady = false
    override fun onStart() {
        try {
            requireEmulator()
            directory = File(checkNotNull(targetContext.getExternalFilesDir(null)), "verification-1.1.2/ui")
                .apply { check(isDirectory || mkdirs()) }
            reportDirectoryReady = true
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            openFixture()
            val id = verifyDefaultWithoutDates()
            verifyMultipleCustomAndRemove(id)
            verifyBothAnchorsAndDateOnlyClock()
            verifySingleRepeatException()
            verifyOldOrderStaysSilent()
            report.appendLine("PASS: all form writes used disposable cache/ui-check-* databases and isolated preferences; this runner never opened the production database or scheduled real alarms")
            report.appendLine("Scope: real Android emulator input, storage reopen and screenshots; no physical-device performance claim")
            closeFixture(); writeAlertReport()
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", report.toString()) })
        } catch (failure: Throwable) {
            report.appendLine("FAIL: ${failure.stackTraceToString()}")
            if (reportDirectoryReady) {
                runCatching { screenshot("alert-ui-failure") }
                runCatching { File(directory, "alert-ui-windows.txt").writeText(dumpWindows()) }
                runCatching { writeAlertReport() }
            }
            runCatching { closeFixture() }
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", report.toString()) })
        }
    }

    private fun verifyDefaultWithoutDates(): String {
        click("新建订单")
        await("New form title missing") { findNode { it.isEditable && it.isVisibleToUser } != null }
        setText(checkNotNull(findNode { it.isEditable && it.isVisibleToUser }), "先记录再安排提醒的订单")
        hideKeyboard(); click("提醒")
        ensureNode("Default 30-minute reminder") { findText("提前 30 分钟", false) }
        screenshot("alert-01-default-without-date")
        saveEditor()
        val created = tasks().single()
        check(created.alertSettings == AlertSettings()) { "New order did not retain the single default AUTO 30-minute reminder: $created" }
        check(created.scheduleDate == null && created.deadline == null && created.startMinute == null && created.endMinute == null)
        val saved = tasks()
        closeFixture(); openFixture(); check(tasks() == saved)
        report.appendLine("PASS: real new-order form showed one default 30-minute reminder; title-only saving remained available without dates and persisted AUTO + 30 minutes without fabricating any schedule/deadline; activity/repository reopen was exact")
        return created.id
    }

    private fun verifyMultipleCustomAndRemove(id: String) {
        click(task(id).title); editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16)); click("提醒")
        val shortcuts = listOf("准时" to 0L, "提前 5 分钟" to 5L, "提前 10 分钟" to 10L,
            "提前 1 小时" to 60L, "提前 1 天" to 1440L)
        for ((label, _) in shortcuts) addPreset(label)
        // Picking the existing default must not create a duplicate row.
        beginAdding() // The picker opens with 30 minutes already selected.
        assertAddDisabled("An existing 30-minute reminder was allowed twice")
        activateAlert("取消添加提醒")
        var expected = listOf(30L) + shortcuts.map { it.second }
        saveEditor()
        assertStoredOffsets(id, expected, "all presets and duplicate rejection")
        editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16)); click("提醒")
        for ((amount, unit, minutes) in listOf(Triple("3", "分钟", 3L), Triple("2", "小时", 120L),
            Triple("2", "天", 2880L), Triple("2", "周", 20160L))) {
            addCustom(amount, unit)
            saveEditor()
            expected = expected + minutes
            assertStoredOffsets(id, expected, "custom $amount $unit")
            editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16)); click("提醒")
        }
        beginAdding(); selectCustom()
        setAlertAmount("0")
        assertAddDisabled("Zero custom amount enabled the add action")
        setAlertAmount("9223372036854775808")
        assertAddDisabled("Overflow custom amount enabled the add action")
        setAlertAmount("999999999999999999")
        selectAlertDescription("自定义提醒单位 周")
        assertAddDisabled("Quantity-to-minute overflow enabled the add action")
        setAlertAmount("4")
        selectAlertDescription("自定义提醒单位 分钟")
        confirmCustom("4", "分钟")
        screenshot("alert-02-multiple-custom-reminders")
        saveEditor()
        expected = expected + 4L
        assertStoredOffsets(id, expected, "custom input validation and final 4 minutes")
        val saved = tasks()
        closeFixture(); openFixture(); check(tasks() == saved)
        click(task(id).title); editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16)); click("提醒")
        repeat(expected.size) { activateAlert("移除提醒 1") }
        screenshot("alert-03-all-reminders-removed")
        saveEditor()
        check(checkNotNull(task(id).alertSettings).alerts.isEmpty()) { "Removing every reminder did not persist an explicit empty list" }
        val empty = tasks()
        closeFixture(); openFixture(); check(tasks() == empty)
        report.appendLine("PASS: actual form added every preset plus custom minute/hour/day/week quantities, deduplicated the existing 30-minute option, rejected zero and both numeric/conversion overflow, saved/reopened all values, then removed every reminder and persisted an explicit empty list")
    }

    private fun verifyBothAnchorsAndDateOnlyClock() {
        closeFixture(); fixtureRun = run + 1; openFixture()
        val item = ToastTask(id = "alert-two-anchors", title = "结束和期限分别提醒", deadline = today.plusDays(3),
            scheduleDate = today.plusDays(1), startMinute = 600, endMinute = 660,
            alertSettings = AlertSettings(alerts = emptyList()))
        runBlocking { checkNotNull(fixture).repository.save(item).getOrThrow() }
        closeFixture(); openFixture()
        click(item.title); editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16)); click("提醒")
        beginAdding(); selectAlertDescription("提醒快捷选项 准时"); confirmStaged()
        beginAdding(); selectAlertDescription("提醒基准 截止日期"); selectAlertDescription("提醒快捷选项 提前 10 分钟"); confirmStaged()
        ensureNode("Date-only reminder baseline") { description(targetContext.getString(R.string.loc_alert_editor_66f12b3b), false) }
        check(findText("23:59", false) != null) { "Date-only reminder baseline did not default to 23:59" }
        screenshot("alert-04-end-and-deadline")
        clickDescription(targetContext.getString(R.string.loc_alert_editor_66f12b3b))
        await("Native time picker missing") { findNode { it.className?.toString()?.contains("TimePicker") == true } != null }
        val toggle = findNode { it.isVisibleToUser && it.viewIdResourceName == "android:id/toggle_mode" }
        if (findNodes { it.isVisibleToUser && it.isEditable }.size < 2) {
            checkNotNull(toggle) { "Native time picker keyboard-mode toggle missing" }.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            idle(300)
        }
        val hours = findNode { it.isVisibleToUser && it.isEditable && it.viewIdResourceName == "android:id/input_hour" }
            ?: findNodes { it.isVisibleToUser && it.isEditable }.getOrNull(0) ?: error("Native time hour input missing")
        val minutes = findNode { it.isVisibleToUser && it.isEditable && it.viewIdResourceName == "android:id/input_minute" }
            ?: findNodes { it.isVisibleToUser && it.isEditable }.getOrNull(1) ?: error("Native time minute input missing")
        setText(hours, "14"); setText(minutes, "15")
        clickNativePositive()
        await("Native time picker remained visible") { findNode { it.className?.toString()?.contains("TimePicker") == true } == null }
        check(findText("14:15", false) != null)
        screenshot("alert-05-date-only-native-time")
        saveEditor()
        val settings = checkNotNull(task(item.id).alertSettings)
        check(settings == AlertSettings(listOf(OrderAlert(AlertAnchor.END, 0), OrderAlert(AlertAnchor.DEADLINE, 10)), 855)) {
            "End/deadline targets or native date-only minute did not persist: $settings"
        }
        check(task(item.id).copy(alertSettings = item.alertSettings) == item) { "Alert editing rewrote existing order dates/times" }
        val saved = tasks()
        closeFixture(); openFixture(); check(tasks() == saved)
        report.appendLine("PASS: a timed order with an independent deadline added separate END-at-event and DEADLINE-10-minute reminders; the date-only baseline showed 23:59, native TimePicker changed it to 14:15, and exact targets/minute persisted without changing the original dates or times")
    }

    private fun verifySingleRepeatException() {
        closeFixture(); fixtureRun = run + 2; openFixture()
        val source = ToastTask(id = "alert-repeat-series", title = "重复订单独立提醒", scheduleDate = today,
            allDay = true, deadline = today.plusDays(1), repeatRule = RepeatRule(RepeatUnit.DAY, count = 3),
            alertSettings = AlertSettings(listOf(OrderAlert(AlertAnchor.DEADLINE, 30))))
        runBlocking { checkNotNull(fixture).repository.save(source).getOrThrow() }
        closeFixture(); openFixture()
        click(source.title); editScope(targetContext.getString(R.string.loc_main_activity_7fcaf11b)); click("提醒")
        activateAlert("移除提醒 1")
        addPreset("提前 5 分钟")
        saveEditor()
        val id = occurrenceId(source.id, today)
        val exception = task(id)
        check(exception.repeatSeriesId == source.id && exception.repeatOccurrenceDate == today)
        check(checkNotNull(exception.alertSettings).alerts.map { it.minutesBefore } == listOf(5L))
        check(task(source.id) == source) { "Editing one occurrence alert rewrote the source rule or alerts" }
        check(resolveOccurrence(tasks(), occurrenceId(source.id, today.plusDays(1)))?.alertSettings == source.alertSettings)
        screenshot("alert-06-one-repeat-instance")
        val saved = tasks()
        closeFixture(); openFixture(); check(tasks() == saved)
        report.appendLine("PASS: editing only today's recurring occurrence replaced its 30-minute alert with 5 minutes, persisted an exception with stable series/date identity, and left the source plus tomorrow's inherited alert unchanged after reopen")
    }

    protected fun addPreset(label: String) {
        beginAdding(); selectAlertDescription("提醒快捷选项 $label"); confirmStaged()
    }

    private fun verifyOldOrderStaysSilent() {
        closeFixture(); fixtureRun = run + 3; openFixture()
        val old = ToastTask(id = "alert-legacy-unconfigured", title = "旧订单保持不提醒", deadline = today.plusDays(1))
        runBlocking { checkNotNull(fixture).repository.save(old).getOrThrow() }
        closeFixture(); openFixture()
        click(old.title); editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16))
        val titleInput = ensureNode("Legacy title") { findNode { it.isEditable && it.text?.toString() == old.title } }
        setText(titleInput, "旧订单仅改标题仍不提醒")
        hideKeyboard(); click("提醒")
        check(task(old.id).alertSettings == null && description("移除提醒 1", false) == null) {
            "Opening the old order's staged reminder editor enabled a reminder before confirmation"
        }
        if (description("取消添加提醒", false) != null) activateAlert("取消添加提醒")
        saveEditor()
        val saved = task(old.id)
        check(saved.alertSettings == null) { "Editing a legacy order silently enabled a default alert" }
        check(saved.deadline == old.deadline && saved.scheduleDate == null && saved.repeatRule == null)
        val snapshot = tasks()
        closeFixture(); openFixture(); check(tasks() == snapshot)
        report.appendLine("PASS: an existing NULL-alert order with a future deadline showed no reminders; changing only its title and opening the alert panel did not silently enable the new-order default, and the quiet state survived reopen")
    }

    private fun addCustom(amount: String, unit: String) {
        beginAdding(); selectCustom()
        setAlertAmount(amount)
        if (unit != "分钟") selectAlertDescription("自定义提醒单位 $unit")
        confirmCustom(amount, unit)
    }

    protected fun beginAdding() {
        if (findText("修改提醒", false) != null) return
        check(description("取消添加提醒", false) == null) { "A previous staged reminder was still open" }
        activateAlert("添加提醒", descriptionOnly = false)
        ensureNode("Opened add-reminder panel") { description("取消添加提醒", false) }
    }

    private fun selectCustom() {
        activateAlert("自定义", descriptionOnly = false)
        ensureNode("Custom alert amount") { description(targetContext.getString(R.string.loc_alert_editor_a0508290), false) }
    }

    private fun setAlertAmount(value: String) {
        ensureNode(targetContext.getString(R.string.loc_alert_editor_a0508290)) { description(targetContext.getString(R.string.loc_alert_editor_a0508290), false) }
        setText(input(targetContext.getString(R.string.loc_alert_editor_a0508290)), value)
        await("Custom amount text did not become $value") { description(targetContext.getString(R.string.loc_alert_editor_a0508290), false)?.text?.toString() == value }
        idle(200)
    }

    private fun selectAlertDescription(label: String) {
        activateAlert(label)
    }

    private fun confirmCustom(amount: String, unit: String) {
        ensureNode("Custom amount before confirming") { description(targetContext.getString(R.string.loc_alert_editor_a0508290), false) }
        check(input(targetContext.getString(R.string.loc_alert_editor_a0508290)).text?.toString() == amount) { "Custom amount changed before confirming: expected $amount" }
        confirmStaged()
    }

    protected fun confirmStaged() {
        ensureNode("Staged reminder confirmation") { description("确认添加提醒", false) }
        activateAlert("确认添加提醒")
        await("Confirming reminder did not close the staged panel") {
            description("取消添加提醒", false) == null && description("确认添加提醒", false) == null
        }
    }

    private fun assertStoredOffsets(id: String, expected: List<Long>, stage: String) {
        val actual = checkNotNull(task(id).alertSettings).alerts.map { it.minutesBefore }
        check(actual.toSet() == expected.toSet() && actual.size == expected.size) {
            "Stored offsets after $stage: expected=$expected actual=$actual"
        }
        report.appendLine("PASS: actual form saved exact offsets after $stage: $actual")
    }

    protected fun activateAlert(label: String, descriptionOnly: Boolean = true) {
        if (uiAutomation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD && it.root?.isVisibleToUser == true }) hideKeyboard()
        else idle(100)
        fun lookup() = if (descriptionOnly) description(label, false) else findText(label, false)
        ensureNode(label, ::lookup)
        val labelled = checkNotNull(lookup()) { "Alert input disappeared: $label" }
        var current: AccessibilityNodeInfo? = labelled
        fun performInside(node: AccessibilityNodeInfo, depth: Int = 0): Boolean {
            if (node.isEnabled && node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK } &&
                node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            if (depth < 3) for (index in 0 until node.childCount) {
                node.getChild(index)?.let { if (performInside(it, depth + 1)) return true }
            }
            return false
        }
        repeat(3) {
            val candidate = current
            if (candidate != null && performInside(candidate)) {
                idle(300)
                return
            }
            current = candidate?.parent
        }
        error("Exact alert semantic did not expose an enabled click action: $label")
    }

    private fun assertAddDisabled(message: String) {
        hideKeyboard()
        // Compose only exposes descendants inside the scroll viewport. After many
        // reminder rows, validating a custom amount leaves this button below it.
        ensureNode("确认添加提醒") { description("确认添加提醒", false) }
        await(message) { description("确认添加提醒", false)?.let(::clickableOwner)?.isEnabled == false }
    }

    private fun clickDescription(label: String) {
        ensureNode(label) { description(label, false) }
        tapSettled(label) { description(label)?.let(::clickableOwner) }
    }

    private fun writeAlertReport() = File(directory, "alert-ui-report.txt").writeText(report.toString())
}
