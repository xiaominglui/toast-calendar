package com.toastcalendar.app.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import javax.crypto.AEADBadTagException
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.*
import org.junit.Test

class PrivateSpaceTest {
    private val date = LocalDate.of(2026, 11, 13)

    @Test fun transferRemapsChildrenAndHistoricalSeriesExceptions() {
        val outside = ToastTask(id = "outside", title = "outside")
        val parent = ToastTask(id = "parent", title = "parent", parentId = outside.id)
        val series = ToastTask(id = "series", title = "series", parentId = parent.id, scheduleDate = date,
            repeatRule = RepeatRule(RepeatUnit.DAY), notes = "schedule")
        val exceptionDate = date.plusDays(1)
        val exception = ToastTask(id = occurrenceId(series.id, exceptionDate), title = "exception",
            parentId = parent.id, repeatSeriesId = series.id, repeatOccurrenceDate = exceptionDate,
            status = TaskStatus.DONE, completedAt = 100L)
        val child = ToastTask(id = "child", title = "child", parentId = exception.id)
        val source = listOf(outside, parent, series, exception, child)
        val selection = selectSpaceTransfer(source, parent.id)
        assertEquals(listOf(parent, series, exception, child), selection.records)
        assertTrue(selection.detached)
        val (newParent, newSeries, newException, newChild) = selection.withNewIds()
        assertNull(newParent.parentId)
        assertEquals(newParent.id, newSeries.parentId)
        assertEquals(newSeries.id, newException.repeatSeriesId)
        assertEquals(occurrenceId(newSeries.id, exceptionDate), newException.id)
        assertEquals(newException.id, newChild.parentId)
        assertEquals(exception.completedAt, newException.completedAt)
        assertEquals(series.repeatRule, newSeries.repeatRule)
        assertTrue(selection.withNewIds().none { it.id in setOf(newParent.id, newSeries.id, newException.id, newChild.id) })
    }

    @Test fun selectingAnOccurrenceTransfersTheSeriesAndSavedHistory() {
        val series = ToastTask(id = "series", title = "series", scheduleDate = date, repeatRule = RepeatRule(RepeatUnit.DAY))
        val exception = ToastTask(id = occurrenceId(series.id, date.plusDays(1)), title = "exception",
            repeatSeriesId = series.id, repeatOccurrenceDate = date.plusDays(1), repeatCancelled = true)
        assertEquals(listOf(series, exception),
            selectSpaceTransfer(listOf(series, exception), occurrenceId(series.id, date.plusDays(2))).records)
    }

    @Test fun encryptedRowsRejectTamperingAndDifferentPurpose() {
        val key = SecretKeySpec(ByteArray(32) { 25 }, "AES")
        val original = ToastTask(title = "Encrypted row", notes = "private notes", quantity = 5)
        val plain = BackupCodec.encodeOrderRow(original)
        val first = PrivateEncryption.seal(key, "order:0", plain)
        val second = PrivateEncryption.seal(key, "order:0", plain)
        assertFalse(first.contentEquals(second))
        assertEquals(original, BackupCodec.decodeOrderRow(PrivateEncryption.open(key, "order:0", first)))
        assertThrows(AEADBadTagException::class.java) { PrivateEncryption.open(key, "order:1", first) }
        first[first.lastIndex] = (first.last().toInt() xor 1).toByte()
        assertThrows(AEADBadTagException::class.java) { PrivateEncryption.open(key, "order:0", first) }
    }

    @Test fun privateBackupRequiresThePasswordAndSeparateFormat() {
        val task = ToastTask(title = "Never plaintext", notes = "backup contents")
        val snapshot = BackupSnapshot(listOf(task), emptyList())
        val password = "test-secret-phrase".toCharArray()
        val result = ByteArrayOutputStream()
        PrivateBackup.export(snapshot, password, { result }, { ByteArrayInputStream(result.toByteArray()) })
        val sealed = result.toByteArray()
        assertFalse(sealed.toString(Charsets.UTF_8).contains(task.title))
        assertEquals(snapshot, PrivateBackup.read(sealed.inputStream(), password))
        assertThrows(IllegalArgumentException::class.java) { PrivateBackup.read(sealed.inputStream(), "wrong password".toCharArray()) }
        assertThrows(IllegalArgumentException::class.java) { BackupFiles.read(sealed.inputStream()) }
        val ordinary = BackupCodec.encode(snapshot).byteInputStream()
        assertThrows(IllegalArgumentException::class.java) { PrivateBackup.read(ordinary, password) }
    }
}
