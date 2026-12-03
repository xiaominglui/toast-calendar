package com.toastcalendar.app.data

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import org.junit.Assert.*
import org.junit.Test

class DataBackupTest {
    private val day = LocalDate.of(2026, 10, 24)
    private fun ordinary(id: String = "old") = ToastTask(id = id, title = "旧订单 🍞", createdAt = 1234L)
    private fun snapshot(tasks: List<ToastTask> = listOf(ordinary()), furnace: List<FurnaceSlot> = emptyList()) =
        BackupSnapshot(tasks, furnace, showFurnace = false, exportedAt = 1_792_793_600_000L, appVersion = "1.2.0")
    private fun encoded() = BackupCodec.encode(snapshot())
    private fun edited(edit: (JsonObject) -> Unit): String = JsonParser.parseString(encoded()).asJsonObject.also(edit).toString()
    private fun editedTask(edit: (JsonObject) -> Unit): String = edited { edit(it.getAsJsonArray("tasks")[0].asJsonObject) }
    private fun assertRejected(text: String) {
        try { BackupCodec.decode(text); fail("Expected malformed backup to be rejected") }
        catch (_: IllegalArgumentException) { }
    }
    private fun assertInvalid(value: BackupSnapshot) {
        try { BackupCodec.validate(value); fail("Expected invalid snapshot to be rejected") }
        catch (_: IllegalArgumentException) { }
    }

    @Test fun explicitDatesRoundTripThroughBackupAndPrivateOrderCodec() {
        val rules = listOf(
            RepeatRule(RepeatUnit.WEEK, weekday = DayOfWeek.FRIDAY),
            RepeatRule(RepeatUnit.MONTH, monthDay = 31),
            RepeatRule(RepeatUnit.YEAR, monthDay = 29, yearMonth = Month.FEBRUARY),
        )
        val tasks = rules.mapIndexed { index, rule ->
            ordinary("explicit-$index").copy(scheduleDate = day, repeatRule = rule)
        }
        val data = snapshot(tasks)
        assertEquals(data, BackupCodec.decode(BackupCodec.encode(data)))
        tasks.forEach { assertEquals(it, BackupCodec.decodeOrderRow(BackupCodec.encodeOrderRow(it))) }
    }

    @Test fun allOrderFieldsAndFurnaceScopesRoundTripInStoredOrder() {
        val parent = ordinary("parent").copy(title = "  原样保留标题  ", status = TaskStatus.DONE, completedAt = 5678)
        val child = ordinary("child").copy(
            quantity = 6, bake = Bake.DEEP, urgency = Urgency.YEAR, guest = Guest.FAMILY, deadline = day.plusDays(4),
            notes = "第一行\n第二行\t引号\"与反斜杠\\ 🍞", parentId = parent.id, status = TaskStatus.IN_PROGRESS,
            scheduleDate = day, startMinute = 1380, endMinute = 1440, scheduleEndDate = day.plusDays(2),
            alertSettings = AlertSettings(listOf(OrderAlert(AlertAnchor.END, 5), OrderAlert(AlertAnchor.DEADLINE, 10)), 540),
        )
        val dated = ordinary("dated").copy(scheduleDate = day, scheduleEndDate = day.plusDays(2), allDay = true, alertSettings = AlertSettings(emptyList(), 100))
        val slots = listOf(
            FurnaceSlot("dated-slot", day, null, 0, 1440, FurnaceLevel.UNSET),
            FurnaceSlot("weekly-slot", null, 3, 480, 600, FurnaceLevel.HIGH),
            FurnaceSlot("daily-slot", null, null, 600, 1440, FurnaceLevel.UNAVAILABLE),
        )
        val original = snapshot(listOf(child, dated, parent), slots)
        assertEquals(original, BackupCodec.decode(BackupCodec.encode(original)))
    }

    @Test fun nullAndExplicitEmptyRemindersRemainDifferent() {
        val original = snapshot(listOf(ordinary("quiet"), ordinary("disabled").copy(alertSettings = AlertSettings(emptyList()))))
        val restored = BackupCodec.decode(BackupCodec.encode(original))
        assertNull(restored.tasks[0].alertSettings)
        assertEquals(emptyList<OrderAlert>(), restored.tasks[1].alertSettings!!.alerts)
        assertEquals(original, restored)
    }

