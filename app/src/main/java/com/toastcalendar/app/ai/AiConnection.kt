package com.toastcalendar.app.ai

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.toastcalendar.app.data.PrivateEncryption
import java.io.File
import java.io.FileNotFoundException
import java.net.URI
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class AiProvider(val label: String, val defaultModel: String, val baseUrl: String = "") {
    OPEN_AI("OpenAI", "gpt-5.4-mini", "https://api.openai.com/v1"),
    DEEPSEEK("DeepSeek", "deepseek-flash", "https://api.deepseek.com"),
    CLAUDE("Claude", "claude-haiku-4-5", "https://api.anthropic.com/v1"),
    GEMINI("Gemini", "gemini-3.8-flash", "https://generativelanguage.googleapis.com/v1beta/openai"),
    QWEN(uiText(R.string.loc_ai_connection_b1663a13, "通义千问"), "qwen-flash", "https://dashscope.aliyuncs.com/compatible-mode/v1"),
    COMPATIBLE(uiText(R.string.loc_ai_connection_5b5df8b2, "自定义兼容接口"), "");

    val editableUrl get() = this == COMPATIBLE || this == QWEN
}

internal class AiConnection(val provider: AiProvider, val model: String, val baseUrl: String, val token: String) {
    val endpoint: URI
        get() {
            val suffix = if (provider == AiProvider.CLAUDE) "/messages" else "/chat/completions"
            return URI.create(if (baseUrl.endsWith(suffix)) baseUrl else baseUrl + suffix)
        }

    companion object {
        fun create(provider: AiProvider, model: String, baseUrl: String, token: String): AiConnection {
            val modelId = model.trim()
            require(modelId.isNotEmpty() && modelId.length <= 200 && modelId.none { it.isWhitespace() || it.isISOControl() }) {
                uiText(R.string.loc_ai_connection_ae7d80fb, "请输入服务商提供的模型 ID")
            }
            val address = (if (provider.editableUrl) baseUrl else provider.baseUrl).trim().trimEnd('/')
            val uri = runCatching { URI(address) }.getOrNull()
            require(uri != null && address.length <= 500 && uri.scheme.equals("https", true) &&
                !uri.host.isNullOrBlank() && uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
                (uri.port == -1 || uri.port in 1..65535)) { uiText(R.string.loc_ai_connection_66256cc4, "请输入有效的 HTTPS 接口地址") }
            val key = token.trim()
            require(key.isNotEmpty() && key.length <= 2048 && key.all { it.code in 33..126 }) { uiText(R.string.loc_ai_connection_4423d944, "请输入有效的 API Key") }
            return AiConnection(provider, modelId, address, key)
        }
    }
}

internal class AiConnectionStore(
    context: Context,
    name: String = "ai-connection.sealed",
    private val alias: String = "toast-calendar-ai-connection-v1",
) {
    private val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, name))

    suspend fun load(): AiConnection? = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val sealed = try { file.openRead().use { it.readNBytesCompat() } }
            catch (failure: FileNotFoundException) {
                if (file.baseFile.exists()) throw failure
                return@synchronized null
            }
            val plain = PrivateEncryption.open(key(create = false), alias, sealed)
            try {
                val json = JsonParser.parseString(plain.toString(Charsets.UTF_8)).asJsonObject
                AiConnection.create(AiProvider.valueOf(json.get("provider").asString), json.get("model").asString,
                    json.get("url").asString, json.get("token").asString)
            } finally { plain.fill(0) }
        }
    }

    suspend fun save(connection: AiConnection) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val plain = JsonObject().apply {
                addProperty("provider", connection.provider.name)
                addProperty("model", connection.model)
                addProperty("url", connection.baseUrl)
                addProperty("token", connection.token)
            }.toString().toByteArray(Charsets.UTF_8)
            val sealed = try { PrivateEncryption.seal(key(create = true), alias, plain) } finally { plain.fill(0) }
            val output = file.startWrite()
            try {
                output.write(sealed)
                file.finishWrite(output)
            } catch (failure: Exception) {
                file.failWrite(output)
                throw failure
            }
            check(file.readFully().contentEquals(sealed)) { uiText(R.string.loc_ai_connection_72da9260, "无法保存 AI 连接") }
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        synchronized(lock) {
            file.delete()
            check(!file.baseFile.exists()) { uiText(R.string.loc_ai_connection_5796c009, "无法移除 AI 连接") }
            androidKeyStore().deleteEntry(alias)
        }
    }

    private fun key(create: Boolean): SecretKey {
        val current = androidKeyStore().getKey(alias, null) as? SecretKey
        if (current != null) return current
        check(create) { uiText(R.string.loc_ai_connection_4e1d4a54, "AI 连接密钥不可用，请重新配置") }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    private fun androidKeyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun java.io.InputStream.readNBytesCompat(): ByteArray {
        val buffer = ByteArray(8193)
        var size = 0
        while (size < buffer.size) {
            val count = read(buffer, size, buffer.size - size)
            if (count == -1) break
            size += count
        }
        check(size < buffer.size) { uiText(R.string.loc_ai_connection_35af141b, "AI 连接配置文件异常") }
        return buffer.copyOf(size)
    }

    private companion object {
        val lock = Any()
    }
}
