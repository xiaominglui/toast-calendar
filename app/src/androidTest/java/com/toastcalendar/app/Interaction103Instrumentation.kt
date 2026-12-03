package com.toastcalendar.app

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import com.toastcalendar.app.data.Bake
import com.toastcalendar.app.data.TaskStatus
import com.toastcalendar.app.data.ToastTask
import com.toastcalendar.app.data.Urgency
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

/** Real OS touch input against a cache-backed fixture; this runner never writes the user's database. */
class Interaction103Instrumentation : Instrumentation() {
    private val report = StringBuilder()
    private val titleSamples = JSONArray()
    private lateinit var directory: File
    private var fixture: UiFixtureActivity? = null
    private val run = SystemClock.uptimeMillis()
    private val density get() = targetContext.resources.displayMetrics.density
    private fun dp(value: Float) = value * density

    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    override fun onStart() {
        try {
            val fingerprint = Build.FINGERPRINT.lowercase(Locale.ROOT)
            val hardware = Build.HARDWARE.lowercase(Locale.ROOT)
            check((fingerprint.contains("generic") || fingerprint.contains("emulator") || fingerprint.contains("emu64") || fingerprint.contains("sdk_gphone")) && hardware in setOf("ranchu", "goldfish")) {
                "Interaction 1.0.3 tests only run on an emulator"
            }
            directory = File(checkNotNull(targetContext.getExternalFilesDir(null)), "verification-1.0.3").apply { check(isDirectory || mkdirs()) }
            val activity = openFixture()
            val tasks = fixtures()
            runBlocking { tasks.forEach { activity.repository.save(it).getOrThrow() } }
            waitUntil("Fixture orders did not appear") { activity.repository.tasks.value.size == tasks.size && findText(tasks.first().title) != null }
            idle(300)
            screenshot("01-board-before")
            detailTitle(tasks.first(), tasks)
            val longTitle = tasks.first().copy(title = "把灵感烤成清晰的周计划，让每一个重要想法都有完整的时间，慢慢做好每一片吐司 🍞")
            runBlocking { activity.repository.save(longTitle).getOrThrow() }
            idle(400)
            detailTitle(longTitle, tasks.map { if (it.id == longTitle.id) longTitle else it }, "long-")
            runBlocking { activity.repository.save(tasks.first()).getOrThrow() }
            idle(400)
            boardInteractions(tasks)
            report.appendLine("PASS: every tested mutation used cache/ui-check-$run/toast-calendar.db; the production database was never opened by this runner")
            report.appendLine("Scope: actual expanded-subtree drag, drop/cancel, click, vertical scroll, right swipe and repository reopen were exercised; no physical-device performance claim is made")
            writeArtifacts()
            closeFixture()
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", report.toString()) })
        } catch (failure: Throwable) {
            report.appendLine("FAIL: ${failure.stackTraceToString()}")
            if (::directory.isInitialized) {
                runCatching { screenshot("interaction-failure") }
                runCatching { writeArtifacts() }
            }
            runCatching { closeFixture() }
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", report.toString()) })
        }
    }

    private fun fixtures(): List<ToastTask> {
        val firstTitles = listOf("把灵感烤成清晰的周计划", "下一片吐司 · 排序目标", "保持原位 · 手势取消")
        val roots = (0 until 14).map { index ->
            ToastTask(id = "interaction-103-root-$index", title = firstTitles.getOrNull(index) ?: "普通滚动样本 ${index + 1}",
                bake = Bake.entries[index % Bake.entries.size], urgency = Urgency.TODAY,
                notes = if (index == 0) (1..24).joinToString("\n") { "第 $it 条想法：给重要的事情留出完整的一片时间。" } else "验证订单 $index",
                createdAt = 1770000000000L + index)
        }
        val children = (0..1).map { index ->
            ToastTask(id = "interaction-103-child-$index", title = "跟随父项移动的子订单 ${index + 1}", parentId = roots.first().id,
                urgency = Urgency.TODAY, createdAt = 1770000000100L + index)
        }
        return roots + children
    }

