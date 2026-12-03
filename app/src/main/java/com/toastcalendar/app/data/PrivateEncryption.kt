package com.toastcalendar.app.data

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Versioned, authenticated ciphertext. The provider generates a fresh nonce on every write. */
internal object PrivateEncryption {
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val NONCE_LENGTH = 12
    private const val VERSION: Byte = 1

    fun seal(key: SecretKey, purpose: String, plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(purpose.toByteArray(Charsets.UTF_8))
        check(cipher.iv.size == NONCE_LENGTH)
        return byteArrayOf(VERSION) + cipher.iv + cipher.doFinal(plain)
    }

    fun open(key: SecretKey, purpose: String, sealed: ByteArray): ByteArray {
        require(sealed.size >= 1 + NONCE_LENGTH + 16 && sealed[0] == VERSION) { uiText(R.string.loc_private_encryption_5e3072fa, "无法读取此版本的加密数据") }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 1, NONCE_LENGTH))
        cipher.updateAAD(purpose.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(sealed, 1 + NONCE_LENGTH, sealed.size - 1 - NONCE_LENGTH)
    }
}

/** The data key is wrapped with a non-exportable Android Keystore key. */
internal object PrivateKeys {
    private const val ALIAS = "toast-calendar-private-wrap-v1"
    const val DATABASE = "toast-private.db"
    @Volatile private var cached: SecretKey? = null

    @Synchronized
    fun dataKey(context: Context): SecretKey {
        cached?.let { return it }
        val root = context.noBackupFilesDir
        val file = AtomicFile(File(root, "toast-private-key.v1"))
        val wrapped = try { file.readFully() } catch (_: FileNotFoundException) { null }
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(ALIAS, null) as? SecretKey
        if (wrapped != null) {
            checkNotNull(existing) { uiText(R.string.loc_private_encryption_d167a98b, "此设备上的私密空间密钥不可用") }
            return PrivateEncryption.open(existing, ALIAS, wrapped).let { raw ->
                try { SecretKeySpec(raw, "AES").also { cached = it } }
                finally { raw.fill(0) }
            }
        }
        // Never replace a missing key when a database already exists.
        check(!context.getDatabasePath(DATABASE).exists()) { uiText(R.string.loc_private_encryption_793751a0, "私密空间密钥文件缺失") }
        val wrapping = existing ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
        val raw = ByteArray(32).also(SecureRandom()::nextBytes)
        try {
            val encrypted = PrivateEncryption.seal(wrapping, ALIAS, raw)
            val output = file.startWrite()
            try {
                output.write(encrypted)
                file.finishWrite(output)
            } catch (failure: Exception) {
                file.failWrite(output)
                throw failure
            }
            check(file.readFully().contentEquals(encrypted)) { uiText(R.string.loc_private_encryption_5de55fac, "无法保存私密空间密钥") }
            return SecretKeySpec(raw, "AES").also { cached = it }
        } finally {
            raw.fill(0)
        }
    }
}
