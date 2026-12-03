package com.toastcalendar.app.ui

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import com.toastcalendar.app.alerts.AlertAccess
import com.toastcalendar.app.alerts.AlertNotificationAccess

@Composable
internal fun AlertPermissionRow(refreshToken: Int, onEnable: () -> Unit) {
    val context = LocalContext.current
    key(refreshToken) {
        val access = AlertAccess.snapshot(context)
        Column {
            if (!access.notificationsAllowed) {
                val message = when (access.notificationState) {
                    AlertNotificationAccess.RUNTIME_PERMISSION_REQUIRED -> uiText(R.string.loc_alert_permission_row_af43936c, "尚未允许系统通知，允许后提醒才能送达。")
                    AlertNotificationAccess.APP_NOTIFICATIONS_OFF -> uiText(R.string.loc_alert_permission_row_0489b14a, "系统中的吐司日历通知已关闭，开启后提醒才能送达。")
                    AlertNotificationAccess.CHANNEL_OFF -> uiText(R.string.loc_alert_permission_row_5bc844ec, "系统中的订单提醒已关闭，开启后提醒才能送达。")
                    AlertNotificationAccess.ALLOWED -> ""
                }
                Text(message, color = Muted, fontSize = 12.sp)
                TextButton(onClick = onEnable) {
                    Text(if (access.notificationState == AlertNotificationAccess.CHANNEL_OFF) uiText(R.string.loc_main_activity_fda1d6ff, "开启订单提醒") else uiText(R.string.loc_alert_access_dialog_7e2e9eea, "开启通知"))
                }
            } else if (!access.exactAlarmsAllowed) {
                Text(uiText(R.string.loc_alert_permission_row_0812ceea, "尚未允许准时提醒，系统可能延迟发送通知。可前往系统“闹钟和提醒”设置开启。"), color = Muted, fontSize = 12.sp)
                TextButton(onClick = { openExactAlarmSettings(context) }) { Text(uiText(R.string.loc_main_activity_f0e5d750, "允许准时提醒")) }
            }
        }
    }
}

internal fun openExactAlarmSettings(context: Context) {
    if (!AlertAccess.openExactAlarmSettings(context))
        Toast.makeText(context, uiText(R.string.loc_main_activity_54196171, "无法打开系统设置，请在系统设置中允许吐司日历的闹钟与提醒。"), Toast.LENGTH_LONG).show()
}
