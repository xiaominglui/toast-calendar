package com.toastcalendar.app.ui

import com.toastcalendar.app.data.recurringBoardTasks
import com.toastcalendar.app.data.recurringTasksForRange
import com.toastcalendar.app.data.ToastTask
import com.toastcalendar.app.data.TaskStatus
import com.toastcalendar.app.data.overlapsScheduleRange
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** A filtered tree retains ancestors and completed subtasks without counting them as matches. */
internal data class BoardQueueProjection(
    val cards: List<ToastTask>,
    val matchingIds: Set<String>,
    val visibleIds: Set<String>,
    val contextIds: Set<String>,
    val autoExpandedIds: Set<String>,
) {
    val matchCount: Int get() = matchingIds.size
}

/** Only actual text matches; ancestors are added after all active filters are applied. */
internal fun boardSearchMatchIds(tasks: List<ToastTask>, query: String): Set<String> {
    val trimmed = query.trim()
    return tasks.asSequence().filter { task ->
        trimmed.isEmpty() || task.title.contains(trimmed, true) || task.notes.contains(trimmed, true) ||
            task.guest.label.contains(trimmed, true)
    }.mapTo(linkedSetOf()) { it.id }
}

internal fun boardSearchPathIds(tasks: List<ToastTask>, query: String): Set<String> =
    boardAncestorPaths(tasks.associateBy { it.id }, boardSearchMatchIds(tasks, query))

internal fun projectBoardQueue(
    tasks: List<ToastTask>,
    structure: Boolean,
    statusName: String,
    range: BoardRange,
    guestName: String = "ALL",
    searchMatchIds: Set<String> = tasks.mapTo(linkedSetOf()) { it.id },
    today: LocalDate = LocalDate.now(),
): BoardQueueProjection {
    val byId = tasks.associateBy { it.id }
    val eligibleIds = if (guestName != "ALL") {
        // Filter by the root order's category so a family of orders stays together.
        val rootsByTask = boardRootsByTask(tasks, byId.keys)
        tasks.asSequence().filter { byId[rootsByTask[it.id]]?.guest?.name == guestName }
            .mapTo(linkedSetOf()) { it.id }
    } else byId.keys
    val matchingIds = tasks.asSequence().filter { task ->
        val matchesStatus = when (statusName) {
            "ALL" -> true
            BOARD_UNFINISHED -> task.status != TaskStatus.DONE
            BOARD_DELEGATED -> task.delegated
            else -> task.status.name == statusName
        }
        task.id in eligibleIds && task.id in searchMatchIds && task.repeatRule == null &&
            matchesStatus && boardInRange(task, range, today)
    }.mapTo(linkedSetOf()) { it.id }
    val activeQueue = statusName == TaskStatus.PENDING.name || statusName == TaskStatus.IN_PROGRESS.name
    val completedChildren = if (activeQueue) tasks.filter { task ->
        task.status == TaskStatus.DONE && task.parentId != null && task.repeatRule == null &&
            task.id in eligibleIds && task.id in searchMatchIds && boardInRange(task, range, today)
    } else emptyList()
    // Keep the result of checking a child visible even when it was the last matching
    // child of a cross-status parent. Finishing the parent closes this active group.
    // These are display seeds, never pending/in-progress matches or badge counts.
    val completionSeeds = completedChildren.asSequence().filter { task ->
        byId[task.parentId]?.status?.let { it != TaskStatus.DONE } == true
    }.mapTo(linkedSetOf()) { it.id }
    val paths = boardAncestorPaths(byId, matchingIds + completionSeeds).filterTo(linkedSetOf()) { it in eligibleIds }
    val contextIds = paths - matchingIds - completionSeeds
    val visibleIds = paths.toMutableSet()
    val completedByParent = completedChildren.groupBy { it.parentId }
    val pending = ArrayDeque(paths)
    while (pending.isNotEmpty()) {
        completedByParent[pending.removeFirst()].orEmpty().forEach { task ->
            if (visibleIds.add(task.id)) pending.addLast(task.id)
        }
    }
    val rootIds = boardRootsByTask(tasks, visibleIds).values.toSet()
    val showCollapsedOverview = structure && statusName == "ALL" && range == BoardRange.ALL &&
        guestName == "ALL" && searchMatchIds.size == tasks.size
    val autoExpandedIds = if (showCollapsedOverview) emptySet() else visibleIds.asSequence()
        .mapNotNull { byId[it]?.parentId }.filter { it in visibleIds }.toCollection(linkedSetOf())
    return BoardQueueProjection(
        cards = tasks.filter { it.id in rootIds },
        matchingIds = matchingIds,
        visibleIds = visibleIds,
        contextIds = contextIds,
        autoExpandedIds = autoExpandedIds,
    )
}