    @Test fun repeatingMasterEditedMovedDoneAndSkippedInstancesRoundTrip() {
        val master = ordinary("series").copy(scheduleDate = day, deadline = day.plusDays(5), allDay = true,
            repeatRule = RepeatRule(RepeatUnit.MONTH, 2, count = 8), alertSettings = AlertSettings())
        // A saved exception may precede a later edit to the master's rule or anchor.
        val originalDate = day.minusMonths(1)
        val moved = master.copy(id = occurrenceId(master.id, originalDate), repeatRule = null, repeatSeriesId = master.id,
            repeatOccurrenceDate = originalDate, scheduleDate = day.plusDays(2), deadline = null,
            status = TaskStatus.DONE, completedAt = 9012, alertSettings = AlertSettings(emptyList()))
        val skip = moved.copy(id = occurrenceId(master.id, day.plusMonths(2)), repeatOccurrenceDate = day.plusMonths(2), repeatCancelled = true)
        val original = snapshot(listOf(skip, master, moved))
        assertEquals(original, BackupCodec.decode(BackupCodec.encode(original)))
    }

    @Test fun everyOptionalDateAndMinuteRepresentationIsPreserved() {
        val original = snapshot(listOf(
            ordinary("none"),
            ordinary("start-only").copy(scheduleDate = day, startMinute = 0),
            ordinary("date-only").copy(scheduleDate = day),
            ordinary("midnight").copy(scheduleDate = day, startMinute = 1425, scheduleEndDate = day.plusDays(1), endMinute = 0),
            ordinary("24-hour").copy(scheduleDate = day, startMinute = 0, endMinute = 1440),
            ordinary("date-span").copy(scheduleDate = day, scheduleEndDate = day.plusDays(2)),
        ))
        assertEquals(original, BackupCodec.decode(BackupCodec.encode(original)))
    }

    @Test fun finiteUntilRulesArePreserved() {
        val original = snapshot(listOf(ordinary().copy(scheduleDate = day, repeatRule = RepeatRule(RepeatUnit.WEEK, 3, day.plusYears(1)))))
        assertEquals(original, BackupCodec.decode(BackupCodec.encode(original)))
    }

    @Test fun emptySnapshotRoundTripsWithoutSeedingExamples() {
        val original = snapshot(emptyList())
        assertEquals(original, BackupCodec.decode(BackupCodec.encode(original)))
    }

    @Test fun explicitContractWritesAllNullableKeysAndNoDeviceState() {
        val root = JsonParser.parseString(encoded()).asJsonObject
        assertEquals(BackupCodec.FORMAT, root["format"].asString)
        assertEquals(1, root["formatVersion"].asInt)
        assertEquals(23, root.getAsJsonArray("tasks")[0].asJsonObject.size())
        assertFalse(root.getAsJsonArray("tasks")[0].asJsonObject["clientVip"].asBoolean)
        assertTrue(root.getAsJsonArray("tasks")[0].asJsonObject["alertSettings"].isJsonNull)
        assertFalse(root.has("permissions"))
        assertFalse(root.has("notificationHistory"))
    }

    @Test fun wrongFormatAndFutureOrUnknownVersionAreRejected() {
        assertRejected(edited { it.addProperty("format", "other-app") })
        assertRejected(edited { it.addProperty("formatVersion", 2) })
        assertRejected(edited { it.addProperty("formatVersion", 0) })
    }

    @Test fun requiredNullableFieldCannotBeOmitted() {
        assertRejected(editedTask { it.remove("alertSettings") })
        assertRejected(edited { it.remove("furnace") })
        assertRejected(edited { it.remove("showFurnace") })
    }

    @Test fun unknownFieldsAreRejectedRatherThanSilentlyLost() {
        assertRejected(editedTask { it.addProperty("futureFeature", true) })
        assertRejected(edited { it.addProperty("futureFeature", true) })
    }

    @Test fun stringsBooleansAndIntegersAreNotCoerced() {
        assertRejected(editedTask { it.addProperty("title", 42) })
        assertRejected(editedTask { it.addProperty("allDay", "false") })
        assertRejected(editedTask { it.addProperty("createdAt", "1234") })
        assertRejected(edited { it.addProperty("showFurnace", 1) })
        assertRejected(editedTask { it.addProperty("quantity", Long.MAX_VALUE) })
    }

