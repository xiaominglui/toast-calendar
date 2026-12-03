package com.toastcalendar.app.data

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.TemporalAdjusters

/** Pure business rules shared by the repository, the calendar and unit tests. */
object TaskRules {
    fun descendants(id: String, tasks: List<ToastTask>): List<ToastTask> {
        val children = tasks.groupBy { it.parentId }
        val visited = mutableSetOf(id)
        val result = mutableListOf<ToastTask>()
        val queue = ArrayDeque<String>().apply { add(id) }
        while (queue.isNotEmpty()) {
            children[queue.removeFirst()].orEmpty().forEach { child ->
                if (visited.add(child.id)) {
                    result += child
                    queue.add(child.id)
                }
            }
        }
        return result.toList()
    }

    fun ancestors(id: String, tasks: List<ToastTask>): List<ToastTask> {
        val byId = tasks.associateBy { it.id }
        val visited = mutableSetOf(id)
        val result = mutableListOf<ToastTask>()
        var parentId = byId[id]?.parentId
        while (parentId != null && visited.add(parentId)) {
            val parent = byId[parentId] ?: break
            result += parent
            parentId = parent.parentId
        }
        return result.toList()
    }

    fun validParents(id: String, tasks: List<ToastTask>): List<ToastTask> {
        val forbidden = descendants(id, tasks).mapTo(mutableSetOf(id)) { it.id }
        return tasks.filterNot { it.id in forbidden }
    }

    fun blockingDescendants(id: String, tasks: List<ToastTask>): List<ToastTask> =
        descendants(id, tasks).filter { !it.repeatCancelled && it.status != TaskStatus.DONE }

    fun validate(task: ToastTask, tasks: List<ToastTask>) {
        require(task.id.isNotBlank()) { uiText(R.string.loc_task_rules_f1a6191f, "订单标识不能为空") }
        require(task.title.isNotBlank()) { uiText(R.string.loc_task_rules_0d0d2cff, "请填写订单名称") }
        require(task.quantity == null || task.quantity > 0) { uiText(R.string.loc_task_rules_772d9dd8, "吐司片数必须大于 0") }
        task.alertSettings?.let { settings -> validateAlertSettings(settings)?.let { throw IllegalArgumentException(it) } }
        require(task.parentId != task.id) { uiText(R.string.loc_task_rules_25c2c3f4, "不能把订单放到自己下面") }
        task.parentId?.let { parent ->
            require(tasks.any { it.id == parent }) { uiText(R.string.loc_recurrence_storage_472b6c8f, "父订单已不存在，请重新选择") }
            require(descendants(task.id, tasks).none { it.id == parent }) { uiText(R.string.loc_task_rules_7c6b294e, "不能把订单移到自己的子订单下面") }
        }
        task.repeatRule?.let { rule ->
            require(task.scheduleDate != null) { uiText(R.string.loc_task_rules_bf1bb5aa, "请先设置重复订单的开始日期") }
            val first = requireNotNull(rule.firstOccurrenceDate(task.scheduleDate)) { uiText(R.string.loc_task_rules_fc5d0bfe, "找不到首次重复日期") }
            require(rule.untilDate == null || rule.untilDate >= first) { uiText(R.string.loc_task_rules_2d96b61c, "结束重复日期不能早于首次订单") }
            require(task.repeatSeriesId == null && task.repeatOccurrenceDate == null && !task.repeatCancelled) { uiText(R.string.loc_task_rules_acce44c4, "本次订单不能同时设置整组重复规则") }
        }
        require((task.repeatSeriesId == null) == (task.repeatOccurrenceDate == null)) { uiText(R.string.loc_data_backup_1dbeb333, "重复订单的系列和日期信息不完整") }
        require(!task.repeatCancelled || task.repeatSeriesId != null) { uiText(R.string.loc_task_rules_95a69a1a, "仅重复订单可以跳过本次") }
        val hasSchedule = task.scheduleDate != null || task.scheduleEndDate != null || task.startMinute != null || task.endMinute != null || task.allDay
        if (hasSchedule) {
            require(task.scheduleDate != null) { uiText(R.string.loc_task_rules_8bb1ff91, "请选择开始日期") }
            require(task.scheduleEndDate == null || !task.scheduleEndDate.isBefore(task.scheduleDate)) { uiText(R.string.loc_task_rules_4abaf147, "结束日期不能早于开始日期") }
            require(task.startMinute == null || task.startMinute in 0..1439) { uiText(R.string.loc_schedule_range_7742e55b, "开始时间需要在 00:00–23:59 内") }
            require(task.endMinute == null || task.endMinute in 0..1440) { uiText(R.string.loc_task_rules_9484856c, "结束时间需要在 00:00–24:00 内") }
            if (task.allDay) require(task.startMinute == null && task.endMinute == null) { uiText(R.string.loc_task_rules_a590e6f2, "全天订单不需要开始和结束时间") }
            require(task.endMinute == null || task.startMinute != null) { uiText(R.string.loc_task_rules_61c0dee7, "请先设置开始时间") }
            require(task.startMinute == null || task.scheduleEndDate == null || task.endMinute != null) { uiText(R.string.loc_task_rules_0bf00e8f, "设置结束日期后，请补充结束时间") }
            if (task.startMinute != null && task.endMinute != null) {
                require(task.scheduledDurationMinutes!! > 0) { uiText(R.string.loc_schedule_range_ed24bc5b, "结束时间需要晚于开始时间") }
            }
        }
        if (task.scheduleDate != null && task.deadline != null) {
            require(!task.scheduleDate.isAfter(task.deadline)) { uiText(R.string.loc_task_rules_c2a31376, "计划日期不能晚于截止日期") }
            require(task.lastScheduledDate?.isAfter(task.deadline) != true) { uiText(R.string.loc_task_rules_40d026ab, "结束日期不能晚于截止日期") }
        }
    }

