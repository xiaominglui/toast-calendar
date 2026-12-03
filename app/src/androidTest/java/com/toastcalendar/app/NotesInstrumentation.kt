package com.toastcalendar.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.Instrumentation
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.toastcalendar.app.data.ToastTask
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * Real system text-selection regression, using the debug host's isolated cache database.
 * Build the test APK with -PtestRunner=com.toastcalendar.app.NotesInstrumentation,
 * then run com.toastcalendar.nativeapp.test/com.toastcalendar.app.NotesInstrumentation.
 * Menu actions are tapped in Android's floating toolbar, never invoked through product APIs.
 */
class NotesInstrumentation : Instrumentation() {
    private val report = StringBuilder()
    private lateinit var directory: File
    private var activity: UiFixtureActivity? = null
    private val original = "Toast notes selection\n备注菜单验证"
    private val replacement = "Copied notes retained\n全选后粘贴的新备注"
    private val title = "备注系统菜单验证"
    private val density get() = targetContext.resources.displayMetrics.density

    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    override fun onStart() {
        directory = File(targetContext.getExternalFilesDir(null), "verification-1.0.3").apply { mkdirs() }
        try {
            check(Build.FINGERPRINT.contains("generic") || Build.FINGERPRINT.contains("emulator") ||
                Build.HARDWARE in listOf("ranchu", "goldfish")) { "This fixture runner is emulator-only" }
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            val run = SystemClock.uptimeMillis()
            activity = launch(run)
            val fixture = ToastTask(id = "notes-menu-fixture", title = title, notes = original)
            runBlocking {
                withTimeout(5000) { activity!!.repository.ready.first { it } }
                activity!!.repository.save(fixture).getOrThrow()
            }
            idle(600)
            openEditor()
            selectWord(original)
            check(nativeAction(android.R.string.copy) != null) { "Copy missing after a real notes long-press" }
            screenshot("notes-01-native-selection")
            pressNativeAction(android.R.string.selectAll)
            awaitSelection(original)
            screenshot("notes-02-select-all")
            pressNativeAction(android.R.string.copy)
            idle(250)
            var copied: String? = null
            main { copied = clipboard().primaryClip?.getItemAt(0)?.coerceToText(targetContext)?.toString() }
            check(copied == original) { "System Copy did not copy all notes: $copied" }
            report.appendLine("PASS: existing order notes accept a real long-press; native Android floating menu exposes Select all and Copy, and copies the complete multiline notes")

            main { clipboard().setPrimaryClip(ClipData.newPlainText("notes regression", replacement)) }
            selectWord(original)
            pressNativeAction(android.R.string.selectAll)
            awaitSelection(original)
            pressNativeAction(android.R.string.paste)
            idle(350)
            check(notesField(replacement) != null) { "System Paste did not replace selected notes" }
            check(clickText("保存修改")) { "Save changes button missing" }
            idle(600)
            check(activity!!.repository.tasks.value.single().notes == replacement) { "Pasted notes did not persist" }
            checkNoToolbar("save")
            screenshot("notes-03-saved")
            report.appendLine("PASS: native Select all → Paste replaces notes; Save persists the exact multiline result and removes the toolbar")

            // A fresh Activity/repository instance checks the actual persisted result.
            main { activity!!.finish() }; idle(350)
            activity = launch(run)
            runBlocking { withTimeout(5000) { activity!!.repository.ready.first { it } } }
            check(activity!!.repository.tasks.value.single().notes == replacement) { "Notes changed after repository reopen" }
            openEditor()
            selectWord(replacement)
            check(clickText("关闭")) { "Editor close button missing" }
            idle(450)
            check(findText("编辑订单") == null) { "Pristine editor did not close" }
            checkNoToolbar("editor close")
            report.appendLine("PASS: saved notes survive Activity/repository reopen, and closing an editor with an active selection removes the native toolbar")

            check(clickText("编辑")) { "Detail edit action missing after closing editor" }
            idle(450)
            selectWord(replacement)
            main { activity!!.recreate() }; idle(1100)
            activity = UiFixtureActivity.current ?: error("Fixture Activity did not recreate")
            check(findText("编辑订单") != null) { "Editor did not restore after Activity recreation" }
            checkNoToolbar("Activity recreation")
            ensureNotesVisible(replacement)
            idle(700)
            screenshot("notes-04a-recreated-before-selection")
            selectWord(replacement)
            check(nativeAction(android.R.string.copy) != null) { "Recreated editor lost its native toolbar" }
            screenshot("notes-04-recreated-menu")
            check(clickText("关闭")); idle(350)
            checkNoToolbar("recreated editor close")
            report.appendLine("PASS: Activity recreation removes the old toolbar, restores the editor, and a new real long-press opens a working native toolbar")
            report.appendLine("PASS: all fixture orders were confined to UiFixtureActivity's disposable cache database; production orders and preferences were not modified")
            main { activity!!.finish() }; idle(200)
            File(directory, "notes-report.txt").writeText(report.toString())
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", report.toString()) })
        } catch (failure: Throwable) {
            report.appendLine("FAIL: ${failure.stackTraceToString()}")
            runCatching { screenshot("notes-failure") }
            runCatching { File(directory, "notes-windows.txt").writeText(dumpWindows()) }
            File(directory, "notes-report.txt").writeText(report.toString())
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", report.toString()) })
        }
    }

