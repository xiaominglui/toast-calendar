package com.toastcalendar.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File

/** Exercises the real screens and repository with a synthetic model response. */
class AiBreakdownInstrumentation : Instrumentation() {
    private val parentTitle = "AI 演示 · 筹备生日聚会"
    private lateinit var activity: UiFixtureActivity
    private lateinit var evidence: File

    private var longReview = false
    override fun onCreate(arguments: Bundle?) {
        longReview = arguments?.getString("gestureRegression") == "true"
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        try {
            check(Build.HARDWARE in setOf("ranchu", "goldfish"))
            evidence = File(checkNotNull(targetContext.getExternalFilesDir(null)), if (longReview) "verification-1.6.1" else "verification-1.6.0").apply { mkdirs() }
            uiAutomation.serviceInfo = uiAutomation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            activity = startActivitySync(Intent(targetContext, UiFixtureActivity::class.java)
                .putExtra("run", SystemClock.uptimeMillis()).putExtra("aiFixture", true).putExtra("longAiFixture", longReview)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as UiFixtureActivity
            click(parentTitle)
            revealBreakdown()
            click("AI 拆分")
            click("配置 AI 连接")
            await("Settings not displayed") { find("保存连接") != null }
            val key = awaitNode { it.isEditable && it.isPassword }
            check(key.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "fixture-api-key")
            })) { "API Key field rejected input" }
            click("测试连接")
            await("Synthetic test did not complete") { scan { it.text?.toString()?.contains("模型返回了有效的测试建议") == true } != null }
            click("保存连接")
            await("Return to the original order failed") { find("生成建议") != null }
            click("生成建议")
            if (longReview) {
                verifyReviewGestures()
                finish(Activity.RESULT_OK, Bundle().apply {
                    putString("stream", "PASS: long suggestion list scrolled both ways, stayed still at its boundary, survived a downward swipe, and restored the same choices after close, back, and recreation.\n")
                })
                return
            }
            await("Suggestion list not displayed") { find("已选 3 / 3") != null }
            check(activity.repository.tasks.value.size == 1) { "Generation wrote an unconfirmed order" }
            screenshot("suggestion-preview")
            click("确定菜单和预算")
            await("Selection count did not update") { find("添加 2 项") != null }
            click("添加 2 项")
            await("Selected child orders were not committed") { activity.repository.tasks.value.size == 3 }
            val tasks = activity.repository.tasks.value
            val parent = tasks.single { it.title == parentTitle }
            check(tasks.filter { it.parentId == parent.id }.map { it.title } == listOf("确认到场人数", "采购食材和饮品"))
            check(tasks.none { it.title == "确定菜单和预算" })
            check(tasks.single { it.title == "确认到场人数" }.notes == "收齐回复并记录忌口")
            // Wait for the sheet animation before interacting with the order detail again.
            await("Review sheet did not close") { find("添加 2 项") == null && find("编辑") != null }
            // Generate again after confirming. The accepted suggestions are now deduplicated locally.
            revealBreakdown()
            click("AI 拆分")
            click("生成建议")
            await("Already-created steps were not filtered") { find("添加 1 项") != null }
            check(find("确定菜单和预算") != null && find("采购食材和饮品") == null)
            click("关闭")
            check(activity.repository.tasks.value.size == 3)
            finish(Activity.RESULT_OK, Bundle().apply {
                putString("stream", "PASS: configured encrypted connection, tested with sample, previewed synthetic suggestions, added only selected children and filtered existing steps on regeneration\n")
            })
        } catch (failure: Throwable) {
            if (::evidence.isInitialized) runCatching { screenshot("fixture-failure") }
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", "FAIL: ${failure.stackTraceToString()}\n") })
        }
    }

    private fun verifyReviewGestures() {
        await("Long result did not display") { find("添加 8 项") != null && find("建议步骤 1") != null }
        // Wait for generation's remeasurement and the sheet's entrance animation to settle.
        val (header, footer) = settledControls()
        val x = (header.left + footer.left) * .5f
        val upper = header.bottom + 125f
        val lower = footer.top - 65f
        val top = bounds("更换连接")
        // Exercise real touch dispatch, including deltas past the first and last items.
        swipe(x, lower, upper)
        await("List did not scroll toward the final steps") { find("更换连接") == null }
        assertControls(header, footer)
        repeat(4) { swipe(x, upper, lower, sample = { assertControls(header, footer) }) }
        await("Could not return to the top of the list") { find("建议步骤 1") != null && find("更换连接") != null }
        check(bounds("更换连接").sameOrigin(top)) { "Top did not return to the original position" }
        swipe(x, upper, lower, sample = {
            assertControls(header, footer)
            check(bounds("更换连接").sameOrigin(top)) { "The contents moved at the upper boundary" }
        })
        assertControls(header, footer)
        check(bounds("更换连接").sameOrigin(top))
        click("建议步骤 1")
        await("Selection not updated") { find("添加 7 项") != null }
        screenshot("suggestion-preview")
        click("关闭")
        await("Close did not return to details") { find("添加 7 项") == null }
        revealBreakdown()
        click("AI 拆分")
        await("Close lost the generated result or checkbox state") { find("添加 7 项") != null && find("建议步骤 1") != null }
        sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        await("Back did not dismiss the result sheet") { find("添加 7 项") == null }
        revealBreakdown()
        click("AI 拆分")
        await("Back lost the choices") { find("添加 7 项") != null }
        runOnMainSync { activity.recreate() }
        await("Recreation lost the reviewed list") { find("添加 7 项") != null && find("建议步骤 1") != null }
        check(UiFixtureActivity.current?.repository?.tasks?.value?.size == 1)
    }

    private fun settledControls(): Pair<Rect, Rect> {
        var last = bounds("关闭") to bounds("添加 8 项")
        var stableSince = SystemClock.uptimeMillis()
        await("Sheet position never settled") {
            val measured = bounds("关闭") to bounds("添加 8 项")
            if (measured != last) {
                last = measured
                stableSince = SystemClock.uptimeMillis()
            }
            SystemClock.uptimeMillis() - stableSince >= 450
        }
        return last
    }

    private fun assertControls(header: Rect, footer: Rect) {
        val measuredHeader = bounds("关闭")
        val measuredFooter = bounds("添加 8 项")
        // Android accessibility may clip the measured icon when neighboring content scrolls.
        // Compare origins so clipping does not count as movement.
        check(measuredHeader.sameOrigin(header) && measuredFooter.sameOrigin(footer)) {
            "Sheet controls moved: $header -> $measuredHeader, $footer -> $measuredFooter"
        }
    }

    private fun Rect.sameOrigin(other: Rect): Boolean = left == other.left && top == other.top

    private fun bounds(label: String): Rect = Rect().also { checkNotNull(find(label)) { label }.getBoundsInScreen(it) }

    private fun swipe(x: Float, from: Float, to: Float, sample: (() -> Unit)? = null) {
        val start = SystemClock.uptimeMillis()
        for (index in 0..10) {
            val action = when (index) { 0 -> MotionEvent.ACTION_DOWN; 10 -> MotionEvent.ACTION_UP; else -> MotionEvent.ACTION_MOVE }
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, from + (to - from) * index / 10f, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            uiAutomation.injectInputEvent(event, true)
            event.recycle()
            SystemClock.sleep(28)
            if (index in listOf(4, 8)) sample?.invoke()
        }
        SystemClock.sleep(450)
    }

    private fun revealBreakdown() {
        val metrics = targetContext.resources.displayMetrics
        val x = metrics.widthPixels * .5f
        repeat(5) {
            if (find("AI 拆分") != null) return
            swipe(x, metrics.heightPixels * .77f, metrics.heightPixels * .32f)
        }
        check(find("AI 拆分") != null) { "AI 拆分 entry not visible" }
    }

    private fun screenshot(name: String) {
        File(evidence, "$name.png").outputStream().use {
            check(uiAutomation.takeScreenshot()?.compress(Bitmap.CompressFormat.PNG, 100, it) == true)
        }
    }

    private fun click(label: String) {
        var node: AccessibilityNodeInfo? = null
        await("UI element not visible: $label") { find(label).also { node = it } != null }
        var target = node
        while (target != null) {
            if (target.isClickable && target.isEnabled && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            target = target.parent
        }
        error("Cannot click $label")
    }

    private fun find(label: String) = scan { it.text?.toString() == label || it.contentDescription?.toString() == label }

    private fun awaitNode(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        var result: AccessibilityNodeInfo? = null
        await("UI element not visible") { scan(predicate).also { result = it } != null }
        return checkNotNull(result)
    }

    private fun scan(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.isVisibleToUser && predicate(node)) return node
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let { child -> visit(child)?.let { return it } }
            }
            return null
        }
        return uiAutomation.rootInActiveWindow?.let(::visit)
            ?: uiAutomation.windows.asReversed().firstNotNullOfOrNull { it.root?.let(::visit) }
    }

    private fun await(message: String, test: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 12_000
        do {
            if (test()) return
            SystemClock.sleep(100)
        } while (SystemClock.uptimeMillis() < deadline)
        error(message)
    }
}
