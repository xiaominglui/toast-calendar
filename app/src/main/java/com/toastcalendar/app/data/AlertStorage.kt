package com.toastcalendar.app.data

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import org.json.JSONArray
import org.json.JSONObject

internal fun AlertSettings.toStorageJson(): String = alertSettingsToJson(this)
internal fun alertSettingsFromStorage(value: String): AlertSettings = alertSettingsFromJson(value)

fun alertSettingsToJson(settings: AlertSettings): String = settings.normalized().let { normalized ->
    JSONObject().apply {
        put("version", 1)
        put("dateOnlyMinute", normalized.dateOnlyMinute)
        put("alerts", JSONArray().apply {
            normalized.alerts.forEach { alert ->
                put(JSONObject().apply { put("anchor", alert.anchor.name); put("minutesBefore", alert.minutesBefore) })
            }
        })
    }.toString()
}

fun alertSettingsFromJson(value: String): AlertSettings = JSONObject(value).let { json ->
    require(json.getInt("version") == 1) { uiText(R.string.loc_alert_storage_0492785b, "无法读取此版本的提醒设置") }
    val alerts = json.getJSONArray("alerts")
    AlertSettings(
        alerts = (0 until alerts.length()).map { index ->
            val alert = alerts.getJSONObject(index)
            OrderAlert(AlertAnchor.valueOf(alert.getString("anchor")), alert.getLong("minutesBefore"))
        },
        dateOnlyMinute = json.getInt("dateOnlyMinute"),
    ).normalized()
}
