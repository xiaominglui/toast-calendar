package com.toastcalendar.app.data

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Portable encrypted backups use a user password instead of the device-bound data key. */
internal object PrivateBackup {
    private val magic = "TOAST-PRIVATE-1\n".toByteArray(Charsets.US_ASCII)
    private const val SALT_LENGTH = 16
    private const val ITERATIONS = 600_000
    private const val PURPOSE = "toast-calendar-private-backup-v1"
    const val MIN_PASSWORD_LENGTH = 12

    fun export(
        snapshot: BackupSnapshot, password: CharArray,
        openOutput: () -> OutputStream?, openInput: () -> InputStream?,
    ) {
        require(password.size >= MIN_PASSWORD_LENGTH) { uiText(R.string.loc_private_backup_110d6be1, "备份密码至少需要 12 个字符") }
        val salt = ByteArray(SALT_LENGTH).also(SecureRandom()::nextBytes)
        val key = deriveKey(password, salt)
        val plain = BackupCodec.encode(snapshot).toByteArray(Charsets.UTF_8)
        val encrypted = try { PrivateEncryption.seal(key, PURPOSE, plain) } finally { plain.fill(0) }
        BackupFiles.exportBytes(magic + salt + encrypted, openOutput, openInput)
    }

    fun read(input: InputStream, password: CharArray): BackupSnapshot {
        val bytes = BackupFiles.readBytes(input, BackupCodec.MAX_BYTES + 128)
        val header = magic.size + SALT_LENGTH
        require(bytes.size >= header + 29 && bytes.copyOfRange(0, magic.size).contentEquals(magic)) {
            uiText(R.string.loc_private_backup_4f19b176, "请选择吐司日历的私密备份文件")
        }
        val key = deriveKey(password, bytes.copyOfRange(magic.size, header))
        val plain = try { PrivateEncryption.open(key, PURPOSE, bytes.copyOfRange(header, bytes.size)) }
        catch (failure: AEADBadTagException) { throw IllegalArgumentException(uiText(R.string.loc_private_backup_1d6ed1f1, "备份密码不正确，或文件已损坏"), failure) }
        return try { BackupFiles.decode(plain) } finally { plain.fill(0) }
    }

    private fun deriveKey(password: CharArray, salt: ByteArray): SecretKey {
        val spec = PBEKeySpec(password, salt, ITERATIONS, 256)
        try {
            val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try { return SecretKeySpec(raw, "AES") } finally { raw.fill(0) }
        } finally { spec.clearPassword() }
    }
}