    private fun detailTitle(task: ToastTask, before: List<ToastTask>, prefix: String = "") {
        clickText(task.title)
        waitUntil("Order detail did not open") { findText("返回") != null && titleNodes().size == 1 }
        idle(350)
        val expanded = titleNode(task.title)
        val back = requiredText("返回")
        val edit = requiredText("编辑")
        val toolbarCenter = (back.bounds.centerY() + edit.bounds.centerY()) / 2f
        check(expanded.bounds.centerY() > toolbarCenter + dp(32f)) { "Expanded title is already in the toolbar: ${expanded.bounds}" }
        if (Build.VERSION.SDK_INT >= 30) check(expanded.state == "标题展开") { "Unexpected initial title state: ${expanded.state}" }
        sampleTitle("expanded", expanded)
        screenshot("${prefix}02-detail-expanded")

        val screen = screenBounds()
        val x = screen.left + screen.width() * .58f
        val startY = screen.top + screen.height() * .77f
        val endY = screen.top + screen.height() * .34f
        val samples = mutableListOf(expanded)
        var capturedTransition = false
        var capturedMiddle = false
        var capturedLate = false
        drag(Point(x, startY), Point(x, endY), holdMillis = 0, steps = 24, stepMillis = 35) { index ->
            idle(25)
            val sample = titleNode(task.title)
            samples += sample
            sampleTitle("up-$index", sample)
            val percent = Regex("过渡 (\\d+)%").find(sample.state)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            if (prefix.isNotEmpty() && !capturedMiddle && percent in 35..59) {
                screenshot("${prefix}03b-detail-title-middle"); capturedMiddle = true
            }
            if (prefix.isNotEmpty() && !capturedLate && percent in 65..95) {
                screenshot("${prefix}03c-detail-title-late"); capturedLate = true
            }
            if (!capturedTransition && sample.bounds.top < expanded.bounds.top - dp(10f) && sample.bounds.centerY() > toolbarCenter + dp(10f)) {
                screenshot("${prefix}03-detail-title-moving")
                capturedTransition = true
            }
        }
        idle(250)
        val collapsed = titleNode(task.title)
        sampleTitle("collapsed", collapsed)
        check(samples.map { it.bounds.top }.distinct().size >= 3) { "Title jumped between endpoints instead of moving through intermediate bounds" }
        check(capturedTransition) { "No visible intermediate title movement was observed" }
        check(abs(collapsed.bounds.centerY() - toolbarCenter) < dp(14f)) { "Collapsed title did not reach the toolbar: ${collapsed.bounds}, center=$toolbarCenter" }
        check(collapsed.bounds.height() < expanded.bounds.height() * .85f) { "Collapsed title did not shrink: expanded=${expanded.bounds}, collapsed=${collapsed.bounds}" }
        check(collapsed.bounds.right <= edit.bounds.left && collapsed.bounds.left >= back.bounds.right) { "Collapsed title overlaps toolbar actions" }
        if (Build.VERSION.SDK_INT >= 30) {
            check(samples.any { it.state.contains("过渡") }) { "No intermediate title state was observed" }
            check(collapsed.state == "标题折叠") { "Title did not finish collapsing: ${collapsed.state}" }
        }
        screenshot("${prefix}04-detail-collapsed")

        drag(Point(x, screen.top + screen.height() * .30f), Point(x, screen.top + screen.height() * .81f), holdMillis = 0, steps = 28, stepMillis = 30)
        idle(300)
        waitUntil("Reverse scroll did not publish restored title geometry") {
            val node = titleNode(task.title)
            abs(node.bounds.top - expanded.bounds.top) <= dp(3f) && abs(node.bounds.height() - expanded.bounds.height()) <= dp(3f)
        }
        val restored = titleNode(task.title)
        sampleTitle("restored", restored)
        check(abs(restored.bounds.top - expanded.bounds.top) <= dp(3f) && abs(restored.bounds.height() - expanded.bounds.height()) <= dp(3f)) {
            "Reverse scroll did not restore the original title geometry: ${expanded.bounds} → ${restored.bounds}"
        }
        if (Build.VERSION.SDK_INT >= 30) check(restored.state == "标题展开") { "Reverse scroll left title state ${restored.state}" }
        screenshot("${prefix}05-detail-restored")
        clickText("返回")
        waitUntil("Back did not return to the board") { titleNodes().isEmpty() && findText(task.title) != null }
        check(currentTasks() == before) { "Detail scrolling or Back mutated order data" }
        report.appendLine("PASS: one accessible title moved through ${samples.map { it.bounds.top }.distinct().size} vertical positions, shrank from ${expanded.bounds.height()}px to ${collapsed.bounds.height()}px into the toolbar, reversed to its original bounds, and Back returned without data changes")
    }

