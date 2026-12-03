package com.toastcalendar.app.data

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class BackupImportTest {
    private val day = LocalDate.of(2026, 10, 21)
    private fun task(id: String, parent: String? = null) = ToastTask(
        id = id, title = " $id 原始标题 ", parentId = parent, createdAt = 123L,
    )
    private fun series(id: String = "series", parent: String? = null, rule: RepeatRule = RepeatRule(RepeatUnit.DAY)) =
        task(id, parent).copy(scheduleDate = day, startMinute = 540, endMinute = 600, repeatRule = rule)
    private fun snapshot(tasks: List<ToastTask> = emptyList(), furnace: List<FurnaceSlot> = emptyList(), show: Boolean = true) =
        BackupSnapshot(tasks, furnace, show, exportedAt = 1234L)
    private fun merge(current: BackupSnapshot, incoming: BackupSnapshot) = BackupImports.plan(current, incoming, BackupImportMode.MERGE)
    private fun slot(id: String, date: LocalDate? = null, weekday: Int? = null, start: Int = 0, end: Int = 60) =
        FurnaceSlot(id, date, weekday, start, end, FurnaceLevel.MEDIUM_HIGH)

    @Test fun emptyDestinationImportsTheExactStoredForestAndDisplaySetting() {
        val source = series(parent = "parent")
        val exception = resolveOccurrence(listOf(source), occurrenceId(source.id, day))!!.copy(
            title = "完成的本次", status = TaskStatus.DONE, completedAt = 777L,
            alertSettings = AlertSettings(emptyList()),
        )
        val skipped = resolveOccurrence(listOf(source), occurrenceId(source.id, day.plusDays(1)))!!.copy(repeatCancelled = true)
        val parent = task("parent").copy(alertSettings = null)
        val grandchild = task("grandchild", "child").copy(notes = "中文\n🍞", quantity = 2, bake = Bake.DEEP)
        val child = task("child", source.id).copy(scheduleDate = day, scheduleEndDate = day.plusDays(2), startMinute = 1380, endMinute = 60)
        // Persisted order is meaningful even when it is not a topological ordering of the hierarchy.
        val incoming = snapshot(listOf(grandchild, exception, parent, child, skipped, source), listOf(slot("weekly", weekday = 3)), show = false)
        val plan = merge(snapshot(show = true), incoming)
        assertEquals(incoming.tasks, plan.tasks)
        assertEquals(incoming.furnace, plan.furnace)
        assertFalse(plan.showFurnace)
        assertEquals(6, plan.addedTasks)
        assertEquals(0, plan.skippedTasks)
        assertEquals(1, plan.addedFurnace)
        assertEquals(0, plan.skippedFurnace)
    }

    @Test fun aConflictingDescendantSkipsItsWholeTreeAndRetainsIndependentOriginalOrder() {
        val local = task("child").copy(title = "本机更新内容")
        val first = task("first")
        val second = task("second")
        val incoming = listOf(first, task("grandchild", "child"), task("parent"), second, task("child", "parent"))
        val plan = merge(snapshot(listOf(local), show = false), snapshot(incoming))
        assertEquals(listOf(local, first, second), plan.tasks)
        assertEquals(2, plan.addedTasks)
        assertEquals(3, plan.skippedTasks)
        assertFalse(plan.showFurnace)
    }

    @Test fun evenAnIdenticalParentProtectsItsWholeIncomingFamily() {
        val parent = task("parent")
        val plan = merge(snapshot(listOf(parent)), snapshot(listOf(task("child", parent.id), parent)))
        assertEquals(listOf(parent), plan.tasks)
        assertEquals(0, plan.addedTasks)
        assertEquals(2, plan.skippedTasks)
    }

    @Test fun conflictInSavedSeriesExceptionSkipsTheTemplateItsParentChildrenAndOtherExceptions() {
        val parent = task("parent")
        val source = series(parent = parent.id)
        val first = resolveOccurrence(listOf(source), occurrenceId(source.id, day))!!
        val skipped = resolveOccurrence(listOf(source), occurrenceId(source.id, day.plusDays(1)))!!.copy(repeatCancelled = true)
        val current = task(first.id).copy(title = "停止重复后保留下来的普通订单")
        val independent = task("independent")
        val incoming = listOf(first, parent, skipped, independent, task("child", source.id), source)
        val plan = merge(snapshot(listOf(current)), snapshot(incoming))
        assertEquals(listOf(current, independent), plan.tasks)
        assertEquals(1, plan.addedTasks)
        assertEquals(5, plan.skippedTasks)
    }

    @Test fun anExistingTemplateNeverReceivesNewHistoryFromAConflictingBackupSeries() {
        val source = series()
        val local = source.copy(title = "本机改为每周", repeatRule = RepeatRule(RepeatUnit.WEEK))
        val incomingException = resolveOccurrence(listOf(source), occurrenceId(source.id, day.plusDays(2)))!!.copy(repeatCancelled = true)
        val plan = merge(snapshot(listOf(local)), snapshot(listOf(source, incomingException)))
        assertEquals(listOf(local), plan.tasks)
        assertEquals(2, plan.skippedTasks)
    }

    @Test fun storedIncomingOrderCannotShadowAnExistingVirtualOccurrence() {
        val local = series()
        val parent = task("incoming-parent")
        val shadow = task(occurrenceId(local.id, day.plusDays(1)), parent.id)
        val independent = task("independent")
        val plan = merge(snapshot(listOf(local)), snapshot(listOf(shadow, independent, parent)))
        assertEquals(listOf(local, independent), plan.tasks)
        assertEquals(2, plan.skippedTasks)
        assertEquals(local.title, resolveOccurrence(plan.tasks, shadow.id)!!.title)
    }

    @Test fun incomingSeriesCannotClaimTheIdentityOfAnExistingOrdinaryOrder() {
        val source = series(parent = "incoming-parent")
        val local = task(occurrenceId(source.id, day.plusDays(3)))
        val independent = task("independent")
        val incoming = listOf(task("incoming-parent"), independent, source, task("child", source.id))
        val plan = merge(snapshot(listOf(local)), snapshot(incoming))
        assertEquals(listOf(local, independent), plan.tasks)
        assertEquals(3, plan.skippedTasks)
        assertEquals(local, resolveOccurrence(plan.tasks, local.id))
    }

    @Test fun anIdOutsideTheExistingSeriesRuleIsNotAVirtualCollision() {
        val local = series(rule = RepeatRule(RepeatUnit.WEEK, count = 2))
        val ordinary = task(occurrenceId(local.id, day.plusDays(1)))
        val expiredDate = task(occurrenceId(local.id, day.plusWeeks(4)))
        val malformedDate = task("${local.id}@repeat:not-a-date")
        val plan = merge(snapshot(listOf(local)), snapshot(listOf(ordinary, expiredDate, malformedDate)))
        assertEquals(listOf(local, ordinary, expiredDate, malformedDate), plan.tasks)
        assertEquals(3, plan.addedTasks)
        assertEquals(0, plan.skippedTasks)
    }

    @Test fun ordinaryStoredIdsOutsideTheIncomingRuleDoNotPreventImportingItsSeries() {
        val source = series(rule = RepeatRule(RepeatUnit.WEEK, untilDate = day.plusWeeks(2)))
        val local = listOf(task(occurrenceId(source.id, day.plusDays(1))), task(occurrenceId(source.id, day.plusYears(1))))
        val plan = merge(snapshot(local), snapshot(listOf(source)))
        assertEquals(local + source, plan.tasks)
        assertEquals(1, plan.addedTasks)
    }

    @Test fun nestedMarkersAndVeryDistantOccurrencesAreResolvedWithoutExpansion() {
        val source = series("source@repeat:legacy")
        val distant = task(occurrenceId(source.id, LocalDate.of(999_999_999, 12, 31)))
        val plan = merge(snapshot(listOf(source)), snapshot(listOf(distant)))
        assertEquals(listOf(source), plan.tasks)
        assertEquals(1, plan.skippedTasks)
    }

    @Test fun aStoredIdConflictSkipsTheEntireIncomingFurnaceScope() {
        val local = slot("shared-id", date = day)
        val independent = slot("daily")
        val incoming = listOf(slot("weekday-a", weekday = 3), independent, slot("shared-id", weekday = 3, start = 60, end = 120))
        val plan = merge(snapshot(furnace = listOf(local)), snapshot(furnace = incoming))
        assertEquals(listOf(local, independent), plan.furnace)
        assertEquals(1, plan.addedFurnace)
        assertEquals(2, plan.skippedFurnace)
    }

    @Test fun anExistingFurnaceScopeIsCompleteAndCannotBeFilledFromTheBackup() {
        val local = slot("local", weekday = 3)
        val otherDate = slot("date", date = day)
        val otherWeekday = slot("other-weekday", weekday = 4)
        val incoming = listOf(slot("would-fill-gap", weekday = 3, start = 60, end = 120), otherDate, otherWeekday)
        val plan = merge(snapshot(furnace = listOf(local)), snapshot(furnace = incoming))
        assertEquals(listOf(local, otherDate, otherWeekday), plan.furnace)
        assertEquals(2, plan.addedFurnace)
        assertEquals(1, plan.skippedFurnace)
    }

    @Test fun anyExistingDataPreservesTheCurrentDisplayPreferenceDuringMerge() {
        assertTrue(merge(snapshot(listOf(task("local")), show = true), snapshot(show = false)).showFurnace)
        assertTrue(merge(snapshot(furnace = listOf(slot("local")), show = true), snapshot(show = false)).showFurnace)
        assertFalse(merge(snapshot(show = true), snapshot(show = false)).showFurnace)
    }

    @Test fun importingTheSameBackupTwiceDoesNotDuplicateOrModifyAnything() {
        val source = series()
        val exception = resolveOccurrence(listOf(source), occurrenceId(source.id, day))!!.copy(repeatCancelled = true)
        val incoming = snapshot(listOf(source, exception, task("child", source.id), task("independent")), listOf(slot("daily")), false)
        val first = merge(snapshot(), incoming)
        val second = merge(snapshot(first.tasks, first.furnace, first.showFurnace), incoming)
        assertEquals(first.tasks, second.tasks)
        assertEquals(first.furnace, second.furnace)
        assertEquals(first.showFurnace, second.showFurnace)
        assertEquals(0, second.addedTasks)
        assertEquals(incoming.tasks.size, second.skippedTasks)
        assertEquals(0, second.addedFurnace)
        assertEquals(incoming.furnace.size, second.skippedFurnace)
    }

    @Test fun replacementUsesTheWholeIncomingSnapshotEvenWhenIdsConflict() {
        val local = snapshot(listOf(task("same").copy(title = "本机")), listOf(slot("same-slot")), show = true)
        val incoming = snapshot(listOf(task("same").copy(title = "备份")), listOf(slot("same-slot", date = day)), show = false)
        val plan = BackupImports.plan(local, incoming, BackupImportMode.REPLACE)
        assertEquals(BackupImportMode.REPLACE, plan.mode)
        assertEquals(incoming.tasks, plan.tasks)
        assertEquals(incoming.furnace, plan.furnace)
        assertFalse(plan.showFurnace)
        assertEquals(1, plan.addedTasks)
        assertEquals(1, plan.addedFurnace)
        assertEquals(0, plan.skippedTasks)
        assertEquals(0, plan.skippedFurnace)
    }

    @Test fun anExplicitlyConfirmedEmptyReplacementProducesAnEmptyDataSet() {
        val plan = BackupImports.plan(snapshot(listOf(task("local")), listOf(slot("local"))), snapshot(show = false), BackupImportMode.REPLACE)
        assertTrue(plan.tasks.isEmpty())
        assertTrue(plan.furnace.isEmpty())
        assertFalse(plan.showFurnace)
        assertEquals(0, plan.addedTasks)
        assertEquals(0, plan.skippedTasks)
        assertEquals(0, plan.addedFurnace)
        assertEquals(0, plan.skippedFurnace)
    }

    @Test fun invalidIncomingReferencesAreRejectedInsteadOfConnectingToExistingOrders() {
        try {
            merge(snapshot(listOf(task("local-parent"))), snapshot(listOf(task("orphan", "local-parent"))))
            fail("An incomplete backup must not adopt a local parent")
        } catch (_: IllegalArgumentException) { }
    }
}
