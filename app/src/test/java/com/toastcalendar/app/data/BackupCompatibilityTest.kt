package com.toastcalendar.app.data

import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every snapshot accepted by our exporter must remain readable without losing old user text. */
class BackupCompatibilityTest {
    @org.junit.Test fun restartingStoppedSeriesPreservesDetachedCompletedHistory() {
        val day = java.time.LocalDate.of(2026, 10, 24)
        val master = ToastTask(id = "legacy-restarted", title = "每天记", scheduleDate = day,
            repeatRule = RepeatRule(RepeatUnit.DAY), createdAt = 10)
        var records = listOf(master)
        val occurrence = occurrenceId(master.id, day)
        records = RepeatChanges.toggleComplete(occurrence, records, 100)
        records = RepeatChanges.saveSeries(records.first { it.id == master.id }.copy(repeatRule = null), records, 200)
        org.junit.Assert.assertNull(records.first { it.id == occurrence }.repeatSeriesId)
        records = RepeatChanges.saveSeries(records.first { it.id == master.id }.copy(repeatRule = RepeatRule(RepeatUnit.DAY)), records, 300)
        val original = BackupSnapshot(records, emptyList(), exportedAt = 1234, appVersion = "1.1.0")
        org.junit.Assert.assertEquals(original, BackupCodec.decode(BackupCodec.encode(original)))
        org.junit.Assert.assertEquals(100L, records.first { it.id == occurrence }.completedAt)
    }
    private val day = LocalDate.of(2026, 10, 24)

    private fun snapshot(tasks: List<ToastTask>, exportedAt: Long = 1_792_793_600_000L) =
        BackupSnapshot(tasks, emptyList(), showFurnace = false, exportedAt = exportedAt, appVersion = "1.2.0")

    private fun roundTrip(label: String, original: BackupSnapshot) {
        val exported = BackupCodec.encode(original)
        val imported = try {
            BackupCodec.decode(exported)
        } catch (failure: Exception) {
            throw AssertionError("Exporter produced an unreadable backup: $label (${exported.length} UTF-16 units)", failure)
        }
        // Avoid including hundreds of kilobytes of private-looking order text in failure reports.
        assertTrue("Export/import changed data: $label", original == imported)
    }

    @Test fun titleNotesAndIdentifiersPreserveLengthsAroundJsonReaderBuffers() {
        val lengths = listOf(1, 1015, 1023, 1024, 1025, 1033, 2039, 2047, 2048, 2049, 2057, 4087, 4095, 4096, 4097, 4105)
        lengths.forEach { length ->
            val text = "中".repeat(length) + "🍞\\\"\n尾"
            val id = "legacy-" + "i".repeat(length)
            val parent = ToastTask(id = id, title = text, notes = text, createdAt = 1L)
            val child = ToastTask(id = "$id-child", parentId = id, title = "子订单", notes = text, createdAt = 2L)
            roundTrip("text and parent ID length=$length", snapshot(listOf(child, parent)))
        }
    }

    @Test fun escapesAndSupplementaryCharactersSurviveAcrossReadBufferBoundaries() {
        val marker = "NOTES-CONTENT-START"
        val base = ToastTask(id = "boundary", title = "旧订单", notes = marker, createdAt = 1L)
        val noteStart = BackupCodec.encode(snapshot(listOf(base))).indexOf(marker)
        val tokens = listOf("\"", "\\", "\n", "\u0000", "\u2028", "\u2029", "🍞", "中")
        for (boundary in listOf(1024, 2048, 4096)) {
            for (offset in listOf(-8, -3, -1, 0, 1, 3, 8)) {
                for ((tokenIndex, token) in tokens.withIndex()) {
                    val padding = boundary + offset - noteStart
                    val notes = "x".repeat(padding) + token + "尾".repeat(65)
                    roundTrip("boundary=$boundary offset=$offset token=$tokenIndex", snapshot(listOf(base.copy(notes = notes))))
                }
            }
        }
    }

