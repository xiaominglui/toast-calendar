package com.toastcalendar.app.ai

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.toastcalendar.app.data.ToastTask
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AiBreakdownTest {
    private val parent = ToastTask(title = "策划读书会", notes = "有六个人", deadline = LocalDate.of(2026, 11, 30))

    @Test fun providerRequestUsesBoundHostAndOmitsUncheckedNotes() = runBlocking {
        AiProvider.entries.forEach { provider ->
            val url = if (provider == AiProvider.COMPATIBLE) "https://example.org/v1" else provider.baseUrl
            val model = provider.defaultModel.ifBlank { "my-model" }
            val connection = AiConnection.create(provider, model, url, "fixture-key")
            val claude = provider == AiProvider.CLAUDE
            val client = AiClient { endpoint, headers, body ->
                assertEquals(connection.endpoint, endpoint)
                assertEquals(if (claude) "/messages" else "/chat/completions", endpoint.path.takeLast(if (claude) 9 else 17))
                assertEquals(if (claude) "fixture-key" else "Bearer fixture-key", headers[if (claude) "x-api-key" else "Authorization"])
                val json = JsonParser.parseString(body).asJsonObject
                assertEquals(model, json.get("model").asString)
                assertTrue(json.has(if (claude) "output_config" else "messages"))
                assertEquals(provider in setOf(AiProvider.OPEN_AI, AiProvider.GEMINI, AiProvider.DEEPSEEK, AiProvider.QWEN), json.has("response_format"))
                val data = json.getAsJsonArray("messages").last().asJsonObject.get("content").asString
                assertFalse(data.contains(parent.notes))
                assertFalse(data.contains(parent.id))
                assertFalse(body.contains("fixture-key"))
                assertTrue(data.contains(parent.title))
                assertTrue(data.contains("联系场地"))
                assertTrue(data.contains("2026-11-30"))
                envelope(claude, """{"steps":[{"title":"确认共读章节","notes":"收集意见"}]}""")
            }
            assertEquals(listOf(AiStep("确认共读章节", "收集意见")), client.generate(connection, AiBreakdownInput(parent, listOf("联系场地"), false)))
        }
    }

    @Test fun settingsRejectInsecureEndpointsAndHeaderInjection() {
        for (url in listOf("http://example.org/v1", "https://user@example.org/v1", "https://example.org/v1?token=abc", "https://example.org#x")) {
            assertThrows(IllegalArgumentException::class.java) { AiConnection.create(AiProvider.COMPATIBLE, "test", url, "test-key") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            AiConnection.create(AiProvider.OPEN_AI, "test", "", "ab\r\nInjected: yes")
        }
        val custom = AiConnection.create(AiProvider.COMPATIBLE, "test", "https://example.org/v1/chat/completions/", "test")
        assertEquals("/v1/chat/completions", custom.endpoint.path)
        assertEquals("api.openai.com", AiConnection.create(AiProvider.OPEN_AI,"test","https://invalid.example","test").endpoint.host)
    }

    @Test fun parseDeduplicatesAgainstExistingAndNeverUsesUnsupportedFields() {
        val result = parseAiSteps(
            """{"steps":[{"title":"ＡＢＣ"},{"title":"abc"},{"title":" 联系  场地 "},{"title":"验证人数","notes":"可执行说明","deadline":"2026-01-01"},{"title":10},null]}""",
            listOf("联系 场地"),
        )
        assertEquals(listOf(AiStep("ＡＢＣ", ""), AiStep("验证人数", "可执行说明")), result)
        assertEquals(MAX_AI_STEPS, parseAiSteps("""{"steps":[${(1..20).joinToString(",") { """{"title":"Step $it"}""" }}]}""", emptyList()).size)
        assertEquals(MAX_AI_NOTES, parseAiSteps("""{"steps":[{"title":"Step","notes":"${"x".repeat(600)}"}]}""", emptyList()).single().notes.length)
        assertThrows(IllegalArgumentException::class.java) { parseAiSteps("truncated {", emptyList()) }
    }

    @Test fun testUsesOnlySyntheticInputAndMapsHttpErrors() = runBlocking {
        val connection = AiConnection.create(AiProvider.DEEPSEEK, "deepseek-flash", "", "fixture-key")
        AiClient { _, _, body ->
            assertTrue(body.contains("整理书桌"))
            assertFalse(body.contains(parent.title))
            assertFalse(body.contains(parent.notes))
            envelope(false, """{"steps":[{"title":"收起桌面文具","notes":""}]}""")
        }.test(connection)
        val failure = runCatching { AiClient { _, _, _ -> throw AiHttpFailure(429) }.test(connection) }.exceptionOrNull()
        assertEquals("服务商限流或额度不足，请稍后重试", failure?.message)
    }

    private fun envelope(claude: Boolean, text: String) = JsonObject().apply {
        if (claude) {
            addProperty("stop_reason", "end_turn")
            add("content", JsonArray().apply { add(JsonObject().apply {
                addProperty("type", "text")
                addProperty("text", text)
            }) })
        } else add("choices", JsonArray().apply { add(JsonObject().apply {
            addProperty("finish_reason", "stop")
            add("message", JsonObject().apply { addProperty("content", text) })
        }) })
    }.toString()
}
