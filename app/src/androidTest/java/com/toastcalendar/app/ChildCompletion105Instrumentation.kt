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
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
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
 * Real OS taps on the product detail screen with an isolated UiFixtureActivity database.
 * Build :app:assembleDebugAndroidTest with
 * -PtestRunner=com.toastcalendar.app.ChildCompletion105Instrumentation, then run
 * com.toastcalendar.nativeapp.test/com.toastcalendar.app.ChildCompletion105Instrumentation.
 * This runner never opens the production database and refuses to run on a physical device.
 */
class ChildCompletion105Instrumentation : Instrumentation() {
    private val report = StringBuilder()
    private lateinit var directory: File
    private var fixture: UiFixtureActivity? = null
    private val run = SystemClock.uptimeMillis()
    private val density get() = targetContext.resources.displayMetrics.density
    private fun dp(value: Float) = value * density
    private val ancestorId = "child-105-ancestor"
    private val parentId = "child-105-parent"
    private val leafId = "child-105-leaf"
    private val branchId = "child-105-branch"
    private val grandchildId = "child-105-grandchild"

    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    override fun onStart() {
        try {
            val fingerprint = Build.FINGERPRINT.lowercase(Locale.ROOT)
            check((fingerprint.contains("generic") || fingerprint.contains("emulator") || fingerprint.contains("emu64") || fingerprint.contains("sdk_gphone")) &&
                Build.HARDWARE.lowercase(Locale.ROOT) in setOf("ranchu", "goldfish")) { "Child completion 1.0.5 tests are emulator-only" }
            directory = File(checkNotNull(targetContext.getExternalFilesDir(null)), "verification-1.0.5").apply { check(isDirectory || mkdirs()) }
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            val activity = openFixture()
            runBlocking { fixtures().forEach { activity.repository.save(it).getOrThrow() } }
            await("Fixture orders did not load") { tasks().size == 6 && findText(task(ancestorId).title) != null }
            val original = tasks()
            val originalSql = sqlTasks()
            val originalOtherTables = otherTables()
            interactionChecks(original)
            val final = tasks()
            check(final.map { it.id } == original.map { it.id }) { "Completion reordered the persisted hierarchy" }
            check(final.map { it.copy(status = TaskStatus.PENDING, completedAt = null) } ==
                original.map { it.copy(status = TaskStatus.PENDING, completedAt = null) }) { "Completion changed task fields besides status/completedAt" }
            val finalSql = sqlTasks()
            val permitted = setOf("status", "completed_at")
            check(finalSql.map { it.filterKeys { key -> key !in permitted } } ==
                originalSql.map { it.filterKeys { key -> key !in permitted } }) { "SQL fields or position changed besides status/completed_at" }
            check(otherTables() == originalOtherTables) { "Order completion changed furnace or repository preferences" }
            assertSqlMatchesRepository()
            closeFixture()
            check(openFixture().repository.tasks.value == final) { "Completion state changed after reopening the repository" }
            check(sqlTasks() == finalSql) { "Persisted typed SQL snapshot changed after reopening" }
            check(otherTables() == originalOtherTables) { "Unrelated tables changed after reopening" }
            click(task(ancestorId).title)
            assertDetail(ancestorId)
            assertCheckbox(parentId, false)
            click(task(parentId).title)
            assertDetail(parentId)
            assertCheckbox(leafId, false)
            assertCheckbox(branchId, true)
            assertCount("1 / 2")
            screenshot("child-07-reopened-persisted")
            report.appendLine("PASS: complete/reopen states, completion timestamps, all other task fields, nullable attributes, hierarchy and SQL positions survived repository/activity reopen; furnace/preferences stayed identical")
            report.appendLine("PASS: actual OS touch input was confined to cache/ui-check-$run/toast-calendar.db; production toast-calendar.db was never opened by this runner")
            report.appendLine("Scope: emulator functional and accessibility verification; no physical-device performance claim")
            writeReport()
            closeFixture()
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", report.toString()) })
        } catch (failure: Throwable) {
            report.appendLine("FAIL: ${failure.stackTraceToString()}")
            if (::directory.isInitialized) {
                runCatching { screenshot("child-failure") }
                runCatching { File(directory, "child-windows.txt").writeText(dumpWindows()) }
                runCatching { writeReport() }
            }
            runCatching { closeFixture() }
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", report.toString()) })
        }
    }