    @Test fun duplicateKeysInRootOrNestedOrderAreRejected() {
        assertRejected(encoded().replace("\"formatVersion\": 1", "\"formatVersion\": 1, \"formatVersion\": 1"))
        assertRejected(encoded().replace("\"id\": \"old\"", "\"id\": \"old\", \"id\": \"new\""))
    }

    @Test fun malformedTruncatedTrailingAndLenientJsonAreRejected() {
        assertRejected(encoded().dropLast(1))
        assertRejected(encoded() + " {}")
        assertRejected("/* comment */" + encoded())
        assertRejected(encoded().replace("\"formatVersion\"", "formatVersion"))
        assertRejected(encoded().replace("\"formatVersion\"", "'formatVersion'"))
        assertRejected(encoded().replace("\"tasks\": [", "\"tasks\": [,"))
        assertRejected(encoded().replace("\"showFurnace\": false", "\"showFurnace\": false,"))
    }

    @Test fun invalidNumberSpellingsAndLongOverflowAreRejected() {
        listOf("1.0", "1e0", "01", "+1", "9223372036854775808", "NaN").forEach { number ->
            assertRejected(encoded().replace("\"formatVersion\": 1", "\"formatVersion\": $number"))
        }
    }

    @Test fun uppercaseLiteralsAndRawStringControlsAreRejected() {
        assertRejected(encoded().replace("\"showFurnace\": false", "\"showFurnace\": FALSE"))
        assertRejected(encoded().replace("\"allDay\": false", "\"allDay\": False"))
        assertRejected(encoded().replace("\"quantity\": null", "\"quantity\": NULL"))
        assertRejected(encoded().replace("\"notes\": \"\"", "\"notes\": \"raw\nnewline\""))
        assertRejected(encoded().replace("\"notes\": \"\"", "\"notes\": \"raw\ttab\""))
        assertRejected(encoded().replace("\"notes\": \"\"", "\"notes\": \"bad\\'escape\""))
    }

    @Test fun utf8BomAndStandardJsonEscapesAreSupported() {
        val original = snapshot(listOf(ordinary().copy(notes = "\b\u000C\n\r\t\\\"/")))
        assertEquals(original, BackupCodec.decode("\uFEFF" + BackupCodec.encode(original)))
    }

    @Test fun invalidDatesAndEnumsAreRejected() {
        assertRejected(editedTask { it.addProperty("deadline", "2026-02-30") })
        assertRejected(editedTask { it.addProperty("deadline", "2026-10-2") })
        assertRejected(editedTask { it.addProperty("guest", "UNKNOWN") })
        assertRejected(editedTask { it.addProperty("status", "UNKNOWN") })
        assertRejected(editedTask { it.addProperty("bake", "FULL") })
    }

    @Test fun invalidBlankOrDuplicateIdentitiesAreRejected() {
        assertInvalid(snapshot(listOf(ordinary(), ordinary())))
        assertInvalid(snapshot(listOf(ordinary(""))))
        assertInvalid(snapshot(listOf(ordinary("bad\nidentity"))))
    }

    @Test fun missingParentAndSelfParentAreRejected() {
        assertInvalid(snapshot(listOf(ordinary().copy(parentId = "missing"))))
        assertInvalid(snapshot(listOf(ordinary().copy(parentId = "old"))))
    }

    @Test fun deepParentCycleIsRejected() {
        val tasks = List(5000) { index -> ordinary("id-$index").copy(parentId = "id-${(index + 1) % 5000}") }
        assertInvalid(snapshot(tasks))
    }

    @Test fun deepLegalHierarchyUsesIterativeValidationAndPreservesOrder() {
        val tasks = List(5000) { index -> ordinary("id-$index").copy(parentId = if (index == 4999) null else "id-${index + 1}") }
        BackupCodec.validate(snapshot(tasks))
        assertEquals(tasks.map { it.id }, snapshot(tasks).tasks.map { it.id })
    }

    @Test fun legacyCompletionRelationshipIsNotRewrittenOrRejected() {
        val parent = ordinary("parent").copy(status = TaskStatus.DONE, completedAt = null)
        val child = ordinary("child").copy(parentId = parent.id, status = TaskStatus.PENDING, completedAt = 10)
        val original = snapshot(listOf(parent, child))
        assertEquals(original, BackupCodec.decode(BackupCodec.encode(original)))
    }