private fun boardAncestorPaths(byId: Map<String, ToastTask>, matchingIds: Set<String>): Set<String> {
    val paths = linkedSetOf<String>()
    matchingIds.forEach { id ->
        var node = byId[id]
        // A previously visited node already has its full ancestor path in the set.
        while (node != null && paths.add(node.id)) node = byId[node.parentId]
    }
    return paths
}

/** Missing parents become roots; malformed cycles use one stable representative without rewriting data. */
private fun boardRootsByTask(tasks: List<ToastTask>, visibleIds: Set<String>): Map<String, String> {
    val byId = tasks.associateBy { it.id }
    val positions = tasks.mapIndexed { index, task -> task.id to index }.toMap()
    val roots = mutableMapOf<String, String>()
    tasks.forEach { task ->
        if (task.id !in visibleIds || task.id in roots) return@forEach
        val path = mutableListOf<String>()
        val pathPositions = mutableMapOf<String, Int>()
        var cursor: String? = task.id
        while (cursor != null && cursor in visibleIds && cursor !in roots && cursor !in pathPositions) {
            pathPositions[cursor] = path.size
            path.add(cursor)
            cursor = byId[cursor]?.parentId
        }
        val root = when {
            cursor == null || cursor !in visibleIds -> path.last()
            cursor in roots -> roots.getValue(cursor)
            else -> path.subList(pathPositions.getValue(cursor), path.size).minBy { positions.getValue(it) }
        }
        path.forEach { roots[it] = root }
    }
    return roots
}

private fun boardInRange(task: ToastTask, range: BoardRange, today: LocalDate): Boolean {
    // A date filter describes an actual plan. Unscheduled captures belong to ALL;
    // their ancestor path can still be shown as context for a matching dated child.
    if (task.scheduleDate == null) return range == BoardRange.ALL
    return when (range) {
        BoardRange.TODAY -> task.overlapsScheduleRange(today, today)
        BoardRange.WEEK -> {
            val start = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            task.overlapsScheduleRange(start, start.plusDays(6))
        }
        BoardRange.MONTH -> task.overlapsScheduleRange(today.withDayOfMonth(1), today.with(TemporalAdjusters.lastDayOfMonth()))
        BoardRange.YEAR -> task.overlapsScheduleRange(today.withDayOfYear(1), today.with(TemporalAdjusters.lastDayOfYear()))
        BoardRange.ALL -> true
    }
}


internal const val BOARD_UNFINISHED = "UNFINISHED"
internal const val BOARD_DELEGATED = "DELEGATED"

internal data class BoardSelection(
    val statusName: String = TaskStatus.PENDING.name,
    val rangeName: String = BoardRange.ALL.name,
    val guestName: String = "ALL",
    val expandedIds: List<String> = emptyList(),
    val collapsedIds: List<String> = emptyList(),
    val expansionScope: List<String> = emptyList(),
) : java.io.Serializable {
    fun expansionKey(query: String) = listOf(statusName, rangeName, guestName, query.trim())
}

