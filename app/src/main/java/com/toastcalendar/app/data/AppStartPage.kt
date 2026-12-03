package com.toastcalendar.app.data

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

enum class AppStartPage(val preferenceValue: String, private val localizedLabel: () -> String, val tabIndex: Int) {
    BOARD("board", { uiText(R.string.loc_app_start_page_9dc1a19f, "看板") }, 0),
    CALENDAR("calendar", { uiText(R.string.loc_app_start_page_2ecbc116, "日历") }, 1);

    val label: String get() = localizedLabel()


    companion object {
        const val PREFERENCES = "app_navigation"
        const val KEY = "start_page"

        fun fromPreference(value: String?): AppStartPage =
            entries.firstOrNull { it.preferenceValue == value } ?: BOARD
    }
}
