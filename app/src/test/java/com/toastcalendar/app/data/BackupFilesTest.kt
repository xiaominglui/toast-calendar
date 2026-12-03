package com.toastcalendar.app.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import org.junit.Assert.*
import org.junit.Test

class BackupFilesTest {
    private fun snapshot() = BackupSnapshot(
        tasks = listOf(ToastTask(id = "old-order", title = "历史订单 🍞", notes = "第一行\n第二行\\\"", createdAt = 1L)),
        furnace = emptyList(), showFurnace = false, exportedAt = 123L, appVersion = "1.2.0",
    )

    private fun failure(action: () -> Unit): Exception {
        try { action(); fail("Expected operation to fail") }
        catch (error: Exception) { return error }
        error("Unreachable")
    }

    private class RecordingOutput : ByteArrayOutputStream() {
        var closed = false
        var flushed = false
        override fun close() { closed = true; super.close() }
        override fun flush() { flushed = true; super.flush() }
    }

    @Test fun invalidSnapshotNeverOpensOrTruncatesTheDestination() {
        val originalDestination = "existing file must survive".toByteArray()
        val destination = ByteArrayOutputStream().apply { write(originalDestination) }
        var outputOpened = false
        var inputOpened = false
        val invalid = snapshot().copy(tasks = listOf(ToastTask(id = "invalid", title = " ")))
        val error = failure {
            BackupFiles.export(invalid,
                openOutput = { outputOpened = true; destination.reset(); destination },
                openInput = { inputOpened = true; ByteArrayInputStream(destination.toByteArray()) },
            )
        }
        assertTrue(error is IllegalArgumentException)
        assertFalse(outputOpened)
        assertFalse(inputOpened)
        assertArrayEquals(originalDestination, destination.toByteArray())
    }

    @Test fun successfulExportFlushesClosesAndVerifiesTheExactSavedBytes() {
        val original = snapshot()
        val output = RecordingOutput()
        var inputClosed = false
        BackupFiles.export(original, openOutput = { output }, openInput = {
            assertTrue("Output must close before readback", output.closed)
            object : ByteArrayInputStream(output.toByteArray()) {
                override fun close() { inputClosed = true; super.close() }
            }
        })
        assertTrue(output.flushed)
        assertTrue(output.closed)
        assertTrue(inputClosed)
        assertArrayEquals(BackupCodec.encode(original).toByteArray(Charsets.UTF_8), output.toByteArray())
        assertEquals(original, BackupFiles.read(ByteArrayInputStream(output.toByteArray())))
    }

    @Test fun emptyTruncatedChangedReorderedAndExtendedReadbackCannotReportSuccess() {
        val expected = BackupCodec.encode(snapshot()).toByteArray(Charsets.UTF_8)
        val changed = expected.clone().apply { this[size / 2] = (this[size / 2].toInt() xor 1).toByte() }
        val reordered = expected.clone().apply { val first = this[0]; this[0] = this[lastIndex]; this[lastIndex] = first }
        val cases = listOf(ByteArray(0), expected.copyOf(expected.size - 1), changed, reordered, expected + byteArrayOf(32))
        cases.forEachIndexed { index, actual ->
            var inputClosed = false
            val output = RecordingOutput()
            val error = failure {
                BackupFiles.export(snapshot(), openOutput = { output }, openInput = {
                    object : ByteArrayInputStream(actual) {
                        override fun close() { inputClosed = true; super.close() }
                    }
                })
            }
            assertTrue("case=$index", error.message!!.contains("请勿使用此文件迁移"))
            assertTrue("case=$index", error.message!!.contains("下载"))
            assertTrue(output.closed)
            assertTrue(inputClosed)
        }
    }

    @Test fun readbackFailureIsActionableAndClosesTheInput() {
        var inputClosed = false
        val error = failure {
            BackupFiles.export(snapshot(), openOutput = { RecordingOutput() }, openInput = {
                object : InputStream() {
                    override fun read(): Int = throw IOException("provider detail must not reach the user")
                    override fun close() { inputClosed = true }
                }
            })
        }
        assertTrue(inputClosed)
        assertTrue(error.message!!.contains("重新导出"))
        assertFalse(error.message!!.contains("provider detail"))
    }