    fun saveTask(task: ToastTask, tasks: List<ToastTask>, nowMillis: Long = System.currentTimeMillis()): List<ToastTask> {
        validate(task, tasks)
        val previous = tasks.find { it.id == task.id }
        val normalized = task.copy(
            title = task.title.trim(),
            alertSettings = task.alertSettings?.normalized(),
            createdAt = previous?.createdAt ?: task.createdAt,
            completedAt = if (task.status == TaskStatus.DONE) task.completedAt ?: nowMillis else null,
        )
        var updated = if (previous == null) tasks + normalized else tasks.map { if (it.id == task.id) normalized else it }
        if (normalized.status == TaskStatus.DONE) {
            val blocked = blockingDescendants(normalized.id, updated)
            require(blocked.isEmpty()) { uiText(R.string.loc_recurrence_storage_680460f8, "还有 %1\$s 个子订单未完成，请先完成：%2\$s", blocked.size, blocked.take(3).joinToString("、") { it.title }) }
        } else {
            val parents = ancestors(normalized.id, updated).mapTo(mutableSetOf()) { it.id }
            updated = updated.map { if (it.id in parents && it.status == TaskStatus.DONE) it.copy(status = TaskStatus.PENDING, completedAt = null) else it }
        }
        return updated.toList()
    }

    fun toggleCompletion(id: String, tasks: List<ToastTask>, nowMillis: Long = System.currentTimeMillis()): List<ToastTask> {
        val task = tasks.find { it.id == id } ?: throw IllegalArgumentException(uiText(R.string.loc_order_space_transfer_aa4879f9, "这张订单已不存在"))
        return saveTask(task.copy(status = if (task.status == TaskStatus.DONE) TaskStatus.PENDING else TaskStatus.DONE), tasks, nowMillis)
    }

    fun deleteTask(id: String, tasks: List<ToastTask>, promoteChildren: Boolean = false): List<ToastTask> {
        require(tasks.any { it.id == id }) { uiText(R.string.loc_order_space_transfer_aa4879f9, "这张订单已不存在") }
        return if (promoteChildren) {
            tasks.filterNot { it.id == id }.map { if (it.parentId == id) it.copy(parentId = null) else it }
        } else {
            val deleted = descendants(id, tasks).mapTo(mutableSetOf(id)) { it.id }
            tasks.filterNot { it.id in deleted }
        }
    }

