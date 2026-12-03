package com.toastcalendar.app.ui

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.toastcalendar.app.alerts.AlertAccess
import com.toastcalendar.app.data.DailyReviewSettings
import com.toastcalendar.app.data.nextDailyReview
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

/** Values are saved immediately, including when returning from the system sound picker. */
@Composable
internal fun DailyReviewDialog(
    settings: DailyReviewSettings,
    soundTitle: String,
    refreshToken: Int,
    dailyChannelAllowed: Boolean,
    onChange: (DailyReviewSettings) -> Unit,
    onChooseSound: () -> Unit,
    onEnableNotifications: () -> Unit,
    onEnableExact: () -> Unit,
    onDismiss: () -> Unit,
    lastDeliveredDate: LocalDate? = null,
    scheduleError: Boolean = false,
) {
    val context = LocalContext.current
    val showPicker = rememberNativePicker()
    val dialogTheme = nativeDialogTheme()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val latestSettings by rememberUpdatedState(settings)
    val changeSettings by rememberUpdatedState(onChange)
    var localRefresh by remember { mutableIntStateOf(0) }
    val access = remember(context, refreshToken, localRefresh) { AlertAccess.snapshot(context) }
    val systemNotificationsAllowed = access.runtimePermissionGranted && access.appNotificationsEnabled
    val timeLabel = String.format(Locale.ROOT, "%02d:%02d", settings.minuteOfDay / 60, settings.minuteOfDay % 60)
    val nextLabel = remember(settings, refreshToken, localRefresh, lastDeliveredDate) {
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        nextDailyReview(settings, now, zone, lastDeliveredDate)?.let { next ->
            val today = now.atZone(zone).toLocalDate()
            val day = when (next.localDate) {
                today -> uiText(R.string.loc_task_rules_17e83cc2, "今天")
                today.plusDays(1) -> uiText(R.string.loc_daily_review_dialog_b76ce230, "明天")
                else -> next.localDate.format(DateTimeFormatter.ofPattern(uiText(R.string.loc_daily_review_dialog_fbe2ad89, "M月d日")))
            }
            "$day ${next.triggerAt.atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm"))}"
        }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) localRefresh++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) {
        while (true) { delay(30_000); localRefresh++ }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(uiText(R.string.loc_main_activity_6bea36fc, "每日回顾")) },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()).animateContentSize(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(uiText(R.string.loc_daily_review_scheduler_c860dd3a, "查看今天的任务，规划明天"), color = Muted, fontSize = 14.sp)
                Surface(color = SurfaceGray, shape = RoundedCornerShape(14.dp)) {
                    Column {
                        Row(
                            Modifier.fillMaxWidth().toggleable(
                                value = settings.enabled,
                                role = Role.Switch,
                                onValueChange = { onChange(settings.copy(enabled = it)) },
                            ).padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(uiText(R.string.loc_daily_review_dialog_058e1cf9, "每日提醒"), fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            Switch(checked = settings.enabled, onCheckedChange = null)
                        }
                        HorizontalDivider(color = Line, modifier = Modifier.padding(horizontal = 14.dp))
                        DailyReviewSettingRow(uiText(R.string.loc_daily_review_dialog_4f36c3b7, "提醒时间"), timeLabel, settings.enabled) {
                            showPicker(TimePickerDialog(context, dialogTheme, { _, hour, minute ->
                                changeSettings(latestSettings.copy(minuteOfDay = hour * 60 + minute))
                            }, settings.minuteOfDay / 60, settings.minuteOfDay % 60,
                                DateFormat.is24HourFormat(context)))
                        }
                        HorizontalDivider(color = Line, modifier = Modifier.padding(horizontal = 14.dp))
                        DailyReviewSettingRow(uiText(R.string.loc_daily_review_dialog_bc4219c1, "提示音"), soundTitle.ifBlank { uiText(R.string.loc_daily_review_scheduler_c8d09cf9, "默认") }, settings.enabled, onChooseSound)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    if (!settings.enabled) {
                        Text(uiText(R.string.loc_daily_review_dialog_f3a7c8ff, "每日回顾已关闭，时间和提示音会保留。"), color = Muted, fontSize = 12.sp)
                    } else {
                        nextLabel?.let { Text(uiText(R.string.loc_daily_review_dialog_891a233a, "下次提醒 · %1\$s", it), color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
                        when {
                            !systemNotificationsAllowed -> {
                                Text(uiText(R.string.loc_daily_review_dialog_166b36e5, "开启通知后，才能收到每日回顾。"), color = Muted, fontSize = 12.sp)
                                TextButton(onClick = onEnableNotifications) { Text(uiText(R.string.loc_alert_access_dialog_7e2e9eea, "开启通知")) }
                            }
                            !dailyChannelAllowed -> {
                                Text(uiText(R.string.loc_daily_review_dialog_a505d13a, "每日回顾的通知已在系统中关闭。"), color = Muted, fontSize = 12.sp)
                                TextButton(onClick = onEnableNotifications) { Text(uiText(R.string.loc_main_activity_1bbe6bde, "开启每日回顾通知")) }
                            }
                            !access.exactAlarmsAllowed -> {
                                Text(uiText(R.string.loc_daily_review_dialog_30b36c63, "允许准时提醒，可按设定时间收到每日回顾。"), color = Muted, fontSize = 12.sp)
                                TextButton(onClick = onEnableExact) { Text(uiText(R.string.loc_main_activity_f0e5d750, "允许准时提醒")) }
                            }
                            scheduleError -> {
                                Text(uiText(R.string.loc_daily_review_dialog_a7108956, "提醒暂未安排成功，请重新检查。"), color = Muted, fontSize = 12.sp)
                                TextButton(onClick = onEnableNotifications) { Text(uiText(R.string.loc_daily_review_dialog_4fab9865, "重新检查")) }
                            }
                            else -> Text(uiText(R.string.loc_daily_review_dialog_99bd45d6, "每天在设定时间提醒你。静音与勿扰模式可能影响提示声音。"), color = Muted, fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.loc_alert_access_dialog_33246f6a, "完成")) } },
    )
}

@Composable
private fun DailyReviewSettingRow(title: String, value: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else .45f).heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, color = Ink, fontSize = 14.sp)
        Text(value, color = Muted, fontSize = 13.sp, maxLines = 2, textAlign = TextAlign.End,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Muted, modifier = Modifier.size(18.dp))
    }
}
