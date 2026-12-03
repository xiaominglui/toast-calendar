package com.toastcalendar.app.ui

import com.toastcalendar.app.data.Guest
import com.toastcalendar.app.data.TaskStatus
import com.toastcalendar.app.data.ToastTask
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class BoardQueueTest {
    private val today = LocalDate.of(2026, 9, 10)
    private fun order(id: String, status: TaskStatus, parent: String? = null, date: LocalDate? = null) =
        ToastTask(id = id, title = id, status = status, parentId = parent, scheduleDate = date,
            startMinute = date?.let { 540 }, endMinute = date?.let { 600 }, createdAt = 1L)

    private fun project(tasks: List<ToastTask>, status: TaskStatus, range: BoardRange = BoardRange.ALL,
        query: String = "") = projectBoardQueue(tasks, false, status.name, range,
        searchMatchIds = boardSearchMatchIds(tasks, query), today = today)

    @Test fun inboxChildKeepsItsActiveParentAndCompletedSiblings() {
        val tasks = listOf(order("项目", TaskStatus.IN_PROGRESS), order("待办", TaskStatus.PENDING, "项目"),
            order("正在处理", TaskStatus.IN_PROGRESS, "项目"), order("已交付", TaskStatus.DONE, "项目"))
        val result = project(tasks, TaskStatus.PENDING)
        assertEquals(listOf("项目"), result.cards.map { it.id })
        assertEquals(setOf("待办"), result.matchingIds)
        assertEquals(setOf("项目", "待办", "已交付"), result.visibleIds)
        assertEquals(setOf("项目"), result.contextIds)
        assertEquals(setOf("项目"), result.autoExpandedIds)
        assertEquals(1, result.matchCount)
        assertEquals(TaskStatus.IN_PROGRESS, result.cards.single().status)
        assertEquals("项目", tasks[1].parentId)
    }

    @Test fun activeAndCompletedChildrenRetainTheSameRealRootInTheirOwnQueues() {
        val tasks = listOf(order("项目", TaskStatus.PENDING), order("今天的工作", TaskStatus.IN_PROGRESS, "项目", today),
            order("已交付", TaskStatus.DONE, "项目", today))
        val active = project(tasks, TaskStatus.IN_PROGRESS, BoardRange.TODAY)
        val completed = project(tasks, TaskStatus.DONE, BoardRange.TODAY)
        assertEquals(listOf("项目"), active.cards.map { it.id })
        assertEquals(listOf("项目"), completed.cards.map { it.id })
        assertEquals(setOf("项目", "今天的工作", "已交付"), active.visibleIds)
        assertEquals(setOf("项目", "已交付"), completed.visibleIds)
        assertEquals(1, active.matchCount)
        assertEquals(1, completed.matchCount)
    }

    @Test fun matchingDescendantsKeepEveryIntermediateAncestorWithoutDuplicateCards() {
        val tasks = listOf(order("a", TaskStatus.IN_PROGRESS), order("b", TaskStatus.PENDING, "a"),
            order("c", TaskStatus.IN_PROGRESS, "b"), order("d", TaskStatus.IN_PROGRESS, "c"))
        val result = project(tasks, TaskStatus.IN_PROGRESS)
        assertEquals(listOf("a"), result.cards.map { it.id })
        assertEquals(setOf("a", "c", "d"), result.matchingIds)
        assertEquals(setOf("a", "b", "c", "d"), result.visibleIds)
        assertEquals(setOf("b"), result.contextIds)
        assertEquals(setOf("a", "b", "c"), result.autoExpandedIds)
        assertEquals(3, result.matchCount)
    }

    @Test fun parentOutsideSelectedDateRemainsContextForTodaysChild() {
        val tasks = listOf(order("明天的项目", TaskStatus.IN_PROGRESS, date = today.plusDays(1)),
            order("今天的子项", TaskStatus.IN_PROGRESS, "明天的项目", today),
            order("明天的子项", TaskStatus.IN_PROGRESS, "明天的项目", today.plusDays(1)))
        val result = project(tasks, TaskStatus.IN_PROGRESS, BoardRange.TODAY)
        assertEquals(listOf("明天的项目"), result.cards.map { it.id })
        assertEquals(setOf("今天的子项"), result.matchingIds)
        assertEquals(setOf("明天的项目", "今天的子项"), result.visibleIds)
        assertEquals(setOf("明天的项目"), result.contextIds)
        assertEquals(1, result.matchCount)
    }

    @Test fun matchingRootDoesNotExposeUnrelatedChildrenFromOtherStatusesOrDates() {
        val tasks = listOf(order("项目", TaskStatus.PENDING, date = today), order("进行中", TaskStatus.IN_PROGRESS, "项目"),
            order("明天", TaskStatus.PENDING, "项目", today.plusDays(1)), order("未安排", TaskStatus.PENDING, "项目"))
        val result = project(tasks, TaskStatus.PENDING, BoardRange.TODAY)
        assertEquals(setOf("项目"), result.visibleIds)
        assertEquals(setOf("项目"), result.matchingIds)
        assertTrue(result.contextIds.isEmpty())
        assertTrue(result.autoExpandedIds.isEmpty())
    }

    @Test fun allStatusQueueAppliesDateToEachOrderAndCountsActualMatches() {
        val tasks = listOf(order("明天的项目", TaskStatus.IN_PROGRESS, date = today.plusDays(1)),
            order("今天的子项", TaskStatus.DONE, "明天的项目", today),
            order("明天的子项", TaskStatus.PENDING, "明天的项目", today.plusDays(1)))
        val result = projectBoardQueue(tasks, false, "ALL", BoardRange.TODAY, today = today)
        assertEquals(listOf("明天的项目"), result.cards.map { it.id })
        assertEquals(setOf("今天的子项"), result.matchingIds)
        assertEquals(setOf("明天的项目", "今天的子项"), result.visibleIds)
        assertEquals(1, result.matchCount)
        val allDates = projectBoardQueue(tasks, false, "ALL", BoardRange.ALL, today = today)
        assertEquals(3, allDates.matchCount)
        assertTrue(allDates.contextIds.isEmpty())
    }

    @Test fun searchKeepsTheFullAncestorPathButCountsOnlyActualTextAndStatusMatches() {
        val tasks = listOf(order("项目", TaskStatus.PENDING), order("实施阶段", TaskStatus.IN_PROGRESS, "项目"),
            order("Review UI", TaskStatus.IN_PROGRESS, "实施阶段"), order("不相关", TaskStatus.IN_PROGRESS, "项目"))
        assertEquals(setOf("Review UI"), boardSearchMatchIds(tasks, " review "))
        assertEquals(setOf("项目", "实施阶段", "Review UI"), boardSearchPathIds(tasks, " review "))
        val active = project(tasks, TaskStatus.IN_PROGRESS, query = "review")
        assertEquals(listOf("项目"), active.cards.map { it.id })
        assertEquals(setOf("Review UI"), active.matchingIds)
        assertEquals(setOf("项目", "实施阶段", "Review UI"), active.visibleIds)
        assertEquals(setOf("项目", "实施阶段"), active.contextIds)
        assertEquals(setOf("项目", "实施阶段"), active.autoExpandedIds)
        assertEquals(1, active.matchCount)
    }

    @Test fun searchDoesNotTurnAParentTextMatchIntoAMatchingChild() {
        val tasks = listOf(order("项目", TaskStatus.PENDING), order("工作", TaskStatus.IN_PROGRESS, "项目"))
        val result = project(tasks, TaskStatus.IN_PROGRESS, query = "项目")
        assertTrue(result.cards.isEmpty())
        assertTrue(result.visibleIds.isEmpty())
        assertEquals(0, result.matchCount)
    }

    @Test fun notesAndGuestSearchUseActualOrdersAndCaseInsensitiveTrimmedText() {
        val tasks = listOf(order("root", TaskStatus.DONE),
            order("child", TaskStatus.PENDING, "root").copy(notes = "Review FIGMA"),
            order("other", TaskStatus.PENDING).copy(guest = Guest.FAMILY))
        assertEquals(setOf("child"), boardSearchMatchIds(tasks, " figma "))
        assertEquals(setOf("other"), boardSearchMatchIds(tasks, "家庭"))
        assertEquals(setOf("root", "child", "other"), boardSearchMatchIds(tasks, " "))
        assertTrue(boardSearchMatchIds(tasks, "不存在").isEmpty())
    }

    @Test fun bothViewsApplyTheSameCategoryDateAndStatusFilters() {
        val tasks = listOf(order("work", TaskStatus.IN_PROGRESS, date = today.plusDays(1)),
            order("family child", TaskStatus.PENDING, "work", today).copy(guest = Guest.FAMILY),
            order("done child", TaskStatus.DONE, "work", today),
            order("family", TaskStatus.PENDING, date = today).copy(guest = Guest.FAMILY),
            order("work child", TaskStatus.IN_PROGRESS, "family", today))
        for (structure in listOf(false, true)) {
            val result = projectBoardQueue(tasks, structure, BOARD_UNFINISHED, BoardRange.TODAY,
                guestName = Guest.WORK.name, today = today)
            assertEquals(listOf("work"), result.cards.map { it.id })
            assertEquals(setOf("family child"), result.matchingIds)
            assertEquals(setOf("work", "family child"), result.visibleIds)
            assertEquals(setOf("work"), result.contextIds)
            assertEquals(setOf("work"), result.autoExpandedIds)
            val done = projectBoardQueue(tasks, structure, TaskStatus.DONE.name, BoardRange.TODAY,
                guestName = Guest.WORK.name, today = today)
            assertEquals(setOf("done child"), done.matchingIds)
        }
    }

    @Test fun datedPendingOrdersRemainInInboxAcrossPastAndFutureDates() {
        val tasks = listOf(order("随手记", TaskStatus.PENDING),
            order("上周", TaskStatus.PENDING, date = today.minusDays(7)),
            order("今天", TaskStatus.PENDING, date = today),
            order("明年", TaskStatus.PENDING, date = today.plusYears(1)),
            order("已开始", TaskStatus.IN_PROGRESS, date = today.plusDays(1)))
        val inbox = project(tasks, TaskStatus.PENDING)
        assertEquals(listOf("随手记", "上周", "今天", "明年"), inbox.cards.map { it.id })
        assertEquals(4, inbox.matchCount)
    }

    @Test fun explicitTodayFilterExcludesUndatedCapturesAndFuturePlans() {
        val tasks = listOf(order("随手记", TaskStatus.PENDING),
            order("今天", TaskStatus.PENDING, date = today),
            order("明天", TaskStatus.PENDING, date = today.plusDays(1)))
        assertEquals(listOf("今天"), project(tasks, TaskStatus.PENDING, BoardRange.TODAY).cards.map { it.id })
    }

    @Test fun unscheduledOrdersMatchOnlyAllDatesAcrossStatusQueuesEvenWithADeadline() {
        val tasks = listOf(order("随手记", TaskStatus.PENDING),
            order("只有期限", TaskStatus.PENDING).copy(deadline = today),
            order("处理中未安排", TaskStatus.IN_PROGRESS), order("已完成未安排", TaskStatus.DONE))
        for (range in BoardRange.entries.filter { it != BoardRange.ALL }) {
            for (status in TaskStatus.entries) {
                val result = project(tasks, status, range)
                assertTrue("$status/$range has no scheduled match", result.matchingIds.isEmpty())
                assertTrue("$status/$range must not revive undated orders", result.visibleIds.isEmpty())
                assertEquals(0, result.matchCount)
            }
            assertTrue(projectBoardQueue(tasks, false, "ALL", range, today = today).cards.isEmpty())
        }
        for (status in TaskStatus.entries) {
            assertEquals(tasks.filter { it.status == status }.map { it.id }.toSet(),
                project(tasks, status).matchingIds)
        }
        assertEquals(tasks.map { it.id }.toSet(),
            projectBoardQueue(tasks, false, "ALL", BoardRange.ALL, today = today).matchingIds)
    }

    @Test fun undatedParentIsOnlyNavigationContextForADatedChild() {
        val tasks = listOf(order("未安排项目", TaskStatus.PENDING),
            order("当天子项", TaskStatus.PENDING, "未安排项目", today),
            order("未安排兄弟", TaskStatus.PENDING, "未安排项目"))
        for (range in BoardRange.entries.filter { it != BoardRange.ALL }) {
            val result = project(tasks, TaskStatus.PENDING, range)
            assertEquals(listOf("未安排项目"), result.cards.map { it.id })
            assertEquals(setOf("当天子项"), result.matchingIds)
            assertEquals(setOf("未安排项目", "当天子项"), result.visibleIds)
            assertEquals(setOf("未安排项目"), result.contextIds)
            assertEquals(setOf("未安排项目"), result.autoExpandedIds)
            assertEquals(1, result.matchCount)
        }
        assertEquals(3, project(tasks, TaskStatus.PENDING).matchCount)
    }

    @Test fun undatedCompletedChildrenDoNotCreateAnExplicitDateGroup() {
        val tasks = listOf(order("处理中项目", TaskStatus.IN_PROGRESS),
            order("完成子项", TaskStatus.DONE, "处理中项目"))
        for (range in BoardRange.entries.filter { it != BoardRange.ALL }) {
            for (status in listOf(TaskStatus.PENDING, TaskStatus.IN_PROGRESS)) {
                assertTrue(project(tasks, status, range).visibleIds.isEmpty())
            }
        }
        // Completion retention still works in the unfiltered queue.
        assertEquals(setOf("处理中项目", "完成子项"), project(tasks, TaskStatus.PENDING).visibleIds)
    }

    @Test fun textSearchDoesNotBypassTheSelectedDateRangeForUnscheduledOrders() {
        val tasks = listOf(order("Review 随手记", TaskStatus.PENDING),
            order("Review 今天", TaskStatus.PENDING, date = today))
        for (range in BoardRange.entries.filter { it != BoardRange.ALL }) {
            val result = project(tasks, TaskStatus.PENDING, range, query = " review ")
            assertEquals(setOf("Review 今天"), result.matchingIds)
            assertEquals(setOf("Review 今天"), result.visibleIds)
            assertEquals(1, result.matchCount)
        }
        assertEquals(2, project(tasks, TaskStatus.PENDING, query = "review").matchCount)
    }

    @Test fun dateOnlyCrossDayOrdersMatchAllOverlappedRanges() {
        val task = order("跨天", TaskStatus.PENDING, date = today.minusDays(2)).copy(startMinute = null,
            endMinute = null, scheduleEndDate = today.plusDays(2))
        BoardRange.entries.forEach { range -> assertEquals(setOf(task.id), project(listOf(task), TaskStatus.PENDING, range).matchingIds) }
    }

    @Test fun orphanedAndStandaloneOrdersStayDiscoverableWithoutReparenting() {
        val tasks = listOf(order("orphan", TaskStatus.IN_PROGRESS, "missing"), order("leaf", TaskStatus.PENDING, "orphan"),
            order("standalone", TaskStatus.PENDING))
        val result = project(tasks, TaskStatus.PENDING)
        assertEquals(listOf("orphan", "standalone"), result.cards.map { it.id })
        assertEquals(setOf("orphan", "leaf", "standalone"), result.visibleIds)
        assertEquals("missing", result.cards.first().parentId)
        assertEquals(2, result.matchCount)
    }

    @Test fun cyclesHaveOneStableCardPerComponentEvenIfDescendantComesFirst() {
        val tasks = listOf(order("tail", TaskStatus.PENDING, "b"), order("b", TaskStatus.DONE, "a"),
            order("a", TaskStatus.IN_PROGRESS, "b"), order("self", TaskStatus.PENDING, "self"))
        val result = project(tasks, TaskStatus.PENDING)
        assertEquals(listOf("b", "self"), result.cards.map { it.id })
        assertEquals(setOf("tail", "a", "b", "self"), result.visibleIds)
        assertEquals(setOf("tail", "self"), result.matchingIds)
        assertEquals(setOf("a"), result.contextIds)
        assertEquals(2, result.matchCount)
    }

    @Test fun projectionPreservesInputOrderObjectsAndAllStoredTaskFields() {
        val tasks = listOf(order("child first", TaskStatus.PENDING, "parent"), order("second root", TaskStatus.PENDING),
            order("parent", TaskStatus.IN_PROGRESS), order("sibling", TaskStatus.PENDING, "parent"))
        val before = tasks.map { it.copy() }
        val result = project(tasks, TaskStatus.PENDING)
        assertEquals(listOf("second root", "parent"), result.cards.map { it.id })
        result.cards.forEach { assertSame(tasks.first { task -> task.id == it.id }, it) }
        assertEquals(before, tasks)
        assertEquals(listOf("child first", "second root", "parent", "sibling"), tasks.map { it.id })
    }

    @Test fun emptyAndFullyFilteredDataHaveNoCardsOrContext() {
        listOf(emptyList(), listOf(order("done", TaskStatus.DONE))).forEach { tasks ->
            val result = project(tasks, TaskStatus.PENDING)
            assertTrue(result.cards.isEmpty())
            assertTrue(result.matchingIds.isEmpty())
            assertTrue(result.visibleIds.isEmpty())
            assertTrue(result.contextIds.isEmpty())
            assertTrue(result.autoExpandedIds.isEmpty())
        }
    }
}
