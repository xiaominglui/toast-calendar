package com.toastcalendar.app.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import org.junit.Assert.*
import org.junit.Test

class RecurrenceTest {
    private val anchor = LocalDate.of(2026, 1, 31)
    private fun series(rule: RepeatRule = RepeatRule(RepeatUnit.DAY)) = ToastTask(
        id = "series", title = "重复订单", scheduleDate = anchor, repeatRule = rule,
        notes = "每次保留", quantity = 2, createdAt = 42,
    )

    @Test fun frequencyLabelsUseTheAnchorsCalendarPosition() {
        val wednesday = LocalDate.of(2026, 10, 21)
        assertEquals("每天", RepeatRule(RepeatUnit.DAY).frequencyLabel(wednesday))
        assertEquals("每周三", RepeatRule(RepeatUnit.WEEK).frequencyLabel(wednesday))
        assertEquals("每月21日", RepeatRule(RepeatUnit.MONTH).frequencyLabel(wednesday))
        assertEquals("每年10月21日", RepeatRule(RepeatUnit.YEAR).frequencyLabel(wednesday))
        assertEquals("每周日", RepeatRule(RepeatUnit.WEEK).frequencyLabel(wednesday.plusDays(4)))
    }

    @Test fun customFrequencyLabelsKeepTheIntervalAndCalendarPosition() {
        val date = LocalDate.of(2026, 10, 21)
        assertEquals("每 2 天", RepeatRule(RepeatUnit.DAY, 2).frequencyLabel(date))
        assertEquals("每 2 周 · 周三", RepeatRule(RepeatUnit.WEEK, 2).frequencyLabel(date))
        assertEquals("每 2 个月 · 21日", RepeatRule(RepeatUnit.MONTH, 2).frequencyLabel(date))
        assertEquals("每 2 年 · 10月21日", RepeatRule(RepeatUnit.YEAR, 2).frequencyLabel(date))
    }

    @Test fun anchoredSummaryRetainsEndConditionsAndOriginalMonthOrLeapDay() {
        assertEquals("每月31日 · 共 3 次", RepeatRule(RepeatUnit.MONTH, count = 3).summary(anchor))
        val leapDay = LocalDate.of(2024, 2, 29)
        val until = LocalDate.of(2028, 2, 29)
        assertEquals("每年2月29日 · 至 2028-02-29", RepeatRule(RepeatUnit.YEAR, untilDate = until).summary(leapDay))
        assertEquals("每周六 · 永不结束", RepeatRule(RepeatUnit.WEEK).summary(anchor))
    }

    @Test fun missingAnchorPreservesExistingGenericSummaries() {
        assertEquals("每周 · 永不结束", RepeatRule(RepeatUnit.WEEK).summary())
        assertEquals("每 2 个月 · 共 3 次", RepeatRule(RepeatUnit.MONTH, 2, count = 3).summary())
        assertEquals("每年", RepeatRule(RepeatUnit.YEAR).frequencyLabel())
    }

    @Test fun monthlyClampingAlwaysUsesOriginalDay() {
        val dates = occurrenceDates(RepeatRule(RepeatUnit.MONTH), anchor, anchor, anchor.plusMonths(4))
        assertEquals(listOf("2026-01-31", "2026-02-28", "2026-03-31", "2026-04-30", "2026-05-31"), dates.map(LocalDate::toString))
        assertEquals(LocalDate.of(2026, 3, 31), nextOccurrenceDate(RepeatRule(RepeatUnit.MONTH), anchor, LocalDate.of(2026, 3, 1)))
        assertFalse(isOccurrenceDate(RepeatRule(RepeatUnit.MONTH), anchor, LocalDate.of(2026, 3, 28)))
    }

