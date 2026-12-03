package com.toastcalendar.app.ui

import com.toastcalendar.app.data.TaskStatus
import com.toastcalendar.app.data.ToastTask
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class BoardCompletionProjectionTest {
    private val today = LocalDate.of(2026, 10, 28)

    private fun order(
        id: String,
        status: TaskStatus = TaskStatus.PENDING,
        parent: String? = null,
        date: LocalDate? = null,
    ) = ToastTask(id = id, title = id, status = status, parentId = parent,
        scheduleDate = date, createdAt = 1L,
        completedAt = if (status == TaskStatus.DONE) 2L else null)

    private fun project(
        tasks: List<ToastTask>,
        status: TaskStatus = TaskStatus.PENDING,
        range: BoardRange = BoardRange.ALL,
        query: String = "",
        structure: Boolean = false,
    ) = projectBoardQueue(tasks, structure, status.name, range,
        searchMatchIds = boardSearchMatchIds(tasks, query), today = today)

    private fun visibleOrder(tasks: List<ToastTask>, result: BoardQueueProjection): List<String> =
        tasks.filter { it.id in result.visibleIds }.map { it.id }

    @Test fun ordinaryChildCompletionRetainsOrderAndCompletedRowsThroughTheLastChild() {
        val original = listOf(order("parent"), order("first", parent = "parent"),
            order("second", parent = "parent"))
        for (completed in 0..2) {
            val tasks = original.mapIndexed { index, task ->
                if (index in 1..completed) task.copy(status = TaskStatus.DONE, completedAt = 2L) else task
            }
            val result = project(tasks)
            assertEquals(listOf("parent"), result.cards.map { it.id })
            assertEquals(listOf("parent", "first", "second"), visibleOrder(tasks, result))
            assertEquals(3 - completed, result.matchCount)
            assertTrue(result.contextIds.isEmpty())
            assertEquals(setOf("parent"), result.autoExpandedIds)
            val directChildren = tasks.filter { it.parentId == "parent" && it.id in result.visibleIds }
            assertEquals(2, directChildren.size)
            assertEquals(completed, directChildren.count { it.status == TaskStatus.DONE })
        }
        assertEquals(listOf(TaskStatus.PENDING, TaskStatus.PENDING, TaskStatus.PENDING),
            original.map { it.status })
    }

    @Test fun lastPendingChildRemainsUnderAnActiveContextParentWithNoPendingBadge() {
        val before = listOf(order("parent", TaskStatus.IN_PROGRESS), order("child", parent = "parent"))
        val after = before.map { if (it.id == "child") it.copy(status = TaskStatus.DONE, completedAt = 2L) else it }
        assertEquals(setOf("child"), project(before).matchingIds)
        val result = project(after)
        assertEquals(listOf("parent"), result.cards.map { it.id })
        assertEquals(listOf("parent", "child"), visibleOrder(after, result))
        assertEquals(setOf("parent"), result.contextIds)
        assertFalse("Retained completion must keep its checkbox", "child" in result.contextIds)
        assertTrue(result.matchingIds.isEmpty())
        assertEquals(0, result.matchCount)
        assertEquals(setOf("parent"), result.autoExpandedIds)
        assertEquals(TaskStatus.IN_PROGRESS, result.cards.single().status)
    }

    @Test fun completedChildCanRemainInActiveQueueUnderItsPendingParent() {
        val tasks = listOf(order("parent"), order("child", TaskStatus.DONE, "parent"))
        val result = project(tasks, TaskStatus.IN_PROGRESS)
        assertEquals(listOf("parent", "child"), visibleOrder(tasks, result))
        assertEquals(setOf("parent"), result.contextIds)
        assertTrue(result.matchingIds.isEmpty())
        assertEquals(0, result.matchCount)
    }

    @Test fun finishingParentRemovesTheFullyCompletedGroupFromBothActiveQueues() {
        val tasks = listOf(order("parent", TaskStatus.DONE),
            order("first", TaskStatus.DONE, "parent"), order("second", TaskStatus.DONE, "parent"))
        for (status in listOf(TaskStatus.PENDING, TaskStatus.IN_PROGRESS)) {
            val result = project(tasks, status)
            assertTrue(result.cards.isEmpty())
            assertTrue(result.visibleIds.isEmpty())
            assertTrue(result.contextIds.isEmpty())
            assertEquals(0, result.matchCount)
        }
    }

    @Test fun reopeningAChildRestoresItsActualPendingMatchWithoutMovingIt() {
        val completed = listOf(order("parent", TaskStatus.IN_PROGRESS),
            order("first", TaskStatus.DONE, "parent"), order("second", TaskStatus.DONE, "parent"))
        val reopened = completed.map { if (it.id == "first") it.copy(status = TaskStatus.PENDING, completedAt = null) else it }
        val result = project(reopened)
        assertEquals(listOf("parent", "first", "second"), visibleOrder(reopened, result))
        assertEquals(setOf("first"), result.matchingIds)
        assertEquals(1, result.matchCount)
        assertEquals(setOf("parent"), result.contextIds)
        assertEquals(listOf("parent", "first", "second"), completed.map { it.id })
    }

    @Test fun retainedCompletionMustMatchItsOwnSearchTextAndKeepItsAncestorPath() {
        val tasks = listOf(order("parent", TaskStatus.IN_PROGRESS),
            order("done target", TaskStatus.DONE, "parent"),
            order("other done", TaskStatus.DONE, "parent"),
            order("unrelated", TaskStatus.DONE))
        val result = project(tasks, query = " TARGET ")
        assertEquals(setOf("parent", "done target"), result.visibleIds)
        assertEquals(setOf("parent"), result.contextIds)
        assertTrue(result.matchingIds.isEmpty())
        assertEquals(0, result.matchCount)
        assertTrue("Ancestor text alone must not invent child matches", project(tasks, query = "parent").cards.isEmpty())
        assertTrue(project(tasks, query = "unrelated").cards.isEmpty())
    }

    @Test fun dateFilterRetainsOnlyOverlappingCompletedChildrenAndRequiredAncestors() {
        val tasks = listOf(order("parent", TaskStatus.IN_PROGRESS, date = today.plusDays(7)),
            order("today done", TaskStatus.DONE, "parent", today),
            order("future done", TaskStatus.DONE, "parent", today.plusDays(1)),
            order("cross day done", TaskStatus.DONE, "parent", today.minusDays(1)).copy(scheduleEndDate = today.plusDays(1)))
        val result = project(tasks, range = BoardRange.TODAY)
        assertEquals(listOf("parent", "today done", "cross day done"), visibleOrder(tasks, result))
        assertEquals(setOf("parent"), result.contextIds)
        assertEquals(0, result.matchCount)
        assertFalse("Future sibling must remain outside the date projection", "future done" in result.visibleIds)
        val directChildren = tasks.filter { it.parentId == "parent" }
        assertEquals(3, directChildren.size)
        assertEquals(3, directChildren.count { it.status == TaskStatus.DONE })
    }

    @Test fun nestedCompletionsKeepEveryLevelWithoutCountingGrandchildrenAsDirectChildren() {
        val tasks = listOf(order("root"), order("middle", TaskStatus.DONE, "root"),
            order("leaf", TaskStatus.DONE, "middle"), order("sibling", parent = "root"))
        val result = project(tasks)
        assertEquals(listOf("root", "middle", "leaf", "sibling"), visibleOrder(tasks, result))
        assertEquals(setOf("root", "sibling"), result.matchingIds)
        assertTrue(result.contextIds.isEmpty())
        assertEquals(setOf("root", "middle"), result.autoExpandedIds)
        assertEquals(2, tasks.count { it.parentId == "root" })
        assertEquals(1, tasks.count { it.parentId == "root" && it.status == TaskStatus.DONE })
        assertEquals(1, tasks.count { it.parentId == "middle" && it.status == TaskStatus.DONE })
    }

    @Test fun completedOrphanAndStandaloneRowsDoNotCreateActivityQueueGroups() {
        val tasks = listOf(order("orphan done", TaskStatus.DONE, "missing"),
            order("standalone done", TaskStatus.DONE), order("unrelated active", TaskStatus.IN_PROGRESS))
        val result = project(tasks)
        assertTrue(result.cards.isEmpty())
        assertTrue(result.visibleIds.isEmpty())
        assertEquals(0, result.matchCount)
        assertEquals("missing", tasks.first().parentId)
    }

    @Test fun malformedCycleUsesOneStableRootWithoutLoopingOrReparentingData() {
        val tasks = listOf(order("a", TaskStatus.IN_PROGRESS, "b"),
            order("b", TaskStatus.DONE, "a"), order("tail", TaskStatus.DONE, "b"))
        val result = project(tasks)
        assertEquals(listOf("a"), result.cards.map { it.id })
        assertEquals(setOf("a", "b", "tail"), result.visibleIds)
        assertEquals(setOf("a"), result.contextIds)
        assertEquals(0, result.matchCount)
        assertEquals(listOf("b", "a", "b"), tasks.map { it.parentId })
    }

    @Test fun doneAndAllQueuesKeepTheirExistingStatusAndDateRules() {
        val tasks = listOf(order("parent"), order("done", TaskStatus.DONE, "parent", today),
            order("active", TaskStatus.IN_PROGRESS, "parent", today),
            order("future done", TaskStatus.DONE, "parent", today.plusDays(1)))
        val done = project(tasks, TaskStatus.DONE, BoardRange.TODAY)
        assertEquals(setOf("parent", "done"), done.visibleIds)
        assertEquals(setOf("done"), done.matchingIds)
        assertEquals(setOf("parent"), done.contextIds)
        assertEquals(1, done.matchCount)
        val all = projectBoardQueue(tasks, false, "ALL", BoardRange.TODAY, today = today)
        assertEquals(setOf("parent", "done", "active"), all.visibleIds)
        assertEquals(2, all.matchCount)
        assertEquals(setOf("parent"), all.contextIds)
    }

    @Test fun structureViewShowsMatchingSearchPathAndExcludesItFromRank() {
        val tasks = listOf(order("parent", TaskStatus.PENDING, date = today.plusYears(1)),
            order("done", TaskStatus.DONE, "parent", today),
            order("active", TaskStatus.IN_PROGRESS, "parent", today))
        val selection = BoardSelection(statusName = BOARD_UNFINISHED, rangeName = BoardRange.TODAY.name)
        val visible = presentBoard(tasks, true, selection, "", today)
        assertEquals(listOf("parent", "active"), visible.rows.map { it.task.id })
        assertTrue(visible.rows.first().contextOnly)
        assertEquals(mapOf("active" to 1), visible.topRanks)
        val searched = presentBoard(tasks, true, selection, "done", today)
        assertTrue(searched.rows.isEmpty())
    }
}