    private fun boardInteractions(original: List<ToastTask>) {
        val roots = original.filter { it.parentId == null }
        val a = roots[0]; val b = roots[1]; val c = roots[2]
        val children = original.filter { it.parentId == a.id }
        expandChildren(a, children)
        val parentBefore = requiredText(a.title).bounds
        val childBefore = children.associate { it.id to requiredText(it.title).bounds }
        val beforeDrag = currentTasks()
        var subtreeSamples = 0
        screenshot("06-board-expanded-subtree")
        val source = cardPoint(a.title)
        val destination = afterCardPoint(c.title)
        drag(source, destination, holdMillis = ViewConfiguration.getLongPressTimeout().toLong() + 140, steps = 32, stepMillis = 18) { index ->
            if (index in listOf(8, 16)) {
                idle(80)
                val parentNow = findText(a.title)
                if (parentNow != null) {
                    val parentDelta = parentNow.bounds.top - parentBefore.top
                    for (child in children) {
                        val childNow = findText(child.title) ?: continue
                        if (abs(parentDelta) > dp(14f) && childNow.bounds.height() >= childBefore.getValue(child.id).height() * .9f) {
                            val childDelta = childNow.bounds.top - childBefore.getValue(child.id).top
                            check(abs(parentDelta - childDelta) <= dp(18f)) { "Visible subtree did not follow dragged parent: parent=$parentDelta, child ${child.id}=$childDelta" }
                            subtreeSamples++
                        }
                    }
                }
                check(currentTasks() == beforeDrag) { "Reorder was persisted before the finger was released" }
                if (index == 8) screenshot("07-board-subtree-in-drag")
            }
        }
        val expectedRoots = listOf(b.id, c.id, a.id) + roots.drop(3).map { it.id }
        waitUntil("A was not inserted after C on drop") { currentTasks().filter { it.parentId == null }.map { it.id } == expectedRoots }
        idle(400)
        val afterDrag = currentTasks()
        check(afterDrag.associateBy { it.id } == original.associateBy { it.id }) { "Reordering changed task fields or parent relationships" }
        check(subtreeSamples > 0) { "No visible expanded-subtree movement sample was captured" }
        waitUntil("Reordered cards did not expose settled accessibility bounds") {
            val ab = findText(a.title)?.bounds
            val bb = findText(b.title)?.bounds
            val cb = findText(c.title)?.bounds
            ab != null && bb != null && cb != null && bb.top < cb.top && cb.top < ab.top && children.all { findText(it.title) != null }
        }
        val aBounds = requiredText(a.title).bounds
        val bBounds = requiredText(b.title).bounds
        val cBounds = requiredText(c.title).bounds
        check(bBounds.top < cBounds.top && cBounds.top < aBounds.top) { "Visible roots do not match the committed B, C, A order" }
        val childBounds = children.map { requiredText(it.title).bounds }
        check(childBounds.first().top > aBounds.top && childBounds.zipWithNext().all { (first, second) -> first.top < second.top }) {
            "Expanded children did not remain below the moved parent"
        }
        screenshot("08-board-reordered")
        report.appendLine("PASS: actual long press moved expanded A with its two visible children after B/C; $subtreeSamples visible child-motion samples followed the parent; one drop persisted B,C,A while every task field and parentId stayed unchanged")

        // Move upward across the first visible anchor, then restore the intended B,C,A order.
        val reverseOrder = listOf(c.id, b.id, a.id) + roots.drop(3).map { it.id }
        val firstTop = requiredText(b.title).bounds.top
        drag(cardPoint(c.title), cardPoint(b.title).let { Point(it.x, it.y - dp(12f)) },
            holdMillis = ViewConfiguration.getLongPressTimeout().toLong() + 140)
        idle(600)
        waitUntil("Dragging upward did not insert C before the first visible B") {
            currentTasks().filter { it.parentId == null }.map { it.id } == reverseOrder
        }
        waitUntil("Upward drag scrolled the first insertion out of view") {
            findText(c.title)?.bounds?.let { abs(it.top - firstTop) <= dp(8f) } == true && findText(b.title) != null
        }
        drag(cardPoint(b.title), cardPoint(c.title).let { Point(it.x, it.y - dp(12f)) },
            holdMillis = ViewConfiguration.getLongPressTimeout().toLong() + 140)
        idle(600)
        waitUntil("Restoring B to the first position failed") { currentTasks() == afterDrag }
        waitUntil("Restored first position did not render") {
            findText(b.title)?.bounds?.let { abs(it.top - firstTop) <= dp(8f) } == true && findText(c.title) != null
        }
        screenshot("08b-board-upward-insertion")
        report.appendLine("PASS: dragging a lower card upward before the first visible card preserved the viewport and exact insertion order, in both directions")

        drag(cardPoint(b.title), afterCardPoint(c.title), holdMillis = ViewConfiguration.getLongPressTimeout().toLong() + 140,
            terminalAction = MotionEvent.ACTION_CANCEL)
        idle(500)
        check(currentTasks() == afterDrag && titleNodes().isEmpty()) { "Cancelling a long drag changed data or opened detail" }
        screenshot("09-board-cancelled")
        report.appendLine("PASS: ACTION_CANCEL after a real long-press drag left order, status and hierarchy unchanged")

        clickText(c.title)
        waitUntil("A short card tap no longer opens detail") { titleNodes().size == 1 && titleNodes().single().text == c.title }
        clickText("返回")
        waitUntil("Short-tap detail did not close") { titleNodes().isEmpty() && findText(c.title) != null }
        check(currentTasks() == afterDrag) { "Short card tap changed order data" }

        val topBefore = requiredText(b.title).bounds
        val scrollSource = cardPoint(a.title)
        val scrollEnd = Point(scrollSource.x, max(screenBounds().top + dp(140f), scrollSource.y - dp(170f)))
        drag(scrollSource, scrollEnd, holdMillis = 0, steps = 22, stepMillis = 10)
        idle(300)
        val topAfter = findText(b.title)?.bounds
        check(topAfter == null || abs(topAfter.top - topBefore.top) >= dp(20f)) { "Ordinary vertical swipe did not scroll the board" }
        check(currentTasks() == afterDrag && titleNodes().isEmpty()) { "Ordinary vertical scroll triggered reordering, completion or detail" }
        screenshot("10-board-normal-scroll")
        report.appendLine("PASS: short tap still opened detail; a short-press vertical swipe scrolled without starting a drag or changing orders")

        closeFixture()
        val reopened = openFixture()
        check(reopened.repository.tasks.value == afterDrag) { "Reopening the fixture database lost the committed order" }
        waitUntil("Persisted order did not render") { findText(b.title) != null && findText(c.title) != null }
        check(requiredText(b.title).bounds.top < requiredText(c.title).bounds.top) { "Reopened board did not render saved order" }
        report.appendLine("PASS: finishing the Activity and reopening its cache database preserved the exact reordered task snapshot")

        val edgeSource = cardPoint(b.title)
        val edgeTarget = Point(edgeSource.x, screenBounds().bottom - dp(135f))
        val edgeDown = SystemClock.uptimeMillis()
        single(edgeDown, MotionEvent.ACTION_DOWN, edgeSource)
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout().toLong() + 140)
        for (step in 1..24) {
            single(edgeDown, MotionEvent.ACTION_MOVE, Point(edgeSource.x, edgeSource.y + (edgeTarget.y - edgeSource.y) * step / 24f))
            SystemClock.sleep(20)
        }
        repeat(24) {
            single(edgeDown, MotionEvent.ACTION_MOVE, edgeTarget)
            SystemClock.sleep(80)
        }
        check(findText(roots[10].title) != null || findText(roots[11].title) != null || findText(roots[12].title) != null) {
            "Holding a lifted card near the bottom edge did not reveal distant rows"
        }
        check(currentTasks() == afterDrag) { "Edge auto-scroll persisted an unfinished drag" }
        screenshot("10b-board-edge-scroll")
        single(edgeDown, MotionEvent.ACTION_CANCEL, edgeTarget)
        idle(600)
        check(currentTasks() == afterDrag && titleNodes().isEmpty()) { "Cancelling an edge-scroll drag changed data or opened detail" }
        closeFixture()
        openFixture()
        waitUntil("Board did not reopen after edge scroll") { findText(b.title) != null }
        report.appendLine("PASS: holding at the bottom edge revealed distant rows without writing data; cancelling and reopening preserved the exact order")

