package com.toastcalendar.app.alerts

import java.io.Serializable

/** UI actions only: settings steps require a user gesture and never open settings by themselves. */
enum class AlertPermissionStep {
    WAIT, OFFER, REQUEST_NOTIFICATIONS, OPEN_NOTIFICATION_SETTINGS, OFFER_EXACT, COMPLETE,
}

/**
 * One visible permission attempt. The OS snapshot is always the source of permission truth;
 * historical preferences and callback booleans cannot grant or permanently block access.
 *
 * Keep this state while an editor or another overlay temporarily prevents interaction. A
 * caller starts a new attempt after an explicit retry; a denied request is never repeated
 * merely because the activity resumes or its live permission snapshot changes.
 */
data class AlertPermissionFlow(
    val pending: Boolean = false,
    val offer: Boolean = false,
    val runtimeAttempted: Boolean = false,
    val exactOffered: Boolean = false,
    val runtimeInFlight: Boolean = false,
    val waitingExternal: Boolean = false,
) : Serializable {
    fun next(apiLevel: Int, access: AlertAccessSnapshot, interactive: Boolean): AlertPermissionStep {
        if (!pending) return AlertPermissionStep.COMPLETE
        if (!interactive || runtimeInFlight || waitingExternal) return AlertPermissionStep.WAIT

        // Android 12/12L do not have a notification runtime dialog. Device-wide and
        // channel switches still matter, independently of exact-alarm special access.
        val runtimeAllowed = apiLevel < 33 || access.runtimePermissionGranted
        val postingAllowed = runtimeAllowed && access.appNotificationsEnabled && access.reminderChannelEnabled
        val exactAllowed = apiLevel < 31 || access.exactAlarmsAllowed
        if (postingAllowed && exactAllowed) return AlertPermissionStep.COMPLETE
        if (offer) return AlertPermissionStep.OFFER

        if (!runtimeAllowed) return if (runtimeAttempted) AlertPermissionStep.OPEN_NOTIFICATION_SETTINGS
            else AlertPermissionStep.REQUEST_NOTIFICATIONS
        if (!postingAllowed) return AlertPermissionStep.OPEN_NOTIFICATION_SETTINGS
        if (!exactAllowed && !exactOffered) return AlertPermissionStep.OFFER_EXACT
        return AlertPermissionStep.COMPLETE
    }

    fun acceptOffer(): AlertPermissionFlow = copy(offer = false)

    fun runtimeRequested(): AlertPermissionFlow = copy(
        offer = false, runtimeAttempted = true, runtimeInFlight = true,
    )

    /** Call only from the runtime request callback, then obtain a fresh OS snapshot. */
    fun runtimeResult(): AlertPermissionFlow = copy(runtimeInFlight = false)

    fun externalLaunched(exact: Boolean = false): AlertPermissionFlow = copy(
        offer = false, waitingExternal = true, exactOffered = exactOffered || exact,
    )

    /** ON_RESUME may finish settings navigation, but cannot finish a runtime request. */
    fun externalReturned(): AlertPermissionFlow = copy(waitingExternal = false)

    fun exactDismissed(): AlertPermissionFlow = copy(exactOffered = true)

    fun stop(): AlertPermissionFlow = AlertPermissionFlow()

    companion object {
        /** Explicit retry deliberately resets this attempt; it never clears OS denial flags. */
        fun start(offer: Boolean = true): AlertPermissionFlow = AlertPermissionFlow(pending = true, offer = offer)
    }
}
