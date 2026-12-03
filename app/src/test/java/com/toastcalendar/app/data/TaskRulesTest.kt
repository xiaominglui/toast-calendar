package com.toastcalendar.app.data

import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Test

class TaskRulesTest {
    private val today = LocalDate.of(2026, 9, 10) // Thursday
    private fun task(id: String, parent: String? = null, status: TaskStatus = TaskStatus.PENDING) =
        ToastTask(id = id, title = id, parentId = parent, status = status, quantity = 1, bake = Bake.LIGHT, urgency = Urgency.LATER)
    private fun heat(start: Int, end: Int, level: FurnaceLevel, date: LocalDate? = null, weekday: Int? = null) =
        FurnaceSlot(date = date, dayOfWeek = weekday, startMinute = start, endMinute = end, level = level)
    private fun expectInvalid(action: () -> Unit) {
        try { action(); fail("Expected validation failure") } catch (_: IllegalArgumentException) { }
    }

    @Test fun completionChecksAllDescendantsEvenWhenImmediateChildWasMarkedDone() {
        val tasks = listOf(task("root"), task("child", "root", TaskStatus.DONE), task("grandchild", "child"))
        assertEquals(listOf("grandchild"), TaskRules.blockingDescendants("root", tasks).map { it.id })
        expectInvalid { TaskRules.toggleCompletion("root", tasks) }
        assertEquals(TaskStatus.PENDING, tasks.first().status)
    }

    @Test fun reopeningGrandchildReopensEveryCompletedAncestorButKeepsOtherBranches() {
        val tasks = listOf(task("root", status = TaskStatus.DONE), task("child", "root", TaskStatus.DONE),
            task("grandchild", "child", TaskStatus.DONE), task("other", status = TaskStatus.DONE))
        val result = TaskRules.toggleCompletion("grandchild", tasks)
        assertEquals(listOf(TaskStatus.PENDING, TaskStatus.PENDING, TaskStatus.PENDING, TaskStatus.DONE), result.map { it.status })
        assertTrue(result.take(3).all { it.completedAt == null })
        assertTrue(tasks.all { it.status == TaskStatus.DONE })
    }

    @Test fun completingLastChildAllowsButDoesNotAutomaticallyCompleteParent() {
        val tasks = listOf(task("root"), task("one", "root", TaskStatus.DONE), task("two", "root"))
        val childDone = TaskRules.toggleCompletion("two", tasks, 1234)
        assertEquals(TaskStatus.PENDING, childDone.first().status)
        val parentDone = TaskRules.toggleCompletion("root", childDone, 5678)
        assertTrue(parentDone.all { it.status == TaskStatus.DONE })
        assertEquals(5678L, parentDone.first().completedAt)
    }

    @Test fun addingAndMovingUnfinishedTasksReopensCompletedAncestors() {
        val initial = listOf(task("root", status = TaskStatus.DONE), task("child", "root", TaskStatus.DONE))
        val added = TaskRules.saveTask(task("new", "child"), initial)
        assertTrue(added.all { it.status == TaskStatus.PENDING })
        val independent = initial + task("moving")
        val moved = TaskRules.saveTask(independent.last().copy(parentId = "child", status = TaskStatus.IN_PROGRESS), independent)
        assertEquals(TaskStatus.PENDING, moved.first().status)
        assertEquals(TaskStatus.PENDING, moved[1].status)
    }

    @Test fun parentPickerAndSaveProtectAgainstCycles() {
        val tasks = listOf(task("root"), task("child", "root"), task("grandchild", "child"), task("other"))
        assertEquals(listOf("other"), TaskRules.validParents("root", tasks).map { it.id })
        expectInvalid { TaskRules.saveTask(tasks[0].copy(parentId = "grandchild"), tasks) }
        expectInvalid { TaskRules.saveTask(tasks[0].copy(parentId = "root"), tasks) }
        expectInvalid { TaskRules.saveTask(tasks[0].copy(parentId = "missing"), tasks) }
    }

