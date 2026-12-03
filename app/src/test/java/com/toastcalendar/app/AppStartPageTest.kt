package com.toastcalendar.app

import com.toastcalendar.app.data.AppStartPage
import org.junit.Assert.assertEquals
import org.junit.Test

class AppStartPageTest {
    @Test fun existingInstallStartsOnBoard() {
        assertEquals(AppStartPage.BOARD, AppStartPage.fromPreference(null))
    }

    @Test fun savedChoicesUseStablePreferenceValues() {
        for (page in AppStartPage.entries) {
            assertEquals(page, AppStartPage.fromPreference(page.preferenceValue))
        }
        assertEquals(0, AppStartPage.BOARD.tabIndex)
        assertEquals(1, AppStartPage.CALENDAR.tabIndex)
    }

    @Test fun unknownChoiceFallsBackToBoard() {
        assertEquals(AppStartPage.BOARD, AppStartPage.fromPreference(""))
        assertEquals(AppStartPage.BOARD, AppStartPage.fromPreference("unknown"))
    }
}