    @Test fun leapDayReturnsInLeapYearsWithoutDrift() {
        val first = LocalDate.of(2024, 2, 29)
        val rule = RepeatRule(RepeatUnit.YEAR)
        assertEquals(listOf("2024-02-29", "2025-02-28", "2026-02-28", "2027-02-28", "2028-02-29"),
            occurrenceDates(rule, first, first, first.plusYears(4)).map(LocalDate::toString))
    }

    @Test fun customIntervalsAndInclusiveEndAreRespected() {
        val rule = RepeatRule(RepeatUnit.WEEK, interval = 2, untilDate = anchor.plusDays(28))
        assertEquals(listOf(anchor, anchor.plusDays(14), anchor.plusDays(28)), occurrenceDates(rule, anchor, anchor.minusYears(1), anchor.plusYears(1)))
        assertNull(nextOccurrenceDate(rule, anchor, anchor.plusDays(29)))
        assertEquals(3L, occurrenceCount(rule, anchor))
        assertEquals(0L, occurrenceCount(RepeatRule(RepeatUnit.DAY, untilDate = anchor.minusDays(1)), anchor))
    }

    @Test fun countIncludesFirstAndSeekingPastCountEnds() {
        val rule = RepeatRule(RepeatUnit.MONTH, count = 3)
        assertEquals(listOf(anchor, anchor.plusMonths(1), anchor.plusMonths(2)), occurrenceDates(rule, anchor, anchor, LocalDate.MAX))
        assertEquals(3L, occurrenceCount(rule, anchor))
        assertNull(nextOccurrenceDate(rule, anchor, anchor.plusMonths(3)))
        assertNull(occurrenceCount(RepeatRule(RepeatUnit.YEAR), anchor))
    }

    @Test fun rangeSeekAndResultLimitDoNotTraverseOldOccurrences() {
        val first = LocalDate.of(-100_000_000, 1, 1)
        val distant = LocalDate.of(100_000_000, 5, 3)
        assertEquals(listOf(distant, distant.plusDays(1)), occurrenceDates(RepeatRule(RepeatUnit.DAY), first, distant, LocalDate.MAX, 2))
        assertEquals(distant, nextOccurrenceDate(RepeatRule(RepeatUnit.DAY), first, distant))
        assertTrue(occurrenceDates(RepeatRule(RepeatUnit.DAY), anchor, anchor, anchor.plusDays(1), 0).isEmpty())
        assertTrue(occurrenceDates(RepeatRule(RepeatUnit.DAY), anchor, anchor.plusDays(1), anchor).isEmpty())
    }

    @Test fun largeIntervalsAndDateOverflowTerminateSafely() {
        val rule = RepeatRule(RepeatUnit.YEAR, Int.MAX_VALUE)
        assertEquals(listOf(anchor), occurrenceDates(rule, anchor, LocalDate.MIN, LocalDate.MAX))
        assertNull(nextOccurrenceDate(rule, anchor, anchor.plusDays(1)))
        assertEquals(listOf(LocalDate.MAX), occurrenceDates(RepeatRule(RepeatUnit.DAY), LocalDate.MAX, LocalDate.MAX, LocalDate.MAX))
        assertEquals(1L, occurrenceCount(rule.copy(count = Int.MAX_VALUE), anchor))
    }