    private fun fixtures(): List<ToastTask> {
        val today = LocalDate.now()
        // Interleave an unrelated root between siblings to expose accidental whole-list reorder.
        return listOf(
            ToastTask(id = ancestorId, title = "祖先订单 · 完成状态联动", createdAt = 1770000000000L),
            ToastTask(id = parentId, title = "父订单 · 在详情原地勾选", parentId = ancestorId, guest = Guest.PERSONAL,
                urgency = Urgency.MONTH, deadline = today.plusDays(3), createdAt = 1770000000001L),
            ToastTask(id = leafId, title = "子订单甲 · 可直接完成", parentId = parentId, quantity = 2, bake = Bake.DEEP,
                urgency = Urgency.TODAY, guest = Guest.FAMILY, deadline = today.plusDays(1), notes = "保留此备注与日历安排",
                scheduleDate = today, startMinute = 480, endMinute = 600, createdAt = 1770000000002L),
            ToastTask(id = "child-105-unrelated", title = "无关订单 · 字段与排序保留", quantity = 3, bake = Bake.MEDIUM,
                urgency = Urgency.YEAR, notes = "不应被子订单操作改变", createdAt = 1770000000003L),
            ToastTask(id = branchId, title = "子订单乙 · 需先完成孙订单", parentId = parentId,
                notes = "仍可快速记录空属性", createdAt = 1770000000004L),
            ToastTask(id = grandchildId, title = "孙订单 · 请先把我完成", parentId = branchId, quantity = 1,
                bake = Bake.LIGHT, urgency = Urgency.LATER, createdAt = 1770000000005L),
        )
    }