    @Test fun allEscapedControlsAndUnicodeSeparatorsRemainPortable() {
        val controls = (0..31).map(Int::toChar).joinToString("")
        val text = "旧订单\"\\/\n\r\t\b\u000C$controls\u007F\u0085\u00A0\u2028\u2029\uFEFF 中日韩 🥖🍞 👩🏽‍🍳"
        val original = snapshot(listOf(ToastTask(id = "controls", title = text, notes = text.repeat(40), createdAt = 1L)))
        roundTrip("all control characters and valid Unicode", original)
        val encoded = BackupCodec.encode(original)
        assertTrue("UTF-8 BOM must not alter text", original == BackupCodec.decode("\uFEFF$encoded"))
    }

    @Test fun deterministicLegalRandomStringsAndOptionalFieldsRoundTrip() {
        val random = Random(121)
        val atoms = listOf("a", "Z", "9", " ", "中", "文", "é", "Ω", "\u200B", "\u2028", "\u2029", "\uFEFF",
            "🍞", "🥖", "👩🏽‍🍳", "\"", "\\", "/", "\n", "\r", "\t", "\u0000", "\u001F")
        fun text(length: Int) = buildString { repeat(length) { append(atoms[random.nextInt(atoms.size)]) } }
        val tasks = List(96) { index ->
            val scheduled = index % 4 != 0
            val timed = index % 4 == 1
            ToastTask(
                id = "random-$index", title = "订单 " + text(random.nextInt(1, 1200)),
                notes = text(random.nextInt(0, 2500)), quantity = if (index % 3 == 0) null else random.nextInt(1, Int.MAX_VALUE),
                bake = if (index % 4 == 0) null else Bake.values()[index % Bake.values().size],
                urgency = if (index % 6 == 0) null else Urgency.values()[index % Urgency.values().size],
                guest = Guest.values()[index % Guest.values().size], status = TaskStatus.values()[index % TaskStatus.values().size],
                parentId = if (index == 0 || index % 5 != 0) null else "random-${index - 1}",
                deadline = if (index % 2 == 0) day.plusDays(index.toLong()) else null,
                scheduleDate = if (scheduled) day else null,
                scheduleEndDate = if (index % 4 == 2) day.plusDays(3) else null,
                startMinute = if (timed) 60 else null, endMinute = if (timed) 1440 else null,
                allDay = index % 4 == 3, createdAt = random.nextLong(),
                completedAt = if (index % 2 == 0) random.nextLong() else null,
                alertSettings = when (index % 3) {
                    0 -> null
                    1 -> AlertSettings(emptyList(), random.nextInt(1440))
                    else -> AlertSettings(listOf(OrderAlert(AlertAnchor.values()[index % 3], random.nextLong(0, 10_081))), random.nextInt(1440))
                },
            )
        }
        roundTrip("96 random historical orders and optional fields", snapshot(tasks))
    }

    @Test fun longTimestampExtremesAndLargeValidReminderValuesRoundTrip() {
        val extremes = listOf(Long.MIN_VALUE, Long.MIN_VALUE + 1, -1L, 0L, 1L, Long.MAX_VALUE - 1, Long.MAX_VALUE)
        val tasks = extremes.mapIndexed { index, value ->
            ToastTask(id = "timestamp-$index", title = "历史时间戳 $index", createdAt = value,
                completedAt = extremes[extremes.lastIndex - index], quantity = Int.MAX_VALUE,
                alertSettings = AlertSettings(listOf(OrderAlert(AlertAnchor.DEADLINE, Long.MAX_VALUE / 60_000L))))
        }
        roundTrip("Long extrema with exportedAt=Long.MAX_VALUE", snapshot(tasks, Long.MAX_VALUE))
        roundTrip("Long extrema with exportedAt=0", snapshot(tasks, 0L))
    }

    @Test fun longLegacyNotesWithDenseEscapesRoundTrip() {
        val denseEscapes = "\\\"\n\r\t\b\u000C\u0000中文🍞\u2028\u2029"
        val task = ToastTask(id = "first-release-legacy-order", title = "来自首个版本的订单", notes = denseEscapes.repeat(12_000), createdAt = 1L)
        roundTrip("large historical note with dense escaping", snapshot(listOf(task)))
    }
}