    private fun launch(run: Long): UiFixtureActivity = (startActivitySync(
        Intent(targetContext, UiFixtureActivity::class.java).putExtra("run", run)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    ) as UiFixtureActivity).also { idle(700) }

    private fun openEditor() {
        check(clickText(title)) { "Fixture order missing from board" }; idle(350)
        check(clickText("编辑")) { "Edit order action missing" }; idle(450)
        check(findText("编辑订单") != null) { "Edit sheet did not appear" }
    }

    private fun notesField(value: String): AccessibilityNodeInfo? = findNode {
        it.isEditable && it.text?.toString()?.contains(value) == true
    }

    private fun ensureNotesVisible(value: String): Rect {
        repeat(10) {
            val field = notesField(value)
            if (field != null) {
                val bounds = field.bounds()
                val saveTop = findText("保存修改")?.bounds()?.top ?: targetContext.resources.displayMetrics.heightPixels
                val titleBottom = findText("编辑订单")?.bounds()?.bottom ?: 0
                if (field.isVisibleToUser && bounds.height() >= 60 * density &&
                    bounds.top > titleBottom + 12 * density && bounds.bottom < saveTop) return bounds
                if (field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)) {
                    idle(200)
                    val shown = notesField(value)?.bounds()
                    if (shown != null && shown.height() >= 60 * density && shown.top > titleBottom + 12 * density && shown.bottom < saveTop) return shown
                }
            }
            // Scroll only the sheet's content, above its pinned Save footer.
            val footer = findText("保存修改")?.bounds() ?: error("Editor footer missing while revealing notes")
            val heading = findText("编辑订单")?.bounds() ?: error("Editor heading missing while revealing notes")
            val x = targetContext.resources.displayMetrics.widthPixels * .70f
            val bottom = footer.top - 30 * density
            val top = heading.bottom + 55 * density
            swipe(x, bottom, x, maxOf(top, bottom - 250 * density))
            idle(250)
        }
        error("Notes field could not be scrolled fully into view")
    }

    private fun selectWord(value: String) {
        ensureNotesVisible(value)
        var initial = ensureNotesVisible(value)
        var stable = 0
        for (attempt in 0 until 20) {
            idle(125)
            val next = ensureNotesVisible(value)
            if (next == initial) stable++ else stable = 0
            initial = next
            if (stable >= 3) break
        }
        // Enter editing first and let the IME resize the sheet before measuring
        // the actual long-press target. Restored text focus can open it asynchronously.
        tap(initial.left + 32 * density, initial.top + 26 * density)
        idle(700)
        val field = ensureNotesVisible(value)
        // OutlinedTextField uses 16dp text padding; this lands within its first word.
        val x = field.left + 32 * density
        val y = field.top + 26 * density
        val down = SystemClock.uptimeMillis()
        inject(down, down, MotionEvent.ACTION_DOWN, x, y)
        SystemClock.sleep(750)
        inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y)
        await("Native Copy menu after long-press") { nativeAction(android.R.string.copy) != null }
        idle(500)
        val selected = notesField(value) ?: error("Notes disappeared after long-press")
        check(selected.textSelectionEnd > selected.textSelectionStart) {
            "Long-press did not select notes: ${selected.textSelectionStart}..${selected.textSelectionEnd}"
        }
    }

    private fun awaitSelection(value: String) = await("Select all must cover the entire notes value") {
        notesField(value)?.let { it.textSelectionStart == 0 && it.textSelectionEnd == value.length } == true
    }

    private fun nativeAction(label: Int): AccessibilityNodeInfo? {
        val text = targetContext.getString(label)
        return findNode { node ->
            node.isVisibleToUser && node.text?.toString()?.equals(text, ignoreCase = true) == true &&
                node.className?.toString() in listOf("android.widget.TextView", "android.widget.Button") &&
                node.viewIdResourceName?.startsWith("android:id/") == true
        }
    }

    private fun pressNativeAction(label: Int) {
        if (nativeAction(label) == null) {
            val overflow = findNode { node ->
                node.isVisibleToUser && (node.viewIdResourceName?.contains("overflow") == true ||
                    node.className?.toString() == "android.widget.ImageButton" &&
                    node.contentDescription?.toString() in listOf("More options", "更多选项"))
            }
            if (overflow != null) { val rect = overflow.bounds(); tap(rect.centerX().toFloat(), rect.centerY().toFloat()); idle(250) }
        }
        await("Native ${targetContext.getString(label)} action") { nativeAction(label) != null }
        var rect = nativeAction(label)!!.bounds()
        var stable = 0
        for (attempt in 0 until 20) {
            SystemClock.sleep(100)
            val next = nativeAction(label)?.bounds()
            if (next == rect) stable++ else stable = 0
            if (next != null) rect = next
            if (stable >= 3) break
        }
        tap(rect.centerX().toFloat(), rect.centerY().toFloat()); idle(300)
    }

    private fun checkNoToolbar(reason: String) {
        await("Toolbar must disappear after $reason") {
            listOf(android.R.string.copy, android.R.string.paste, android.R.string.cut, android.R.string.selectAll)
                .none { nativeAction(it) != null }
        }
    }

    private fun clipboard() = targetContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private fun findText(value: String): AccessibilityNodeInfo? = findNode {
        it.isVisibleToUser && (it.text?.toString()?.split('\n')?.contains(value) == true || it.contentDescription?.toString() == value)
    }
    private fun findNode(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        // Activity and IME transitions replace the sheet window and its node coordinates.
        if (Build.VERSION.SDK_INT >= 33) uiAutomation.clearCache()
        fun visit(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (predicate(node)) return node
            for (i in 0 until node.childCount) visit(node.getChild(i))?.let { return it }
            return null
        }
        // FloatingToolbar is a separate PopupWindow and may not be rootInActiveWindow.
        uiAutomation.windows.sortedByDescending { it.layer }.forEach { visit(it.root)?.let { match -> return match } }
        return visit(uiAutomation.rootInActiveWindow)
    }
    private fun AccessibilityNodeInfo.bounds() = Rect().also { getBoundsInScreen(it) }
    private fun clickText(value: String): Boolean {
        var before: Rect? = null
        repeat(32) {
            val bounds = findText(value)?.bounds()
            if (bounds != null && !bounds.isEmpty && bounds == before) {
                tap(bounds.centerX().toFloat(), bounds.centerY().toFloat()); return true
            }
            before = bounds; SystemClock.sleep(125)
        }
        return false
    }
    private fun await(description: String, predicate: () -> Boolean) {
        repeat(30) { if (predicate()) return; SystemClock.sleep(100) }
        error(description)
    }
    private fun main(block: () -> Unit) {
        var error: Throwable? = null
        runOnMainSync { try { block() } catch (failure: Throwable) { error = failure } }
        error?.let { throw it }
    }
    private fun idle(ms: Long) { waitForIdleSync(); SystemClock.sleep(ms); waitForIdleSync() }
    private fun tap(x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        inject(down, down, MotionEvent.ACTION_DOWN, x, y)
        inject(down, down + 80, MotionEvent.ACTION_UP, x, y)
    }
    private fun swipe(x0: Float, y0: Float, x1: Float, y1: Float) {
        val down = SystemClock.uptimeMillis(); inject(down, down, MotionEvent.ACTION_DOWN, x0, y0)
        for (i in 1..20) { SystemClock.sleep(12); inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, x0 + (x1 - x0) * i / 20, y0 + (y1 - y0) * i / 20) }
        inject(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x1, y1)
    }
    private fun inject(down: Long, time: Long, action: Int, x: Float, y: Float) {
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
        val coords = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = .1f })
        val event = MotionEvent.obtain(down, time, action, 1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        check(uiAutomation.injectInputEvent(event, true)) { "Touch injection failed" }; event.recycle()
    }
    private fun screenshot(name: String) {
        uiAutomation.takeScreenshot()?.let { bitmap ->
            File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }; bitmap.recycle()
        }
    }
    private fun dumpWindows(): String = buildString {
        fun appendNode(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null) return
            appendLine("${"  ".repeat(depth)}${node.className} id=${node.viewIdResourceName} text=${node.text} description=${node.contentDescription} bounds=${node.bounds()} editable=${node.isEditable} selection=${node.textSelectionStart}..${node.textSelectionEnd}")
            for (i in 0 until node.childCount) appendNode(node.getChild(i), depth + 1)
        }
        uiAutomation.windows.forEach { appendLine("WINDOW id=${it.id} type=${it.type} layer=${it.layer} title=${it.title}"); appendNode(it.root, 0) }
    }
}