internal data class BoardPresentation(
    val projection: BoardQueueProjection,
    val children: Map<String, List<ToastTask>>,
    val projectedChildren: Map<String, List<ToastTask>>,
    val expanded: Set<String>,
    val rows: List<BoardRow>,
) {
    val topRanks: Map<String, Int> get() = buildMap {
        // Null is the main order group. Each direct parent has its own three slots.
        val rankedPerParent = mutableMapOf<String?, Int>()
        for (row in rows) {
            if (row.addChild || row.contextOnly || row.task.status == TaskStatus.DONE) continue
            val parentId = row.task.parentId
            val ranked = rankedPerParent[parentId] ?: 0
            if (ranked == 3) continue
            rankedPerParent[parentId] = ranked + 1
            put(row.task.id, ranked + 1)
        }
    }
}

internal fun boardTasksForRange(tasks: List<ToastTask>, range: BoardRange, today: LocalDate): List<ToastTask> {
        return if (range == BoardRange.ALL) recurringBoardTasks(tasks, today) else {
            val start = when(range) {
                BoardRange.WEEK -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                BoardRange.MONTH -> today.withDayOfMonth(1)
                BoardRange.YEAR -> today.withDayOfYear(1)
                else -> today
            }
            val end = when(range) {
                BoardRange.WEEK -> start.plusDays(6)
                BoardRange.MONTH -> today.with(TemporalAdjusters.lastDayOfMonth())
                BoardRange.YEAR -> today.with(TemporalAdjusters.lastDayOfYear())
                else -> today
            }
            recurringTasksForRange(tasks, start, end)
        }
}

internal fun presentBoard(displayTasks: List<ToastTask>, structure: Boolean, selection: BoardSelection,
    searchQuery: String, today: LocalDate): BoardPresentation {
    val children = displayTasks.filter { it.parentId != null }.groupBy { it.parentId!! }
    val query = searchQuery.trim()
    val statusName = selection.statusName
    val range = BoardRange.valueOf(selection.rangeName)
    val guestName = selection.guestName
    val scope = selection.expansionKey(query)
    val expandedIds = selection.expandedIds.takeIf { selection.expansionScope == scope }.orEmpty()
    val collapsedIds = selection.collapsedIds.takeIf { selection.expansionScope == scope }.orEmpty()
    val matchingIds = boardSearchMatchIds(displayTasks, query)
    val projection = projectBoardQueue(displayTasks, structure, statusName, range, guestName, matchingIds, today)
    val filteredRoots = projection.cards
    val projectedChildren = children.mapValues { (_, tasks) -> tasks.filter { it.id in projection.visibleIds } }
    val automaticExpansion = if (query.isNotEmpty()) {
        projectedChildren.filterValues { it.isNotEmpty() }.keys.intersect(projection.visibleIds)
    } else projection.autoExpandedIds
    val expanded = (automaticExpansion + expandedIds) - collapsedIds.toSet()
    val visibleRows = run {
        buildList {
            val visited = mutableSetOf<String>()
            fun append(task: ToastTask, depth: Int, last: Boolean) {
                if (!visited.add(task.id)) return
                val contextOnly = task.id in projection.contextIds
                add(BoardRow(task, depth, last, contextOnly = contextOnly))
                val childTasks = projectedChildren[task.id].orEmpty()
                if (task.id in expanded) {
                    childTasks.forEachIndexed { index, child -> append(child, depth + 1, index == childTasks.lastIndex) }
                    if (!structure && !contextOnly && query.isEmpty()) add(BoardRow(task, depth + 1, addChild = true))
                }
            }
            filteredRoots.forEachIndexed { index, root -> append(root, 0, index == filteredRoots.lastIndex) }
        }.let { rows ->
            val multiple = rows.filterNot { it.addChild || it.contextOnly }.mapNotNull { it.task.repeatSeriesId }
                .groupingBy { it }.eachCount().filterValues { it > 1 }.keys
            rows.map { row -> if (row.task.repeatSeriesId in multiple) row.copy(reorderable = false) else row }
        }
    }

    return BoardPresentation(projection, children, projectedChildren, expanded, visibleRows)
}
