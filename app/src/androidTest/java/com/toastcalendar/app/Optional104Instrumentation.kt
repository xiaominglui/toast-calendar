package com.toastcalendar.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.toastcalendar.app.data.Bake
import com.toastcalendar.app.data.Guest
import com.toastcalendar.app.data.TaskStatus
import com.toastcalendar.app.data.ToastTask
import com.toastcalendar.app.data.Urgency
import java.io.File
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * Real product UI and SQLite migration regression in UiFixtureActivity's cache database.
 * Build :app:assembleDebug :app:assembleDebugAndroidTest with
 * -PtestRunner=com.toastcalendar.app.Optional104Instrumentation, then run
 * com.toastcalendar.nativeapp.test/com.toastcalendar.app.Optional104Instrumentation.
 * Production toast-calendar.db is never opened. Legacy SQL is hand-authored schema 1.
 */
class Optional104Instrumentation : Instrumentation() {
    private val report = StringBuilder()
    private lateinit var directory: File
    private var fixture: UiFixtureActivity? = null
    private var run = SystemClock.uptimeMillis()
    private val density get() = targetContext.resources.displayMetrics.density
    private val title = "随手记录 · 只填写名称"
    private val optionNames = listOf("1 片", "2 片", "3 片", "4+", "轻烤", "中烤", "深烤", "今天", "本周", "本月", "今年", "不急")

    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    override fun onStart() {
        try {
            val fingerprint = Build.FINGERPRINT.lowercase(Locale.ROOT)
            check((fingerprint.contains("generic") || fingerprint.contains("emulator") || fingerprint.contains("emu64") || fingerprint.contains("sdk_gphone")) &&
                Build.HARDWARE.lowercase(Locale.ROOT) in setOf("ranchu", "goldfish")) { "Optional 1.0.4 tests are emulator-only" }
            directory = File(checkNotNull(targetContext.getExternalFilesDir(null)), "verification-1.0.4").apply { check(isDirectory || mkdirs()) }
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            openFixture()
            optionalUi()
            closeFixture()
            run += 1
            imeDoneUi()
            closeFixture()
            run += 1
            legacyMigration()
            report.appendLine("PASS: all order mutations were confined to cache/ui-check-<run>/toast-calendar.db; production toast-calendar.db was never opened")
            File(directory, "optional-report.txt").writeText(report.toString())
            closeFixture()
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", report.toString()) })
        } catch (failure: Throwable) {
            report.appendLine("FAIL: ${failure.stackTraceToString()}")
            if (::directory.isInitialized) {
                runCatching { screenshot("optional-failure") }
                runCatching { File(directory, "optional-windows.txt").writeText(dumpWindows()) }
                File(directory, "optional-report.txt").writeText(report.toString())
            }
            runCatching { closeFixture() }
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", report.toString()) })
        }
    }