    @Test fun orphanOrInconsistentRepeatMetadataIsRejected() {
        assertInvalid(snapshot(listOf(ordinary().copy(repeatSeriesId = "missing", repeatOccurrenceDate = day))))
        assertInvalid(snapshot(listOf(ordinary().copy(repeatOccurrenceDate = day))))
        assertInvalid(snapshot(listOf(ordinary().copy(repeatCancelled = true))))
        val master = ordinary("series").copy(scheduleDate = day, repeatRule = RepeatRule(RepeatUnit.DAY))
        val bad = ordinary("wrong-id").copy(repeatSeriesId = master.id, repeatOccurrenceDate = day)
        assertInvalid(snapshot(listOf(master, bad)))
        assertInvalid(snapshot(listOf(master.copy(scheduleDate = null))))
    }

    @Test fun invalidRepeatRuleFieldsAreRejected() {
        val master = snapshot(listOf(ordinary().copy(scheduleDate = day, repeatRule = RepeatRule(RepeatUnit.DAY))))
        val original = BackupCodec.encode(master)
        assertRejected(original.replace("\"interval\": 1", "\"interval\": 0"))
        assertRejected(original.replace("\"unit\": \"DAY\"", "\"unit\": \"HOUR\""))
        assertRejected(original.replace("\"count\": null", "\"count\": -1"))
        assertInvalid(snapshot(listOf(ordinary().copy(scheduleDate = day, repeatRule = RepeatRule(RepeatUnit.DAY, untilDate = day.minusDays(1))))))
    }

    @Test fun detachedHistoricalOrderWithOccurrenceIdentityIsPreserved() {
        val master = ordinary("series").copy(scheduleDate = day, repeatRule = RepeatRule(RepeatUnit.WEEK))
        val shadow = ordinary(occurrenceId(master.id, day))
        val historical = snapshot(listOf(master, shadow))
        assertEquals(historical, BackupCodec.decode(BackupCodec.encode(historical)))
        val exception = shadow.copy(repeatSeriesId = master.id, repeatOccurrenceDate = day)
        BackupCodec.validate(snapshot(listOf(master, exception)))
        assertInvalid(snapshot(listOf(master, exception.copy(parentId = master.id))))
    }

    @Test fun detachedHistoricalIdentityRemainsAllowedWithoutAnActiveMatchingOccurrence() {
        val master = ordinary("series").copy(scheduleDate = day, repeatRule = RepeatRule(RepeatUnit.WEEK))
        val detached = ordinary(occurrenceId(master.id, day.plusDays(1)))
        val standalone = ordinary(occurrenceId("removed-series", day))
        val stopped = master.copy(repeatRule = null)
        BackupCodec.validate(snapshot(listOf(master, detached, standalone)))
        BackupCodec.validate(snapshot(listOf(stopped, ordinary(occurrenceId(master.id, day)))))
    }

    @Test fun invalidSchedulesAreRejectedWithoutChangingGoodSchedules() {
        val base = ordinary().copy(scheduleDate = day, startMinute = 600, endMinute = 660)
        assertInvalid(snapshot(listOf(base.copy(scheduleDate = null))))
        assertInvalid(snapshot(listOf(base.copy(startMinute = -1))))
        assertInvalid(snapshot(listOf(base.copy(endMinute = 1441))))
        assertInvalid(snapshot(listOf(base.copy(endMinute = 600))))
        assertInvalid(snapshot(listOf(base.copy(startMinute = null))))
        assertInvalid(snapshot(listOf(base.copy(allDay = true))))
        assertInvalid(snapshot(listOf(base.copy(scheduleEndDate = day.minusDays(1)))))
        assertInvalid(snapshot(listOf(base.copy(scheduleEndDate = day.plusDays(1), endMinute = null))))
    }

    @Test fun deadlineBeforeHistoricScheduleRemainsPortable() {
        val original = snapshot(listOf(ordinary().copy(scheduleDate = day, deadline = day.minusDays(1))))
        assertEquals(original, BackupCodec.decode(BackupCodec.encode(original)))
    }

