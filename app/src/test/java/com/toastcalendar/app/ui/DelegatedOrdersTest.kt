package com.toastcalendar.app.ui

import com.toastcalendar.app.data.BackupCodec
import com.toastcalendar.app.data.BackupSnapshot
import com.toastcalendar.app.data.TaskStatus
import com.toastcalendar.app.data.ToastTask
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class DelegatedOrdersTest {
    @Test fun filtersMarkedChildrenInBothViewsWhilePreservingTheirParentPath() {
        val today = LocalDate.of(2026, 12, 1)
        val parent = ToastTask(id = "parent", title = "Proposal")
        val child = ToastTask(id = "child", title = "Quote", parentId = parent.id,
            status = TaskStatus.IN_PROGRESS, scheduleDate = today, delegated = true)
        val sibling = child.copy(id = "sibling", delegated = false)
        val selection = BoardSelection(statusName = BOARD_DELEGATED, rangeName = BoardRange.TODAY.name)
        for (structure in listOf(false, true)) {
            val board = presentBoard(listOf(parent, child, sibling), structure, selection, "", today)
            assertEquals(listOf(parent, child), board.rows.map { it.task })
            assertEquals(setOf(parent.id), board.projection.contextIds)
            assertEquals(setOf(child.id), board.projection.matchingIds)
            val unmarked = presentBoard(listOf(parent, child.copy(delegated = false)), structure, selection, "", today)
            assertEquals(emptyList<BoardRow>(), unmarked.rows)
        }
    }

    @Test fun backupAndEncryptedRowCodecRoundTripTheOptionalMarker() {
        val task = ToastTask(title = "Quote", status = TaskStatus.DONE, delegated = true)
        val ordinary = ToastTask(title = "Older order")
        val backup = BackupSnapshot(listOf(task, ordinary), emptyList())
        assertEquals(backup.tasks, BackupCodec.decode(BackupCodec.encode(backup)).tasks)
        assertEquals(task, BackupCodec.decodeOrderRow(BackupCodec.encodeOrderRow(task)))
    }
}