    @Test fun unavailableReadbackPermissionOrStreamCannotReportSuccess() {
        listOf<() -> InputStream?>(
            { null },
            { throw SecurityException("private content URI") },
        ).forEach { readback ->
            val error = failure { BackupFiles.export(snapshot(), { RecordingOutput() }, readback) }
            assertTrue(error.message!!.contains("无法确认备份文件是否完整"))
            assertFalse(error.message!!.contains("private content URI"))
        }
    }

    @Test fun outputWriteFailureClosesTheOutputAndDoesNotStartReadback() {
        var outputClosed = false
        var inputOpened = false
        val error = failure {
            BackupFiles.export(snapshot(), openOutput = {
                object : OutputStream() {
                    override fun write(value: Int) { throw IOException("disk full") }
                    override fun close() { outputClosed = true }
                }
            }, openInput = { inputOpened = true; ByteArrayInputStream(ByteArray(0)) })
        }
        assertTrue(outputClosed)
        assertFalse(inputOpened)
        assertTrue(error.message!!.contains("检查可用空间"))
        assertFalse(error.message!!.contains("disk full"))
    }

    @Test fun outputCloseFailureDoesNotStartReadbackOrReportSuccess() {
        var inputOpened = false
        val error = failure {
            BackupFiles.export(snapshot(), openOutput = {
                object : ByteArrayOutputStream() {
                    override fun close() { throw IOException("close failed") }
                }
            }, openInput = { inputOpened = true; ByteArrayInputStream(ByteArray(0)) })
        }
        assertFalse(inputOpened)
        assertTrue(error.message!!.contains("备份未完整保存"))
    }

    @Test fun unavailableOutputDoesNotStartReadback() {
        var inputOpened = false
        val error = failure {
            BackupFiles.export(snapshot(), openOutput = { null }, openInput = { inputOpened = true; null })
        }
        assertFalse(inputOpened)
        assertTrue(error.message!!.contains("重新导出"))
    }

    @Test fun emptyImportExplainsTheFileMustBeExportedAndTransferredAgain() {
        val error = failure { BackupFiles.read(ByteArrayInputStream(ByteArray(0))) }
        assertTrue(error is IllegalArgumentException)
        assertTrue(error.message!!.contains("备份文件是空的"))
        assertTrue(error.message!!.contains("检查原设备的备份文件大小并重新传输"))
        assertTrue(error.message!!.contains("传输完整文件"))
    }

    @Test fun whitespaceAndBomOnlyImportsExplainTheyHaveNoContent() {
        listOf(" \n\r\t", "\uFEFF", "\uFEFF \n\r\t").forEach { text ->
            val error = failure { BackupFiles.read(ByteArrayInputStream(text.toByteArray(Charsets.UTF_8))) }
            assertTrue(error.message!!.contains("备份文件没有有效内容"))
        }
    }

    @Test fun oversizedInputIsRejectedBeforeParsing() {
        val input = object : InputStream() {
            var remaining = BackupCodec.MAX_BYTES + 1
            override fun read(): Int = if (remaining-- > 0) 32 else -1
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                if (remaining <= 0) return -1
                val count = minOf(length, remaining)
                bytes.fill(32, offset, offset + count)
                remaining -= count
                return count
            }
        }
        val error = failure { BackupFiles.read(input) }
        assertTrue(error.message!!.contains("超过 20 MB"))
    }

    @Test fun malformedUtf8IsNotAcceptedAsReplacementCharacters() {
        val error = failure { BackupFiles.read(ByteArrayInputStream(byteArrayOf(0xC3.toByte(), 0x28))) }
        assertTrue(error.message!!.contains("UTF-8"))
    }

    @Test fun temporaryZeroByteProviderReadsStillMakeProgress() {
        val original = snapshot()
        val bytes = BackupCodec.encode(original).toByteArray(Charsets.UTF_8)
        fun zeroFirstRead() = object : ByteArrayInputStream(bytes) {
            private var first = true
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (first) { first = false; return 0 }
                return super.read(buffer, offset, length)
            }
        }
        assertEquals(original, BackupFiles.read(zeroFirstRead()))
        BackupFiles.export(original, { RecordingOutput() }, { zeroFirstRead() })
    }
}
