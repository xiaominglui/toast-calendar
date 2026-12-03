package com.toastcalendar.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Global daily review preferences, independent of any order's reminder settings. */
data class DailyReviewSettings(
    val enabled: Boolean = true,
    val minuteOfDay: Int = 20 * 60,
    /** Null selects the system's default notification sound; other values are opaque sound URIs. */
    val soundUri: String? = null,
) {
    init {
        require(minuteOfDay in 0..1439) { "Daily review time must be within one local day" }
        require(soundUri == null || soundUri.isNotBlank()) { "A selected sound URI cannot be blank" }
    }
}

data class DailyReviewOccurrence(
    val localDate: LocalDate,
    val triggerAt: Instant,
)

/**
 * Plans one strictly future occurrence in the device's current time zone. Missed times
 * are not replayed. A delivered local date stays quiet even when the user changes the
 * time or the clock moves backwards within that date.
 *
 * A daylight-saving gap moves the requested local time forward by the gap duration.
 * An overlap uses the earlier offset, so its second occurrence cannot cause another
 * review on the same date. Entirely skipped local dates are skipped rather than being
 * relabelled as a second reminder for the following date.
 */
fun nextDailyReview(
    settings: DailyReviewSettings,
    now: Instant,
    zone: ZoneId,
    lastDeliveredLocalDate: LocalDate? = null,
): DailyReviewOccurrence? {
    if (!settings.enabled) return null
    val time = LocalTime.of(settings.minuteOfDay / 60, settings.minuteOfDay % 60)
    var date = now.atZone(zone).toLocalDate()
    while (true) {
        val resolved = date.atTime(time).atZone(zone)
        val triggerAt = resolved.toInstant()
        if (date != lastDeliveredLocalDate && resolved.toLocalDate() == date && triggerAt.isAfter(now)) {
            return DailyReviewOccurrence(date, triggerAt)
        }
        date = date.plusDays(1)
    }
}