    private fun interactionChecks(original: List<ToastTask>) {
        click(task(ancestorId).title)
        assertDetail(ancestorId)
        click(task(parentId).title)
        assertDetail(parentId)
        assertCount("0 / 2")
        assertCheckbox(leafId, false)
        assertCheckbox(branchId, false)
        screenshot("child-01-parent-before")

        // Hit outside the drawn 22 dp circle, but inside the expanded 48 dp checkbox target.
        toggleChild(leafId, true, edge = true)
        assertDetail(parentId)
        assertCount("1 / 2")
        check(tasks().filter { it.id != leafId } == original.filter { it.id != leafId }) { "Completing a leaf changed another order" }
        check(task(leafId).completedAt != null) { "Completed leaf has no completion timestamp" }
        assertSqlMatchesRepository()
        screenshot("child-02-leaf-completed")
        toggleChild(leafId, false)
        assertDetail(parentId)
        assertCount("0 / 2")
        check(tasks() == original) { "Reopening the leaf did not restore the exact original fields" }
        toggleChild(leafId, true)
        assertDetail(parentId)
        assertCount("1 / 2")
        report.appendLine("PASS: child checkboxes expose a clickable, readable checked CheckBox role and at least 48 dp width/height; real center/outer-hit-area taps completed, reopened, and completed a leaf without navigating; count and progress range changed 0/2 → 1/2 → 0/2 → 1/2 and SQL status/completion timestamps matched")

        val beforeTitle = tasks()
        click(task(leafId).title)
        assertDetail(leafId)
        check(tasks() == beforeTitle) { "Clicking a child title changed completion state" }
        click(task(parentId).title, backwards = true)
        assertDetail(parentId)
        check(tasks() == beforeTitle) { "Navigating back via the parent card changed order data" }
        report.appendLine("PASS: child title still opens that child's detail and leaves every order field unchanged")

        val beforeBlocked = tasks()
        tap(checkbox(branchId).bounds())
        await("Blocked completion did not show a dialog") { findText("知道了") != null }
        check(findText("· ${task(grandchildId).title}") != null) { "Blocked child dialog did not identify that child's unfinished grandchild" }
        check(tasks() == beforeBlocked && sqlTasks().map { it["status"] } == beforeBlocked.map { it.status.name }) { "Blocked checkbox completion wrote order status" }
        screenshot("child-03-blocked-grandchild")
        click("知道了")
        assertDetail(parentId)
        assertCheckbox(branchId, false)
        assertCount("1 / 2")
        check(tasks() == beforeBlocked) { "Dismissing blocked completion changed order data" }
        report.appendLine("PASS: an unfinished grandchild blocked its child checkbox, the dialog named the correct grandchild, and dismissing stayed on the parent detail with zero data changes")

        // The dialog's intentional navigation must resolve the blocked child's descendants,
        // rather than selecting an unfinished sibling belonging to the displayed parent.
        tap(checkbox(branchId).bounds())
        await("Second blocked completion did not show a dialog") { findText(targetContext.getString(R.string.loc_task_detail_780ce8ea)) != null }
        click(targetContext.getString(R.string.loc_task_detail_780ce8ea))
        assertDetail(grandchildId)
        check(tasks() == beforeBlocked) { "Blocked dialog navigation changed completion state" }
        click(task(branchId).title, backwards = true)
        assertDetail(branchId)
        check(tasks() == beforeBlocked) { "Opening the branch title changed completion state" }
        toggleChild(grandchildId, true)
        assertDetail(branchId)
        assertCount("1 / 1")
        click(task(parentId).title, backwards = true)
        assertDetail(parentId)
        toggleChild(branchId, true)
        assertDetail(parentId)
        assertCount("2 / 2")
        screenshot("child-04-all-children-completed")
        report.appendLine("PASS: the blocked dialog's explicit action opened the correct grandchild without changing data; after completing the grandchild via its checkbox, the previously blocked child completed from the parent detail and count/progress reached 2/2")

        click(targetContext.getString(R.string.order_serve))
        await("Parent did not complete") { task(parentId).status == TaskStatus.DONE }
        assertDetail(parentId)
        click(task(ancestorId).title, backwards = true)
        assertDetail(ancestorId)
        assertCheckbox(parentId, true)
        click(targetContext.getString(R.string.order_serve))
        await("Ancestor did not complete") { task(ancestorId).status == TaskStatus.DONE }
        screenshot("child-05-ancestor-completed")
        click(task(parentId).title)
        assertDetail(parentId)
        toggleChild(leafId, false)
        await("Reopening child did not reopen all completed ancestors") {
            listOf(ancestorId, parentId, leafId).all { task(it).status == TaskStatus.PENDING && task(it).completedAt == null }
        }
        assertDetail(parentId)
        assertCount("1 / 2")
        check(listOf(branchId, grandchildId).all { task(it).status == TaskStatus.DONE && task(it).completedAt != null }) { "Reopening a leaf incorrectly reopened a completed sibling subtree" }
        assertCheckbox(leafId, false)
        assertCheckbox(branchId, true)
        assertSqlMatchesRepository()
        screenshot("child-06-reopened-ancestors")
        report.appendLine("PASS: reopening a child of a completed parent reopened both completed ancestors and cleared their completion timestamps; the completed sibling/grandchild remained done and the current parent detail stayed open")
    }

    private fun toggleChild(id: String, checked: Boolean, edge: Boolean = false) {
        val node = checkbox(id)
        validateCheckbox(node)
        check(node.isChecked != checked) { "Checkbox was already in expected state before tap: $id" }
        val bounds = node.bounds()
        tap(bounds, if (edge) bounds.left + dp(3f) else bounds.exactCenterX())
        await("Checkbox tap did not persist expected state for $id") {
            task(id).status == if (checked) TaskStatus.DONE else TaskStatus.PENDING
        }
        assertCheckbox(id, checked)
    }