    @Test fun malformedExistingCycleDoesNotHangTreeTraversal() {
        val cyclic = listOf(task("a", "b"), task("b", "a"))
        assertEquals(listOf("b"), TaskRules.descendants("a", cyclic).map { it.id })
        assertEquals(listOf("b"), TaskRules.ancestors("a", cyclic).map { it.id })
    }

    @Test fun deletionCanCascadeOrPromoteDirectChildrenWithoutFlatteningTheirSubtrees() {
        val tasks = listOf(task("root"), task("child", "root"), task("grandchild", "child"), task("other"))
        assertEquals(listOf("other"), TaskRules.deleteTask("root", tasks).map { it.id })
        val promoted = TaskRules.deleteTask("root", tasks, true)
        assertNull(promoted.find { it.id == "child" }!!.parentId)
        assertEquals("child", promoted.find { it.id == "grandchild" }!!.parentId)
    }

    @Test fun rejectsInvalidOrAfterDeadlineScheduleAndAllowsOptionalTimeAndMidnightEnd() {
        val original = task("task")
        expectInvalid { TaskRules.validate(original.copy(title = "  "), emptyList()) }
        expectInvalid { TaskRules.validate(original.copy(quantity = 0), emptyList()) }
        expectInvalid { TaskRules.validate(original.copy(startMinute = 60), emptyList()) }
        expectInvalid { TaskRules.validate(original.copy(scheduleDate = today, startMinute = 120, endMinute = 60), emptyList()) }
        expectInvalid { TaskRules.validate(original.copy(scheduleDate = today, startMinute = 60, endMinute = 120, deadline = today.minusDays(1)), emptyList()) }
        expectInvalid { TaskRules.validate(original.copy(allDay = true), emptyList()) }
        TaskRules.validate(original.copy(scheduleDate = today, startMinute = 1380, endMinute = 1440), emptyList())
        TaskRules.validate(original.copy(scheduleDate = today, startMinute = 60), emptyList())
        TaskRules.validate(original.copy(scheduleDate = today), emptyList())
        TaskRules.validate(original.copy(scheduleDate = today, allDay = true), emptyList())
        TaskRules.validate(original.copy(quantity = 6), emptyList()) // Parent slice totals are not limited to 4.
    }

    @Test fun whitespaceIsTrimmedWithoutChangingCreationTime() {
        val old = task("task").copy(createdAt = 42)
        val saved = TaskRules.saveTask(old.copy(title = "  买面包  ", createdAt = 999), listOf(old)).single()
        assertEquals("买面包", saved.title)
        assertEquals(42L, saved.createdAt)
    }

    @Test fun furnaceResolutionCoversMidnightAndUnknownGaps() {
        val bands = TaskRules.furnaceBands(today, listOf(heat(60, 120, FurnaceLevel.HIGH), heat(1380, 1440, FurnaceLevel.LOW)))
        assertEquals(listOf(0, 60, 120, 1380), bands.map { it.startMinute })
        assertEquals(listOf(60, 120, 1380, 1440), bands.map { it.endMinute })
        assertEquals(listOf(FurnaceLevel.UNSET, FurnaceLevel.HIGH, FurnaceLevel.UNSET, FurnaceLevel.LOW), bands.map { it.level })
        assertEquals(1440, bands.sumOf { it.endMinute - it.startMinute })
    }

