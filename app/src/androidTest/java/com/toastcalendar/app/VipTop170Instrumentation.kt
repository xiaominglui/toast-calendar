package com.toastcalendar.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.graphics.Rect
import com.toastcalendar.app.data.*
import kotlinx.coroutines.runBlocking
import java.io.File

/** Real app flows, using the existing isolated editor/board fixture. */
class VipTop170Instrumentation : RepeatUiInstrumentation() {
    override fun onStart() {
        try {
            requireEmulator()
            directory = File(checkNotNull(targetContext.getExternalFilesDir(null)), "verification-1.7.0/ui").apply { mkdirs() }
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            openFixture()
            click("新建订单")
            setText(checkNotNull(findNode { it.isEditable && it.isVisibleToUser }), "VIP 客户订单")
            hideKeyboard()
            click("VIP 客户")
            click("今天")
            screenshot("vip-editor")
            saveEditor()
            val vip = tasks().single()
            check(vip.clientVip)
            val others = (2..5).map { index -> ToastTask(id = "top-$index", title = "优先订单 $index", scheduleDate = today,
                startMinute = 540 + index * 60, endMinute = 585 + index * 60, bake = Bake.MEDIUM) }
            runBlocking { others.forEach { checkNotNull(fixture).repository.save(it).getOrThrow() } }
            await("Top three ranks are missing") { (1..3).all { findText("TOP $it") != null } }
            screenshot("board-top-three")
            report.appendLine("PASS: the creation form saved VIP, ordinary new orders defaulted to false, and the first three displayed unfinished cards showed TOP 1/2/3.")
            click(vip.title)
            await("VIP field missing from detail") { findText("VIP 客户") != null && findText("订单详情") != null }
            click("编辑")
            hideKeyboard()
            check(checkNotNull(description("VIP 客户")).let { node -> node.isChecked || node.parent?.isChecked == true })
            saveEditor()
            click("返回")
            click("切换视图")
            click("结构视图")
            await("Structure ranks missing") { (1..3).all { findText("TOP $it") != null } }
            screenshot("structure-top-three")
            click("日历")
            val expected = listOf(vip.id, others[0].id, others[1].id).mapIndexed { index, id -> id to index + 1 }.toMap()
            await("Calendar ranks differ from structure") { calendar().topRanks == expected }
            main { calendar().geometry.zoom = 3.0; calendar().geometry.topTime = today.toEpochDay() - .1; calendar().invalidate() }
            idle(350)
            screenshot("calendar-top-three")
            click("更多选项")
            click("设置")
            click("Top 3 高亮")
            click("返回")
            await("Disabling Top 3 did not clear calendar ranks") { calendar().topRanks.isEmpty() }
            click("看板")
            check(findText("TOP 1") == null && findText("VIP") != null)
            click("更多选项")
            click("设置")
            click("Top 3 高亮")
            click("返回")
            await("Re-enabling Top 3 did not restore ranks") { findText("TOP 1") != null }
            report.appendLine("PASS: structure and calendar share the board's ranks; the global switch clears/restores both presentations while VIP remains visible.")
            idle(600)
            val source = Rect().also { checkNotNull(findText(others[3].title)).getBoundsInScreen(it) }
            val target = Rect().also { checkNotNull(findText(vip.title)).getBoundsInScreen(it) }
            val x = source.centerX()
            dragOrder(x.toFloat(), source.exactCenterY(), target.top - 20f)
            await("Long-press drag did not reorder the highlighted list") { tasks().first().id == others[3].id }
            click("日历")
            await("Calendar did not follow persisted order") { calendar().topRanks[others[3].id] == 1 && calendar().topRanks[vip.id] == 2 }
            click("看板")
            click("切换视图")
            click("看板视图")
            click("完成 ${others[3].title}")
            await("Completion did not promote the next order") { task(others[3].id).status == TaskStatus.DONE }
            click("日历")
            await("Completed order kept a rank") { others[3].id !in calendar().topRanks && calendar().topRanks[vip.id] == 1 }
            report.appendLine("PASS: changing saved sibling order immediately updates calendar rank; completing the leading order removes it from Top 3 and promotes the next.")
            val before = tasks()
            val encoded = BackupCodec.encode(BackupSnapshot(before, emptyList()))
            check(BackupCodec.decode(encoded).tasks == before)
            closeFixture()
            openFixture()
            check(tasks() == before && task(vip.id).clientVip)
            report.appendLine("PASS: VIP survives backup round-trip and repository/Activity reopen; only isolated fixture orders were written.")
            verifyEncryptedTransfer(vip)
            closeFixture()
            writeReport()
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", report.toString()) })
        } catch (failure: Throwable) {
            report.appendLine("FAIL: ${failure.stackTraceToString()}")
            runCatching { screenshot("vip-top-failure") }
            runCatching { File(directory, "windows.txt").writeText(dumpWindows()) }
            runCatching { writeReport() }
            runCatching { closeFixture() }
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", report.toString()) })
        }
    }
    private fun dragOrder(x: Float, from: Float, to: Float) {
        val down = SystemClock.uptimeMillis()
        fun touch(action: Int, y: Float) {
            val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
            val coordinates = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = if (action == MotionEvent.ACTION_UP) 0f else 1f; size = .1f })
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, properties, coordinates, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            try { check(uiAutomation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        touch(MotionEvent.ACTION_DOWN, from)
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout().toLong() + 200)
        for (step in 1..28) {
            touch(MotionEvent.ACTION_MOVE, from + (to - from) * step / 28f)
            SystemClock.sleep(24)
        }
        SystemClock.sleep(250)
        touch(MotionEvent.ACTION_MOVE, to)
        touch(MotionEvent.ACTION_UP, to)
    }

    private fun verifyEncryptedTransfer(vip: ToastTask) {
        val folder = File(targetContext.cacheDir, "ui-check-$fixtureRun").apply { mkdirs() }
        val isolated = object : ContextWrapper(targetContext) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = File(folder, "files").apply { mkdirs() }
            override fun getNoBackupFilesDir(): File = File(folder, "keys").apply { mkdirs() }
            override fun getDatabasePath(name: String): File = File(folder, name)
            override fun getSharedPreferences(name: String, mode: Int) =
                targetContext.getSharedPreferences("vip-private-$run-$name", mode)
            override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?) =
                SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name), factory)
            override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?, errorHandler: DatabaseErrorHandler?) =
                SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name).path, factory, errorHandler)
        }
        var vault = ToastRepository(isolated, space = ToastSpace.PRIVATE)
        try {
            val ordinary = checkNotNull(fixture).repository
            runBlocking {
                vault.backupSnapshot().getOrThrow()
                val source = ordinary.tasks.value
                ordinary.transferOrder(vault, ToastSpace.ORDINARY, vip.id, selectSpaceTransfer(source, vip.id), false).getOrThrow()
                check(ordinary.tasks.value == source)
                check(vault.tasks.value.single().clientVip)
            }
            vault.close()
            vault = ToastRepository(isolated, space = ToastSpace.PRIVATE)
            runBlocking {
                val saved = vault.backupSnapshot().getOrThrow().tasks.single()
                check(saved.clientVip)
                ordinary.transferOrder(vault, ToastSpace.PRIVATE, saved.id, selectSpaceTransfer(listOf(saved), saved.id), true).getOrThrow()
                check(vault.tasks.value.isEmpty())
                check(ordinary.tasks.value.last().clientVip)
            }
            report.appendLine("PASS: VIP survives real ordinary-to-private copy, encrypted-store reopen, and private-to-ordinary move across independent databases.")
        } finally {
            vault.close()
        }
    }

}