    @Test fun invalidReminderValuesAndDuplicateRulesAreRejected() {
        assertInvalid(snapshot(listOf(ordinary().copy(alertSettings = AlertSettings(dateOnlyMinute = 1440)))))
        assertInvalid(snapshot(listOf(ordinary().copy(alertSettings = AlertSettings(listOf(OrderAlert(minutesBefore = -1)))))))
        assertInvalid(snapshot(listOf(ordinary().copy(alertSettings = AlertSettings(listOf(OrderAlert(minutesBefore = Long.MAX_VALUE)))))))
        assertInvalid(snapshot(listOf(ordinary().copy(alertSettings = AlertSettings(listOf(OrderAlert(), OrderAlert()))))))
        val original = BackupCodec.encode(snapshot(listOf(ordinary().copy(alertSettings = AlertSettings()))))
        assertRejected(original.replace("\"anchor\": \"AUTO\"", "\"anchor\": \"START\""))
    }

    @Test fun invalidFurnaceIdentityScopeAndMinutesAreRejected() {
        val slot = FurnaceSlot("slot", null, null, 0, 1440, FurnaceLevel.LOW)
        assertInvalid(snapshot(furnace = listOf(slot, slot)))
        assertInvalid(snapshot(furnace = listOf(slot.copy(id = ""))))
        assertInvalid(snapshot(furnace = listOf(slot.copy(dayOfWeek = 8))))
        assertInvalid(snapshot(furnace = listOf(slot.copy(date = day, dayOfWeek = 1))))
        assertInvalid(snapshot(furnace = listOf(slot.copy(endMinute = 0))))
        assertInvalid(snapshot(furnace = listOf(slot.copy(startMinute = 1))))
    }

    @Test fun overlappingFurnaceBandsInSameScopeAreRejectedButOtherScopesRemainIndependent() {
        val daily = FurnaceSlot("daily", null, null, 0, 600, FurnaceLevel.LOW)
        val overlapping = daily.copy(id = "overlap", startMinute = 585, endMinute = 900)
        assertInvalid(snapshot(furnace = listOf(daily, overlapping)))
        BackupCodec.validate(snapshot(furnace = listOf(daily, overlapping.copy(date = day))))
        BackupCodec.validate(snapshot(furnace = listOf(daily, overlapping.copy(dayOfWeek = 1))))
        BackupCodec.validate(snapshot(furnace = listOf(daily, overlapping.copy(startMinute = 600))))
    }

    @Test fun legalLongUserTextIdentifiersAndManyRemindersRemainPortable() {
        val original = snapshot(listOf(ordinary("long-id-" + "x".repeat(1024)).copy(
            title = "长标题".repeat(1000),
            notes = "长备注".repeat(100_000),
            alertSettings = AlertSettings(List(129) { OrderAlert(minutesBefore = it.toLong()) }),
        )))
        assertEquals(original, BackupCodec.decode(BackupCodec.encode(original)))
    }

    @Test fun recordCountLimitsApplyBeforeWriting() {
        assertInvalid(snapshot(List(BackupCodec.MAX_TASKS + 1) { ordinary("id-$it") }))
        assertInvalid(snapshot(furnace = List(BackupCodec.MAX_FURNACE + 1) { FurnaceSlot("f-$it", null, null, 0, 15, FurnaceLevel.LOW) }))
    }

    @Test fun fileSizeAndExcessiveNestingAreRejected() {
        assertRejected(" ".repeat(BackupCodec.MAX_BYTES + 1))
        assertRejected("[".repeat(18) + "0" + "]".repeat(18))
        val manyNotes = snapshot(List(80) { ordinary("id-$it").copy(notes = "吐".repeat(100_000)) })
        try { BackupCodec.encode(manyNotes); fail("Expected UTF-8 size limit") }
        catch (_: IllegalArgumentException) { }
    }

    @Test fun invalidUnicodeCannotBeReplacedOrSilentlyCorrupted() {
        assertInvalid(snapshot(listOf(ordinary().copy(notes = "\uD800"))))
        assertRejected(editedTask { it.addProperty("notes", "\uDC00") })
    }

    @Test fun maximumSafeAdvanceAndLargeEpochValuesRemainExact() {
        val task = ordinary().copy(createdAt = Long.MAX_VALUE, completedAt = Long.MIN_VALUE,
            alertSettings = AlertSettings(listOf(OrderAlert(minutesBefore = Long.MAX_VALUE / 60_000))))
        val original = snapshot(listOf(task))
        assertEquals(original, BackupCodec.decode(BackupCodec.encode(original)))
    }
}