    @Test fun furnaceOverridesHaveDateThenWeekdayThenDailyPrecedence() {
        val slots = listOf(heat(0, 1440, FurnaceLevel.LOW), heat(540, 720, FurnaceLevel.HIGH, weekday = 4),
            heat(600, 660, FurnaceLevel.UNAVAILABLE, date = today), heat(600, 660, FurnaceLevel.MEDIUM_HIGH, date = today.plusDays(1)))
        val bands = TaskRules.furnaceBands(today, slots)
        assertEquals(listOf(FurnaceLevel.UNSET, FurnaceLevel.UNAVAILABLE, FurnaceLevel.UNSET), bands.map { it.level })
        assertEquals(listOf(0, 600, 660), bands.map { it.startMinute })
        assertEquals(listOf(FurnaceLevel.UNSET, FurnaceLevel.HIGH, FurnaceLevel.UNSET), TaskRules.furnaceBands(today.plusWeeks(1), slots).map { it.level })
        assertEquals(FurnaceLevel.LOW, TaskRules.furnaceBands(today.plusDays(2), slots).single().level)
    }

    @Test fun laterSameScopeEntryWinsAndAdjacentSameTemperatureMerges() {
        val slots = listOf(heat(540, 720, FurnaceLevel.HIGH), heat(600, 660, FurnaceLevel.LOW), heat(660, 720, FurnaceLevel.LOW))
        val bands = TaskRules.furnaceBands(today, slots)
        assertEquals(listOf(0, 540, 600, 720), bands.map { it.startMinute })
        assertEquals(720, bands[2].endMinute)
    }

    @Test fun furnaceValidationAccepts2400ButRejectsCrossMidnightAndOffGrid() {
        TaskRules.validateFurnace(listOf(heat(1380, 1440, FurnaceLevel.LOW)))
        expectInvalid { TaskRules.validateFurnace(listOf(heat(1380, 60, FurnaceLevel.LOW))) }
        expectInvalid { TaskRules.validateFurnace(listOf(heat(1, 60, FurnaceLevel.LOW))) }
        expectInvalid { TaskRules.validateFurnace(listOf(heat(0, 60, FurnaceLevel.LOW, weekday = 8))) }
    }

    @Test fun furnaceMatchingUsesThePrdPairsInsteadOfTreatingHighHeatAsUniversal() {
        val expected = mapOf(
            FurnaceLevel.HIGH to setOf(Bake.DEEP),
            FurnaceLevel.MEDIUM_HIGH to setOf(Bake.DEEP, Bake.MEDIUM),
            FurnaceLevel.MEDIUM_LOW to setOf(Bake.MEDIUM, Bake.LIGHT),
            FurnaceLevel.LOW to setOf(Bake.LIGHT),
            FurnaceLevel.UNAVAILABLE to emptySet(),
            FurnaceLevel.UNSET to emptySet(),
        )
        FurnaceLevel.entries.forEach { level ->
            Bake.entries.forEach { bake ->
                assertEquals("${level.name} × ${bake.name}", bake in expected.getValue(level), TaskRules.fits(bake, level))
            }
        }
    }

    @Test fun lightWorkWaitsForSuitableHeatAndCanSpanAdjacentCompatibleLevels() {
        val slots = listOf(heat(480, 540, FurnaceLevel.HIGH), heat(540, 600, FurnaceLevel.MEDIUM_HIGH),
            heat(600, 630, FurnaceLevel.MEDIUM_LOW), heat(630, 660, FurnaceLevel.LOW))
        val request = task("light").copy(bake = Bake.LIGHT, urgency = Urgency.TODAY)
        val suggestions = TaskRules.recommend(request, emptyList(), slots, today.atTime(8, 0))
        assertEquals(600, suggestions.single().startMinute)
        assertEquals(660, suggestions.single().endMinute)
    }

    @Test fun recommendationsAvoidBusyUnavailableAndInsufficientTemperature() {
        val request = task("request").copy(bake = Bake.DEEP, urgency = Urgency.TODAY)
        val busy = task("busy").copy(scheduleDate = today, startMinute = 540, endMinute = 600)
        val slots = listOf(heat(480, 540, FurnaceLevel.LOW), heat(540, 780, FurnaceLevel.HIGH), heat(600, 660, FurnaceLevel.UNAVAILABLE))
        val suggestions = TaskRules.recommend(request, listOf(busy), slots, today.atTime(8, 0))
        assertEquals(listOf(660, 720), suggestions.map { it.startMinute })
        assertTrue(suggestions.all { it.endMinute <= 780 })
    }

