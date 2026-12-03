package com.toastcalendar.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import com.toastcalendar.app.data.ToastTask
import kotlinx.coroutines.runBlocking
import java.io.File

class SaveRank172Instrumentation : RepeatUiInstrumentation() {
    override fun onStart() {
        try {
            requireEmulator()
            directory = File(checkNotNull(targetContext.getExternalFilesDir(null)), "verification-1.7.2").apply { mkdirs() }
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            openFixture()
            click("新建订单")
            setText(checkNotNull(findNode { it.isEditable && it.isVisibleToUser }), "第一张主订单")
            hideKeyboard()
            click("今天")
            click("加入收件箱")
            await("Save confirmation did not appear") { findText("订单已保存") != null }
            val firstSeen = SystemClock.uptimeMillis()
            screenshot("save-confirmation")
            await("Save confirmation did not disappear") { findText("订单已保存") == null }
            val observedMillis = SystemClock.uptimeMillis() - firstSeen
            check(observedMillis < 1600) { "Save confirmation remained visible for at least ${observedMillis} ms" }
            val mainOrder = tasks().single()
            report.appendLine("PASS: saving persisted the order and showed a short notice, gone ${observedMillis} ms after first observation.")
            val other = ToastTask(id = "root-b", title = "第二张主订单", scheduleDate = today)
            val first = ToastTask(id = "child-a", title = "第一组 · 子订单", parentId = mainOrder.id, scheduleDate = today)
            val second = ToastTask(id = "child-b", title = "第二组 · 子订单", parentId = other.id, scheduleDate = today)
            runBlocking {
                for (order in listOf(other, first, second)) checkNotNull(fixture).repository.save(order).getOrThrow()
            }
            click("切换视图")
            click("结构视图")
            await("Main and child ranks were not rendered separately") {
                findText("TOP 1") != null && findText("TOP 2") != null &&
                    findNodes { it.isVisibleToUser && it.text?.toString() == "子 TOP 1" }.size == 2
            }
            screenshot("structure-ranks")
            click("日历")
            await("Calendar did not receive both independent groups") {
                calendar().topRanks == mapOf(mainOrder.id to 1, other.id to 2, first.id to 1, second.id to 1)
            }
            report.appendLine("PASS: both child groups start at one, main ranks remain one and two, and Calendar uses the same ranks.")
            closeFixture()
            writeReport()
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", report.toString()) })
        } catch (failure: Throwable) {
            report.appendLine("FAIL: ${failure.stackTraceToString()}")
            runCatching { screenshot("failure") }
            runCatching { writeReport() }
            runCatching { closeFixture() }
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", report.toString()) })
        }
    }
}
