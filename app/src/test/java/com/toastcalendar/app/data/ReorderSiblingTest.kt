package com.toastcalendar.app.data

import org.junit.Assert.*
import org.junit.Test

class ReorderSiblingTest {
    private fun task(id: String, parentId: String? = null) =
        ToastTask(id = id, title = id, parentId = parentId, createdAt = 1L)

    @Test fun draggingAcrossSeveralVisibleSiblingsInsertsWithoutMovingHiddenPositionsOrSubtrees() {
        val tasks = listOf(task("root"), task("a", "root"), task("a-child", "a"),
            task("hidden", "root"), task("b", "root"), task("other"), task("c", "root"), task("c-child", "c"))
        val result = TaskRules.reorderVisibleSiblings(listOf("b", "c", "a"), tasks)
        assertEquals(listOf("root", "b", "a-child", "hidden", "c", "other", "a", "c-child"), result.map { it.id })
        assertEquals(tasks.associateBy { it.id }, result.associateBy { it.id })
        assertEquals(tasks[3], result[3])
        assertEquals(tasks[5], result[5])
        assertEquals(listOf("a", "hidden", "b", "c"), tasks.filter { it.parentId == "root" }.map { it.id })
        assertEquals(listOf("b", "hidden", "c", "a"), result.filter { it.parentId == "root" }.map { it.id })
    }

    @Test fun dragOrderRejectsDuplicateMissingAndCrossParentIds() {
        val tasks = listOf(task("one"), task("a", "one"), task("two"), task("b", "two"))
        listOf(listOf("a", "a"), listOf("a", "missing"), listOf("a", "b")).forEach { ids ->
            try {
                TaskRules.reorderVisibleSiblings(ids, tasks)
                fail("Invalid drag order must not be persisted")
            } catch (_: IllegalArgumentException) { }
        }
        assertEquals(listOf("one", "a", "two", "b"), tasks.map { it.id })
    }

    @Test fun unchangedOrSingleItemDragOrderDoesNotChangeStoredTasks() {
        val tasks = listOf(task("one"), task("child", "one"), task("two"))
        assertEquals(tasks, TaskRules.reorderVisibleSiblings(emptyList(), tasks))
        assertEquals(tasks, TaskRules.reorderVisibleSiblings(listOf("one"), tasks))
        assertEquals(tasks, TaskRules.reorderVisibleSiblings(listOf("one", "two"), tasks))
    }

    @Test fun swappingSiblingsPreservesInterleavedBranchesAndAllTaskFields() {
        val tasks = listOf(task("root"), task("one", "root"), task("grandchild", "one"),
            task("other-root"), task("two", "root"), task("other-child", "other-root"))
        val result = TaskRules.reorderSibling("one", "two", tasks)
        assertEquals(listOf("root", "two", "grandchild", "other-root", "one", "other-child"), result.map { it.id })
        assertEquals(tasks.associateBy { it.id }, result.associateBy { it.id })
        assertEquals("one", result[2].parentId)
        assertEquals(listOf("root", "one", "grandchild", "other-root", "two", "other-child"), tasks.map { it.id })
    }

    @Test fun topLevelOrdersAreSiblingsAndCanSwapWithoutFlatteningChildren() {
        val tasks = listOf(task("one"), task("child", "one"), task("two"))
        val result = TaskRules.reorderSibling("one", "two", tasks)
        assertEquals(listOf("two", "child", "one"), result.map { it.id })
        assertEquals("one", result[1].parentId)
        assertEquals(tasks, TaskRules.reorderSibling("two", "one", result))
    }

    @Test fun crossParentAndAncestorReordersAreRejectedWithoutMutation() {
        val tasks = listOf(task("one"), task("a", "one"), task("two"), task("b", "two"))
        listOf("a" to "b", "one" to "a").forEach { (source, target) ->
            try {
                TaskRules.reorderSibling(source, target, tasks)
                fail("Changing a parent through reordering must be rejected")
            } catch (error: IllegalArgumentException) {
                assertEquals("只能调整同一父订单下的同级顺序", error.message)
            }
        }
        assertEquals(listOf("one", "a", "two", "b"), tasks.map { it.id })
    }

    @Test fun missingOrdersAreRejectedAndDroppingOnTheSameOrderIsANoOp() {
        val tasks = listOf(task("one"), task("two"))
        listOf("missing" to "one", "one" to "missing").forEach { (source, target) ->
            try {
                TaskRules.reorderSibling(source, target, tasks)
                fail("A stale drag target must be rejected")
            } catch (error: IllegalArgumentException) {
                assertEquals("这张订单已不存在", error.message)
            }
        }
        assertEquals(tasks, TaskRules.reorderSibling("one", "one", tasks))
    }
}