    @Test fun recommendationsKeepStartOnFutureQuarterHourAndKeepFullDuration() {
        val request = task("request").copy(quantity = 2, urgency = Urgency.TODAY)
        val suggestions = TaskRules.recommend(request, emptyList(), listOf(heat(0, 1440, FurnaceLevel.LOW)), today.atTime(12, 0, 1))
        assertEquals(735, suggestions.first().startMinute)
        assertTrue(suggestions.all { it.endMinute - it.startMinute == 120 && it.startMinute % 15 == 0 })
        assertTrue(suggestions.zipWithNext().all { (a, b) -> a.endMinute <= b.startMinute })
    }

    @Test fun allDayBusyAndUnknownFurnaceProduceNoFalseRecommendations() {
        val request = task("request").copy(urgency = Urgency.TODAY)
        assertTrue(TaskRules.recommend(request, emptyList(), emptyList(), today.atStartOfDay()).isEmpty())
        val allDay = task("busy").copy(scheduleDate = today, allDay = true)
        assertTrue(TaskRules.recommend(request, listOf(allDay), listOf(heat(0, 1440, FurnaceLevel.LOW)), today.atStartOfDay()).isEmpty())
    }

    @Test fun recommendationsRespectDeadlineAndTodayUrgencyAcrossMidnight() {
        val tomorrowOnly = listOf(heat(540, 660, FurnaceLevel.LOW, date = today.plusDays(1)))
        val request = task("request").copy(urgency = Urgency.TODAY)
        assertTrue(TaskRules.recommend(request, emptyList(), tomorrowOnly, today.atTime(23, 50)).isEmpty())
        assertTrue(TaskRules.recommend(request.copy(urgency = Urgency.LATER, deadline = today), emptyList(), tomorrowOnly, today.atTime(23, 50)).isEmpty())
        assertEquals(today.plusDays(1), TaskRules.recommend(request.copy(urgency = Urgency.WEEK), emptyList(), tomorrowOnly, today.atTime(23, 50)).first().date)
    }

    @Test fun recommendationsCanEndExactlyAtMidnightButNeverOverflow() {
        val request = task("request").copy(urgency = Urgency.TODAY)
        val suggestions = TaskRules.recommend(request, emptyList(), listOf(heat(1380, 1440, FurnaceLevel.LOW)), today.atTime(23, 0))
        assertEquals(1440, suggestions.single().endMinute)
        assertTrue(TaskRules.recommend(request.copy(quantity = 2), emptyList(), listOf(heat(1380, 1440, FurnaceLevel.LOW)), today.atTime(23, 0)).isEmpty())
    }

    @Test fun dateFiltersHandleWeekYearBoundaryAndUnscheduledUrgency() {
        val monday = LocalDate.of(2025, 12, 29)
        val tasks = listOf(task("today").copy(urgency = Urgency.TODAY), task("week").copy(urgency = Urgency.WEEK),
            task("jan").copy(deadline = LocalDate.of(2026, 1, 2)), task("later"))
        assertEquals(listOf("today"), TaskRules.filterByDate(tasks, "今天", monday).map { it.id })
        assertEquals(listOf("today", "week", "jan"), TaskRules.filterByDate(tasks, "本周", monday).map { it.id })
        assertEquals(4, TaskRules.filterByDate(tasks, "全部", monday).size)
    }

    @Test fun failedSaveLeavesOriginalTreeAndScheduleUnchanged() {
        val tasks = listOf(task("root"), task("child", "root"))
        val before = tasks.toList()
        expectInvalid { TaskRules.saveTask(tasks.first().copy(status = TaskStatus.DONE), tasks) }
        assertEquals(before, tasks)
    }
}