    private fun optionalUi() {
        click("新建订单")
        await("New editor did not appear") { findText("新增订单") != null }
        awaitTitleAndKeyboard()
        screenshot("optional-00-title-focused")
        report.appendLine("PASS: new order opens with actual title input focus and a visible, settled keyboard; the complete Save button stays above the IME")
        val field = checkNotNull(findNode { it.isEditable })
        check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, title)
        })) { "Actual title field rejected text input" }
        idle(350)
        if (uiAutomation.windows.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }) {
            sendKeyDownUpSync(KeyEvent.KEYCODE_BACK); idle(450)
        }
        check(findText("新增订单") != null) { "Hiding IME unexpectedly dismissed editor" }
        screenshot("optional-01-title-only")
        click("加入收件箱")
        await("Title-only save did not finish") { tasks().singleOrNull()?.title == title && findText("新增订单") == null }
        var saved = tasks().single()
        assertNullOptions(saved)
        assertSqlNulls(saved.id)
        report.appendLine("PASS: entering only a title through the actual UI enables Save and persists SQL NULL for quantity, bake and urgency; no hidden defaults")

        click(title)
        await("Null-attribute detail did not open") { findText("编辑") != null && findNode { it.contentDescription?.toString() == "订单标题" } != null }
        check(findText("未设置，可选") != null || findText("未设置") != null || dumpWindows().contains("未设置")) { "Detail did not describe unset attributes" }
        screenshot("optional-02-null-detail")
        click("编辑")
        assertOptions()
        click("2 片"); click("深烤"); click("本月")
        check(selected("2 片") && selected("深烤") && selected("本月")) { "Selected attributes do not expose selected semantics" }
        screenshot("optional-03-selected")
        click("保存修改")
        await("Three chosen attributes were not saved") { tasks().single().let { it.quantity == 2 && it.bake == Bake.DEEP && it.urgency == Urgency.MONTH } && findText("编辑订单") == null }
        click("编辑")
        check(selected("2 片") && selected("深烤") && selected("本月")) { "Editor did not restore saved selections" }
        click("2 片"); click("深烤"); click("本月")
        check(!selected("2 片") && !selected("深烤") && !selected("本月")) { "Repeating selected choices did not clear selected semantics" }
        screenshot("optional-04-cleared")
        click("保存修改")
        await("Clearing optional attributes was not persisted") { tasks().single().let { it.quantity == null && it.bake == null && it.urgency == null } && findText("编辑订单") == null }
        assertSqlNulls(saved.id)
        report.appendLine("PASS: actual editor selects quantity/deep/month, restores all three on reopen, and tapping each selected choice again persists all three as SQL NULL")

        for ((label, urgency) in listOf("本月" to Urgency.MONTH, "今年" to Urgency.YEAR)) {
            click("编辑"); click(label); click("保存修改")
            await("$label urgency was not saved") { tasks().single().urgency == urgency && findText("编辑订单") == null }
            saved = tasks().single()
            closeFixture(); openFixture()
            check(tasks().single() == saved) { "$label changed across Activity/repository reopen" }
            click(title); click("编辑")
            check(selected(label)) { "$label selection was not restored after a database reopen" }
            screenshot(if (urgency == Urgency.MONTH) "optional-05-month-restored" else "optional-06-year-restored")
            click("关闭")
            await("Pristine editor did not close") { findText("编辑订单") == null }
        }
        report.appendLine("PASS: MONTH and YEAR each save through the UI, survive a complete Activity/repository reopen, and restore their selected editor option")

        click("编辑"); click("今年")
        ensureText("安排到日历")
        await("Calendar scheduling switch missing beside its row label") { scheduleSwitch() != null }
        val scheduleControl = checkNotNull(scheduleSwitch())
        check(!scheduleControl.isChecked) { "Unscheduled order unexpectedly has scheduling enabled" }
        tap(scheduleControl.bounds())
        await("Calendar scheduling switch did not turn on") { scheduleSwitch()?.isChecked == true }
        ensureText("日期")
        ensureText("09:00")
        ensureText("10:00")
        check(findText("日期") != null && findText("09:00") != null && findText("10:00") != null) {
            "Enabled scheduling did not reveal date and both time controls"
        }
        screenshot("optional-07a-null-schedule-form")
        click("保存修改")
        await("Null-attribute schedule did not persist") { tasks().single().isScheduled && findText("编辑订单") == null }
        saved = tasks().single()
        assertNullOptions(saved); assertSqlNulls(saved.id)
        check(saved.status == TaskStatus.IN_PROGRESS && saved.scheduleDate == LocalDate.now() && saved.startMinute != null && saved.endMinute != null)
        screenshot("optional-07-null-scheduled-detail")
        click("返回"); click("日历")
        await("Calendar failed to render optional attributes") { findNode { it.contentDescription?.toString()?.contains("视图。双指捏合") == true } != null }
        idle(600)
        check(tasks().single() == saved) { "Displaying calendar changed optional task data" }
        screenshot("optional-08-null-calendar")
        closeFixture(); openFixture()
        check(tasks().single() == saved) { "Scheduled null fields did not survive database reopen" }
        assertSqlNulls(saved.id)
        report.appendLine("PASS: the actual form manually schedules an order with all three attributes unset; detail and native calendar render it without failure, and all NULLs survive another database reopen")
    }

    private fun scheduleSwitch(): AccessibilityNodeInfo? {
        val label = findText("安排到日历") ?: return null
        val labelBounds = label.bounds()
        // Material Switch is exposed as a checkable View on this Compose version.
        // Attribute options are also checkable, so constrain the target to the right
        // of the actual scheduling label with overlapping vertical row bounds.
        return findNode { node ->
            if (!node.isVisibleToUser || !node.isCheckable) false else {
                val bounds = node.bounds()
                !bounds.isEmpty && bounds.left >= labelBounds.right &&
                    bounds.top < labelBounds.bottom && bounds.bottom > labelBounds.top
            }
        }
    }

    private fun awaitTitleAndKeyboard() {
        var lastGeometry: List<Rect>? = null
        var stableSamples = 0
        await("Title did not focus with a stable keyboard and an unobscured Save button") {
            val input = findNode { it.isEditable && it.isVisibleToUser && it.isFocused }
            val ime = uiAutomation.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            val save = findText("加入收件箱")
            if (input == null || ime == null || save == null) {
                stableSamples = 0
                false
            } else {
                val imeBounds = Rect().also { ime.getBoundsInScreen(it) }
                val buttonBounds = actionBounds(save)
                val geometry = listOf(input.bounds(), imeBounds, buttonBounds)
                val unobscured = !imeBounds.isEmpty && !buttonBounds.isEmpty &&
                    buttonBounds.height() >= (44 * density).toInt() && buttonBounds.bottom <= imeBounds.top &&
                    geometry.first().bottom < buttonBounds.top
                stableSamples = if (unobscured && geometry == lastGeometry) stableSamples + 1 else 0
                lastGeometry = geometry
                stableSamples >= 3
            }
        }
    }

    private fun actionBounds(node: AccessibilityNodeInfo): Rect {
        var current: AccessibilityNodeInfo? = node
        repeat(5) {
            val value = current ?: return@repeat
            if (value.className?.toString() == "android.widget.Button") return value.bounds()
            for (index in 0 until value.childCount) {
                val child = value.getChild(index)
                if (child?.className?.toString() == "android.widget.Button") return child.bounds()
            }
            if (value.isClickable) return value.bounds()
            current = value.parent
        }
        error("Save text has no button container, including its disabled empty-title state")
    }

    private fun imeDoneUi() {
        openFixture()
        val imeTitle = "键盘完成 · 仅标题"
        click("新建订单")
        await("IME test editor did not appear") { findText("新增订单") != null }
        awaitTitleAndKeyboard()
        val field = checkNotNull(findNode { it.isEditable && it.isFocused })
        check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, imeTitle)
        })) { "IME test title input rejected text" }
        idle(300)
        val focused = checkNotNull(findNode { it.isEditable && it.isFocused })
        val imeEnter = if (Build.VERSION.SDK_INT >= 30) AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id else -1
        if (focused.actionList.any { it.id == imeEnter }) {
            check(focused.performAction(imeEnter)) { "Standard Android IME Enter action was rejected" }
        } else {
            val imeRoot = uiAutomation.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.root
            fun doneKey(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                if (node == null) return null
                val labels = listOf(node.text?.toString().orEmpty(), node.contentDescription?.toString().orEmpty())
                if (node.isVisibleToUser && labels.any { it.equals("Done", true) || it == "完成" }) return node
                for (index in 0 until node.childCount) doneKey(node.getChild(index))?.let { return it }
                return null
            }
            tap(checkNotNull(doneKey(imeRoot)) { "Neither standard IME Enter nor the keyboard Done key was exposed" }.bounds())
        }
        await("Keyboard Done did not save the title-only order") { tasks().singleOrNull()?.title == imeTitle && findText("新增订单") == null }
        val saved = tasks().single()
        assertNullOptions(saved); assertSqlNulls(saved.id)
        screenshot("optional-10-ime-done-saved")
        report.appendLine("PASS: the standard Android IME Done/Enter action saves a second title-only order in an independent cache database, with all three optional attributes remaining SQL NULL; the primary Save-button path is tested separately")
    }

    private fun assertOptions() {
        optionNames.forEach { ensureText(it) }
        check(findText("全熟") == null) { "Removed FULL bake option remains visible" }
        // Return to the first group before selection; scrolls use the actual sheet node bounds.
        ensureText("2 片", backwards = true)
    }

    private fun legacyMigration() {
        val oldRoot = ToastTask(id = "legacy-full-root", title = "旧全熟订单 · 无损迁移", quantity = 4, bake = Bake.DEEP, urgency = Urgency.WEEK,
            guest = Guest.PERSONAL, deadline = LocalDate.of(2026, 9, 30), notes = "旧备注第一行\n引号 \"保留\" 与 emoji 🍞", createdAt = 1770000000040L)
        val oldLeaf = ToastTask(id = "legacy-child", title = "子订单 · 已完成全天", quantity = 1, bake = Bake.LIGHT, urgency = Urgency.LATER,
            guest = Guest.FAMILY, parentId = oldRoot.id, notes = "完整保留层级", status = TaskStatus.DONE, scheduleDate = LocalDate.of(2026, 9, 14),
            allDay = true, createdAt = 1770000000010L, completedAt = 1770000360000L)
        val file = fixtureDatabase()
        check(!file.exists()) { "Legacy fixture cache already exists; refusing to replace it" }
        check(file.parentFile!!.mkdirs() || file.parentFile!!.isDirectory)
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("""CREATE TABLE tasks (
                id TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL, quantity INTEGER NOT NULL CHECK(quantity > 0),
                bake TEXT NOT NULL, urgency TEXT NOT NULL, guest TEXT NOT NULL, deadline TEXT, notes TEXT NOT NULL,
                parent_id TEXT, status TEXT NOT NULL, schedule_date TEXT, start_minute INTEGER, end_minute INTEGER,
                all_day INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL, completed_at INTEGER, position INTEGER NOT NULL,
                CHECK(start_minute IS NULL OR (start_minute >= 0 AND start_minute < 1440)),
                CHECK(end_minute IS NULL OR (end_minute > 0 AND end_minute <= 1440)),
                CHECK(start_minute IS NULL OR end_minute IS NULL OR start_minute < end_minute))""")
            db.execSQL("CREATE INDEX tasks_parent ON tasks(parent_id)")
            db.execSQL("CREATE INDEX tasks_date ON tasks(schedule_date)")
            db.execSQL("""CREATE TABLE furnace (
                id TEXT PRIMARY KEY NOT NULL, date TEXT, day_of_week INTEGER,
                start_minute INTEGER NOT NULL, end_minute INTEGER NOT NULL, level TEXT NOT NULL, position INTEGER NOT NULL,
                CHECK(start_minute >= 0 AND start_minute < end_minute AND end_minute <= 1440),
                CHECK(day_of_week IS NULL OR (day_of_week >= 1 AND day_of_week <= 7)))""")
            db.execSQL("CREATE TABLE preferences (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)")
            for ((task, position) in listOf(oldRoot to 40, oldLeaf to 10)) {
                db.execSQL("INSERT INTO tasks VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", arrayOf<Any?>(
                    task.id, task.title, task.quantity, if (task.id == oldRoot.id) "FULL" else "LIGHT", task.urgency!!.name,
                    task.guest.name, task.deadline?.toString(), task.notes, task.parentId, task.status.name, task.scheduleDate?.toString(),
                    task.startMinute, task.endMinute, if (task.allDay) 1 else 0, task.createdAt, task.completedAt, position))
            }
            db.execSQL("INSERT INTO furnace VALUES ('legacy-daily',NULL,NULL,540,660,'HIGH',17)")
            db.execSQL("INSERT INTO furnace VALUES ('legacy-weekly',NULL,3,600,720,'MEDIUM_HIGH',23)")
            db.execSQL("INSERT INTO furnace VALUES ('legacy-date','2026-09-14',NULL,0,1440,'UNSET',41)")
            db.execSQL("INSERT INTO preferences VALUES ('demo_loaded','true')")
            db.version = 1
        }
        openFixture()
        check(tasks() == listOf(oldLeaf, oldRoot)) { "Migration changed typed legacy fields or order beyond FULL -> DEEP: ${tasks()}" }
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            check(db.version == 2)
            db.rawQuery("SELECT position FROM tasks ORDER BY position", null).use { c -> check(c.moveToNext() && c.getInt(0) == 10 && c.moveToNext() && c.getInt(0) == 40 && !c.moveToNext()) }
            db.rawQuery("SELECT id, date, day_of_week, start_minute, end_minute, level, position FROM furnace ORDER BY position", null).use { c ->
                val expected = listOf(listOf("legacy-daily", null, null, "540", "660", "HIGH", "17"), listOf("legacy-weekly", null, "3", "600", "720", "MEDIUM_HIGH", "23"), listOf("legacy-date", "2026-09-14", null, "0", "1440", "UNSET", "41"))
                expected.forEach { row -> check(c.moveToNext()); row.forEachIndexed { i, value -> check(if (value == null) c.isNull(i) else c.getString(i) == value) } }
                check(!c.moveToNext())
            }
            db.rawQuery("SELECT key, value FROM preferences", null).use { c -> check(c.moveToFirst() && c.getString(0) == "demo_loaded" && c.getString(1) == "true" && !c.moveToNext()) }
            db.rawQuery("PRAGMA table_info(tasks)", null).use { c ->
                var count = 0
                while (c.moveToNext()) { count++; if (c.getString(c.getColumnIndexOrThrow("name")) in listOf("quantity", "bake", "urgency")) check(c.getInt(c.getColumnIndexOrThrow("notnull")) == 0) }
                check(count == 17) { "Migration added or removed a task column" }
            }
        }
        click(oldRoot.title); click("编辑")
        ensureText("深烤")
        check(selected("深烤") && !optionNames.any { it == "全熟" } && findText("全熟") == null)
        screenshot("optional-09-legacy-deep")
        click("深烤"); click("保存修改")
        await("Migrated optional bake could not be cleared") { tasks().single { it.id == oldRoot.id }.bake == null && findText("编辑订单") == null }
        check(tasks().single { it.id == oldRoot.id } == oldRoot.copy(bake = null)) { "Editing migrated bake changed unrelated root data" }
        check(tasks().single { it.id == oldLeaf.id } == oldLeaf) { "Editing migrated bake changed its child" }
        closeFixture(); openFixture()
        check(tasks().single { it.id == oldRoot.id } == oldRoot.copy(bake = null) && tasks().single { it.id == oldLeaf.id } == oldLeaf)
        report.appendLine("PASS: a hand-built real schema-1 cache database migrates to schema 2, maps old FULL to DEEP, and preserves every other task field, row position, parent link, completion, furnace scope/value/position and database preference")
        report.appendLine("PASS: migrated FULL opens as selected Deep in the actual editor; clearing it saves NULL, with parent/child data intact after reopening")
    }

    private fun assertNullOptions(task: ToastTask) = check(task.quantity == null && task.bake == null && task.urgency == null) { "Unset attributes were replaced by defaults: $task" }
    private fun fixtureDatabase() = File(targetContext.cacheDir, "ui-check-$run/toast-calendar.db")
    private fun assertSqlNulls(id: String) {
        SQLiteDatabase.openDatabase(fixtureDatabase().path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            check(db.version == 2)
            db.rawQuery("SELECT quantity, bake, urgency FROM tasks WHERE id = ?", arrayOf(id)).use { c ->
                check(c.moveToFirst() && (0..2).all { c.getType(it) == Cursor.FIELD_TYPE_NULL } && !c.moveToNext()) { "Optional fields are not actual SQL NULL" }
            }
        }
    }
    private fun tasks() = checkNotNull(fixture).repository.tasks.value.toList()
    private fun openFixture() {
        fixture = startActivitySync(Intent(targetContext, UiFixtureActivity::class.java).putExtra("run", run).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as UiFixtureActivity
        runBlocking { withTimeout(5_000) { checkNotNull(fixture).repository.ready.first { it } } }
        check(fixture!!.repository.error.value == null) { fixture!!.repository.error.value.orEmpty() }
        idle(500)
    }
    private fun closeFixture() {
        val current = fixture ?: return
        runOnMainSync { current.finish() }; idle(350); fixture = null
    }
    private fun findNode(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (Build.VERSION.SDK_INT >= 33) uiAutomation.clearCache()
        fun visit(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (predicate(node)) return node
            for (i in 0 until node.childCount) visit(node.getChild(i))?.let { return it }
            return null
        }
        return visit(uiAutomation.rootInActiveWindow)
    }
    private fun findText(value: String, visible: Boolean = true) = findNode {
        (!visible || it.isVisibleToUser) && (it.text?.toString()?.split('\n')?.contains(value) == true || it.contentDescription?.toString() == value)
    }
    private fun selected(value: String): Boolean {
        ensureText(value)
        var node: AccessibilityNodeInfo? = checkNotNull(findText(value))
        repeat(5) {
            val current = node ?: return@repeat
            // Compose maps Selected on ordinary options to checkable/checked. Tabs use
            // selected instead. Read the nearest option state, not an unrelated ancestor.
            if (current.isCheckable) return current.isChecked
            if (current.isSelected) return true
            val state = if (Build.VERSION.SDK_INT >= 30) current.stateDescription?.toString().orEmpty() else ""
            if (state in listOf("Not selected", "Unselected", "未选择", "未选中")) return false
            if (state in listOf("Selected", "已选择", "已选中")) return true
            node = current.parent
        }
        error("Option has no readable checked/selected semantics: $value")
    }
    private fun ensureText(value: String, backwards: Boolean = false) {
        repeat(14) {
            val node = findText(value)
            if (node != null && !node.bounds().isEmpty) return
            findText(value, visible = false)?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
            idle(150)
            if (findText(value) != null) return
            val scroll = findNode { it.isVisibleToUser && it.isScrollable }
                ?: error("Cannot find $value or a scrollable UI container")
            scroll.performAction(if (backwards) AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            idle(200)
        }
        error("Visible UI text missing after scrolling: $value")
    }
    private fun click(value: String) {
        ensureText(value, backwards = value in listOf("2 片", "深烤"))
        var previous: Rect? = null
        repeat(30) {
            val node = findText(value)
            val bounds = node?.bounds()
            if (bounds != null && bounds == previous && !bounds.isEmpty) {
                tap(bounds); idle(200); return
            }
            previous = bounds; SystemClock.sleep(100)
        }
        error("UI target did not settle: $value")
    }
    private fun AccessibilityNodeInfo.bounds() = Rect().also { getBoundsInScreen(it) }
    private fun tap(bounds: Rect) {
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
            val coords = arrayOf(MotionEvent.PointerCoords().apply { x = bounds.exactCenterX(); y = bounds.exactCenterY(); pressure = 1f; size = .1f })
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            try { check(uiAutomation.injectInputEvent(event, true)) { "Touch input was rejected" } } finally { event.recycle() }
            SystemClock.sleep(60)
        }
    }
    private fun await(message: String, predicate: () -> Boolean) {
        repeat(50) { if (predicate()) return; SystemClock.sleep(100) }
        error(message)
    }
    private fun idle(ms: Long) { waitForIdleSync(); SystemClock.sleep(ms); waitForIdleSync() }
    private fun screenshot(name: String) {
        val bitmap = checkNotNull(uiAutomation.takeScreenshot())
        try { File(directory, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } } finally { bitmap.recycle() }
    }
    private fun dumpWindows(): String = buildString {
        fun appendNode(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null) return
            appendLine("${"  ".repeat(depth)}${node.className} text=${node.text} description=${node.contentDescription} selected=${node.isSelected} checkable=${node.isCheckable} checked=${node.isChecked} focused=${node.isFocused} state=${if (Build.VERSION.SDK_INT >= 30) node.stateDescription else null} bounds=${node.bounds()}")
            for (i in 0 until node.childCount) appendNode(node.getChild(i), depth + 1)
        }
        uiAutomation.windows.forEach { appendLine("WINDOW ${it.id} ${it.type} ${it.title}"); appendNode(it.root, 0) }
    }
}
