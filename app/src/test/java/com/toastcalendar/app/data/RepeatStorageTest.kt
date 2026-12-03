package com.toastcalendar.app.data

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class RepeatStorageTest {
    private val day = LocalDate.of(2026, 10, 18)
    private fun series(count: Int? = null, parentId: String? = null) = ToastTask(
        id = "series", title = "每天读书", scheduleDate = day, startMinute = 540, endMinute = 600,
        repeatRule = RepeatRule(RepeatUnit.DAY, count = count), parentId = parentId, createdAt = 11L,
    )
    private fun instance(task: ToastTask, date: LocalDate = day, tasks: List<ToastTask> = listOf(task)) =
        checkNotNull(resolveOccurrence(tasks, occurrenceId(task.id, date)))

    @Test fun completingOneDateDoesNotCompleteTheSeriesOrFutureDates() {
        val source = series()
        val first = instance(source)
        val saved = RepeatChanges.toggleComplete(first.id, listOf(source), 42L)
        assertEquals(2, saved.size)
        assertEquals(source, saved.first())
        assertEquals(TaskStatus.DONE, resolveOccurrence(saved, first.id)!!.status)
        assertEquals(42L, resolveOccurrence(saved, first.id)!!.completedAt)
        assertEquals(TaskStatus.PENDING, instance(source, day.plusDays(1), saved).status)
        assertEquals(11L, saved.last().createdAt)
    }

    @Test fun finiteSeriesUnblocksItsParentOnlyWhenEveryDateIsCompleteAndReopeningReblocksIt() {
        val parent = ToastTask(id = "parent", title = "学习计划")
        val source = series(count = 2, parentId = parent.id)
        var tasks = listOf(parent, source)
        tasks = RepeatChanges.toggleComplete(occurrenceId(source.id, day), tasks, 40L)
        assertEquals(TaskStatus.PENDING, tasks.first { it.id == source.id }.status)
        tasks = RepeatChanges.toggleComplete(occurrenceId(source.id, day.plusDays(1)), tasks, 41L)
        assertEquals(TaskStatus.DONE, tasks.first { it.id == source.id }.status)
        tasks = RepeatChanges.toggleComplete(parent.id, tasks, 42L)
        assertEquals(TaskStatus.DONE, tasks.first { it.id == parent.id }.status)
        tasks = RepeatChanges.toggleComplete(occurrenceId(source.id, day), tasks, 43L)
        assertEquals(TaskStatus.PENDING, tasks.first { it.id == source.id }.status)
        assertEquals(TaskStatus.PENDING, tasks.first { it.id == parent.id }.status)
    }

    @Test fun completingARecurringParentStillRequiresItsActualChildren() {
        val source = series()
        val child = ToastTask(id = "child", title = "先完成子订单", parentId = source.id)
        val current = listOf(source, child)
        try {
            RepeatChanges.toggleComplete(occurrenceId(source.id, day), current)
            fail("A virtual ID must not bypass source-template children")
        } catch (failure: IllegalArgumentException) {
            assertTrue(failure.message!!.contains(child.title))
        }
        val childDone = RepeatChanges.toggleComplete(child.id, current)
        val saved = RepeatChanges.toggleComplete(occurrenceId(source.id, day), childDone)
        assertEquals(3, saved.size)
        assertEquals(childDone.first { it.id == child.id }, saved.first { it.id == child.id })
        assertEquals(TaskStatus.PENDING, instance(source, day.plusDays(1), saved).status)
    }

    @Test fun movingOneOccurrenceRetainsOriginalIdentityAndSuppressesOnlyItsOriginalSlot() {
        val source = series()
        val moved = instance(source).shiftScheduleTo(day.plusDays(4), 660)
        val saved = RepeatChanges.save(moved, listOf(source))
        assertEquals(source, saved.first())
        assertEquals(day, saved.last().repeatOccurrenceDate)
        assertEquals(occurrenceId(source.id, day), saved.last().id)
        assertTrue(expandRecurringTasks(saved, day, day).isEmpty())
        val destination = expandRecurringTasks(saved, day.plusDays(4), day.plusDays(4))
        assertEquals(2, destination.size)
        assertEquals(setOf(occurrenceId(source.id, day), occurrenceId(source.id, day.plusDays(4))), destination.map { it.id }.toSet())
    }

    @Test fun deletingOneDatePersistsATombstoneWithoutLosingTheFollowingDate() {
        val source = series(count = 2)
        val firstId = occurrenceId(source.id, day)
        var saved = RepeatChanges.deleteOccurrence(firstId, listOf(source))
        assertNull(resolveOccurrence(saved, firstId))
        assertTrue(saved.last().repeatCancelled)
        assertEquals(source, saved.first())
        assertEquals(1, expandRecurringTasks(saved, day, day.plusDays(1)).size)
        saved = RepeatChanges.toggleComplete(occurrenceId(source.id, day.plusDays(1)), saved)
        assertEquals(TaskStatus.DONE, saved.first().status)
    }

    @Test fun seriesEditsPreserveHistoryEvenWhenTheNewPatternNoLongerIncludesIt() {
        val source = series()
        val edited = instance(source).copy(title = "仅本次改名", status = TaskStatus.DONE)
        val current = RepeatChanges.save(edited, listOf(source), 30L)
        val changed = RepeatChanges.saveSeries(source.copy(repeatRule = RepeatRule(RepeatUnit.WEEK), scheduleDate = day.plusDays(1)), current)
        assertEquals(current.last(), changed.last())
        assertEquals(edited.id, expandRecurringTasks(changed, day, day).single().id)
        assertEquals("仅本次改名", resolveOccurrence(changed, edited.id)!!.title)
    }

    @Test fun stoppingRepeatKeepsEditedHistoryAsStandaloneOrdersAndDiscardsSkippedDates() {
        val source = series()
        var tasks = RepeatChanges.save(instance(source).copy(notes = "完成记录", status = TaskStatus.DONE), listOf(source), 20L)
        tasks = RepeatChanges.deleteOccurrence(occurrenceId(source.id, day.plusDays(1)), tasks)
        val changed = RepeatChanges.saveSeries(source.copy(repeatRule = null), tasks)
        assertEquals(2, changed.size)
        assertTrue(changed.all { it.repeatRule == null && it.repeatSeriesId == null && it.repeatOccurrenceDate == null && !it.repeatCancelled })
        assertEquals("完成记录", changed.last().notes)
        assertEquals(TaskStatus.DONE, changed.last().status)
    }

    @Test fun deletingAnOrdinaryParentAlsoRemovesAllOwnedSeriesExceptions() {
        val parent = ToastTask(id = "root", title = "总项目")
        val source = series(parentId = parent.id)
        val current = RepeatChanges.toggleComplete(occurrenceId(source.id, day), listOf(parent, source))
        assertTrue(RepeatChanges.deleteOccurrence(parent.id, current).isEmpty())
    }

    @Test fun deletingTheSeriesPromotesRealChildrenAndDeletesItsExceptions() {
        val source = series()
        val child = ToastTask(id = "child", title = "保留子项", parentId = source.id)
        val tasks = RepeatChanges.save(instance(source).copy(notes = "修改一次"), listOf(source, child))
        val saved = RepeatChanges.deleteSeries(occurrenceId(source.id, day), tasks, promoteChildren = true)
        assertEquals(listOf(child.copy(parentId = null)), saved)
    }

    @Test fun finiteUntilRulesAggregateOnlyThePatternDatesAndIncludeTheLastDate() {
        val source = series().copy(repeatRule = RepeatRule(RepeatUnit.DAY, interval = 2, untilDate = day.plusDays(4)))
        var tasks = listOf(source)
        for (offset in listOf(0L, 2L)) tasks = RepeatChanges.toggleComplete(occurrenceId(source.id, day.plusDays(offset)), tasks)
        assertEquals(TaskStatus.PENDING, tasks.first().status)
        tasks = RepeatChanges.toggleComplete(occurrenceId(source.id, day.plusDays(4)), tasks)
        assertEquals(TaskStatus.DONE, tasks.first().status)
    }

    @Test fun repeatValidationKeepsAnExplicitAnchorAndRejectsAnEndBeforeIt() {
        for (invalid in listOf(series().copy(scheduleDate = null), series().copy(repeatRule = RepeatRule(RepeatUnit.DAY, untilDate = day.minusDays(1))))) {
            try { RepeatChanges.saveSeries(invalid, emptyList()); fail("Invalid rule should fail before storage") }
            catch (_: IllegalArgumentException) { }
        }
        val quick = ToastTask(title = "继续支持只写标题")
        assertEquals(listOf(quick), RepeatChanges.save(quick, emptyList()))
    }

    @Test fun turningAnAlreadyCompletedOrderIntoASeriesStartsWithFreshPendingOccurrences() {
        val done = series().copy(repeatRule = null, status = TaskStatus.DONE, completedAt = 19L)
        val saved = RepeatChanges.saveSeries(done.copy(repeatRule = RepeatRule(RepeatUnit.MONTH)), listOf(done))
        assertEquals(TaskStatus.PENDING, saved.first().status)
        assertNull(saved.first().completedAt)
        assertEquals(TaskStatus.PENDING, instance(saved.first()).status)
        assertEquals(done.createdAt, saved.first().createdAt)
    }

    @Test fun reorderResolvesVirtualAndPersistedExceptionsToTheSameSourcePosition() {
        val source = series()
        val changed = RepeatChanges.save(instance(source).copy(notes = "改一次"), listOf(source))
        assertEquals(source.id, RepeatChanges.persistedOrderId(occurrenceId(source.id, day), changed))
        assertEquals(source.id, RepeatChanges.persistedOrderId(occurrenceId(source.id, day.plusDays(50)), changed))
    }

    @Test fun recommendationsTreatOtherOccurrencesAsOccupiedButDoNotConflictWithTheEditedInstance() {
        val source = series()
        val candidate = ToastTask(id = "candidate", title = "安排其他订单", bake = Bake.LIGHT, quantity = 1, deadline = day)
        val furnace = listOf(FurnaceSlot(startMinute = 540, endMinute = 660, level = FurnaceLevel.LOW))
        val now = day.atTime(8, 0)
        assertEquals(600, TaskRules.recommend(candidate, listOf(source), furnace, now).first().startMinute)
        val own = instance(source).copy(bake = Bake.LIGHT)
        assertEquals(540, TaskRules.recommend(own, listOf(source), furnace, now).first().startMinute)
    }
    @Test fun editingACompletedFiniteSeriesKeepsItsAlreadyCompletedParentCompleted() {
        val parent = ToastTask(id = "parent", title = "完成的项目")
        val source = series(count = 1, parentId = parent.id)
        var tasks = RepeatChanges.toggleComplete(occurrenceId(source.id, day), listOf(parent, source), 30L)
        tasks = RepeatChanges.toggleComplete(parent.id, tasks, 31L)
        val master = tasks.single { it.id == source.id }
        val saved = RepeatChanges.saveSeries(master.copy(title = "仅调整整组名称"), tasks, 32L)
        assertEquals(tasks.first { it.id == parent.id }, saved.first { it.id == parent.id })
        assertEquals(TaskStatus.DONE, saved.first { it.id == source.id }.status)
        assertEquals(30L, saved.first { it.id == source.id }.completedAt)
    }

    @Test fun presentationParentIdsAlwaysTranslateToTheirRealSeriesEvenWhenAnExceptionExists() {
        val source = series()
        val sourceTasks = RepeatChanges.save(instance(source).copy(notes = "已产生例外"), listOf(source))
        val normalChild = ToastTask(id = "child", title = "正常子订单", parentId = occurrenceId(source.id, day))
        val saved = RepeatChanges.save(normalChild, sourceTasks)
        assertEquals(source.id, saved.last().parentId)
    }

}