    /** Swap siblings' persisted positions without moving descendants or changing any task fields. */
    fun reorderSibling(id: String, targetId: String, tasks: List<ToastTask>): List<ToastTask> {
        val sourceIndex = tasks.indexOfFirst { it.id == id }
        val targetIndex = tasks.indexOfFirst { it.id == targetId }
        require(sourceIndex >= 0 && targetIndex >= 0) { uiText(R.string.loc_order_space_transfer_aa4879f9, "这张订单已不存在") }
        require(tasks[sourceIndex].parentId == tasks[targetIndex].parentId) { uiText(R.string.loc_task_rules_2d39ed6b, "只能调整同一父订单下的同级顺序") }
        return tasks.toMutableList().apply {
            this[sourceIndex] = tasks[targetIndex]
            this[targetIndex] = tasks[sourceIndex]
        }.toList()
    }

    /** Refill only the selected siblings' existing positions; filtered siblings stay in place. */
    fun reorderVisibleSiblings(orderedIds: List<String>, tasks: List<ToastTask>): List<ToastTask> {
        require(orderedIds.distinct().size == orderedIds.size) { uiText(R.string.loc_task_rules_c294a46b, "排序订单不能重复") }
        val byId = tasks.associateBy { it.id }
        val ordered = orderedIds.map { byId[it] ?: throw IllegalArgumentException(uiText(R.string.loc_order_space_transfer_aa4879f9, "这张订单已不存在")) }
        require(ordered.map { it.parentId }.distinct().size <= 1) { uiText(R.string.loc_task_rules_2d39ed6b, "只能调整同一父订单下的同级顺序") }
        val selected = orderedIds.toSet()
        var next = 0
        return tasks.map { if (it.id in selected) ordered[next++] else it }
    }

    /** Undated quick captures remain visible until the user chooses an urgency or a date. */
    fun filterByDate(tasks: List<ToastTask>, range: String, today: LocalDate = LocalDate.now()): List<ToastTask> {
        val start: LocalDate
        val end: LocalDate
        when (range.lowercase()) {
            uiText(R.string.loc_task_rules_17e83cc2, "今天"), "today" -> { start = today; end = today }
            uiText(R.string.loc_task_rules_e16e8248, "本周"), "week" -> {
                start = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                end = start.plusDays(6)
            }
            uiText(R.string.loc_task_rules_389f0007, "本月"), "month" -> { start = today.withDayOfMonth(1); end = today.with(TemporalAdjusters.lastDayOfMonth()) }
            uiText(R.string.loc_task_rules_fe9ea3f0, "今年"), "year" -> { start = today.withDayOfYear(1); end = today.with(TemporalAdjusters.lastDayOfYear()) }
            else -> return tasks.toList()
        }
        return tasks.filter { task ->
            if (task.isScheduled) return@filter task.overlapsScheduleRange(start, end)
            val date = task.deadline ?: when (task.urgency) {
                Urgency.TODAY -> today
                Urgency.WEEK -> today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
                Urgency.MONTH -> today.with(TemporalAdjusters.lastDayOfMonth())
                Urgency.YEAR -> today.with(TemporalAdjusters.lastDayOfYear())
                Urgency.LATER, null -> null
            }
            if (date == null) task.urgency == null else !date.isBefore(start) && !date.isAfter(end)
        }
    }

    fun validateFurnace(slots: List<FurnaceSlot>) {
        require(slots.map { it.id }.distinct().size == slots.size) { uiText(R.string.loc_data_backup_0ceb2c93, "炉温时段标识重复") }
        slots.forEach { slot ->
            require(slot.startMinute in 0..1439 && slot.endMinute in 1..1440 && slot.startMinute < slot.endMinute) { uiText(R.string.loc_task_rules_6efc355f, "炉温时段需要在 00:00–24:00 内，结束晚于开始") }
            require(slot.startMinute % 15 == 0 && slot.endMinute % 15 == 0) { uiText(R.string.loc_task_rules_c5a9a0d9, "炉温时间请使用 15 分钟刻度") }
            require(slot.dayOfWeek == null || slot.dayOfWeek in 1..7) { uiText(R.string.loc_task_rules_367b9695, "星期需要在 1–7 之间") }
            require(slot.date == null || slot.dayOfWeek == null) { uiText(R.string.loc_task_rules_81b6ecbc, "单日炉温与每周模板不能同时设置") }
        }
    }

