package com.toastcalendar.app.data

import java.time.DateTimeException
import java.time.LocalDate

enum class BackupImportMode { MERGE, REPLACE }

/** Counts refer to stored records, including series templates and their saved exceptions. */
data class BackupImportPlan(
    val mode: BackupImportMode,
    val tasks: List<ToastTask>,
    val furnace: List<FurnaceSlot>,
    val showFurnace: Boolean,
    val addedTasks: Int,
    val skippedTasks: Int,
    val addedFurnace: Int,
    val skippedFurnace: Int,
)

/** A merge keeps existing connected order groups and complete furnace scopes intact. */
object BackupImports {
    fun plan(current: BackupSnapshot, incoming: BackupSnapshot, mode: BackupImportMode): BackupImportPlan {
        BackupCodec.validate(current)
        BackupCodec.validate(incoming)
        if (mode == BackupImportMode.REPLACE) return BackupImportPlan(
            mode, incoming.tasks.toList(), incoming.furnace.toList(), incoming.showFurnace,
            incoming.tasks.size, 0, incoming.furnace.size, 0,
        )

        val importedTasks = mergeTasks(current.tasks, incoming.tasks)
        val existingScopes = current.furnace.mapTo(HashSet()) { it.scope() }
        val existingFurnaceIds = current.furnace.mapTo(HashSet()) { it.id }
        val conflictingScopes = incoming.furnace.asSequence()
            .filter { it.scope() in existingScopes || it.id in existingFurnaceIds }
            .mapTo(HashSet()) { it.scope() }
        val importedFurnace = incoming.furnace.filterNot { it.scope() in conflictingScopes }
        val showFurnace = if (current.tasks.isEmpty() && current.furnace.isEmpty()) incoming.showFurnace else current.showFurnace
        val tasks = current.tasks + importedTasks
        val furnace = current.furnace + importedFurnace
        // The combined snapshot must remain exportable and must not exceed the format's record limits.
        BackupCodec.validate(current.copy(tasks = tasks, furnace = furnace, showFurnace = showFurnace))
        return BackupImportPlan(
            mode, tasks, furnace, showFurnace, importedTasks.size, incoming.tasks.size - importedTasks.size,
            importedFurnace.size, incoming.furnace.size - importedFurnace.size,
        )
    }

    private fun mergeTasks(current: List<ToastTask>, incoming: List<ToastTask>): List<ToastTask> {
        val indexById = incoming.withIndex().associate { it.value.id to it.index }
        val groups = Components(incoming.size)
        incoming.forEachIndexed { index, task ->
            task.parentId?.let { groups.join(index, indexById.getValue(it)) }
            task.repeatSeriesId?.let { groups.join(index, indexById.getValue(it)) }
        }
        val currentById = current.associateBy { it.id }
        val incomingById = incoming.associateBy { it.id }
        val blocked = HashSet<Int>()
        incoming.forEachIndexed { index, task ->
            if (task.id in currentById || virtualOwner(task.id, currentById) != null) blocked.add(groups.root(index))
        }
        // An incoming series must not turn an existing ordinary ID into a hidden virtual occurrence.
        current.forEach { task ->
            virtualOwner(task.id, incomingById)?.let { source ->
                blocked.add(groups.root(indexById.getValue(source.id)))
            }
        }
        return incoming.filterIndexed { index, _ -> groups.root(index) !in blocked }
    }

    /** One date calculation per stored ID; no materialization of an unbounded repeating series. */
    private fun virtualOwner(id: String, tasks: Map<String, ToastTask>): ToastTask? {
        val marker = id.lastIndexOf("@repeat:")
        if (marker <= 0) return null
        val source = tasks[id.substring(0, marker)] ?: return null
        val rule = source.repeatRule ?: return null
        val anchor = source.scheduleDate ?: return null
        if (source.repeatCancelled) return null
        val date = try { LocalDate.parse(id.substring(marker + "@repeat:".length)) }
        catch (_: DateTimeException) { return null }
        return source.takeIf { occurrenceId(source.id, date) == id && isOccurrenceDate(rule, anchor, date) }
    }

    private fun FurnaceSlot.scope(): Pair<LocalDate?, Int?> = date to dayOfWeek

    /** Iterative union/find keeps deep valid hierarchies safe without recursive traversal. */
    private class Components(size: Int) {
        private val parents = IntArray(size) { it }
        private val ranks = IntArray(size)
        fun root(index: Int): Int {
            var current = index
            while (parents[current] != current) {
                parents[current] = parents[parents[current]]
                current = parents[current]
            }
            return current
        }
        fun join(first: Int, second: Int) {
            var a = root(first)
            var b = root(second)
            if (a == b) return
            if (ranks[a] < ranks[b]) { val temporary = a; a = b; b = temporary }
            parents[b] = a
            if (ranks[a] == ranks[b]) ranks[a]++
        }
    }
}