    @Test fun invalidRulesAreRejectedAtBoundary() {
        listOf<() -> RepeatRule>(
            { RepeatRule(RepeatUnit.DAY, 0) },
            { RepeatRule(RepeatUnit.WEEK, -1) },
            { RepeatRule(RepeatUnit.MONTH, count = 0) },
            { RepeatRule(RepeatUnit.YEAR, count = 1, untilDate = anchor) },
        ).forEach { make ->
            try { make(); fail("Invalid recurrence must fail") } catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun customWeekdayStartsOnTheNextMatchingDayAndKeepsTheInterval() {
        val start = LocalDate.of(2026, 11, 17)
        val friday = LocalDate.of(2026, 11, 20)
        val rule = RepeatRule(RepeatUnit.WEEK, interval = 2, count = 2, weekday = DayOfWeek.FRIDAY)
        assertEquals("每 2 周 · 周五", rule.frequencyLabel(start))
        assertEquals(listOf(friday, friday.plusWeeks(2)), occurrenceDates(rule, start, start, LocalDate.MAX))
        assertEquals(friday, rule.firstOccurrenceDate(friday))
        assertEquals(0L, occurrenceCount(rule.copy(count = null, untilDate = friday.minusDays(1)), start))
        val template = series(rule).copy(scheduleDate = start)
        assertNull(resolveOccurrence(listOf(template), occurrenceId(template.id, start)))
        assertEquals(friday, recurringBoardTasks(listOf(template), start).single().scheduleDate)
    }

    @Test fun explicitMonthlyDayReturnsTo31AfterAFebruaryFirstOccurrence() {
        val start = LocalDate.of(2026, 2, 10)
        val rule = RepeatRule(RepeatUnit.MONTH, monthDay = 31)
        assertEquals("每月31日", rule.frequencyLabel(start))
        assertEquals(listOf("2026-02-28", "2026-03-31", "2026-04-30", "2026-05-31"),
            occurrenceDates(rule, start, start, LocalDate.MAX, limit = 4).map(LocalDate::toString))
        assertEquals(LocalDate.of(2026, 3, 31), nextOccurrenceDate(rule, start, LocalDate.of(2026, 3, 1)))
    }

    @Test fun explicitAnnualMonthAndDayRestoreLeapDayAndRespectUntil() {
        val start = LocalDate.of(2026, 11, 17)
        val rule = RepeatRule(RepeatUnit.YEAR, untilDate = LocalDate.of(2028, 2, 29),
            monthDay = 29, yearMonth = Month.FEBRUARY)
        assertEquals("每年2月29日", rule.frequencyLabel(start))
        assertEquals(listOf("2027-02-28", "2028-02-29"),
            occurrenceDates(rule, start, start, LocalDate.MAX).map(LocalDate::toString))
        assertEquals(2L, occurrenceCount(rule, start))
        assertThrows(IllegalArgumentException::class.java) { rule.copy(monthDay = 30) }
        assertThrows(IllegalArgumentException::class.java) {
            TaskRules.validate(series(rule.copy(untilDate = start.plusDays(2))).copy(scheduleDate = start), emptyList())
        }
    }

    @Test fun evenFirstOccurrenceHasStableSeparateIdentityAndOwnCompletion() {
        val template = series().copy(status = TaskStatus.DONE, completedAt = 99)
        val id = occurrenceId(template.id, anchor)
        val occurrence = resolveOccurrence(listOf(template), id)!!
        assertNotEquals(template.id, occurrence.id)
        assertEquals("series", occurrence.repeatSeriesId)
        assertEquals(anchor, occurrence.repeatOccurrenceDate)
        assertEquals(TaskStatus.PENDING, occurrence.status)
        assertNull(occurrence.completedAt)
        assertNull(occurrence.repeatRule)
        assertEquals(template.notes, occurrence.notes)
        assertEquals(template.quantity, occurrence.quantity)
        assertEquals(template.createdAt, occurrence.createdAt)
        assertEquals(occurrence, resolveOccurrence(listOf(template), id))
    }

    @Test fun resolverRejectsMalformedOutOfSeriesAndCancelledIds() {
        val template = series(RepeatRule(RepeatUnit.WEEK, count = 2))
        assertNull(resolveOccurrence(listOf(template), "series@repeat:no-date"))
        assertNull(resolveOccurrence(listOf(template), occurrenceId("missing", anchor)))
        assertNull(resolveOccurrence(listOf(template), occurrenceId("series", anchor.plusDays(1))))
        assertNull(resolveOccurrence(listOf(template), occurrenceId("series", anchor.plusDays(14))))
        val cancelled = resolveOccurrence(listOf(template), occurrenceId("series", anchor))!!.copy(repeatCancelled = true)
        assertNull(resolveOccurrence(listOf(template, cancelled), cancelled.id))
    }

    @Test fun multiDayOccurrencesShiftAllOffsetsAndCanEnterViewportBeforeStart() {
        val template = series(RepeatRule(RepeatUnit.MONTH)).copy(
            startMinute = 1380, endMinute = 120, scheduleEndDate = anchor.plusDays(2), deadline = anchor.plusDays(4),
        )
        val feb = anchor.plusMonths(1)
        val visibleDay = feb.plusDays(1)
        val occurrence = expandRecurringTasks(listOf(template), visibleDay, visibleDay).single()
        assertEquals(feb, occurrence.scheduleDate)
        assertEquals(feb.plusDays(2), occurrence.scheduleEndDate)
        assertEquals(feb.plusDays(4), occurrence.deadline)
        assertEquals(1380, occurrence.startMinute)
        assertEquals(120, occurrence.endMinute)
        assertTrue(occurrence.overlapsScheduleRange(visibleDay, visibleDay))
    }

    @Test fun endAndDeadlineOverflowNeverWrapOrCrash() {
        val template = series().copy(scheduleEndDate = anchor.plusDays(2), deadline = anchor.plusDays(4))
        assertNull(resolveOccurrence(listOf(template), occurrenceId(template.id, LocalDate.MAX)))
        assertTrue(expandRecurringTasks(listOf(template), LocalDate.MAX, LocalDate.MAX, 3).isEmpty())
    }

    @Test fun storedOverridesReplaceTheirSlotsWithoutDuplicateOrMovedGhost() {
        val template = series()
        val originalId = occurrenceId(template.id, anchor)
        val moved = resolveOccurrence(listOf(template), originalId)!!.copy(scheduleDate = anchor.plusDays(10), title = "只修改这次")
        val old = expandRecurringTasks(listOf(template, moved), anchor, anchor)
        assertTrue(old.isEmpty())
        val movedRange = expandRecurringTasks(listOf(template, moved), anchor.plusDays(10), anchor.plusDays(10))
        assertEquals(2, movedRange.size)
        assertEquals(1, movedRange.count { it.id == originalId })
        assertEquals("只修改这次", resolveOccurrence(listOf(template, moved), originalId)!!.title)
    }

    @Test fun cancelledSlotsDisappearAndDoNotReappearWhenRuleChanges() {
        val template = series()
        val cancelled = resolveOccurrence(listOf(template), occurrenceId(template.id, anchor))!!.copy(repeatCancelled = true)
        assertTrue(expandRecurringTasks(listOf(template, cancelled), anchor, anchor).isEmpty())
        val board = recurringBoardTasks(listOf(template, cancelled), anchor)
        assertEquals(anchor.plusDays(1), board.single().scheduleDate)
        assertFalse(board.any { it.repeatCancelled })
    }

    @Test fun explicitExceptionSurvivesRuleEditAndNormalOrdersAreNeverTruncated() {
        val template = series()
        val override = resolveOccurrence(listOf(template), occurrenceId(template.id, anchor.plusDays(1)))!!.copy(title = "独立修改")
        val changed = template.copy(repeatRule = RepeatRule(RepeatUnit.YEAR))
        val normal = ToastTask(id = "normal", title = "随手记")
        val expanded = expandRecurringTasks(listOf(changed, override, normal), anchor.plusDays(1), anchor.plusDays(1), 0)
        assertEquals(setOf("normal", override.id), expanded.map { it.id }.toSet())
    }

    @Test fun foreverBoardIsFiniteIncludesHistoryAndMovesToNextUnmodifiedOccurrence() {
        val template = series()
        val done = resolveOccurrence(listOf(template), occurrenceId(template.id, anchor))!!.copy(status = TaskStatus.DONE, completedAt = 50)
        val skipped = resolveOccurrence(listOf(template), occurrenceId(template.id, anchor.plusDays(1)))!!.copy(repeatCancelled = true)
        val board = recurringBoardTasks(listOf(template, done, skipped), anchor)
        assertEquals(2, board.size)
        assertEquals(done, board.first())
        assertEquals(anchor.plusDays(2), board.last().scheduleDate)
        assertFalse(board.any { it.id == template.id })
    }

    @Test fun ongoingMultiDayOccurrenceAppearsOnBoardBeforeNextStart() {
        val template = series(RepeatRule(RepeatUnit.MONTH)).copy(scheduleEndDate = anchor.plusDays(4))
        val board = recurringBoardTasks(listOf(template), anchor.plusDays(2))
        assertEquals(anchor, board.single().scheduleDate)
        assertEquals(anchor, recurringBoardTasks(listOf(template.copy(repeatRule = RepeatRule(RepeatUnit.MONTH, count = 1))), anchor.plusDays(5)).single().scheduleDate)
        val longLast = template.copy(repeatRule = RepeatRule(RepeatUnit.DAY, count = 1), scheduleEndDate = anchor.plusDays(8))
        assertEquals(anchor, recurringBoardTasks(listOf(longLast), anchor.plusDays(4)).single().scheduleDate)
    }

    @Test fun boardPresentationAttachesChildrenToCurrentOccurrenceWithoutMutatingStorage() {
        val parent = series()
        val child = ToastTask(id = "child", title = "子订单", parentId = parent.id)
        val repeatingChild = series().copy(id = "child-series", parentId = parent.id)
        val board = recurringBoardTasks(listOf(parent, child, repeatingChild), anchor)
        val currentParent = occurrenceId(parent.id, anchor)
        assertEquals(currentParent, board.first { it.id == child.id }.parentId)
        assertEquals(currentParent, board.first { it.repeatSeriesId == repeatingChild.id }.parentId)
        assertEquals(parent.id, child.parentId)
        assertEquals(parent.id, repeatingChild.parentId)
    }

    @Test fun dateFilteredHierarchyAlignsEachRepeatingChildWithItsOwnParentOccurrence() {
        val parent = series()
        val child = series().copy(id = "child-series", parentId = parent.id)
        val normal = ToastTask(id = "normal", title = "普通订单")
        val range = recurringTasksForRange(listOf(parent, child, normal), anchor, anchor.plusDays(2))
        assertEquals(7, range.size)
        assertEquals(3, range.count { it.repeatSeriesId == parent.id })
        assertEquals(3, range.count { it.repeatSeriesId == child.id })
        assertTrue(range.none { it.id == parent.id || it.id == child.id })
        range.filter { it.repeatSeriesId == child.id }.forEach { occurrence ->
            assertEquals(occurrenceId(parent.id, occurrence.repeatOccurrenceDate!!), occurrence.parentId)
        }
        assertEquals(parent.id, child.parentId)
    }

    @Test fun endedSeriesRemainOnlyAsRequiredAncestorContextIncludingNestedParents() {
        val parent = series(RepeatRule(RepeatUnit.DAY, count = 1))
        val nested = series(RepeatRule(RepeatUnit.DAY, count = 1)).copy(id = "nested", parentId = parent.id)
        val child = ToastTask(id = "child", title = "仍需完成的子订单", parentId = nested.id)
        val unrelated = series(RepeatRule(RepeatUnit.DAY, count = 1)).copy(id = "unrelated")
        val masters = listOf(parent, nested, unrelated)
        val cancelled = masters.map { master ->
            resolveOccurrence(masters, occurrenceId(master.id, anchor))!!.copy(repeatCancelled = true)
        }
        val raw = masters + child + cancelled
        val later = anchor.plusYears(1)
        for (projected in listOf(recurringBoardTasks(raw, later), recurringTasksForRange(raw, later, later))) {
            assertEquals(setOf("series", "nested", "child"), projected.map { it.id }.toSet())
            assertEquals(3, projected.size)
            assertEquals("nested", projected.first { it.id == child.id }.parentId)
            assertEquals("series", projected.first { it.id == nested.id }.parentId)
            assertNotNull(projected.first { it.id == parent.id }.repeatRule)
        }
        assertEquals("nested", child.parentId)
    }

    @Test fun expiredFiniteSeriesKeepsOldestUntreatedOccurrenceDiscoverable() {
        val template = series(RepeatRule(RepeatUnit.DAY, count = 3))
        val later = anchor.plusYears(1)
        assertEquals(anchor, recurringBoardTasks(listOf(template), later).single().scheduleDate)
        val first = resolveOccurrence(listOf(template), occurrenceId(template.id, anchor))!!.copy(status = TaskStatus.DONE)
        val skipped = resolveOccurrence(listOf(template), occurrenceId(template.id, anchor.plusDays(1)))!!.copy(repeatCancelled = true)
        val board = recurringBoardTasks(listOf(template, first, skipped), later)
        assertEquals(2, board.size)
        assertEquals(anchor.plusDays(2), board.single { it.status == TaskStatus.PENDING }.scheduleDate)
    }

    @Test fun resolvedFiniteSeriesAddsNoVirtualDuplicateIncludingStoredPendingInstance() {
        val template = series(RepeatRule(RepeatUnit.DAY, count = 3))
        val occurrences = (0L..2L).map { offset ->
            resolveOccurrence(listOf(template), occurrenceId(template.id, anchor.plusDays(offset)))!!.copy(
                status = if (offset == 2L) TaskStatus.PENDING else TaskStatus.DONE,
            )
        }
        val withPending = recurringBoardTasks(listOf(template) + occurrences, anchor.plusYears(1))
        assertEquals(occurrences, withPending)
        val allDone = occurrences.map { it.copy(status = TaskStatus.DONE) }
        assertEquals(allDone, recurringBoardTasks(listOf(template) + allDone, anchor.plusYears(1)))
    }

    @Test fun seriesAndExceptionsKeepSavedSourcePositionWhenMixedWithNormalOrders() {
        val first = ToastTask(id = "first", title = "首张普通订单")
        val middle = ToastTask(id = "middle", title = "中间普通订单")
        val last = ToastTask(id = "last", title = "末张普通订单")
        val a = series()
        val b = series().copy(id = "series-b")
        val history = resolveOccurrence(listOf(a), occurrenceId(a.id, anchor))!!.copy(status = TaskStatus.DONE)
        val raw = listOf(first, a, middle, history, b, last)
        val today = anchor.plusDays(1)
        val aCurrent = occurrenceId(a.id, today)
        val bCurrent = occurrenceId(b.id, today)
        assertEquals(listOf(first.id, history.id, aCurrent, middle.id, bCurrent, last.id),
            recurringBoardTasks(raw, today).map { it.id })
        assertEquals(listOf(first.id, aCurrent, middle.id, bCurrent, last.id),
            recurringTasksForRange(raw, today, today).map { it.id })
        val reordered = TaskRules.reorderSibling(a.id, middle.id, raw)
        assertEquals(listOf(first.id, middle.id, history.id, aCurrent, bCurrent, last.id),
            recurringBoardTasks(reordered, today).map { it.id })
        assertEquals(listOf(first.id, middle.id, aCurrent, bCurrent, last.id),
            recurringTasksForRange(reordered, today, today).map { it.id })
    }

    @Test fun ChineseSummaryExplainsIntervalAndEnding() {
        assertEquals("每天 · 永不结束", RepeatRule(RepeatUnit.DAY).summary())
        assertEquals("每 2 周 · 共 5 次", RepeatRule(RepeatUnit.WEEK, 2, count = 5).summary())
        assertEquals("每月 · 至 $anchor", RepeatRule(RepeatUnit.MONTH, untilDate = anchor).summary())
    }
}
