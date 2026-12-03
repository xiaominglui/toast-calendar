package com.toastcalendar.app.ai

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.toastcalendar.app.data.ToastTask
import com.toastcalendar.app.data.minuteLabel
import java.text.Normalizer
import java.util.Locale

internal const val MAX_AI_STEPS = 8
internal const val MAX_AI_TITLE = 80
internal const val MAX_AI_NOTES = 400

internal data class AiStep(val title: String, val notes: String)

internal data class AiBreakdownInput(val parent: ToastTask, val existingTitles: List<String>, val includeNotes: Boolean) {
    fun toJson() = JsonObject().apply {
        addProperty("title", parent.title.take(500))
        if (includeNotes && parent.notes.isNotBlank()) addProperty("notes", parent.notes.take(4_000))
        parent.deadline?.let { addProperty("deadline", it.toString()) }
        parent.scheduleDate?.let { addProperty("startDate", it.toString()) }
        parent.scheduleEndDate?.let { addProperty("endDate", it.toString()) }
        parent.startMinute?.let { addProperty("startTime", minuteLabel(it)) }
        parent.endMinute?.let { addProperty("endTime", minuteLabel(it)) }
        parent.quantity?.let { addProperty("workload", it) }
        parent.bake?.let { addProperty("effort", it.label) }
        parent.urgency?.let { addProperty("urgency", it.label) }
        add("existingChildTitles", JsonArray().also { array ->
            existingTitles.take(30).forEach { array.add(it.take(120)) }
        })
    }
}

internal fun stepTitleKey(title: String): String =
    Normalizer.normalize(title, Normalizer.Form.NFKC).trim()
        .replace(Regex("[\\s\\p{Z}]+"), " ").lowercase(Locale.ROOT)

internal fun parseAiSteps(content: String, excluded: Collection<String>): List<AiStep> {
    require(content.length <= 16_384) { uiText(R.string.loc_ai_breakdown_d4762e46, "服务商返回的内容过长，请重试") }
    val trimmed = content.trim()
    val clean = if (trimmed.startsWith("```") && trimmed.endsWith("```")) {
        trimmed.substringAfter('\n').removeSuffix("```").trim()
    } else trimmed
    val root = try { JsonParser.parseString(clean).asJsonObject }
    catch (_: RuntimeException) { throw IllegalArgumentException(uiText(R.string.loc_ai_breakdown_5b84564d, "服务商未返回可读取的子订单建议，请重试")) }
    val items = root.get("steps")?.takeIf { it.isJsonArray }?.asJsonArray
        ?: throw IllegalArgumentException(uiText(R.string.loc_ai_breakdown_5b84564d, "服务商未返回可读取的子订单建议，请重试"))
    val seen = excluded.mapTo(HashSet(), ::stepTitleKey)
    return buildList {
        for (item in items) {
            if (size == MAX_AI_STEPS) break
            if (!item.isJsonObject) continue
            val row = item.asJsonObject
            val title = row.get("title")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString?.replace(Regex("[\\s\\p{Z}]+"), " ")?.trim() ?: continue
            val notes = row.get("notes")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString?.trim()?.take(MAX_AI_NOTES).orEmpty()
            if (title.length !in 1..MAX_AI_TITLE || title.any(Char::isISOControl) || !seen.add(stepTitleKey(title))) continue
            add(AiStep(title, notes.filterNot { it.isISOControl() && it != '\n' && it != '\t' }))
        }
    }
}
