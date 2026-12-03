package com.toastcalendar.app.data

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import org.json.JSONObject

/** Kept in one nullable column, so installing this release never rewrites legacy task values. */
internal fun RepeatRule.toStorageJson(): String = JSONObject().apply {
    put("version", if (hasCustomDate) 2 else 1)
    put("unit", unit.name)
    put("interval", interval)
    untilDate?.let { put("until", it.toString()) }
    count?.let { put("count", it) }
    weekday?.let { put("weekday", it.value) }
    monthDay?.let { put("monthDay", it) }
    yearMonth?.let { put("yearMonth", it.value) }
}.toString()

internal fun repeatRuleFromStorage(value: String): RepeatRule = JSONObject(value).let { json ->
    val version = json.getInt("version")
    require(version in 1..2) { uiText(R.string.loc_recurrence_storage_570ea86d, "无法读取此版本的重复规则") }
    fun customInt(key: String): Int? = if (version == 2 && !json.isNull(key)) json.getInt(key) else null
    RepeatRule(
        unit = RepeatUnit.valueOf(json.getString("unit")),
        interval = json.getInt("interval"),
        untilDate = if (json.has("until") && !json.isNull("until")) LocalDate.parse(json.getString("until")) else null,
        count = if (json.has("count") && !json.isNull("count")) json.getInt("count") else null,
        weekday = customInt("weekday")?.let(DayOfWeek::of),
        monthDay = customInt("monthDay"),
        yearMonth = customInt("yearMonth")?.let(Month::of),
    )
}

/** Pure mutations: future dates stay virtual; only an action on an instance creates an exception. */
internal object RepeatChanges {
    private fun ToastTask.storedParent(tasks: List<ToastTask>): ToastTask {
        val parent = parentId ?: return this
        val persisted = tasks.find { it.id == parent }
        if (persisted != null) return if (persisted.repeatSeriesId == null) this else copy(parentId = persisted.repeatSeriesId)
        val resolved = resolveOccurrence(tasks, parent) ?: throw IllegalArgumentException(uiText(R.string.loc_recurrence_storage_472b6c8f, "父订单已不存在，请重新选择"))
        return copy(parentId = resolved.repeatSeriesId ?: resolved.id)
    }

    fun save(task: ToastTask, tasks: List<ToastTask>, nowMillis: Long = System.currentTimeMillis()): List<ToastTask> =
        if (task.repeatSeriesId != null) saveOccurrence(task, tasks, nowMillis)
        else if (task.repeatRule != null || tasks.any { it.id == task.id && it.repeatRule != null }) saveSeries(task, tasks, nowMillis)
        else TaskRules.saveTask(task.storedParent(tasks), tasks, nowMillis)

    fun saveOccurrence(task: ToastTask, tasks: List<ToastTask>, nowMillis: Long = System.currentTimeMillis()): List<ToastTask> {
        val seriesId = task.repeatSeriesId ?: throw IllegalArgumentException(uiText(R.string.loc_recurrence_storage_19a9d4da, "这张订单不属于重复系列"))
        val date = task.repeatOccurrenceDate ?: throw IllegalArgumentException(uiText(R.string.loc_recurrence_storage_ef4d15f0, "缺少本次订单的原始日期"))
        val template = tasks.find { it.id == seriesId && it.repeatRule != null }
            ?: throw IllegalArgumentException(uiText(R.string.loc_recurrence_storage_ecf29589, "这组重复订单已不存在"))
        require(task.id == occurrenceId(seriesId, date)) { uiText(R.string.loc_recurrence_storage_f62d30c6, "本次订单标识与重复日期不一致") }
        require(task.repeatRule == null) { uiText(R.string.loc_recurrence_storage_58714c46, "请在整组订单中修改重复规则") }
        val previous = tasks.find { it.id == task.id }
        require(previous != null || resolveOccurrence(tasks, task.id) != null) { uiText(R.string.loc_recurrence_storage_074eb5ae, "本次日期已不属于这组重复订单") }
        if (task.status == TaskStatus.DONE) {
            val blocked = TaskRules.blockingDescendants(template.id, tasks)
            require(blocked.isEmpty()) { uiText(R.string.loc_recurrence_storage_680460f8, "还有 %1\$s 个子订单未完成，请先完成：%2\$s", blocked.size, blocked.take(3).joinToString("、") { it.title }) }
        }
        val normalized = task.copy(repeatRule = null, repeatCancelled = false).storedParent(tasks)
        require(normalized.parentId != seriesId && TaskRules.descendants(seriesId, tasks).none { it.id == normalized.parentId }) { uiText(R.string.loc_recurrence_storage_7e239ff0, "不能把本次订单放到自己的子订单下面") }
        return updateFiniteSeries(TaskRules.saveTask(normalized, tasks, nowMillis), seriesId, nowMillis)
    }

