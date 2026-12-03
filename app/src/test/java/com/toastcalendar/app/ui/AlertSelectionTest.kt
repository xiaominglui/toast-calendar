package com.toastcalendar.app.ui

import com.toastcalendar.app.data.AlertAnchor
import com.toastcalendar.app.data.AlertSettings
import com.toastcalendar.app.data.OrderAlert
import com.toastcalendar.app.data.ToastTask
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class AlertSelectionTest {
    private val day = LocalDate.of(2026, 10, 21)
    private val timed = ToastTask(title = "双基准", scheduleDate = day, startMinute = 540, endMinute = 600, deadline = day.plusDays(1))
    private val undated = ToastTask(title = "随手记")

    @Test fun initialSelectionIsUnchangedAndDoesNotMutateItsSettings() {
        val settings = AlertSettings(emptyList(), 1439)
        val initial = AlertSelection()
        assertFalse(initial.changed)
        assertEquals(30L, initial.minutes())
        val chosen = initial.copy(presetMinutes = 5, changed = true)
        assertTrue(chosen.changed)
        assertTrue(settings.alerts.isEmpty())
        assertEquals(AlertSelection(), initial)
        assertEquals(listOf(OrderAlert(AlertAnchor.END, 5)), chosen.applyTo(timed, settings).alerts)
    }

    @Test fun rapidPresetChangesApplyOnlyTheLatestImmutableSelection() {
        val first = AlertSelection(presetMinutes = 5, changed = true)
        val second = first.copy(presetMinutes = 10)
        val latest = second.copy(presetMinutes = 60)
        val settings = AlertSettings(emptyList())
        assertEquals(listOf(OrderAlert(AlertAnchor.END, 60)), latest.applyTo(timed, settings).alerts)
        assertEquals(5L, first.minutes())
        assertEquals(10L, second.minutes())
    }

    @Test fun rapidCustomAmountAndUnitChangesUseFinalStateForOrderConfirmation() {
        val pending = AlertSelection(custom = true, amountText = "2", unit = AlertInputUnit.MINUTE, changed = true)
            .copy(amountText = "3")
            .copy(unit = AlertInputUnit.HOUR)
        assertEquals(180L, pending.minutes())
        assertEquals(listOf(OrderAlert(AlertAnchor.END, 180)), pending.applyTo(timed, AlertSettings(emptyList())).alerts)
    }

    @Test fun editingReplacesTheSelectedAlertWithoutAppendingOrReorderingOtherAlerts() {
        val settings = AlertSettings(listOf(OrderAlert(AlertAnchor.END, 30), OrderAlert(AlertAnchor.DEADLINE, 60)))
        val edit = AlertSelection.forAlert(0, settings.alerts[0]).copy(presetMinutes = 5, changed = true)
        val result = edit.applyTo(timed, settings)
        assertEquals(2, result.alerts.size)
        assertEquals(listOf(OrderAlert(AlertAnchor.END, 5), settings.alerts[1]), result.alerts)
        assertEquals(30L, settings.alerts[0].minutesBefore)
    }

    @Test fun nullOrNoLongerExistingIndexAppendsAValidNewAlert() {
        val settings = AlertSettings(listOf(OrderAlert(AlertAnchor.END, 30)))
        assertEquals(2, AlertSelection(presetMinutes = 5).applyTo(timed, settings).alerts.size)
        assertEquals(2, AlertSelection(editingIndex = 9, presetMinutes = 5).applyTo(timed, settings).alerts.size)
    }

    @Test fun duplicateDetectionExcludesTheEditingRowButRejectsAnotherMatchingRow() {
        val settings = AlertSettings(listOf(OrderAlert(AlertAnchor.END, 30), OrderAlert(AlertAnchor.END, 5)))
        val edit = AlertSelection.forAlert(0, settings.alerts[0])
        assertFalse(edit.isDuplicate(timed, settings))
        assertEquals(settings, edit.applyTo(timed, settings))
        val duplicate = edit.copy(presetMinutes = 5, changed = true)
        assertTrue(duplicate.isDuplicate(timed, settings))
        assertSame(settings, duplicate.applyTo(timed, settings))
    }

    @Test fun duplicateDetectionUsesResolvedAutoAliasesAndKeepsDifferentTargets() {
        val settings = AlertSettings(listOf(OrderAlert(AlertAnchor.AUTO, 30)))
        assertTrue(AlertSelection(anchor = AlertAnchor.END).isDuplicate(timed, settings))
        assertFalse(AlertSelection(anchor = AlertAnchor.DEADLINE).isDuplicate(timed, settings))
        val deadlineOnly = timed.copy(scheduleDate = null, startMinute = null, endMinute = null)
        assertTrue(AlertSelection(anchor = AlertAnchor.DEADLINE).isDuplicate(deadlineOnly, settings))
    }

    @Test fun automaticTargetFollowsAvailableEndThenDeadlineThenUnscheduled() {
        val selection = AlertSelection()
        assertEquals(AlertAnchor.END, selection.selectedAnchor(timed))
        val onlyDeadline = timed.copy(scheduleDate = null, startMinute = null, endMinute = null)
        assertEquals(AlertAnchor.DEADLINE, selection.selectedAnchor(onlyDeadline))
        assertEquals(AlertAnchor.AUTO, selection.selectedAnchor(undated))
    }

    @Test fun explicitTargetStaysSelectedWhileAvailableAndAdaptsWhenItsDateDisappears() {
        val end = AlertSelection(anchor = AlertAnchor.END)
        val deadline = AlertSelection(anchor = AlertAnchor.DEADLINE)
        assertEquals(AlertAnchor.END, end.selectedAnchor(timed))
        assertEquals(AlertAnchor.DEADLINE, deadline.selectedAnchor(timed))
        assertEquals(AlertAnchor.DEADLINE, end.selectedAnchor(timed.copy(endMinute = null)))
        assertEquals(AlertAnchor.END, deadline.selectedAnchor(timed.copy(deadline = null)))
        assertEquals(AlertAnchor.AUTO, end.selectedAnchor(undated))
        assertEquals(AlertAnchor.AUTO, deadline.selectedAnchor(undated))
    }

    @Test fun endAvailabilityRequiresAnActualEndRatherThanJustAStartDate() {
        assertTrue(timed.hasAlertEnd())
        assertFalse(timed.copy(endMinute = null).hasAlertEnd())
        assertTrue(timed.copy(startMinute = null, endMinute = null, scheduleEndDate = day.plusDays(1)).hasAlertEnd())
        assertFalse(undated.hasAlertEnd())
        assertEquals(AlertAnchor.AUTO, AlertAnchor.AUTO.effectiveAnchor(undated))
    }

    @Test fun applyingAnAlertPreservesTheMostRecentDateOnlyMinute() {
        val settings = AlertSettings(listOf(OrderAlert(AlertAnchor.DEADLINE, 30)), 855)
        val replacement = AlertSelection.forAlert(0, settings.alerts[0]).copy(presetMinutes = 10, changed = true)
        assertEquals(855, replacement.applyTo(timed, settings).dateOnlyMinute)
        val updatedClock = settings.copy(dateOnlyMinute = 1439)
        assertEquals(1439, replacement.applyTo(timed, updatedClock).dateOnlyMinute)
    }

    @Test fun editingAnAutomaticAlertKeepsItsAutomaticTargetUntilAnExplicitTargetIsChosen() {
        val settings = AlertSettings(listOf(OrderAlert(AlertAnchor.AUTO, 30)), 855)
        val edit = AlertSelection.forAlert(0, settings.alerts.single())
        assertEquals(settings, edit.applyTo(timed, settings))
        val changed = edit.copy(presetMinutes = 5, changed = true).applyTo(timed, settings)
        assertEquals(AlertSettings(listOf(OrderAlert(AlertAnchor.AUTO, 5)), 855), changed)
        val withoutEnd = timed.copy(endMinute = null)
        assertEquals(AlertAnchor.DEADLINE, changed.alerts.single().anchor.effectiveAnchor(withoutEnd))
        val explicit = edit.copy(anchor = AlertAnchor.DEADLINE, presetMinutes = 10, changed = true).applyTo(timed, settings)
        assertEquals(AlertAnchor.DEADLINE, explicit.alerts.single().anchor)
    }

    @Test fun forAlertPrefillsEveryPresetIncludingAtEventWithoutMarkingItChanged() {
        for (minutes in listOf(0L, 5L, 10L, 30L, 60L, 1440L)) {
            val selection = AlertSelection.forAlert(2, OrderAlert(AlertAnchor.DEADLINE, minutes))
            assertEquals(2, selection.editingIndex)
            assertEquals(AlertAnchor.DEADLINE, selection.anchor)
            assertFalse(selection.custom)
            assertFalse(selection.changed)
            assertEquals(minutes, selection.minutes())
            assertNull(selection.inputError())
        }
    }

    @Test fun customPrefillUsesTheLargestExactlyDividingUnitWithoutChangingItsValue() {
        val cases = listOf(
            Triple(20_160L, AlertInputUnit.WEEK, "2"),
            Triple(2_880L, AlertInputUnit.DAY, "2"),
            Triple(120L, AlertInputUnit.HOUR, "2"),
            Triple(75L, AlertInputUnit.MINUTE, "75"),
        )
        for ((minutes, unit, text) in cases) {
            val selection = AlertSelection.forAlert(0, OrderAlert(AlertAnchor.END, minutes))
            assertTrue(selection.custom)
            assertEquals(unit, selection.unit)
            assertEquals(text, selection.amountText)
            assertEquals(minutes, selection.minutes())
            assertFalse(selection.changed)
        }
    }

    @Test fun invalidCustomInputCannotReplaceOrAppendAnyAlert() {
        val settings = AlertSettings(listOf(OrderAlert(AlertAnchor.END, 30)))
        for (text in listOf("", "0", "-1", "x", "9223372036854775808")) {
            val invalid = AlertSelection(custom = true, amountText = text, changed = true)
            assertNull(invalid.minutes())
            assertNotNull(invalid.inputError())
            assertSame(settings, invalid.applyTo(timed, settings))
        }
        val preset = AlertSelection(custom = false, amountText = "invalid", presetMinutes = 0)
        assertEquals(0L, preset.minutes())
        assertNull(preset.inputError())
    }

    @Test fun longMultiplicationAndMillisecondsOverflowAreRejectedWithoutWrapping() {
        val settings = AlertSettings(emptyList())
        for (selection in listOf(
            AlertSelection(custom = true, amountText = Long.MAX_VALUE.toString(), unit = AlertInputUnit.WEEK),
            AlertSelection(custom = true, amountText = (Long.MAX_VALUE / 60_000L + 1).toString()),
            AlertSelection(presetMinutes = -1),
            AlertSelection(presetMinutes = Long.MAX_VALUE),
        )) {
            assertNull(selection.minutes())
            assertSame(settings, selection.applyTo(timed, settings))
        }
        val boundary = AlertSelection(custom = true, amountText = (Long.MAX_VALUE / 60_000L).toString())
        assertEquals(Long.MAX_VALUE / 60_000L, boundary.minutes())
        assertNull(boundary.inputError())
    }

    @Test fun defaultSelectionCanBeAppliedExplicitlyWithoutMutatingItsChangedFlag() {
        val pending = AlertSelection()
        val settings = AlertSettings(emptyList())
        val applied = pending.applyTo(undated, settings)
        assertEquals(listOf(OrderAlert(AlertAnchor.AUTO, 30)), applied.alerts)
        assertFalse(pending.changed)
        assertTrue(settings.alerts.isEmpty())
    }
}
