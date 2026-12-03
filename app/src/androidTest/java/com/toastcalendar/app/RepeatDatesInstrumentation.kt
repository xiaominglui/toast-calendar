package com.toastcalendar.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import com.toastcalendar.app.data.BackupCodec
import com.toastcalendar.app.data.RepeatRule
import com.toastcalendar.app.data.RepeatUnit
import com.toastcalendar.app.data.ToastTask
import com.toastcalendar.app.data.occurrenceDates
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import kotlinx.coroutines.runBlocking

/** Verifies the new selectors, summary, persisted draft and backup on the real editor. */
class RepeatDatesInstrumentation : RepeatUiInstrumentation() {
    override fun onStart() {
        try {
            requireEmulator()
            directory = File(checkNotNull(targetContext.getExternalFilesDir(null)), "verification-1.6.2")
                .apply { check(isDirectory || mkdirs()) }
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            openFixture()
            val weekly = create("验证每周重复", "周") {
                chooseDateValue("选择重复星期", "选择星期", "周五")
            }
            val monthly = create("验证每月重复", "月") {
                chooseDateValue("选择每月日期", "选择每月日期", "31日", capture = "monthly-picker")
            }
            val yearly = create("验证每年重复", "年") {
                chooseDateValue("选择重复月份", "选择月份", "2月")
                chooseDateValue("选择每年日期", "选择每年日期", "29日")
            }
            check(weekly.repeatRule == RepeatRule(RepeatUnit.WEEK, weekday = DayOfWeek.FRIDAY))
            check(monthly.repeatRule == RepeatRule(RepeatUnit.MONTH, monthDay = 31))
            check(yearly.repeatRule == RepeatRule(RepeatUnit.YEAR, monthDay = 29, yearMonth = Month.FEBRUARY))
            check(listOf(weekly, monthly, yearly).all { it.scheduleDate == today })
            val firstWeekly = dates(weekly).first()
            check(firstWeekly >= today && firstWeekly.dayOfWeek == DayOfWeek.FRIDAY)
            check(dates(monthly).all { it.dayOfMonth == it.lengthOfMonth() })
            check(dates(yearly).all { it.month == Month.FEBRUARY && it.dayOfMonth == it.lengthOfMonth() })
            val before = tasks()
            closeFixture()
            openFixture()
            check(tasks() == before)
            val backup = runBlocking { checkNotNull(fixture).repository.backupSnapshot().getOrThrow() }
            check(BackupCodec.decode(BackupCodec.encode(backup)) == backup)
            pick(yearly.title)
            pick("编辑")
            pick(targetContext.getString(R.string.loc_main_activity_bd50bd16))
            pick("更多选项")
            pick("展开重复设置")
            pick("选择每年日期")
            await("Saved date picker did not reopen") { visible { it.text?.toString() == "29日" } != null }
            screenshot("yearly-picker")
            pick("取消")
            report.appendLine("PASS: native weekly, monthly and yearly selectors saved Friday, the 31st, and February 29. The next dates matched their rules. All fields survived reopening SQLite and a backup round-trip.")
            report.appendLine("PASS: reopening the entire series restored its date controls. See yearly-picker.png for the selected February 29 and date preview.")
            closeFixture()
            writeReport()
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", report.toString()) })
        } catch (failure: Throwable) {
            runCatching { screenshot("repeat-dates-failure") }
            runCatching { closeFixture() }
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", "FAIL: ${failure.stackTraceToString()}\n") })
        }
    }

    private fun chooseDateValue(field: String, dialog: String, value: String, capture: String? = null) {
        pick(field)
        await("Picker did not show $dialog") { visible { it.text?.toString() == dialog } != null }
        if (capture != null) screenshot(capture)
        pick(value)
    }

    private fun create(title: String, unit: String, choose: () -> Unit): ToastTask {
        pick("新建订单")
        await("Title field did not appear") { visible { it.isEditable } != null }
        setText(checkNotNull(visible { it.isEditable }), title)
        pick("更多选项")
        pick("展开重复设置")
        pick("自定义")
        pick(unit)
        choose()
        pick("加入收件箱")
        await("Order did not save") { tasks().any { it.title == title } && visible { it.text?.toString() == "新增订单" } == null }
        return tasks().single { it.title == title }
    }

    private fun pick(label: String) {
        await("Could not activate $label") {
            val item = visible { it.text?.toString() == label || it.contentDescription?.toString() == label }
            if (item != null) {
                clickableOwner(item).performAction(AccessibilityNodeInfo.ACTION_CLICK)
            } else {
                visible { it.isScrollable && it.className?.toString() == "android.widget.ScrollView" }
                    ?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                false
            }
        }
        SystemClock.sleep(350)
    }

    private fun visible(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.isVisibleToUser && predicate(node)) return node
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let { find(it)?.let { hit -> return hit } }
            }
            return null
        }
        return uiAutomation.rootInActiveWindow?.let(::find)
    }

    private fun dates(task: ToastTask) =
        occurrenceDates(checkNotNull(task.repeatRule), checkNotNull(task.scheduleDate), today, LocalDate.MAX, 4)
}