        val swipeStart = cardPoint(b.title)
        val swipeEnd = Point(min(screenBounds().right - dp(20f), swipeStart.x + dp(155f)), swipeStart.y)
        drag(swipeStart, swipeEnd, holdMillis = 0, steps = 24, stepMillis = 12)
        waitUntil("Right swipe no longer completes an order") { currentTasks().find { it.id == b.id }?.status == TaskStatus.DONE }
        val afterSwipe = currentTasks()
        check(afterSwipe.map { it.id } == afterDrag.map { it.id }) { "Right swipe unexpectedly reordered tasks" }
        for (task in afterSwipe) {
            val before = afterDrag.single { it.id == task.id }
            if (task.id == b.id) {
                check(task.completedAt != null && task.copy(status = before.status, completedAt = before.completedAt) == before) { "Right swipe changed fields other than completion" }
            } else check(task == before) { "Right swipe changed a different order: ${task.id}" }
        }
        check(titleNodes().isEmpty()) { "Right swipe opened detail instead of completing" }
        idle(400)
        val shortStart = cardPoint(c.title)
        drag(shortStart, Point(shortStart.x + dp(28f), shortStart.y), holdMillis = 0, steps = 12, stepMillis = 12)
        idle(500)
        check(currentTasks() == afterSwipe && titleNodes().isEmpty()) { "Subthreshold horizontal swipe changed data or opened detail" }
        screenshot("11-board-right-swipe")
        report.appendLine("PASS: right swipe completed only its target, retained order and hierarchy, and a subthreshold swipe made no mutation")

