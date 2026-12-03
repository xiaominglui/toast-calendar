package com.toastcalendar.app.alerts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertAccessSnapshotTest {
    @Test fun runtimePermissionIsRequiredRegardlessOfOtherAccess() {
        for (app in listOf(false, true)) for (channel in listOf(false, true)) for (exact in listOf(false, true)) {
            val access = AlertAccessSnapshot(false, app, channel, exact)
            assertEquals(AlertNotificationAccess.RUNTIME_PERMISSION_REQUIRED, access.notificationState)
            assertFalse(access.notificationsAllowed)
        }
    }

    @Test fun appNotificationsMustBeEnabledEvenWhenRuntimeGranted() {
        for (channel in listOf(false, true)) for (exact in listOf(false, true)) {
            val access = AlertAccessSnapshot(true, false, channel, exact)
            assertEquals(AlertNotificationAccess.APP_NOTIFICATIONS_OFF, access.notificationState)
            assertFalse(access.notificationsAllowed)
        }
    }

    @Test fun blockedOrderChannelIsDistinctFromAppNotifications() {
        val access = AlertAccessSnapshot(true, true, false, true)
        assertEquals(AlertNotificationAccess.CHANNEL_OFF, access.notificationState)
        assertFalse(access.notificationsAllowed)
    }

    @Test fun missingExactAccessDoesNotPreventPostingNotifications() {
        val access = AlertAccessSnapshot(true, true, true, false)
        assertEquals(AlertNotificationAccess.ALLOWED, access.notificationState)
        assertTrue(access.notificationsAllowed)
        assertFalse(access.exactAlarmsAllowed)
    }

    @Test fun allGrantedAccessAllowsPostingAndExactScheduling() {
        val access = AlertAccessSnapshot(true, true, true, true)
        assertEquals(AlertNotificationAccess.ALLOWED, access.notificationState)
        assertTrue(access.notificationsAllowed)
        assertTrue(access.exactAlarmsAllowed)
    }
}
