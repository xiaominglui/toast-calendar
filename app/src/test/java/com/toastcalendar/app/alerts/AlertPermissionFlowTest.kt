package com.toastcalendar.app.alerts

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertPermissionFlowTest {
    private val none = AlertAccessSnapshot(false, false, true, false)
    private val notifications = AlertAccessSnapshot(true, true, true, false)
    private val allowed = AlertAccessSnapshot(true, true, true, true)
    private fun AlertPermissionFlow.step(api: Int = 36, access: AlertAccessSnapshot = none, interactive: Boolean = true) =
        next(api, access, interactive)

    @Test fun inactiveFlowDoesNotRequestAnyAccess() {
        assertEquals(AlertPermissionStep.COMPLETE, AlertPermissionFlow().step())
    }

    @Test fun firstRunAndUpgradeCanOfferFromCurrentAccessWithoutHistoricalPreferences() {
        for (api in 31..36) assertEquals(AlertPermissionStep.OFFER, AlertPermissionFlow.start().step(api))
    }

    @Test fun allGrantedDoesNotShowAnUnnecessaryOffer() {
        for (api in 31..36) assertEquals(AlertPermissionStep.COMPLETE, AlertPermissionFlow.start().step(api, allowed))
    }

    @Test fun android12And12LNeverRequestNotificationRuntimePermission() {
        val posting = AlertAccessSnapshot(false, true, true, false)
        for (api in 31..32) assertEquals(AlertPermissionStep.OFFER_EXACT,
            AlertPermissionFlow.start(offer = false).step(api, posting))
    }

    @Test fun android12StillRequiresEnabledAppAndChannelSwitches() {
        for (api in 31..32) {
            assertEquals(AlertPermissionStep.OPEN_NOTIFICATION_SETTINGS,
                AlertPermissionFlow.start(false).step(api, none))
            assertEquals(AlertPermissionStep.OPEN_NOTIFICATION_SETTINGS,
                AlertPermissionFlow.start(false).step(api, AlertAccessSnapshot(false, true, false, true)))
        }
    }

    @Test fun android13Through16RequestRuntimeBeforeExactAccess() {
        for (api in 33..36) assertEquals(AlertPermissionStep.REQUEST_NOTIFICATIONS,
            AlertPermissionFlow.start(false).step(api, none.copy(exactAlarmsAllowed = true)))
    }

    @Test fun acceptedOfferAdvancesToRuntimeRequest() {
        val flow = AlertPermissionFlow.start().acceptOffer()
        assertEquals(AlertPermissionStep.REQUEST_NOTIFICATIONS, flow.step())
    }

    @Test fun editorOverlayDefersFlowWithoutLosingItsPendingOffer() {
        val flow = AlertPermissionFlow.start()
        assertEquals(AlertPermissionStep.WAIT, flow.step(interactive = false))
        assertTrue(flow.pending)
        assertEquals(AlertPermissionStep.OFFER, flow.step())
    }

    @Test fun editorCanDelayExactContinuationUntilItCloses() {
        val flow = AlertPermissionFlow.start(false).runtimeRequested().runtimeResult()
        assertEquals(AlertPermissionStep.WAIT, flow.step(access = notifications, interactive = false))
        assertEquals(AlertPermissionStep.OFFER_EXACT, flow.step(access = notifications))
    }

    @Test fun foregroundOrOverlayRefreshCannotRepeatAnInFlightRuntimeRequest() {
        val flow = AlertPermissionFlow.start(false).runtimeRequested()
        repeat(5) {
            assertEquals(AlertPermissionStep.WAIT, flow.step())
            assertEquals(AlertPermissionStep.WAIT, flow.step(access = notifications))
        }
    }

    @Test fun onResumeDoesNotFinishAnOutstandingRuntimeRequest() {
        val flow = AlertPermissionFlow.start(false).runtimeRequested().externalReturned()
        assertTrue(flow.runtimeInFlight)
        assertEquals(AlertPermissionStep.WAIT, flow.step(access = notifications))
        assertEquals(AlertPermissionStep.OFFER_EXACT, flow.runtimeResult().step(access = notifications))
    }

    @Test fun deniedAndDismissedRuntimeRequestsNeverAutoRepeat() {
        val flow = AlertPermissionFlow.start(false).runtimeRequested().runtimeResult()
        repeat(5) {
            assertEquals(AlertPermissionStep.OPEN_NOTIFICATION_SETTINGS, flow.step())
            assertEquals(AlertPermissionStep.OPEN_NOTIFICATION_SETTINGS, flow.externalReturned().step())
        }
    }

    @Test fun explicitRetryCanRequestRuntimeAgainAfterDenialOrDialogDismissal() {
        val denied = AlertPermissionFlow.start(false).runtimeRequested().runtimeResult()
        assertEquals(AlertPermissionStep.OPEN_NOTIFICATION_SETTINGS, denied.step())
        assertEquals(AlertPermissionStep.REQUEST_NOTIFICATIONS, AlertPermissionFlow.start(false).step())
    }

    @Test fun runtimeCallbackDoesNotOverrideAStillDeniedSystemSnapshot() {
        val completed = AlertPermissionFlow.start(false).runtimeRequested().runtimeResult()
        assertEquals(AlertPermissionStep.OPEN_NOTIFICATION_SETTINGS, completed.step(access = none))
        assertEquals(AlertPermissionStep.OFFER_EXACT, completed.step(access = notifications))
    }

    @Test fun disabledChannelIsResolvedBeforeExactAccess() {
        val channelOff = AlertAccessSnapshot(true, true, false, false)
        assertEquals(AlertPermissionStep.OPEN_NOTIFICATION_SETTINGS, AlertPermissionFlow.start(false).step(access = channelOff))
    }

    @Test fun settingsTripWaitsUntilReturnAndThenUsesLiveAccess() {
        val settings = AlertPermissionFlow.start(false).externalLaunched()
        assertEquals(AlertPermissionStep.WAIT, settings.step(access = allowed))
        assertEquals(AlertPermissionStep.OFFER_EXACT, settings.externalReturned().step(access = notifications))
        assertEquals(AlertPermissionStep.COMPLETE, settings.externalReturned().step(access = allowed))
    }

    @Test fun deniedNotificationSettingsReturnOffersUserActionsWithoutOpeningAgain() {
        val returned = AlertPermissionFlow.start(false).runtimeRequested().runtimeResult()
            .externalLaunched().externalReturned()
        assertEquals(AlertPermissionStep.OPEN_NOTIFICATION_SETTINGS, returned.step())
        assertFalse(returned.waitingExternal)
        assertFalse(returned.runtimeInFlight)
    }

    @Test fun showingExactOfferDoesNotConsumeItsContinuation() {
        val flow = AlertPermissionFlow.start(false)
        repeat(5) { assertEquals(AlertPermissionStep.OFFER_EXACT, flow.step(access = notifications)) }
        assertFalse(flow.exactOffered)
    }

    @Test fun exactSettingsTripIsSeparateFromRuntimeCallback() {
        val external = AlertPermissionFlow.start(false).externalLaunched(exact = true)
        assertTrue(external.exactOffered)
        assertEquals(AlertPermissionStep.WAIT, external.runtimeResult().step(access = allowed))
        assertEquals(AlertPermissionStep.COMPLETE, external.externalReturned().step(access = allowed))
    }

    @Test fun returningWithoutExactGrantDoesNotImmediatelyOpenItsSettingsAgain() {
        val returned = AlertPermissionFlow.start(false).externalLaunched(exact = true).externalReturned()
        assertEquals(AlertPermissionStep.COMPLETE, returned.step(access = notifications))
        assertEquals(AlertPermissionStep.OFFER_EXACT, AlertPermissionFlow.start(false).step(access = notifications))
    }

    @Test fun postponingExactAccessEndsOnlyThisAttempt() {
        val postponed = AlertPermissionFlow.start(false).exactDismissed()
        assertEquals(AlertPermissionStep.COMPLETE, postponed.step(access = notifications))
        assertEquals(AlertPermissionStep.OFFER_EXACT, AlertPermissionFlow.start(false).step(access = notifications))
    }

    @Test fun stoppingAnAttemptDoesNotGrantMissingPermissions() {
        val stopped = AlertPermissionFlow.start(false).runtimeRequested().stop()
        assertFalse(stopped.pending)
        assertEquals(AlertPermissionStep.COMPLETE, stopped.step())
        assertEquals(AlertPermissionStep.REQUEST_NOTIFICATIONS, AlertPermissionFlow.start(false).step())
    }

    @Test fun preAndroid12DoesNotAskForExactAlarmAccess() {
        assertEquals(AlertPermissionStep.COMPLETE,
            AlertPermissionFlow.start(false).step(30, AlertAccessSnapshot(false, true, true, false)))
    }

    @Test fun pendingContinuationSurvivesSerializableUiStateRestoration() {
        val original = AlertPermissionFlow.start(false).runtimeRequested()
        val bytes = ByteArrayOutputStream().also { output ->
            ObjectOutputStream(output).use { it.writeObject(original) }
        }.toByteArray()
        val restored = ObjectInputStream(ByteArrayInputStream(bytes)).use { it.readObject() as AlertPermissionFlow }
        assertEquals(original, restored)
        assertEquals(AlertPermissionStep.WAIT, restored.step())
        assertEquals(AlertPermissionStep.OFFER_EXACT, restored.runtimeResult().step(access = notifications))
    }
}