    private fun checkbox(id: String): AccessibilityNodeInfo {
        val description = "切换子订单完成状态：${task(id).title}"
        settleTransientFeedback()
        ensureText(description)
        repeat(40) {
            // Occluded descendants can be absent from the accessibility tree altogether.
            // Retry after scrolling/feedback expiry before interpreting that as a defect.
            val control = checkboxControl(id)
            val body = control?.let(::scrollAncestor) ?: findNode {
                it.isVisibleToUser && it.className?.toString() == "android.widget.ScrollView"
            }
            if (body == null) { idle(200); return@repeat }
            val title = findText(task(id).title, visible = false)
            val navigation = title?.let(::clickableAncestor)
            val bodyBounds = body.bounds()
            val bounds = control?.bounds()
            // Compose's accessibility bounds are clipped to the ScrollView. Seeing a
            // 34 dp fragment at the bottom is insufficient evidence of a 48 dp target.
            if (control != null && bounds != null && title != null && navigation != null &&
                bounds.width() >= dp(48f) - 1f && bounds.height() >= dp(48f) - 1f &&
                insideBody(bounds, bodyBounds) && insideBody(title.bounds(), bodyBounds) && insideBody(navigation.bounds(), bodyBounds)) {
                settledCheckbox(id)?.let { return it }
            }
            control?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
                ?: findText(description, visible = false)?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
            navigation?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
            idle(180)
            val current = checkboxControl(id)
            val currentTitle = findText(task(id).title)
            val currentNavigation = currentTitle?.let(::clickableAncestor)
            if (current != null && currentTitle != null && currentNavigation != null &&
                current.bounds().width() >= dp(48f) - 1f && current.bounds().height() >= dp(48f) - 1f &&
                insideBody(current.bounds(), bodyBounds) && insideBody(currentTitle.bounds(), bodyBounds) && insideBody(currentNavigation.bounds(), bodyBounds)) {
                settledCheckbox(id)?.let { return it }
            }
            val clippedAtTop = current?.bounds()?.top?.let { it <= bodyBounds.top + dp(4f) } == true
            body.performAction(if (clippedAtTop) AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            idle(220)
            settleTransientFeedback()
        }
        error("Complete 48 dp checkbox and title row could not be brought inside the scroll body: $description")
    }

    private data class CheckboxGeometry(val control: Rect, val title: Rect, val navigation: Rect, val body: Rect, val checked: Boolean)

    private fun settledCheckbox(id: String): AccessibilityNodeInfo? {
        var previous: CheckboxGeometry? = null
        var stableIntervals = 0
        repeat(60) {
            val control = checkboxControl(id) ?: return null
            val title = findText(task(id).title) ?: return null
            val navigation = clickableAncestor(title) ?: return null
            val body = scrollAncestor(control) ?: return null
            val geometry = CheckboxGeometry(control.bounds(), title.bounds(), navigation.bounds(), body.bounds(), control.isChecked)
            if (geometry.control.width() < dp(48f) - 1f || geometry.control.height() < dp(48f) - 1f ||
                !insideBody(geometry.control, geometry.body) || !insideBody(geometry.title, geometry.body) ||
                !insideBody(geometry.navigation, geometry.body)) return null
            // Native verticalScroll can consume the first down event merely to stop an
            // ongoing scroll animation. Sample the actual control/title/row placement
            // four unchanged 100 ms intervals before sending exactly one real OS tap.
            if (geometry == previous) stableIntervals++ else stableIntervals = 0
            if (stableIntervals >= 4) {
                validateCheckbox(control)
                return control
            }
            previous = geometry
            idle(100)
        }
        error("Child checkbox/title geometry did not settle before first tap: ${task(id).title}")
    }

    private fun checkboxControl(id: String): AccessibilityNodeInfo? {
        var node = findText("切换子订单完成状态：${task(id).title}")
        repeat(7) {
            val current = node ?: return null
            if (current.isClickable && current.isCheckable) return current
            node = current.parent
        }
        return null
    }

    private fun clickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        repeat(7) {
            val candidate = current ?: return null
            if (candidate.isClickable) return candidate
            current = candidate.parent
        }
        return null
    }

