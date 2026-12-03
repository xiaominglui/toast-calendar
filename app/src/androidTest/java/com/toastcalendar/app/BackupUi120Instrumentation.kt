package com.toastcalendar.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.content.ContentValues
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.toastcalendar.app.data.*
import java.io.File
import kotlinx.coroutines.runBlocking

/** Real Android document pickers and product transfer UI; only disposable UiFixture data. */
class BackupUi120Instrumentation : RepeatUiInstrumentation() {
    private val filename = "toast-calendar-transfer-ui-$run.json"
    private val emptyFilename = "toast-calendar-empty-ui-$run.json"

    override fun onStart() {
        try {
            requireEmulator()
            directory = File(checkNotNull(targetContext.getExternalFilesDir(null)), "verification-${BuildConfig.VERSION_NAME}/ui").apply { check(isDirectory || mkdirs()) }
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            openFixture()
            seedOrders()
            val original = snapshot()
            check(original.tasks.size == 2 && original.furnace.size == 1)
            openTransfer()
            cancelSystemPicker(original)
            rejectEmptySystemFile(original)
            exportWithSystemPicker()
            sameData(snapshot(), original, "Export must be read-only")
            val independent = ToastTask(id = "transfer-local-only-$run", title = "导出后仅本机新增的订单", createdAt = 120003)
            runBlocking { checkNotNull(fixture).repository.save(independent).getOrThrow() }
            val beforeReplace = snapshot()
            check(beforeReplace.tasks.size == 3)
            chooseExportedFile()
            verifyPreviewThenCancel(beforeReplace)
            chooseExportedFile()
            click("替换当前数据")
            await("Replace confirmation did not become enabled") { enabledAction("替换并导入") }
            screenshot("backup-ui-05-replace-confirmation")
            click("替换并导入")
            await("Replace did not commit exactly the exported orders") { tasks() == original.tasks && findText("数据迁移") != null }
            sameData(snapshot(), original, "System-file replace")
            await("Recovery action missing after a successful replacement") { findText("恢复上次导入前的数据") != null }
            screenshot("backup-ui-06-replace-succeeded")
            click("恢复上次导入前的数据")
            await("Recovery did not open an explicit replace preview") { findText("确认导入") != null && enabledAction("替换并导入") }
            check(findText("3 条订单记录 · 1 个炉温时段") != null) { "Recovery preview does not describe the pre-import records" }
            screenshot("backup-ui-07-recovery-preview")
            click("替换并导入")
            await("Restoring the pre-import backup did not restore the local-only order") { tasks() == beforeReplace.tasks && findText("数据迁移") != null }
            sameData(snapshot(), beforeReplace, "UI recovery restore")
            screenshot("backup-ui-08-recovered-local-data")
            click("关闭")
            closeFixture(); openFixture()
            sameData(snapshot(), beforeReplace, "Transfer UI round trip after activity/repository reopen")
            report.appendLine("PASS: real CreateDocument saved $filename through Downloads; real OpenDocument selected it; export preserved current data and exported reminders/parent-child/furnace state")
            report.appendLine("PASS: merge preview with no new records disabled confirmation; replace showed the current record count; cancelling preview preserved all data; confirmed replace restored only the exported rows")
            report.appendLine("PASS: recovery action opened an explicit replace preview and restored the local-only order; every field, order and furnace setting survived activity/repository reopen")
            report.appendLine("PASS: cancelling the Android OpenDocument chooser changed no data")
            report.appendLine("PASS: MediaStore published the unique 0-byte Downloads/$emptyFilename; real OpenDocument selected it; the visible empty-file message requested checking the original size and retransferring; no import preview/recovery was created and every isolated record remained unchanged")
            report.appendLine("Scope: writes used only cache/ui-check-$fixtureRun with isolated files/preferences and unique test JSON documents in Downloads; no production database, permission or alarm was touched. Both unique test documents remain in Downloads; no unrelated file was deleted.")
            closeFixture(); writeBackupReport()
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", report.toString()) })
        } catch (failure: Throwable) {
            report.appendLine("FAIL: ${failure.stackTraceToString()}")
            runCatching { screenshot("backup-ui-failure") }
            runCatching { File(directory, "backup-ui-windows.txt").writeText(dumpWindows()) }
            runCatching { writeBackupReport() }
            runCatching { closeFixture() }
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", report.toString()) })
        }
    }

    private fun seedOrders() {
        val parent = ToastTask(id = "transfer-parent-$run", title = "需要迁移的父订单", quantity = 2, bake = Bake.MEDIUM,
            urgency = Urgency.MONTH, guest = Guest.FAMILY, notes = "来自旧设备\n含提醒", deadline = today.plusDays(10),
            alertSettings = AlertSettings(listOf(OrderAlert(minutesBefore = 10)), 1439), createdAt = 120001)
        val child = ToastTask(id = "transfer-child-$run", title = "需要迁移的子订单", parentId = parent.id,
            deadline = today.plusDays(7), alertSettings = AlertSettings(emptyList()), createdAt = 120002)
        runBlocking {
            val repository = checkNotNull(fixture).repository
            repository.save(parent).getOrThrow()
            repository.save(child).getOrThrow()
            repository.saveFurnace(listOf(FurnaceSlot(id = "transfer-furnace-$run", startMinute = 540,
                endMinute = 720, level = FurnaceLevel.HIGH))).getOrThrow()
        }
        idle(300)
    }