    fun saveSeries(task: ToastTask, tasks: List<ToastTask>, nowMillis: Long = System.currentTimeMillis()): List<ToastTask> {
        require(task.repeatSeriesId == null && task.repeatOccurrenceDate == null && !task.repeatCancelled) { uiText(R.string.loc_recurrence_storage_1911d7ef, "请选择整组订单后修改") }
        val previous = tasks.find { it.id == task.id }
        var current = tasks
        if (previous?.repeatRule != null && task.repeatRule == null) {
            // Historical edits and completions remain real orders when the user stops repeating.
            current = tasks.filterNot { it.repeatSeriesId == task.id && it.repeatCancelled }.map {
                if (it.repeatSeriesId == task.id) it.copy(repeatSeriesId = null, repeatOccurrenceDate = null, repeatCancelled = false) else it
            }
        }
        val normalized = task.storedParent(current).let {
            if (it.repeatRule != null && it.status == TaskStatus.DONE && previous?.repeatRule == null) it.copy(status = TaskStatus.PENDING, completedAt = null) else it
        }
        val saved = TaskRules.saveTask(normalized, current, nowMillis)
        return if (normalized.repeatRule == null) saved else updateFiniteSeries(saved, normalized.id, nowMillis)
    }

    fun toggleComplete(id: String, tasks: List<ToastTask>, nowMillis: Long = System.currentTimeMillis()): List<ToastTask> {
        val task = resolveOccurrence(tasks, id) ?: throw IllegalArgumentException(uiText(R.string.loc_order_space_transfer_aa4879f9, "这张订单已不存在"))
        require(task.repeatRule == null) { uiText(R.string.loc_recurrence_storage_08eb9b2a, "请选择本次重复订单后操作") }
        return save(task.copy(status = if (task.status == TaskStatus.DONE) TaskStatus.PENDING else TaskStatus.DONE), tasks, nowMillis)
    }

    fun deleteOccurrence(id: String, tasks: List<ToastTask>, promoteChildren: Boolean = false): List<ToastTask> {
        val task = resolveOccurrence(tasks, id) ?: throw IllegalArgumentException(uiText(R.string.loc_order_space_transfer_aa4879f9, "这张订单已不存在"))
        if (task.repeatRule != null) return deleteSeries(task.id, tasks, promoteChildren)
        val seriesId = task.repeatSeriesId ?: return deleteOrdinary(id, tasks, promoteChildren)
        val cancelled = task.copy(repeatCancelled = true, repeatRule = null)
        val changed = if (tasks.any { it.id == id }) tasks.map { if (it.id == id) cancelled else it } else tasks + cancelled
        return updateFiniteSeries(changed, seriesId)
    }

    /** Cascading a normal hierarchy also removes exceptions owned by any deleted series. */
    private fun deleteOrdinary(id: String, tasks: List<ToastTask>, promoteChildren: Boolean): List<ToastTask> {
        val deletedIds = if (promoteChildren) setOf(id) else TaskRules.descendants(id, tasks).mapTo(mutableSetOf(id)) { it.id }
        val changed = TaskRules.deleteTask(id, tasks, promoteChildren)
        return changed.filterNot { it.repeatSeriesId in deletedIds }
    }

    fun deleteSeries(id: String, tasks: List<ToastTask>, promoteChildren: Boolean = false): List<ToastTask> {
        val seriesId = resolveOccurrence(tasks, id)?.let { it.repeatSeriesId ?: it.id }
            ?: throw IllegalArgumentException(uiText(R.string.loc_recurrence_storage_ecf29589, "这组重复订单已不存在"))
        require(tasks.any { it.id == seriesId && it.repeatRule != null }) { uiText(R.string.loc_recurrence_storage_1cf6e28f, "这张订单不是重复系列") }
        return deleteOrdinary(seriesId, tasks, promoteChildren)
    }

    fun persistedOrderId(id: String, tasks: List<ToastTask>): String {
        val task = resolveOccurrence(tasks, id) ?: throw IllegalArgumentException(uiText(R.string.loc_order_space_transfer_aa4879f9, "这张订单已不存在"))
        return task.repeatSeriesId ?: task.id
    }

    /** Work is bounded by stored exceptions, even if a rule ends billions of years later. */
    private fun updateFiniteSeries(tasks: List<ToastTask>, seriesId: String, nowMillis: Long = System.currentTimeMillis()): List<ToastTask> {
        val template = tasks.find { it.id == seriesId } ?: return tasks
        val rule = template.repeatRule ?: return tasks
        val anchor = template.scheduleDate ?: return tasks
        val resolvedDates = tasks.asSequence().filter { it.repeatSeriesId == seriesId && (it.repeatCancelled || it.status == TaskStatus.DONE) }
            .mapNotNull { it.repeatOccurrenceDate }.toHashSet()
        val finite = rule.count != null || rule.untilDate != null
        val expected = if (finite) occurrenceDates(rule, anchor, anchor, rule.untilDate ?: LocalDate.MAX, resolvedDates.size + 1) else emptyList()
        val allDone = finite && expected.isNotEmpty() && expected.size <= resolvedDates.size && expected.all { it in resolvedDates } && TaskRules.blockingDescendants(seriesId, tasks).isEmpty()
        val status = if (allDone) TaskStatus.DONE else if (template.status == TaskStatus.DONE) TaskStatus.PENDING else template.status
        if (status == template.status) return tasks
        return TaskRules.saveTask(template.copy(status = status, completedAt = if (allDone) nowMillis else null), tasks, nowMillis)
    }
}
