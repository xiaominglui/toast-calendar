package com.toastcalendar.app.ui

import com.toastcalendar.app.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class TopOrdersTest {
    private val today = LocalDate.of(2026, 11, 29)
    private fun task(id: String, parent: String? = null) = ToastTask(id = id, title = id, parentId = parent, scheduleDate = today)
    private fun ranks(tasks: List<ToastTask>, state: BoardSelection = BoardSelection(), structure: Boolean = false, search: String = "") =
        presentBoard(tasks, structure, state, search, today).topRanks

    @Test fun picksFirstThreeUnfinishedRowsAndPromotesNextAfterCompletion() {
        val tasks = listOf(task("one"), task("done").copy(status = TaskStatus.DONE), task("two"), task("three"), task("four"))
        assertEquals(mapOf("one" to 1, "two" to 2, "three" to 3), ranks(tasks))
        assertEquals(mapOf("two" to 1, "three" to 2, "four" to 3), ranks(tasks.map { if (it.id == "one") it.copy(status = TaskStatus.DONE) else it }))
    }

    @Test fun followsPersistedSiblingOrder() {
        val tasks = listOf(task("one"), task("two"), task("three"), task("four"))
        val reordered = TaskRules.reorderVisibleSiblings(listOf("four", "one", "two", "three"), tasks)
        assertEquals(mapOf("four" to 1, "one" to 2, "two" to 3), ranks(reordered))
    }

    @Test fun matchingChildIsRankedWithoutItsContextAncestor() {
        val tasks = listOf(task("parent").copy(status = TaskStatus.IN_PROGRESS), task("child", "parent"), task("other"))
        assertEquals(mapOf("child" to 1, "other" to 1), ranks(tasks))
    }

    @Test fun eachDirectParentAndMainOrdersHaveIndependentTopThree() {
        val tasks = listOf(
            task("a"), task("a1", "a"), task("grandchild", "a1"), task("a2", "a"),
            task("a3", "a"), task("a4", "a"), task("b"), task("b1", "b"),
            task("c"), task("d"), task("d1", "d"),
        )
        val expected = mapOf("a" to 1, "b" to 2, "c" to 3, "a1" to 1, "grandchild" to 1,
            "a2" to 2, "a3" to 3, "b1" to 1, "d1" to 1)
        for (structure in listOf(false, true)) {
            assertEquals(expected, ranks(tasks, structure = structure))
            val completed = tasks.map { if (it.id == "a2") it.copy(status = TaskStatus.DONE) else it }
            val promoted = expected - "a2" + mapOf("a3" to 2, "a4" to 3)
            assertEquals(promoted, ranks(completed, structure = structure))
            val reordered = TaskRules.reorderVisibleSiblings(listOf("a4", "a1", "a2", "a3"), tasks)
            assertEquals(expected - "a3" + mapOf("a4" to 1, "a1" to 2, "a2" to 3),
                ranks(reordered, structure = structure))
        }
    }

    @Test fun filtersAndSearchChooseOnlyTheDisplayedOrders() {
        val tasks = listOf(task("future").copy(scheduleDate = today.plusDays(1)), task("first"), task("second"))
        assertEquals(mapOf("first" to 1, "second" to 2), ranks(tasks, BoardSelection(rangeName = "TODAY")))
        assertEquals(mapOf("second" to 1), ranks(tasks, search = "second"))
        assertTrue(ranks(tasks, BoardSelection(statusName = "DONE")).isEmpty())
    }

    @Test fun collapsingAParentChangesTheVisibleTopThree() {
        val tasks = listOf(task("parent"), task("child", "parent"), task("other"))
        assertEquals(mapOf("parent" to 1, "child" to 1, "other" to 2), ranks(tasks))
        val state = BoardSelection(collapsedIds = listOf("parent"), expansionScope = BoardSelection().expansionKey(""))
        assertEquals(mapOf("parent" to 1, "other" to 2), ranks(tasks, state))
    }

    @Test fun structureAndVipKeepTheirOwnRolesInRanking() {
        val tasks = listOf(task("one"), task("two"), task("three"), task("vip").copy(clientVip = true))
        assertEquals(mapOf("one" to 1, "two" to 2, "three" to 3), ranks(tasks, structure = true))
    }
}
