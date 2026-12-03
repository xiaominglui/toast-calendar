package com.toastcalendar.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class DailyReviewSettingsTest {
    private val shanghai = ZoneId.of("Asia/Shanghai")
    private val defaults = DailyReviewSettings()

    private fun next(
        now: String,
        settings: DailyReviewSettings = defaults,
        zone: ZoneId = shanghai,
        delivered: String? = null,
    ) = nextDailyReview(settings, Instant.parse(now), zone, delivered?.let(LocalDate::parse))

    private fun occurrence(date: String, triggerAt: String) =
        DailyReviewOccurrence(LocalDate.parse(date), Instant.parse(triggerAt))

    @Test fun defaultsEnableAnIndependentTwentyOClockReviewWithTheDefaultSound() {
        assertTrue(defaults.enabled)
        assertEquals(1200, defaults.minuteOfDay)
        assertNull(defaults.soundUri)
    }

    @Test fun disabledReviewDoesNotCreateAnAlarm() {
        assertNull(next("2026-11-02T00:00:00Z", defaults.copy(enabled = false)))
    }

    @Test fun invalidTimesAreRejectedRatherThanSilentlyMovingToAnotherDay() {
        for (minute in listOf(-1, 1440, Int.MIN_VALUE, Int.MAX_VALUE)) {
            try {
                DailyReviewSettings(minuteOfDay = minute)
                fail("Invalid minute accepted: $minute")
            } catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun bothEndsOfTheLocalDayAreValid() {
        assertEquals(occurrence("2026-11-03", "2026-11-02T16:00:00Z"),
            next("2026-11-02T00:00:00Z", defaults.copy(minuteOfDay = 0)))
        assertEquals(occurrence("2026-11-02", "2026-11-02T15:59:00Z"),
            next("2026-11-02T00:00:00Z", defaults.copy(minuteOfDay = 1439)))
    }

    @Test fun aSelectedSoundIsOpaqueAndDoesNotChangeTheReminderTime() {
        val chosen = defaults.copy(soundUri = "content://media/internal/audio/media/42")
        assertEquals("content://media/internal/audio/media/42", chosen.soundUri)
        assertEquals(next("2026-11-02T00:00:00Z"), next("2026-11-02T00:00:00Z", chosen))
        for (blank in listOf("", " ", "\n")) {
            try {
                defaults.copy(soundUri = blank)
                fail("Blank sound URI accepted")
            } catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun beforeTheTimeSchedulesTodayEvenJustOneNanosecondBefore() {
        val expected = occurrence("2026-11-02", "2026-11-02T12:00:00Z")
        assertEquals(expected, next("2026-11-02T00:00:00Z"))
        assertEquals(expected, next("2026-11-02T11:59:59.999999999Z"))
    }

    @Test fun exactlyAtTheTimeSchedulesTomorrowWithoutReplayingToday() {
        assertEquals(occurrence("2026-11-03", "2026-11-03T12:00:00Z"),
            next("2026-11-02T12:00:00Z"))
    }

    @Test fun afterTheTimeSchedulesTomorrowWithoutReplayingAMissedAlarm() {
        assertEquals(occurrence("2026-11-03", "2026-11-03T12:00:00Z"),
            next("2026-11-02T15:59:59Z"))
    }

    @Test fun monthAndYearBoundariesKeepTheSameLocalTime() {
        assertEquals(occurrence("2026-12-01", "2026-12-01T12:00:00Z"),
            next("2026-11-30T12:00:00Z"))
        assertEquals(occurrence("2027-01-01", "2027-01-01T12:00:00Z"),
            next("2026-12-31T12:00:00Z"))
    }

    @Test fun leapDayIsAnOrdinaryDailyOccurrence() {
        assertEquals(occurrence("2028-02-29", "2028-02-29T12:00:00Z"),
            next("2028-02-28T12:00:00Z"))
        assertEquals(occurrence("2028-03-01", "2028-03-01T12:00:00Z"),
            next("2028-02-29T12:00:00Z"))
    }

    @Test fun aCustomTimeUsesHoursAndMinutesInTheCurrentZone() {
        assertEquals(occurrence("2026-11-02", "2026-11-02T13:17:00Z"),
            next("2026-11-02T12:00:00Z", defaults.copy(minuteOfDay = 21 * 60 + 17)))
    }

    @Test fun changingZonesKeepsTwentyOClockLocalRatherThanThePreviousUtcHour() {
        assertEquals(occurrence("2026-11-02", "2026-11-02T20:00:00Z"),
            next("2026-11-02T13:00:00Z", zone = ZoneId.of("UTC")))
        assertEquals(occurrence("2026-11-03", "2026-11-03T12:00:00Z"),
            next("2026-11-02T13:00:00Z"))
    }

    @Test fun anAlreadyDeliveredDateStaysQuietAfterTheTimeIsChangedOrTheClockMovesBack() {
        assertEquals(occurrence("2026-11-03", "2026-11-03T13:00:00Z"),
            next("2026-11-02T11:00:00Z", defaults.copy(minuteOfDay = 21 * 60), delivered = "2026-11-02"))
    }

    @Test fun yesterdaysDeliveryDoesNotSuppressToday() {
        assertEquals(occurrence("2026-11-02", "2026-11-02T12:00:00Z"),
            next("2026-11-02T00:00:00Z", delivered = "2026-11-01"))
    }

    @Test fun aDaylightSavingOverlapChoosesTheFirstOccurrence() {
        assertEquals(occurrence("2026-11-01", "2026-11-01T05:30:00Z"),
            next("2026-11-01T04:00:00Z", defaults.copy(minuteOfDay = 90), ZoneId.of("America/New_York")))
    }

    @Test fun betweenOverlapOccurrencesDoesNotScheduleASecondReviewForTheSameLocalDate() {
        assertEquals(occurrence("2026-11-02", "2026-11-02T06:30:00Z"),
            next("2026-11-01T05:45:00Z", defaults.copy(minuteOfDay = 90), ZoneId.of("America/New_York")))
    }

    @Test fun aDaylightSavingGapMovesTheLocalTimeForwardByTheGapDuration() {
        assertEquals(occurrence("2026-03-08", "2026-03-08T07:30:00Z"),
            next("2026-03-08T06:00:00Z", defaults.copy(minuteOfDay = 150), ZoneId.of("America/New_York")))
    }

    @Test fun anElapsedGapAdjustedTimeAdvancesToTheNextLocalDay() {
        assertEquals(occurrence("2026-03-09", "2026-03-09T06:30:00Z"),
            next("2026-03-08T07:30:00Z", defaults.copy(minuteOfDay = 150), ZoneId.of("America/New_York")))
    }

    @Test fun aThirtyMinuteDaylightSavingGapDoesNotAssumeAnHourLongTransition() {
        assertEquals(occurrence("2026-10-04", "2026-10-03T15:45:00Z"),
            next("2026-10-03T14:00:00Z", defaults.copy(minuteOfDay = 135), ZoneId.of("Australia/Lord_Howe")))
    }

    @Test fun anEntirelySkippedLocalDateDoesNotCreateTwoReviewsOnTheFollowingDate() {
        assertEquals(occurrence("2011-12-31", "2011-12-31T06:00:00Z"),
            next("2011-12-30T06:00:00Z", zone = ZoneId.of("Pacific/Apia")))
    }
}