    private fun snapshot(): BackupSnapshot = runBlocking { checkNotNull(fixture).repository.backupSnapshot().getOrThrow() }

    private fun sameData(actual: BackupSnapshot, expected: BackupSnapshot, label: String) {
        check(actual.tasks == expected.tasks && actual.furnace == expected.furnace && actual.showFurnace == expected.showFurnace) {
            "$label changed task fields/order, furnace or display preferences"
        }
    }

    private fun openTransfer() {
        click("更多选项"); click("设置")
        click("导出与导入")
        await("Data transfer dialog did not open") { findText("数据迁移") != null && enabledAction("导出备份") }
        screenshot("backup-ui-01-transfer-entry")
    }

    private fun cancelSystemPicker(before: BackupSnapshot) {
        click("导入备份")
        await("Android OpenDocument chooser did not appear") { documentNodes().isNotEmpty() }
        screenshot("backup-ui-02-system-import-chooser")
        repeat(3) {
            if (documentNodes().isNotEmpty()) {
                sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                idle(450)
            }
        }
        await("Cancelling the system chooser did not return to transfer") { findText("数据迁移") != null && documentNodes().isEmpty() }
        sameData(snapshot(), before, "Cancelled system file picker")
    }

    private fun exportWithSystemPicker() {
        click("导出备份")
        await("Android CreateDocument chooser did not appear") { documentNodes().isNotEmpty() }
        downloads()
        await("CreateDocument filename input missing") { documentNodes().any { it.isEditable && it.isVisibleToUser } }
        val editable = documentNodes().filter { it.isEditable && it.isVisibleToUser }
        val nameInput = editable.firstOrNull { it.viewIdResourceName?.endsWith(":id/title") == true || it.viewIdResourceName?.endsWith(":id/edit_filename") == true }
            ?: editable.singleOrNull() ?: error("CreateDocument has ambiguous editable controls; inspect backup-ui-windows.txt")
        setText(nameInput, filename)
        idle(250)
        if (uiAutomation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD && it.root?.isVisibleToUser == true }) {
            sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            idle(500)
        }
        screenshot("backup-ui-03-system-export-filename")
        tapSystemAction("Save document", setOf("SAVE", "Save", "保存"), setOf("button_save"))
        await("Export did not return with a success message") {
            findText("数据迁移") != null && findNode { it.isVisibleToUser && it.text?.toString()?.startsWith("备份已导出") == true } != null
        }
        screenshot("backup-ui-04-export-succeeded")
    }

    private fun rejectEmptySystemFile(before: BackupSnapshot) {
        check(Build.VERSION.SDK_INT == 36) { "The empty-file DocumentsUI regression is restricted to the API 36 emulator" }
        val resolver = targetContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, emptyFilename)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)) {
            "Cannot create the unique empty-file test document"
        }
        checkNotNull(resolver.openOutputStream(uri, "w")).use { it.flush() }
        check(resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1) {
            "Cannot publish the unique empty-file test document"
        }
        checkNotNull(resolver.openInputStream(uri)).use { check(it.read() == -1) { "Empty-file fixture unexpectedly contains bytes" } }

        chooseSystemFile(emptyFilename) { emptyFileError() != null }
        await("Empty document did not display the actionable product error") {
            documentNodes().isEmpty() && findText("数据迁移") != null && emptyFileError() != null
        }
        val visibleError = checkNotNull(emptyFileError()).text.toString()
        check(visibleError.contains("检查原设备的备份文件大小并重新传输")) { "Empty-file message does not explain the actual transfer failure" }
        check(findText("确认导入") == null && findText(targetContext.getString(R.string.loc_data_transfer_dialog_1b04e5f5)) == null && actionNode("替换并导入") == null) {
            "Empty document opened an import preview"
        }
        sameData(snapshot(), before, "Rejected 0-byte system document")
        check(runBlocking { checkNotNull(fixture).repository.recoveryBackup().getOrThrow() } == null) {
            "Rejecting an empty document created a recovery backup"
        }
        screenshot("backup-ui-02b-empty-file-rejected")
    }

    private fun emptyFileError(): AccessibilityNodeInfo? = findNode {
        it.isVisibleToUser && it.text?.toString()?.startsWith("备份文件是空的") == true
    }

    private fun chooseExportedFile() {
        chooseSystemFile(filename) { findText("确认导入") != null }
        await("Selected backup file did not produce a validated import preview") { findText("确认导入") != null && findText(targetContext.getString(R.string.loc_data_transfer_dialog_1b04e5f5)) != null }
    }

    private fun chooseSystemFile(name: String, resultReady: () -> Boolean) {
        click("导入备份")
        await("Android OpenDocument chooser did not appear") { documentNodes().isNotEmpty() }
        if (systemText(name) == null) downloads()
        await("The unique test JSON $name is not visible in Downloads") { systemText(name) != null }
        tapSettled("Test JSON document $name") { systemText(name)?.let(::clickableOwner) }
        // Some document providers select a row before exposing an explicit Open action.
        await("Selecting the test document neither returned a product result nor exposed Open") {
            resultReady() || systemAction(setOf("OPEN", "Open", "打开"), setOf("button_open")) != null
        }
        if (!resultReady()) tapSystemAction("Open document", setOf("OPEN", "Open", "打开"), setOf("button_open"))
    }

    private fun verifyPreviewThenCancel(before: BackupSnapshot) {
        await("No-op merge should disable confirmation") { actionNode("确认导入")?.isEnabled == false }
        check(findText("与当前数据没有新增变更，无需重复导入。") != null)
        check(findText("2 条订单记录 · 1 个炉温时段") != null)
        click("替换当前数据")
        await("Replace preview did not report all current records") {
            findText("当前 3 条订单记录与 1 个炉温时段将被替换。") != null && enabledAction("替换并导入")
        }
        screenshot("backup-ui-04b-replace-preview-cancel")
        click("返回")
        await("Returning from preview did not reopen transfer actions") { findText("数据迁移") != null && findText("导入备份") != null }
        sameData(snapshot(), before, "Cancelled replace preview")
        check(runBlocking { checkNotNull(fixture).repository.recoveryBackup().getOrThrow() } == null) { "Preview cancellation wrote a recovery file" }
    }

    private fun actionNode(text: String): AccessibilityNodeInfo? {
        val matches = findNodes { it.text?.toString() == text || it.contentDescription?.toString() == text }
        matches.forEach { node ->
            var current: AccessibilityNodeInfo? = node
            repeat(7) {
                val value = current
                if (value?.className?.toString() == "android.widget.Button") return value
                current = value?.parent
            }
        }
        return matches.map(::clickableOwner).firstOrNull { it.isClickable }
    }

    private fun enabledAction(text: String): Boolean = actionNode(text)?.let { it.isEnabled && it.isVisibleToUser } == true

    private fun documentNodes(): List<AccessibilityNodeInfo> = findNodes { node ->
        node.isVisibleToUser && node.packageName?.toString()?.let { it == "com.android.documentsui" || it == "com.google.android.documentsui" } == true
    }

    private fun systemText(value: String): AccessibilityNodeInfo? = documentNodes().firstOrNull {
        it.text?.toString() == value || it.contentDescription?.toString() == value
    }

    private fun systemAction(texts: Set<String>, ids: Set<String>): AccessibilityNodeInfo? = documentNodes().firstOrNull { node ->
        node.isEnabled && (node.text?.toString() in texts || ids.any { node.viewIdResourceName?.endsWith(":id/$it") == true })
    }?.let(::clickableOwner)

    private fun tapSystemAction(label: String, texts: Set<String>, ids: Set<String>) = tapSettled(label) { systemAction(texts, ids) }

    private fun downloads() {
        val names = setOf("Downloads", "Download", "下载", "下载内容")
        // The provider can restore the previously selected Downloads root itself.
        if (documentNodes().any { it.text?.toString() in names && it.viewIdResourceName?.let { id -> id.endsWith(":id/toolbar_title") || id == "android:id/title" } == true }) {
            return
        }
        val roots = documentNodes().firstOrNull { node ->
            node.contentDescription?.toString() in setOf("Show roots", "显示根目录", "显示根文件夹", "打开导航抽屉", "显示导航抽屉")
        }
        if (roots == null) {
            // An already-open root drawer has a Downloads entry without its toolbar action.
            if (documentNodes().none { it.text?.toString() in names }) error("DocumentsUI root selector missing; inspect backup-ui-windows.txt")
        } else tapSettled("DocumentsUI root selector") {
            documentNodes().firstOrNull { it.contentDescription?.toString() == roots.contentDescription?.toString() }?.let(::clickableOwner)
        }
        await("Downloads root missing from system document picker") { documentNodes().any { it.text?.toString() in names } }
        tapSettled("Downloads document root") {
            val candidates = documentNodes().filter { it.text?.toString() in names }
            val drawerItem = candidates.firstOrNull { node ->
                var parent: AccessibilityNodeInfo? = node
                var rootList = false
                repeat(7) {
                    if (parent?.viewIdResourceName?.let { id -> id.endsWith(":id/roots_list") || id.endsWith(":id/roots_list_frame") } == true) rootList = true
                    parent = parent?.parent
                }
                rootList
            }
            (drawerItem ?: candidates.lastOrNull())?.let(::clickableOwner)
        }
        idle(400)
        File(directory, "backup-ui-documentsui-tree.txt").writeText(dumpWindows())
    }

    private fun writeBackupReport() = File(directory, "backup-ui-report.txt").writeText(report.toString())
}
