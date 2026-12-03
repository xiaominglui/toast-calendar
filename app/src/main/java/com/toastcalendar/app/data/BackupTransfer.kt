package com.toastcalendar.app.data

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import javax.crypto.SecretKey

/** Retained in memory while previewing; it is never put into an Activity saved-state Bundle. */
data class BackupPreview(val current: BackupSnapshot, val incoming: BackupSnapshot, val plan: BackupImportPlan)

object BackupFiles {
    fun read(input: InputStream): BackupSnapshot {
        return decode(readBytes(input, BackupCodec.MAX_BYTES))
    }

    internal fun readBytes(input: InputStream, limit: Int): ByteArray {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val count = input.readChunk(buffer)
            if (count < 0) break
            total += count
            require(total <= limit) { uiText(R.string.loc_backup_transfer_a4178001, "备份文件超过 20 MB，无法导入") }
            bytes.write(buffer, 0, count)
        }
        require(total > 0) { uiText(R.string.loc_backup_transfer_e84589b0, "备份文件是空的，可能未复制完成。请检查原设备的备份文件大小并重新传输；若原文件也为空，请重新导出后再传输完整文件。") }
        return bytes.toByteArray()
    }

    internal fun decode(bytes: ByteArray): BackupSnapshot {
        val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = try { decoder.decode(ByteBuffer.wrap(bytes)).toString() }
        catch (failure: Exception) { throw IllegalArgumentException(uiText(R.string.loc_backup_transfer_fe63aa75, "备份不是有效的 UTF-8 文件"), failure) }
        require(text.any { !it.isWhitespace() && it != '\uFEFF' }) {
            uiText(R.string.loc_backup_transfer_1aef7c6d, "备份文件没有有效内容。请在原设备重新导出，看到“备份已导出”后再传输完整文件。")
        }
        return BackupCodec.decode(text)
    }

    /** Encode before opening/truncating a document, then verify the closed file through its provider. */
    fun export(snapshot: BackupSnapshot, openOutput: () -> OutputStream?, openInput: () -> InputStream?) {
        // Validate before opening the output stream. The system picker may already
        // have created a placeholder, but a failed export must never report success.
        exportBytes(BackupCodec.encode(snapshot).toByteArray(Charsets.UTF_8), openOutput, openInput)
    }

    internal fun exportBytes(bytes: ByteArray, openOutput: () -> OutputStream?, openInput: () -> InputStream?) {
        try {
            val output = openOutput() ?: error(uiText(R.string.loc_backup_transfer_7dc900b8, "无法打开备份写入位置"))
            output.use { writeBytes(bytes, it) }
        } catch (failure: Exception) {
            throw IllegalStateException(uiText(R.string.loc_backup_transfer_be858528, "备份未完整保存。请检查可用空间，选择本机“下载”目录重新导出，看到“备份已导出”后再传输文件。"), failure)
        }
        try {
            val input = openInput() ?: error(uiText(R.string.loc_backup_transfer_953a4914, "无法重新读取备份"))
            input.use { verifyBytes(bytes, it) }
        } catch (failure: Exception) {
            throw IllegalStateException(uiText(R.string.loc_backup_transfer_f844e62e, "无法确认备份文件是否完整，请勿使用此文件迁移。请选择本机“下载”目录重新导出，看到“备份已导出”后再传输文件。"), failure)
        }
    }

    /** Low-level stream helper for callers that already own an output stream. */
    fun write(snapshot: BackupSnapshot, output: OutputStream) {
        writeBytes(BackupCodec.encode(snapshot).toByteArray(Charsets.UTF_8), output)
    }

    private fun writeBytes(bytes: ByteArray, output: OutputStream) {
        output.write(bytes)
        output.flush()
    }

    private fun verifyBytes(expected: ByteArray, input: InputStream) {
        val buffer = ByteArray(8192)
        var position = 0
        while (true) {
            val count = input.readChunk(buffer)
            if (count < 0) break
            check(count <= expected.size - position) { uiText(R.string.loc_backup_transfer_0b0440eb, "备份文件长度不一致") }
            for (index in 0 until count) check(buffer[index] == expected[position + index]) { uiText(R.string.loc_backup_transfer_3f76b619, "备份文件内容不一致") }
            position += count
        }
        check(position == expected.size) { uiText(R.string.loc_backup_transfer_1589bb5e, "备份文件未完整写入") }
    }

    private fun InputStream.readChunk(buffer: ByteArray): Int {
        val count = read(buffer)
        if (count != 0) return count
        // Some document providers briefly return zero; ensure progress rather than spinning.
        val single = read()
        if (single < 0) return -1
        buffer[0] = single.toByte()
        return 1
    }
}

/** Keep one complete pre-import copy. A failed write must never start a database replacement. */
internal class BackupRecovery(private val directory: File, private val key: (() -> SecretKey)? = null) {
    private val atomic get() = AtomicFile(File(directory, if (key == null) "before-import.json" else "before-import.sealed"))

    fun read(): BackupSnapshot? {
        val file = atomic
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return null
        return file.openRead().use { input ->
            if (key == null) BackupFiles.read(input)
            else {
                val plain = PrivateEncryption.open(key.invoke(), "recovery", BackupFiles.readBytes(input, BackupCodec.MAX_BYTES + 64))
                try { BackupFiles.decode(plain) } finally { plain.fill(0) }
            }
        }
    }

    fun write(snapshot: BackupSnapshot) {
        val plain = BackupCodec.encode(snapshot).toByteArray(Charsets.UTF_8)
        val bytes = if (key == null) plain else {
            try { PrivateEncryption.seal(key.invoke(), "recovery", plain) } finally { plain.fill(0) }
        }
        check(directory.isDirectory || directory.mkdirs()) { uiText(R.string.loc_backup_transfer_8bca5a83, "无法创建导入前备份，尚未修改当前数据") }
        val file = atomic
        val output = file.startWrite()
        try {
            output.write(bytes)
            file.finishWrite(output)
            check(read() == snapshot) { uiText(R.string.loc_backup_transfer_6fd52fd7, "导入前备份未完整保存，尚未修改当前数据") }
        } catch (failure: Exception) {
            file.failWrite(output)
            throw failure
        }
    }
}