    /** The most specific complete scope wins. Its gaps remain unknown, never inherited as free time. */
    fun furnaceBands(date: LocalDate, slots: List<FurnaceSlot>): List<FurnaceSlot> {
        val exact = slots.filter { it.date == date }
        val weekly = slots.filter { it.date == null && it.dayOfWeek == date.dayOfWeek.value }
        val relevant = (exact.ifEmpty { weekly.ifEmpty { slots.filter { it.date == null && it.dayOfWeek == null } } }).withIndex()
        val levels = Array(1440) { FurnaceLevel.UNSET }
        relevant.forEach { (_, slot) ->
            for (minute in slot.startMinute.coerceIn(0, 1440) until slot.endMinute.coerceIn(0, 1440)) levels[minute] = slot.level
        }
        val bands = mutableListOf<FurnaceSlot>()
        var start = 0
        for (end in 1..1440) {
            if (end == 1440 || levels[end] != levels[start]) {
                bands += FurnaceSlot(id = "band-$date-$start", date = date, startMinute = start, endMinute = end, level = levels[start])
                start = end
            }
        }
        return bands.toList()
    }

    fun fits(bake: Bake?, level: FurnaceLevel): Boolean = when (level) {
        FurnaceLevel.HIGH -> bake == Bake.DEEP
        FurnaceLevel.MEDIUM_HIGH -> bake == Bake.DEEP || bake == Bake.MEDIUM
        FurnaceLevel.MEDIUM_LOW -> bake == Bake.LIGHT || bake == Bake.MEDIUM
        FurnaceLevel.LOW -> bake == Bake.LIGHT
        FurnaceLevel.UNAVAILABLE, FurnaceLevel.UNSET -> false
    }

    fun recommend(
        task: ToastTask,
        tasks: List<ToastTask>,
        slots: List<FurnaceSlot>,
        now: LocalDateTime = LocalDateTime.now(),
    ): List<TimeSuggestion> {
        if (task.status == TaskStatus.DONE) return emptyList()
        val bake = task.bake ?: return emptyList()
        val duration = task.durationMinutes
        if (duration <= 0 || duration > 1440) return emptyList()
        val today = now.toLocalDate()
        val urgencyEnd = when (task.urgency) {
            Urgency.TODAY -> today
            Urgency.WEEK -> today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
            Urgency.MONTH -> today.with(TemporalAdjusters.lastDayOfMonth())
            Urgency.YEAR -> today.with(TemporalAdjusters.lastDayOfYear())
            Urgency.LATER, null -> today.plusDays(13)
        }
        val lastDate = task.deadline?.let { minOf(it, urgencyEnd) } ?: urgencyEnd
        if (lastDate.isBefore(today)) return emptyList()
        val roundedDuration = ((duration + 14) / 15) * 15
        val results = mutableListOf<TimeSuggestion>()
        var date = today
        while (!date.isAfter(lastDate) && results.size < 3) {
            val furnace = furnaceBands(date, slots)
            val occupied = expandRecurringTasks(tasks, date, date)
                .filter { it.id != task.id && it.repeatSeriesId != task.id && it.status != TaskStatus.DONE }
                .mapNotNull { it.scheduleSlice(date) }
            val firstMinute = if (date == today) {
                val minute = now.hour * 60 + now.minute + if (now.second > 0 || now.nano > 0) 1 else 0
                ((minute + 14) / 15) * 15
            } else 0
            var start = firstMinute
            while (start + roundedDuration <= 1440 && results.size < 3) {
                val end = start + roundedDuration
                val covered = furnace.filter { it.startMinute < end && it.endMinute > start }
                val matches = covered.isNotEmpty() && covered.all { fits(bake, it.level) }
                val conflict = occupied.any { it.task.isDateOnly || (!it.isStartMarker && it.startMinute!! < end && it.endMinute!! > start) }
                if (matches && !conflict) {
                    val weakest = covered.minBy { strength(it.level) }.level
                    results += TimeSuggestion(date, start, end, uiText(R.string.loc_task_rules_108a6a42, "%1\$s适合%2\$s · %3\$s 分钟空闲", weakest.label, bake.label, roundedDuration))
                    start = end // Suggestions are useful alternatives, not overlapping 15-minute variants.
                } else start += 15
            }
            date = date.plusDays(1)
        }
        return results.toList()
    }

    private fun strength(level: FurnaceLevel) = when (level) {
        FurnaceLevel.HIGH -> 4
        FurnaceLevel.MEDIUM_HIGH -> 3
        FurnaceLevel.MEDIUM_LOW -> 2
        FurnaceLevel.LOW -> 1
        else -> 0
    }
}