        closeFixture()
        check(openFixture().repository.tasks.value == afterSwipe) { "Final reorder/completion snapshot was not durable after a second reopen" }
        File(directory, "persisted-order.json").writeText(JSONObject().apply {
            put("rootOrder", JSONArray(expectedRoots))
            put("tasks", JSONArray().apply { afterSwipe.forEach { put(JSONObject().put("id", it.id).put("parentId", it.parentId ?: JSONObject.NULL).put("status", it.status.name)) } })
        }.toString(2))
        report.appendLine("PASS: final completion and reordered hierarchy survived a second database reopen")
    }

    private fun expandChildren(parent: ToastTask, children: List<ToastTask>) {
        if (children.all { findText(it.title) != null }) return
        val expander = nodes().firstOrNull { it.text.contains("${children.size} 个子订单") }
            ?: error("Expand control missing for ${parent.title}")
        tap(Point(expander.bounds.left + min(dp(55f), expander.bounds.width() * .35f), expander.bounds.exactCenterY()))
        waitUntil("Expanded child rows missing") { children.all { findText(it.title) != null } }
        idle(250)
    }

    private fun openFixture(): UiFixtureActivity {
        val activity = startActivitySync(Intent(targetContext, UiFixtureActivity::class.java)
            .putExtra("run", run).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as UiFixtureActivity
        fixture = activity
        runBlocking { withTimeout(5_000) { activity.repository.ready.first { it } } }
        check(activity.repository.error.value == null) { activity.repository.error.value.orEmpty() }
        idle(400)
        return activity
    }

    private fun closeFixture() {
        val activity = fixture ?: return
        main { activity.finish() }
        idle(250)
        fixture = null
    }

    private fun currentTasks() = checkNotNull(fixture).repository.tasks.value.toList()

    private data class UiNode(val text: String, val description: String, val state: String, val bounds: Rect)
    private data class Point(val x: Float, val y: Float)

    private fun nodes(): List<UiNode> {
        // Read the current geometry after Compose placements instead of cached AX nodes.
        if (Build.VERSION.SDK_INT >= 33) uiAutomation.clearCache()
        val result = ArrayList<UiNode>()
        fun visit(node: AccessibilityNodeInfo?) {
            if (node == null || result.size > 1500) return
            val bounds = Rect().also { node.getBoundsInScreen(it) }
            if (node.isVisibleToUser && !bounds.isEmpty) result += UiNode(node.text?.toString().orEmpty(), node.contentDescription?.toString().orEmpty(),
                if (Build.VERSION.SDK_INT >= 30) node.stateDescription?.toString().orEmpty() else "", bounds)
            for (index in 0 until node.childCount) visit(node.getChild(index))
        }
        visit(uiAutomation.rootInActiveWindow)
        return result
    }

    private fun findText(text: String): UiNode? {
        val all = nodes()
        return all.firstOrNull { it.text == text || it.description == text }
            ?: all.firstOrNull { text in it.text.split('\n') }
    }
    private fun requiredText(text: String): UiNode {
        var found = findText(text)
        waitUntil("Visible UI text missing: $text") { found = findText(text); found != null }
        return checkNotNull(found)
    }
    private fun titleNodes() = nodes().filter { it.description == "订单标题" }
    private fun titleNode(title: String): UiNode {
        val all = nodes()
        val titles = all.filter { it.description == "订单标题" }
        check(titles.size == 1) { "Expected one accessible moving title, found ${titles.size}" }
        check(titles.single().text == title) { "Moving title text changed: ${titles.single().text}" }
        check(all.count { it.text == title } == 1) { "Duplicate accessible order titles are visible" }
        return titles.single()
    }

    private fun clickText(text: String) {
        var previous: Rect? = null
        waitUntil("Cannot click stable UI target: $text") {
            val found = findText(text)
            if (found != null && found.bounds == previous) {
                tap(Point(found.bounds.exactCenterX(), found.bounds.exactCenterY()))
                true
            } else { previous = found?.bounds; false }
        }
        idle(150)
    }

    private fun cardPoint(title: String): Point = requiredText(title).bounds.let {
        Point(it.left + min(dp(52f), it.width() * .35f), min(it.bottom - dp(5f), it.top + dp(22f)))
    }
    private fun afterCardPoint(title: String): Point = requiredText(title).bounds.let {
        Point(it.left + min(dp(52f), it.width() * .35f), it.bottom - min(dp(10f), it.height() * .1f))
    }

    private fun screenBounds(): Rect {
        val result = Rect()
        main {
            val view = checkNotNull(fixture).window.decorView
            val location = IntArray(2); view.getLocationOnScreen(location)
            result.set(location[0], location[1], location[0] + view.width, location[1] + view.height)
        }
        return result
    }

    private fun drag(start: Point, end: Point, holdMillis: Long, steps: Int = 28, stepMillis: Long = 18,
        terminalAction: Int = MotionEvent.ACTION_UP, sample: (Int) -> Unit = {}) {
        val down = SystemClock.uptimeMillis()
        single(down, MotionEvent.ACTION_DOWN, start)
        if (holdMillis > 0) SystemClock.sleep(holdMillis)
        for (step in 1..steps) {
            val fraction = step.toFloat() / steps
            single(down, MotionEvent.ACTION_MOVE, Point(start.x + (end.x - start.x) * fraction, start.y + (end.y - start.y) * fraction))
            SystemClock.sleep(stepMillis)
            sample(step)
        }
        // Stop at the drop point so these assertions exercise position, rather than a residual fling.
        SystemClock.sleep(170)
        single(down, MotionEvent.ACTION_MOVE, end)
        single(down, terminalAction, end)
    }

    private fun tap(point: Point) {
        val down = SystemClock.uptimeMillis()
        single(down, MotionEvent.ACTION_DOWN, point)
        SystemClock.sleep(60)
        single(down, MotionEvent.ACTION_UP, point)
    }

    private fun single(down: Long, action: Int, point: Point) {
        val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
        val coordinates = arrayOf(MotionEvent.PointerCoords().apply {
            x = point.x; y = point.y; pressure = if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) 0f else 1f; size = .1f
        })
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, properties, coordinates, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        try { check(uiAutomation.injectInputEvent(event, true)) { "OS rejected touch action $action" } } finally { event.recycle() }
    }

    private fun sampleTitle(phase: String, node: UiNode) {
        titleSamples.put(JSONObject().put("phase", phase).put("state", node.state)
            .put("bounds", JSONArray(listOf(node.bounds.left, node.bounds.top, node.bounds.right, node.bounds.bottom))))
    }
    private fun writeArtifacts() {
        File(directory, "interaction-report.txt").writeText(report.toString())
        File(directory, "title-motion.json").writeText(JSONObject().put("density", density).put("samples", titleSamples).toString(2))
    }
    private fun screenshot(name: String) {
        val bitmap = checkNotNull(uiAutomation.takeScreenshot()) { "Could not capture screenshot $name" }
        try { File(directory, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } } finally { bitmap.recycle() }
    }
    private fun waitUntil(message: String, timeoutMillis: Long = 5_000, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMillis
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        error(message)
    }
    private fun main(block: () -> Unit) {
        var failure: Throwable? = null
        runOnMainSync { try { block() } catch (error: Throwable) { failure = error } }
        failure?.let { throw it }
    }
    private fun idle(millis: Long) { waitForIdleSync(); SystemClock.sleep(millis); waitForIdleSync() }
}
