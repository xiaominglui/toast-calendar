package com.toastcalendar.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.os.Bundle
import com.toastcalendar.app.data.RepeatRule
import com.toastcalendar.app.data.RepeatUnit
import com.toastcalendar.app.data.TaskStatus
import com.toastcalendar.app.data.ToastTask
import com.toastcalendar.app.data.occurrenceId
import com.toastcalendar.app.data.resolveOccurrence
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking

/** 1.1.1 real-touch regression. Inherits only the isolated-fixture/UI harness from 1.1.0. */
class RepeatDefaults111Instrumentation : RepeatUiInstrumentation() {
    private val newTitle = "无需设置开始日期的重复订单"
    private var reportDirectoryReady = false

    override fun onStart() {
        try {
            requireEmulator()
            directory = File(checkNotNull(targetContext.getExternalFilesDir(null)), "verification-1.1.1/ui")
                .apply { check(isDirectory || mkdirs()) }
            reportDirectoryReady = true
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            openFixture()
            val id = createWithoutDateAndSwitchDynamicPresets()
            verifyCustomValidationAndUntil(id)
            val saved = tasks()
            closeFixture(); openFixture()
            check(tasks() == saved) { "Default-date series/rule changed after activity and repository reopen" }
            verifyUnscheduledDraftRestoration()
            verifyExistingCreationDateAndExplicitSchedule()
            verifyLegacyAnchorAndIndividualSchedule()
            report.appendLine("PASS: all writes used disposable cache/ui-check-* databases and isolated preferences; production database was never opened")
            report.appendLine("Scope: Android emulator functional input and screenshots; no physical-device performance claim")
            closeFixture(); writeReport()
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", report.toString()) })
        } catch (failure: Throwable) {
            report.appendLine("FAIL: ${failure.stackTraceToString()}")
            if (reportDirectoryReady) {
                runCatching { screenshot("repeat-defaults-ui-failure") }
                runCatching { File(directory, "repeat-defaults-ui-windows.txt").writeText(dumpWindows()) }
                runCatching { writeReport() }
            }
            runCatching { closeFixture() }
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", report.toString()) })
        }
    }

