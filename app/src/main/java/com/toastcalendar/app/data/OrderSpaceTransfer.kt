package com.toastcalendar.app.data

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import java.util.UUID

internal data class SpaceTransferSelection(val records: List<ToastTask>, val title: String, val detached: Boolean)

internal fun selectSpaceTransfer(tasks: List<ToastTask>, id: String): SpaceTransferSelection {
    val selected = resolveOccurrence(tasks, id) ?: error(uiText(R.string.loc_order_space_transfer_aa4879f9, "这张订单已不存在"))
    val rootId = selected.repeatSeriesId ?: selected.id
    val root = tasks.firstOrNull { it.id == rootId } ?: error(uiText(R.string.loc_order_space_transfer_5c67aa46, "找不到这张订单的重复系列"))
    val children = tasks.filter { it.parentId != null }.groupBy { it.parentId }
    val exceptions = tasks.filter { it.repeatSeriesId != null }.groupBy { it.repeatSeriesId }
    val included = mutableSetOf<String>()
    val remaining = ArrayDeque<String>().apply { add(rootId) }
    while (remaining.isNotEmpty()) {
        val current = remaining.removeFirst()
        if (!included.add(current)) continue
        children[current].orEmpty().forEach { remaining.add(it.id) }
        exceptions[current].orEmpty().forEach { remaining.add(it.id) }
    }
    val records = tasks.filter { it.id in included }
    return SpaceTransferSelection(records, root.title, records.any { it.parentId != null && it.parentId !in included })
}

internal fun SpaceTransferSelection.withNewIds(): List<ToastTask> {
    val ids = records.filter { it.repeatSeriesId == null }.associate { it.id to UUID.randomUUID().toString() }.toMutableMap()
    records.filter { it.repeatSeriesId != null }.forEach {
        ids[it.id] = occurrenceId(ids.getValue(checkNotNull(it.repeatSeriesId)), checkNotNull(it.repeatOccurrenceDate))
    }
    return records.map {
        it.copy(id = ids.getValue(it.id), parentId = ids[it.parentId], repeatSeriesId = it.repeatSeriesId?.let(ids::getValue))
    }
}
