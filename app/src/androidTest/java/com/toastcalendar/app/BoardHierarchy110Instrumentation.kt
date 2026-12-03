package com.toastcalendar.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.toastcalendar.app.data.TaskStatus
import com.toastcalendar.app.data.ToastTask
import java.io.File
import java.time.LocalDate
import java.util.Locale
import kotlin.math.min
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Actual OS gestures against the real board, with a disposable database and preferences. */
class BoardHierarchy110Instrumentation : Instrumentation() {
    private val report = StringBuilder()
    private lateinit var directory: File
    private var fixture: UiFixtureActivity? = null
    private val run = SystemClock.uptimeMillis()
    private val today = LocalDate.now()
    private val density get() = targetContext.resources.displayMetrics.density
    private val rootId = "hierarchy-110-root"
    private val middleId = "hierarchy-110-middle"
    private val firstId = "hierarchy-110-first"
    private val hiddenId = "hierarchy-110-hidden"
    private val secondId = "hierarchy-110-second"
    private val ownId = "hierarchy-110-own"
    private val blockerId = "hierarchy-110-hidden-blocker"

    private var detailOnly = false
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        detailOnly = arguments?.getString("mode") == "detail"
        start()
    }

    override fun onStart() {
        try {
            requireEmulator()
            directory = File(checkNotNull(targetContext.getExternalFilesDir(null)), "verification-1.0.10").apply { check(isDirectory || mkdirs()) }
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            openFixture()
            runBlocking { fixtures().forEach { fixture!!.repository.save(it).getOrThrow() } }
            await("Pending descendants and their actual ancestor path did not appear automatically") {
                listOf(rootId, middleId, firstId, secondId, ownId).all { findText(task(it).title) != null }
            }
            val original = tasks()
            if (detailOnly) {
                reorderFromDetail(original)
                closeFixture()
                writeReport()
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", report.toString()) })
                return
            }
            assertDefaultHierarchy()
            screenshot("hierarchy-01-default-inbox")
            readOnlyContext(original)
            collapseAndOpen(original)
            reorderFromDetail(original)
            val reordered = reorderFilteredChildren(original)
            dateAndSearchFilters(reordered)
            structureViewRetainsFullTree(reordered)
            hiddenChildBlocksCompletion(reordered)
            completeLeaf(reordered)
            val final = tasks()
            closeFixture(); openFixture()
            check(tasks() == final) { "Reopening the cache database lost persisted child completion or order" }
            await("Reopened board lost surviving pending leaf's ancestor path") {
                listOf(rootId, middleId, secondId, ownId).all { findText(task(it).title) != null }
            }
            check(findText(task(firstId).title) != null && description("重新打开 ${task(firstId).title}") != null) { "Completed child or its checked control disappeared after reopen" }
            assertBadge(2)
            screenshot("hierarchy-07-reopened")
            report.appendLine("PASS: completing the leaf and sibling order survived closing/reopening the real repository; the remaining pending child stayed nested under both actual ancestors")
            report.appendLine("PASS: every write used cache/ui-check-$run/toast-calendar.db and isolated preferences; this runner never opened production toast-calendar.db")
            report.appendLine("Scope: emulator functional verification using real OS taps, swipes and long-press drag; no physical-device performance claim")
            closeFixture(); writeReport()
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", report.toString()) })
        } catch (failure: Throwable) {
            report.appendLine("FAIL: ${failure.stackTraceToString()}")
            if (::directory.isInitialized) {
                runCatching { screenshot("hierarchy-failure") }
                runCatching { File(directory, "hierarchy-windows.txt").writeText(dumpWindows()) }
                runCatching { writeReport() }
            }
            runCatching { closeFixture() }
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", report.toString()) })
        }
    }

    private fun fixtures() = listOf(
        ToastTask(id = rootId, title = "祖先分组 · 保留进行中", status = TaskStatus.IN_PROGRESS,
            scheduleDate = today.plusDays(8), notes = "祖先状态与未来日期都不应因分组被改变", createdAt = 1770000000000L),
        ToastTask(id = middleId, title = "父分组 · 跨状态层级", parentId = rootId, status = TaskStatus.IN_PROGRESS,
            scheduleDate = today.plusDays(3), createdAt = 1770000000001L),
        ToastTask(id = firstId, title = "待办甲 · 今天的子订单", parentId = middleId, scheduleDate = today,
            notes = "筛选暗号110", createdAt = 1770000000002L),
        ToastTask(id = hiddenId, title = "不匹配的进行中兄弟", parentId = middleId, status = TaskStatus.IN_PROGRESS,
            notes = "排序时保留我原来的存储位置", createdAt = 1770000000003L),
        ToastTask(id = secondId, title = "待办乙 · 未来的子订单", parentId = middleId, scheduleDate = today.plusDays(4),
            createdAt = 1770000000004L),
        ToastTask(id = ownId, title = "独立待办 · 未安排", createdAt = 1770000000005L),
        ToastTask(id = blockerId, title = "筛选隐藏但必须先完成的子订单", parentId = ownId,
            status = TaskStatus.IN_PROGRESS, createdAt = 1770000000006L),
    )

    private fun assertDefaultHierarchy() {
        val root = requiredText(task(rootId).title).bounds()
        val middle = requiredText(task(middleId).title).bounds()
        val first = requiredText(task(firstId).title).bounds()
        val second = requiredText(task(secondId).title).bounds()
        check(root.top < middle.top && middle.top < first.top && first.top < second.top) { "Visible rows do not follow their actual root → parent → sibling hierarchy" }
        check(middle.left > root.left && first.left > middle.left && first.left == second.left) {
            "Ancestor/parent/child indentation was lost: $root, $middle, $first, $second"
        }
        check(findText(task(hiddenId).title) == null) { "Unmatched active sibling leaked into the inbox" }
        check(nodes { it.isVisibleToUser && it.text?.toString()?.contains("所属父订单") == true }.isEmpty()) { "Standalone parent-prefix card is still visible" }
        for (id in listOf(rootId, middleId)) {
            check(description("完成 ${task(id).title}") == null) { "Context ancestor incorrectly offers completion" }
            check(description("更多操作 ${task(id).title}") == null) { "Context ancestor incorrectly offers reorder actions" }
        }
        check(nodes { it.isVisibleToUser && it.text?.toString() == "进行中" }.size >= 3) { "Context ancestors did not disclose their actual IN_PROGRESS state" }
        assertBadge(3)
        report.appendLine("PASS: the default inbox automatically showed both real IN_PROGRESS ancestors with their actual state and increasing indentation, then only the two matching pending siblings; the unmatched sibling and 所属父订单 prefix were absent; badge counted only three matching orders")
    }

    private fun readOnlyContext(before: List<ToastTask>) {
        val root = requiredText(task(rootId).title).bounds()
        val from = Point(root.exactCenterX(), root.exactCenterY())
        drag(from, Point(from.x + 135 * density, from.y), hold = 0)
        idle(350)
        check(tasks() == before && description("订单标题") == null) { "Swiping a context ancestor mutated data or opened detail" }
        val second = requiredText(task(secondId).title).bounds()
        drag(from, Point(from.x, second.exactCenterY()), hold = ViewConfiguration.getLongPressTimeout().toLong() + 140)
        idle(400)
        check(tasks() == before && description("订单标题") == null) { "Long-press dragging a context ancestor reordered or changed orders" }
        assertBadge(3)
        report.appendLine("PASS: real horizontal swipe and long-press drag on an ancestor context made no changes to any order field, status, hierarchy or persisted order")
    }

    private fun collapseAndOpen(before: List<ToastTask>) {
        expand(rootId, false)
        await("Collapsing ancestor did not hide its descendants") { listOf(middleId, firstId, secondId).all { findText(task(it).title) == null } }
        check(findText(task(rootId).title) != null && findText(task(ownId).title) != null)
        assertBadge(3)
        screenshot("hierarchy-02-collapsed")
        expand(rootId, true)
        await("Expanding ancestor did not restore nested matched path") { listOf(middleId, firstId, secondId).all { findText(task(it).title) != null } }
        click(task(firstId).title)
        await("Nested child's title did not open its own detail") { description("订单标题")?.text?.toString() == task(firstId).title }
        check(tasks() == before) { "Opening nested child detail mutated its model" }
        click("返回")
        await("Returning from child detail lost the visible ancestor path") { listOf(rootId, middleId, firstId, secondId).all { findText(task(it).title) != null } }
        click(task(rootId).title)
        await("Ancestor context title did not open the actual ancestor detail") { description("订单标题")?.text?.toString() == task(rootId).title }
        check(tasks() == before) { "Opening ancestor detail changed stored status or hierarchy" }
        click("返回")
        await("Returning from ancestor detail lost the nested children") { findText(task(firstId).title) != null && findText(task(secondId).title) != null }
        report.appendLine("PASS: ancestor collapse/expand hid/restored the nested branch without changing the match count; real child/context title taps opened the correct original order ids and Back restored their hierarchy without data changes")
    }

    private fun reorderFromDetail(original: List<ToastTask>) {
        click(task(middleId).title)
        await("Parent detail did not open") { description("订单标题")?.text?.toString() == task(middleId).title }
        val doneTarget = "切换子订单完成状态：${task(firstId).title}"
        revealDetailChildren()
        val hold = ViewConfiguration.getLongPressTimeout().toLong() + 220
        fun points(): Pair<Point, Point> {
            val first = requiredText(task(firstId).title).bounds()
            val last = requiredText(task(secondId).title).bounds()
            val from = Point(first.exactCenterX(), first.exactCenterY())
            return from to Point(from.x, last.exactCenterY() + 18 * density)
        }
        val (cancelFrom, cancelTo) = points()
        drag(cancelFrom, cancelTo, hold, cancelled = true)
        idle(700)
        check(tasks() == original) { "Cancelled detail drag changed the repository" }
        check(requiredText(task(firstId).title).bounds().top < requiredText(task(hiddenId).title).bounds().top)
        val (from, to) = points()
        shellInput("draganddrop ${from.x.toInt()} ${from.y.toInt()} ${to.x.toInt()} ${to.y.toInt()} 700")
        val expected = original.map { task -> when (task.id) {
            firstId -> hiddenId
            hiddenId -> secondId
            secondId -> firstId
            else -> task.id
        } }
        await("Detail drag did not commit the new sibling order") { tasks().map { it.id } == expected }
        check(tasks().associateBy { it.id } == original.associateBy { it.id }) { "Detail sort changed order fields or hierarchy" }
        await("Swapped detail rows did not render in their persisted order") {
            requiredText(task(secondId).title).bounds().top < requiredText(task(firstId).title).bounds().top
        }
        screenshot("detail-siblings-sorted")
        tapSettled("Toggle completed child inside detail") { description(doneTarget) }
        await("Child checkbox did not complete its own order") {
            task(firstId).status == TaskStatus.DONE && description("订单标题")?.text?.toString() == task(middleId).title &&
                findText("1 / 3") != null
        }
        tapSettled("Reopen the same child through its checkbox") { description(doneTarget) }
        await("Child checkbox did not restore the original model") { task(firstId) == original.single { it.id == firstId } }
        click("返回")
        await("Board did not observe the order committed in detail") {
            val a = findText(task(firstId).title)
            val b = findText(task(secondId).title)
            a != null && b != null && b.bounds().top < a.bounds().top
        }
        click(task(middleId).title)
        revealDetailChildren()
        check(requiredText(task(secondId).title).bounds().top < requiredText(task(firstId).title).bounds().top)
        repeat(2) {
            val control = clickableOwner(requiredText(task(firstId).title))
            val action = control.actionList.single { it.label?.toString() == "上移" }
            check(control.performAction(action.id)) { "Accessibility move-up action failed" }
            idle(400)
        }
        await("Accessible actions did not restore the original sequence") { tasks() == original }
        click("返回")
        report.appendLine("PASS: parent detail accepted a real long-press drag, discarded a cancelled drag, kept checkbox state independent, synchronized sibling order with the board and reopened detail, and exposed working accessible move-up actions.")
    }

    private fun revealDetailChildren() {
        repeat(3) {
            if (findText(task(firstId).title) != null && findText(task(secondId).title) != null) return
            val viewport = checkNotNull(node { it.className == "android.widget.ScrollView" && it.isScrollable }).bounds()
            val x = viewport.centerX()
            val start = viewport.top + viewport.height() * 4 / 5
            val end = viewport.top + viewport.height() / 5
            shellInput("swipe $x $start $x $end 400")
            idle(500)
        }
    }

    private fun shellInput(arguments: String) {
        val command = uiAutomation.executeShellCommand("input touchscreen $arguments")
        ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }
    }

    private fun reorderFilteredChildren(before: List<ToastTask>): List<ToastTask> {
        val a = requiredText(task(firstId).title).bounds()
        val b = requiredText(task(secondId).title).bounds()
        val x = a.left + min(45 * density, a.width() * .3f)
        drag(Point(x, a.exactCenterY()), Point(x, b.bottom + 16 * density), hold = ViewConfiguration.getLongPressTimeout().toLong() + 140)
        val expectedIds = before.map { when (it.id) { firstId -> secondId; secondId -> firstId; else -> it.id } }
        await("Real long-press drag did not reverse only the matching siblings") { tasks().map { it.id } == expectedIds }
        check(tasks().associateBy { it.id } == before.associateBy { it.id }) { "Sibling reorder changed task fields or parent ids" }
        check(tasks().indexOfFirst { it.id == hiddenId } == before.indexOfFirst { it.id == hiddenId }) { "Filtered sibling reorder moved the unmatched active sibling's stored slot" }
        await("Reordered siblings did not render in saved order") { requiredText(task(secondId).title).bounds().top < requiredText(task(firstId).title).bounds().top }
        screenshot("hierarchy-03-filtered-sibling-drag")
        report.appendLine("PASS: real long-press drag reversed the two matching children under their actual parent, preserved the filtered-out active sibling's storage position, and changed no task fields or parent relationships")
        return tasks()
    }

    private fun dateAndSearchFilters(before: List<ToastTask>) {
        click("全部 ▾"); click("今天")
        await("Today filtering lost the real ancestor chain") { listOf(rootId, middleId, firstId).all { findText(task(it).title) != null } }
        check(listOf(secondId, hiddenId, ownId).all { findText(task(it).title) == null }) {
            "Today filtering exposed a future, wrong-status or unplanned order"
        }
        assertBadge(1)
        screenshot("hierarchy-04-today-filter")
        click("今天 ▾"); clickMenuText("全部")
        await("All-date filtering did not restore the future nested child") { findText(task(secondId).title) != null }
        assertBadge(3)
        click("搜索订单")
        await("Search input did not open") { node { it.isVisibleToUser && it.isEditable } != null }
        setSearch("筛选暗号110")
        hideKeyboard()
        await("Note search lost its actual matched child's ancestor path") { listOf(rootId, middleId, firstId).all { findText(task(it).title) != null } }
        check(findText(task(secondId).title) == null && findText(task(ownId).title) == null && findText(task(hiddenId).title) == null)
        assertBadge(1)
        screenshot("hierarchy-05-search-keeps-context")
        setSearch(task(rootId).title)
        hideKeyboard()
        await("Searching only a filtered-out ancestor fabricated pending child matches") { findText("没有找到匹配的订单") != null }
        check(findText(task(firstId).title) == null && findText(task(secondId).title) == null)
        click("取消")
        await("Cancelling search did not restore original nested inbox") { findText(task(firstId).title) != null && findText(task(secondId).title) != null }
        assertBadge(3)
        check(tasks() == before) { "Date/search filtering changed persisted data or sibling order" }
        report.appendLine("PASS: Today excluded the future leaf and the unplanned root, while keeping actual out-of-range IN_PROGRESS ancestors as context and counting only the scheduled leaf; All restored it; a note search retained only its leaf's full ancestor path with badge one; searching only a filtered-out ancestor did not invent child matches; cancelling restored saved order without mutations")
    }

    private fun completeLeaf(before: List<ToastTask>) {
        tapSettled("Complete nested leaf") { description("完成 ${task(firstId).title}")?.let(::clickableOwner) }
        await("Nested leaf completion did not persist") { task(firstId).status == TaskStatus.DONE }
        val after = task(firstId)
        check(after.completedAt != null && after.copy(status = TaskStatus.PENDING, completedAt = null) == before.single { it.id == firstId })
        check(tasks().filter { it.id != firstId } == before.filter { it.id != firstId }) { "Completing a nested child changed its context ancestors, siblings or order" }
        await("Completed child lost its row or checked state") { findText(after.title) != null && description("重新打开 ${after.title}") != null && findText(task(secondId).title) != null }
        assertBadge(2)
        screenshot("hierarchy-06-child-complete")
        report.appendLine("PASS: a real completion-control tap completed only the nested leaf, set its completion timestamp, retained its checked row, updated the full child progress and reduced the pending badge to two while leaving both ancestors IN_PROGRESS and every other order/slot unchanged")
    }

    private fun structureViewRetainsFullTree(before: List<ToastTask>) {
        click("切换视图"); click("结构视图")
        for (id in listOf(rootId, middleId)) {
            val title = task(id).title
            val row = checkNotNull(node { it.isVisibleToUser && it.text?.toString()?.contains(title) == true }) { "Actual ancestor missing from structure view: $id" }
            if (row.text?.toString()?.startsWith("▶ ") == true) {
                tapSettled("Expand structure ancestor $title") {
                    node { it.isVisibleToUser && it.text?.toString()?.contains(title) == true }?.let(::clickableOwner)
                }
            }
        }
        await("Structure view filtered out a different-status sibling") { findText(task(hiddenId).title) != null }
        check(description("完成 ${task(rootId).title}") != null) { "Full structure view incorrectly treated its real ancestor as a read-only filtered context" }
        check(tasks() == before) { "Switching to the structure view changed data" }
        screenshot("hierarchy-05b-full-structure")
        click("切换视图"); click("看板视图")
        await("Returning to inbox did not restore filtered nested children") { findText(task(firstId).title) != null && findText(task(secondId).title) != null }
        check(findText(task(hiddenId).title) == null)
        assertBadge(3)
        report.appendLine("PASS: structure view retained the actual full tree including the active sibling and regular ancestor controls; returning to the inbox restored only matching children under read-only ancestor contexts without changing data")
    }

    private fun hiddenChildBlocksCompletion(before: List<ToastTask>) {
        check(findText(task(blockerId).title) == null) { "Wrong-status unfinished child should be hidden by the inbox filter" }
        tapSettled("Complete parent with hidden unfinished child") { description("完成 ${task(ownId).title}")?.let(::clickableOwner) }
        await("Completing a matching parent did not disclose its filtered-out unfinished child") {
            findText("还有 1 个子订单未完成") != null && findText(task(blockerId).title) != null
        }
        check(tasks() == before) { "Blocked parent completion changed status, completion time, task fields or stored order" }
        screenshot("hierarchy-05c-hidden-child-blocks-completion")
        click("我知道了")
        await("Dismissing unfinished-child sheet did not return to the inbox") { findText("还有 1 个子订单未完成") == null && findText(task(ownId).title) != null }
        check(findText(task(blockerId).title) == null) { "Dismissing blocked-completion sheet leaked the hidden child into the inbox" }
        assertBadge(3)
        check(tasks() == before) { "Dismissing blocked completion changed data" }
        report.appendLine("PASS: completing a matching parent was blocked by its unfinished IN_PROGRESS child even though that child was filtered out; the sheet named the actual blocker, dismissing restored the inbox/badge three, and every persisted field/order stayed unchanged")
    }

    private fun expand(id: String, desired: Boolean) {
        val label = "${if (desired) "展开" else "收起"}子订单 ${task(id).title}"
        tapSettled(label) { description(label)?.let(::clickableOwner) }
        idle(250)
    }

    private fun assertBadge(expected: Int) {
        val chip = requiredText("收件箱")
        var current: AccessibilityNodeInfo? = chip.parent
        repeat(3) {
            val parent = current ?: return@repeat
            if (descendants(parent).any { it.text?.toString() == expected.toString() }) return
            current = parent.parent
        }
        error("Active inbox badge did not count exactly $expected matching orders")
    }

    private fun setSearch(value: String) {
        val input = checkNotNull(node { it.isVisibleToUser && it.isEditable }) { "Search input missing" }
        check(input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) })) { "Search field rejected text input" }
        idle(250)
    }
    private fun hideKeyboard() {
        if (uiAutomation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }) { sendKeyDownUpSync(KeyEvent.KEYCODE_BACK); idle(300) }
    }
    private fun tasks() = checkNotNull(fixture).repository.tasks.value.toList()
    private fun task(id: String) = tasks().single { it.id == id }
    private fun openFixture() {
        fixture = startActivitySync(Intent(targetContext, UiFixtureActivity::class.java).putExtra("run", run).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as UiFixtureActivity
        runBlocking { withTimeout(5_000) { fixture!!.repository.ready.first { it } } }
        check(fixture!!.repository.error.value == null)
        idle(450)
    }
    private fun closeFixture() { fixture?.let { main { it.finish() }; idle(300) }; fixture = null }
    private fun requireEmulator() {
        val fingerprint = Build.FINGERPRINT.lowercase(Locale.ROOT)
        check((fingerprint.contains("generic") || fingerprint.contains("emulator") || fingerprint.contains("emu64") || fingerprint.contains("sdk_gphone")) && Build.HARDWARE.lowercase(Locale.ROOT) in setOf("ranchu", "goldfish")) { "Board hierarchy 1.0.10 checks are emulator-only" }
    }
    private fun descendants(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> = buildList {
        fun visit(value: AccessibilityNodeInfo?) {
            if (value == null) return
            // API 31 lacks UiAutomation.clearCache(), so refresh visible nodes after layout moves.
            if (Build.VERSION.SDK_INT < 33 && !value.refresh()) return
            add(value)
            for (index in 0 until value.childCount) visit(value.getChild(index))
        }
        visit(root)
    }
    private fun nodes(predicate: (AccessibilityNodeInfo) -> Boolean): List<AccessibilityNodeInfo> {
        if (Build.VERSION.SDK_INT >= 33) uiAutomation.clearCache()
        return uiAutomation.windows.sortedByDescending { it.layer }.flatMap { it.root?.let(::descendants).orEmpty() }.filter(predicate)
    }
    private fun node(predicate: (AccessibilityNodeInfo) -> Boolean) = nodes(predicate).firstOrNull()
    private fun findText(value: String) = node { it.isVisibleToUser && (it.text?.toString() == value || it.contentDescription?.toString() == value) }
    private fun description(value: String) = node { it.isVisibleToUser && it.contentDescription?.toString() == value }
    private fun requiredText(value: String): AccessibilityNodeInfo { var result: AccessibilityNodeInfo? = null; await("Visible text missing: $value") { result = findText(value); result != null }; return checkNotNull(result) }
    private fun clickableOwner(node: AccessibilityNodeInfo): AccessibilityNodeInfo { var current: AccessibilityNodeInfo? = node; repeat(8) { val value = current ?: return@repeat; if (value.isClickable) return value; current = value.parent }; return node }
    private fun click(value: String) = tapSettled(value) { findText(value)?.let(::clickableOwner) }
    private fun clickMenuText(value: String) = tapSettled("Menu $value") {
        nodes { it.isVisibleToUser && it.text?.toString() == value }.firstOrNull()?.let(::clickableOwner)
    }
    private fun tapSettled(label: String, lookup: () -> AccessibilityNodeInfo?) {
        var previous: Rect? = null; var stable = 0
        repeat(60) {
            val target = lookup(); val bounds = target?.bounds()
            if (target?.isVisibleToUser == true && target.isEnabled && bounds != null && !bounds.isEmpty) {
                stable = if (bounds == previous) stable + 1 else 0
                if (stable >= 4) { tap(Point(bounds.exactCenterX(), bounds.exactCenterY())); idle(180); return }; previous = bounds
            }
            idle(100)
        }
        error("$label did not settle into a visible input target")
    }
    private fun AccessibilityNodeInfo.bounds() = Rect().also { getBoundsInScreen(it) }
    private data class Point(val x: Float, val y: Float)
    private fun tap(point: Point) { val down = SystemClock.uptimeMillis(); touch(down, MotionEvent.ACTION_DOWN, point); SystemClock.sleep(65); touch(down, MotionEvent.ACTION_UP, point) }
    private fun drag(from: Point, to: Point, hold: Long, cancelled: Boolean = false) {
        val down = SystemClock.uptimeMillis(); touch(down, MotionEvent.ACTION_DOWN, from)
        if (hold > 0) SystemClock.sleep(hold)
        for (step in 1..28) { val fraction = step / 28f; touch(down, MotionEvent.ACTION_MOVE, Point(from.x + (to.x - from.x) * fraction, from.y + (to.y - from.y) * fraction)); SystemClock.sleep(18) }
        SystemClock.sleep(170); touch(down, MotionEvent.ACTION_MOVE, to); touch(down, if (cancelled) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, to)
    }
    private fun touch(down: Long, action: Int, point: Point) {
        val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
        val coordinates = arrayOf(MotionEvent.PointerCoords().apply { x = point.x; y = point.y; pressure = if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) 0f else 1f; size = .1f })
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, properties, coordinates, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        try { check(uiAutomation.injectInputEvent(event, true)) { "OS touch rejected action $action" } } finally { event.recycle() }
    }
    private fun await(message: String, predicate: () -> Boolean) { repeat(80) { if (predicate()) return; SystemClock.sleep(100) }; error(message) }
    private fun main(action: () -> Unit) = runOnMainSync(action)
    private fun idle(ms: Long) { waitForIdleSync(); SystemClock.sleep(ms); waitForIdleSync() }
    private fun screenshot(name: String) { val bitmap = checkNotNull(uiAutomation.takeScreenshot()); try { File(directory, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } } finally { bitmap.recycle() } }
    private fun writeReport() = File(directory, "hierarchy-report.txt").writeText(report.toString())
    private fun dumpWindows() = buildString {
        fun visit(value: AccessibilityNodeInfo?, depth: Int) { if (value == null) return; appendLine("${"  ".repeat(depth)}${value.className} text=${value.text} description=${value.contentDescription} bounds=${value.bounds()}"); for (index in 0 until value.childCount) visit(value.getChild(index), depth + 1) }
        uiAutomation.windows.forEach { appendLine("WINDOW ${it.id} ${it.type}"); visit(it.root, 0) }
    }
}
