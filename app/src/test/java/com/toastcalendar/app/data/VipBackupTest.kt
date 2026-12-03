package com.toastcalendar.app.data

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class VipBackupTest {
    private val task = ToastTask(title = "VIP 订单", clientVip = true)

    @Test fun vipSurvivesPortableAndEncryptedRowCodecs() {
        val encoded = BackupCodec.encode(BackupSnapshot(listOf(task), emptyList()))
        assertEquals(task, BackupCodec.decode(encoded).tasks.single())
        assertEquals(task, BackupCodec.decodeOrderRow(BackupCodec.encodeOrderRow(task)))
    }

    @Test fun oldBackupsAndEncryptedRowsDefaultToOrdinaryCustomer() {
        val json = JsonParser.parseString(BackupCodec.encode(BackupSnapshot(listOf(task), emptyList()))).asJsonObject
        val oldRow = json.getAsJsonArray("tasks")[0].asJsonObject
        oldRow.remove("clientVip")
        assertFalse(BackupCodec.decode(json.toString()).tasks.single().clientVip)
        assertFalse(BackupCodec.decodeOrderRow(oldRow.toString().toByteArray()).clientVip)
    }

    @Test fun rejectsNonBooleanVipWithoutSilentlyDiscardingIt() {
        val json = JsonParser.parseString(BackupCodec.encode(BackupSnapshot(listOf(task), emptyList()))).asJsonObject
        json.getAsJsonArray("tasks")[0].asJsonObject.addProperty("clientVip", "true")
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.decode(json.toString()) }
    }

    @Test fun spaceCopiesRetainVipAndDoNotChangeSource() {
        val copied = selectSpaceTransfer(listOf(task), task.id).withNewIds().single()
        assertNotEquals(task.id, copied.id)
        assertEquals(true, copied.clientVip)
        assertEquals(true, task.clientVip)
    }
}