    private fun scrollAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node.parent
        repeat(12) {
            val candidate = current ?: return null
            if (candidate.className?.toString() == "android.widget.ScrollView") return candidate
            current = candidate.parent
        }
        return null
    }

    private fun insideBody(bounds: Rect, body: Rect) = !bounds.isEmpty && body.contains(bounds) &&
        bounds.top >= body.top + dp(4f) && bounds.bottom <= body.bottom - dp(4f)

    private fun hasCheckboxRole(node: AccessibilityNodeInfo): Boolean {
        if (node.className?.toString() == "android.widget.CheckBox") return true
        for (index in 0 until node.childCount) node.getChild(index)?.let { if (hasCheckboxRole(it)) return true }
        return false
    }

    private fun validateCheckbox(node: AccessibilityNodeInfo) {
        val bounds = node.bounds()
        // The Compose accessibility bridge puts contentDescription, toggle state,
        // and role on separate nodes belonging to one control. Read the nearest
        // checkable owner and require a Checkbox role in that owner's subtree.
        check(node.isCheckable && node.isClickable && hasCheckboxRole(node)) {
            "Child control lacks readable Checkbox role/checkable/clickable semantics: ${node.className}, ${node.contentDescription}"
        }
        check(bounds.width() >= dp(48f) - 1f && bounds.height() >= dp(48f) - 1f) { "Child checkbox hit area is smaller than 48 dp: $bounds, density=$density" }
    }

    private fun assertCheckbox(id: String, checked: Boolean) {
        checkbox(id)
        await("Checkbox accessibility state was not updated for $id") { checkboxControl(id)?.isChecked == checked }
        val node = checkbox(id)
        validateCheckbox(node)
        check(node.isChecked == checked) { "Wrong accessible checked state for $id" }
    }

    private fun assertDetail(id: String) {
        await("Checkbox unexpectedly navigated away from detail ${task(id).title}") {
            findNode { it.isVisibleToUser && it.contentDescription?.toString() == "订单标题" }?.text?.toString() == task(id).title && findText("返回") != null
        }
    }

    private fun assertCount(value: String) {
        ensureText(value)
        check(findText(value) != null) { "Child progress count is not $value" }
        val numbers = value.split(" / ").map(String::toFloat)
        val expected = numbers[0] / numbers[1]
        await("Visible child progress bar did not update to $expected") {
            findNode { it.isVisibleToUser && it.rangeInfo?.let { range ->
                range.min == 0f && range.max == 1f && kotlin.math.abs(range.current - expected) < .001f
            } == true } != null
        }
    }
    private fun tasks() = checkNotNull(fixture).repository.tasks.value.toList()
    private fun task(id: String) = tasks().first { it.id == id }
    private fun databasePath() = File(targetContext.cacheDir, "ui-check-$run/toast-calendar.db")
    private fun sqlTasks() = query("SELECT * FROM tasks ORDER BY position ASC, created_at ASC")
    private fun otherTables() = listOf(query("SELECT * FROM furnace ORDER BY position ASC"), query("SELECT * FROM preferences ORDER BY key ASC"))
    private fun query(sql: String): List<Map<String, Any?>> = SQLiteDatabase.openDatabase(databasePath().path, null, SQLiteDatabase.OPEN_READONLY).use { database ->
        database.rawQuery(sql, null).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.columnNames.mapIndexed { index, name ->
                name to when (cursor.getType(index)) {
                    Cursor.FIELD_TYPE_NULL -> null
                    Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(index)
                    Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(index)
                    Cursor.FIELD_TYPE_STRING -> cursor.getString(index)
                    else -> error("Unexpected SQL blob in $name")
                }
            }.toMap()) }
        }
    }
    private fun assertSqlMatchesRepository() {
        val current = tasks()
        val sql = sqlTasks()
        check(sql.map { it["id"] } == current.map { it.id }) { "SQL order differs from repository" }
        current.zip(sql).forEach { (task, row) ->
            check(row["status"] == task.status.name && row["completed_at"] == task.completedAt) { "SQL completion state differs for ${task.id}" }
        }
    }

    private fun openFixture(): UiFixtureActivity {
        val activity = startActivitySync(Intent(targetContext, UiFixtureActivity::class.java)
            .putExtra("run", run).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as UiFixtureActivity
        fixture = activity
        runBlocking { withTimeout(5_000) { activity.repository.ready.first { it } } }
        check(activity.repository.error.value == null) { activity.repository.error.value.orEmpty() }
        idle(350)
        return activity
    }
    private fun closeFixture() {
        val activity = fixture ?: return
        runOnMainSync { activity.finish() }
        idle(350)
        fixture = null
    }

    private fun findNode(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (Build.VERSION.SDK_INT >= 33) uiAutomation.clearCache()
        fun visit(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (predicate(node)) return node
            for (index in 0 until node.childCount) visit(node.getChild(index))?.let { return it }
            return null
        }
        return visit(uiAutomation.rootInActiveWindow)
    }
    private fun findText(value: String, visible: Boolean = true) = findNode {
        (!visible || it.isVisibleToUser) && (it.text?.toString()?.split('\n')?.contains(value) == true || it.contentDescription?.toString() == value)
    }
    private fun ensureText(value: String, backwards: Boolean = false) {
        repeat(16) {
            val visible = findText(value)
            if (visible != null && !visible.bounds().isEmpty) return
            findText(value, visible = false)?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
            idle(150)
            if (findText(value) != null) return
            val scroll = findNode { it.isVisibleToUser && it.isScrollable } ?: error("Cannot find $value or a scrollable container")
            scroll.performAction(if (backwards) AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            idle(180)
        }
        error("UI target was not visible after scrolling: $value")
    }
    private fun click(value: String, backwards: Boolean = false) {
        settleTransientFeedback()
        ensureText(value, backwards)
        var previous: Rect? = null
        repeat(30) {
            val bounds = findText(value)?.bounds()
            if (bounds != null && !bounds.isEmpty && bounds == previous) { tap(bounds); idle(180); return }
            previous = bounds
            SystemClock.sleep(100)
        }
        error("UI target did not settle: $value")
    }
    private fun settleTransientFeedback() {
        // Footer completion feedback is kept by the product. It may temporarily prune
        // rows behind it from the accessibility tree, so let its finite lifetime end.
        val messages = setOf("订单状态已更新", "这张吐司，出炉了！", "订单已重新打开")
        repeat(160) {
            if (findNode { it.isVisibleToUser && it.text?.toString() in messages } == null) return
            SystemClock.sleep(100)
        }
        error("Completion feedback did not disappear before the next UI target")
    }
    private fun AccessibilityNodeInfo.bounds() = Rect().also { getBoundsInScreen(it) }
    private fun tap(bounds: Rect, x: Float = bounds.exactCenterX()) {
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
            val coordinates = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; y = bounds.exactCenterY(); pressure = if (action == MotionEvent.ACTION_UP) 0f else 1f; size = .1f })
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, properties, coordinates, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            try { check(uiAutomation.injectInputEvent(event, true)) { "OS rejected checkbox/navigation tap" } } finally { event.recycle() }
            SystemClock.sleep(60)
        }
        idle(160)
    }
    private fun await(message: String, predicate: () -> Boolean) {
        repeat(60) { if (predicate()) return; SystemClock.sleep(100) }
        error(message)
    }
    private fun idle(ms: Long) { waitForIdleSync(); SystemClock.sleep(ms); waitForIdleSync() }
    private fun screenshot(name: String) {
        val bitmap = checkNotNull(uiAutomation.takeScreenshot())
        try { File(directory, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } } finally { bitmap.recycle() }
    }
    private fun writeReport() { File(directory, "child-completion-report.txt").writeText(report.toString()) }
    private fun dumpWindows(): String = buildString {
        fun appendNode(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null) return
            appendLine("${"  ".repeat(depth)}${node.className} text=${node.text} description=${node.contentDescription} checkable=${node.isCheckable} checked=${node.isChecked} clickable=${node.isClickable} visible=${node.isVisibleToUser} range=${node.rangeInfo?.current} bounds=${node.bounds()}")
            for (index in 0 until node.childCount) appendNode(node.getChild(index), depth + 1)
        }
        uiAutomation.windows.forEach { appendLine("WINDOW ${it.id} ${it.type} ${it.title}"); appendNode(it.root, 0) }
    }
}