    private fun createWithoutDateAndSwitchDynamicPresets(): String {
        click("新建订单")
        await("New form/title missing") { findText("新增订单") != null && findNode { it.isEditable && it.isVisibleToUser } != null }
        setText(checkNotNull(findNode { it.isEditable && it.isVisibleToUser }), newTitle)
        hideKeyboard()
        click("重复")
        assertNoStartDateGate()
        click("每天")
        assertSeriesScheduleReadOnly()
        screenshot("repeat-defaults-01-daily-without-start-picker")
        saveEditor()
        val master = tasks().single()
        val createdDate = master.creationDate()
        check(createdDate == today) { "Test crossed local midnight; rerun for a single-day creation assertion" }
        check(master.scheduleDate == createdDate && master.startMinute == null && master.endMinute == null && master.allDay)
        check(master.repeatRule == RepeatRule(RepeatUnit.DAY))
        for (unit in listOf(RepeatUnit.WEEK, RepeatUnit.MONTH, RepeatUnit.YEAR)) {
            closeFixture(); openFixture()
            click(newTitle); editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16))
            assertSeriesScheduleReadOnly()
            click("重复")
            assertNoStartDateGate()
            val label = presetLabel(unit, createdDate)
            click(label)
            screenshot("repeat-defaults-02-${unit.name.lowercase()}-anchored-label")
            saveEditor()
            val current = task(master.id)
            check(current.repeatRule == RepeatRule(unit)) { "$label preset was not saved from the actual form" }
            check(current.scheduleDate == createdDate && current.startMinute == null && current.endMinute == null && current.allDay)
            check(current.createdAt == master.createdAt)
        }
        report.appendLine("PASS: new order selected Daily directly without choosing a start date; its creation date became an all-day anchor. Weekly/Monthly/Yearly buttons displayed the actual weekday/day/month-day, saved and reopened with the same anchor; series date/time controls were absent")
        return master.id
    }

    private fun verifyCustomValidationAndUntil(id: String) {
        editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16))
        click("重复"); click("自定义")
        setInput("重复间隔数值", "0")
        assertSaveDisabled("Zero interval unexpectedly enabled Save")
        setInput("重复间隔数值", "2")
        hideKeyboard(); click("周")
        click("指定日期")
        ensureNode("重复结束日期") { description("重复结束日期", false) }
        tapSettled("重复结束日期") { description("重复结束日期")?.let(::clickableOwner) }
        await("Native Until picker missing") { findNode { it.className?.toString()?.contains("DatePicker") == true } != null }
        clickNativePositive()
        screenshot("repeat-defaults-03-until-date")
        saveEditor()
        check(task(id).repeatRule == RepeatRule(RepeatUnit.WEEK, interval = 2, untilDate = today))
        closeFixture(); openFixture()
        click(newTitle); editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16)); click("重复")
        ensureNode("重复结束日期") { description("重复结束日期", false) }
        check(findText(today.toString(), false) != null)
        click("重复次数")
        setInput("重复次数数值", "0")
        assertSaveDisabled("Zero count unexpectedly enabled Save")
        setInput("重复次数数值", "3")
        hideKeyboard()
        assertSeriesScheduleReadOnly()
        screenshot("repeat-defaults-04-custom-fortnight-count")
        saveEditor()
        val expected = RepeatRule(RepeatUnit.WEEK, interval = 2, count = 3)
        check(task(id).repeatRule == expected && task(id).scheduleDate == today)
        closeFixture(); openFixture()
        click(newTitle); editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16)); click("重复")
        ensureNode("重复间隔数值") { description("重复间隔数值", false) }
        check(input("重复间隔数值").text?.toString() == "2")
        check(input("重复次数数值").text?.toString() == "3")
        saveEditor()
        report.appendLine("PASS: Custom interval 0 and count 0 disabled Save; every 2 weeks with an inclusive native Until date saved/reopened, then count 3 saved/reopened without any start-date interaction or anchor change")
    }

    private fun verifyUnscheduledDraftRestoration() {
        closeFixture(); fixtureRun = run + 1; openFixture()
        val title = "取消重复后仍未安排的随手记"
        click("新建订单")
        await("New quick-note title missing") { findNode { it.isEditable && it.isVisibleToUser } != null }
        setText(checkNotNull(findNode { it.isEditable && it.isVisibleToUser }), title)
        hideKeyboard(); click("重复"); click("每天")
        assertSeriesScheduleReadOnly()
        click("不重复")
        ensureNode("Restored ordinary start-date control") { description("开始日期", false) }
        saveEditor()
        val note = tasks().single()
        check(note.title == title && note.repeatRule == null && note.scheduleDate == null &&
            note.startMinute == null && note.endMinute == null && note.scheduleEndDate == null)
        check(!note.isScheduled)
        val saved = tasks()
        closeFixture(); openFixture()
        check(tasks() == saved)
        report.appendLine("PASS: selecting Repeat then Not repeating in a new unscheduled note restored the original unscheduled draft; saving/reopening did not silently add today's calendar date")
    }

    private fun verifyExistingCreationDateAndExplicitSchedule() {
        closeFixture(); fixtureRun = run + 2; openFixture()
        val creationDate = today.minusDays(9)
        val createdAt = creationDate.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val oldNote = ToastTask(id = "defaults-old-unscheduled", title = "过去创建但未安排的订单", createdAt = createdAt)
        val arranged = ToastTask(id = "defaults-explicit-arrangement", title = "已有明确日历安排的订单", createdAt = createdAt,
            scheduleDate = today.plusDays(2), startMinute = 9 * 60, endMinute = 10 * 60,
            scheduleEndDate = today.plusDays(3), allDay = false)
        runBlocking {
            checkNotNull(fixture).repository.save(oldNote).getOrThrow()
            checkNotNull(fixture).repository.save(arranged).getOrThrow()
        }
        closeFixture(); openFixture()
        click(oldNote.title); editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16)); click("重复")
        click(presetLabel(RepeatUnit.WEEK, creationDate)); saveEditor()
        check(task(oldNote.id).scheduleDate == creationDate && task(oldNote.id).createdAt == createdAt)
        editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16)); click("重复"); click("不重复"); saveEditor()
        check(task(oldNote.id).repeatRule == null && task(oldNote.id).scheduleDate == creationDate) {
            "A persisted converted order must retain its already saved calendar arrangement when repetition stops"
        }
        backToBoard()
        click(arranged.title); editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16)); click("重复")
        click("每天"); assertSeriesScheduleReadOnly(); click("不重复"); saveEditor()
        check(task(arranged.id) == arranged) { "Temporarily choosing repetition rewrote an explicit calendar date/span" }
        report.appendLine("PASS: converting a previously unscheduled order used its original creation date; stopping a saved series retained its saved arrangement. Temporarily selecting then clearing Repeat on an explicitly scheduled cross-day order preserved every original field")
    }

    private fun verifyLegacyAnchorAndIndividualSchedule() {
        closeFixture(); fixtureRun = run + 3; openFixture()
        val anchor = today.minusDays(8)
        val source = ToastTask(id = "legacy-repeat-anchor", title = "旧版有时间跨度的重复系列",
            scheduleDate = anchor, startMinute = 9 * 60, endMinute = 10 * 60,
            scheduleEndDate = anchor.plusDays(1), allDay = false,
            repeatRule = RepeatRule(RepeatUnit.WEEK, interval = 2, count = 6),
            createdAt = today.minusDays(30).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
        val exceptionId = occurrenceId(source.id, anchor)
        runBlocking {
            val repository = checkNotNull(fixture).repository
            repository.save(source).getOrThrow()
            val first = checkNotNull(resolveOccurrence(tasks(), exceptionId))
            repository.saveOccurrence(first.copy(title = "旧版保留的已完成例外", status = TaskStatus.DONE,
                scheduleDate = anchor.plusDays(1), scheduleEndDate = null, startMinute = 10 * 60, endMinute = 11 * 60)).getOrThrow()
        }
        val exception = task(exceptionId)
        closeFixture(); openFixture()
        click(source.title); editScope(targetContext.getString(R.string.loc_main_activity_bd50bd16))
        assertSeriesScheduleReadOnly()
        val titleInput = ensureNode("Legacy series title") {
            findNode { it.isEditable && it.text?.toString() == source.title }
        }
        setText(titleInput, "旧系列修改标题但保留锚点")
        hideKeyboard(); click("重复")
        for (unit in listOf(RepeatUnit.WEEK, RepeatUnit.MONTH, RepeatUnit.YEAR)) {
            ensureNode("Legacy ${unit.name} label") { findText(presetLabel(unit, anchor), false) }
        }
        screenshot("repeat-defaults-05-legacy-anchor-read-only")
        saveEditor()
        val expectedSource = source.copy(title = "旧系列修改标题但保留锚点")
        check(task(source.id) == expectedSource) { "Editing old series title changed its anchor/rule/span/history metadata" }
        check(task(exceptionId) == exception) { "Old exception was changed by editing the series" }
        backToBoard(); click("日历")
        openCalendarOccurrence(exceptionId, checkNotNull(exception.scheduleDate))
        editScope(targetContext.getString(R.string.loc_main_activity_7fcaf11b))
        ensureNode("Single exception keeps start-date control") { description("开始日期", false) }
        val movedDate = today.plusDays(3)
        chooseDate(movedDate)
        chooseDate(movedDate, field = "结束日期")
        saveEditor()
        val moved = task(exceptionId)
        check(moved.scheduleDate == movedDate && moved.repeatSeriesId == source.id && moved.repeatOccurrenceDate == anchor)
        check(moved.status == TaskStatus.DONE && moved.title == exception.title)
        check(task(source.id) == expectedSource)
        screenshot("repeat-defaults-06-only-one-occurrence-moved")
        val saved = tasks()
        closeFixture(); openFixture()
        check(tasks() == saved) { "Legacy anchor and moved exception did not survive reopen" }
        click("日历"); openCalendarOccurrence(exceptionId, movedDate); editScope(targetContext.getString(R.string.loc_main_activity_7fcaf11b))
        chooseDate(checkNotNull(exception.scheduleDate), direction = -1)
        chooseDate(checkNotNull(exception.scheduleDate), direction = -1, field = "结束日期")
        saveEditor()
        check(task(exceptionId) == exception) { "Restoring the single exception date changed its original history fields" }
        check(task(source.id) == expectedSource)
        report.appendLine("PASS: an existing timed cross-day series kept its original anchor, repeat rule and saved exception while its title changed; frequency labels used the original anchor. A single completed occurrence retained optional date controls, moved independently, survived reopen and restored its original date without changing the source or history")
    }

    private fun assertNoStartDateGate() {
        check(findText("设置开始日期", false) == null) { "Repeat options still require a start-date action" }
        check(findText("选择开始日期，之后的订单会按相同时间重复。", false) == null)
    }

    private fun assertSeriesScheduleReadOnly() {
        idle(250)
        for (label in listOf("开始日期", "开始时间", "清除开始日期", "清除开始时间", "设置结束日期与时间", "结束日期", "结束时间")) {
            check(description(label, false) == null) { "Repeating series still exposes editable schedule control: $label" }
        }
        assertNoStartDateGate()
    }

    private fun ToastTask.creationDate(): LocalDate = java.time.Instant.ofEpochMilli(createdAt)
        .atZone(ZoneId.systemDefault()).toLocalDate()

    private fun presetLabel(unit: RepeatUnit, anchor: LocalDate): String = when (unit) {
        RepeatUnit.DAY -> "每天"
        RepeatUnit.WEEK -> "每周${listOf("一", "二", "三", "四", "五", "六", "日")[anchor.dayOfWeek.value - 1]}"
        RepeatUnit.MONTH -> "每月${anchor.dayOfMonth}日"
        RepeatUnit.YEAR -> "每年${anchor.monthValue}月${anchor.dayOfMonth}日"
    }
}
