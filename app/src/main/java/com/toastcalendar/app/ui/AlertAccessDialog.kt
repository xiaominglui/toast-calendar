package com.toastcalendar.app.ui

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.toastcalendar.app.alerts.AlertAccess
import com.toastcalendar.app.data.PlannedAlert
import com.toastcalendar.app.data.ToastTask
import com.toastcalendar.app.data.upcomingAlerts
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** A stable entry point also works after an upgrade, import, denial, or a later settings change. */
@Composable
internal fun AlertAccessDialog(
    refreshToken: Int,
    tasks: List<ToastTask>,
    onEnableNotifications: () -> Unit,
    onEnableExact: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var localRefresh by remember { mutableIntStateOf(0) }
    var testMessage by remember { mutableStateOf<String?>(null) }
    var nextAlert by remember { mutableStateOf<PlannedAlert?>(null) }
    var checkedSchedule by remember { mutableStateOf(false) }
    val access = remember(refreshToken, localRefresh, context) { AlertAccess.snapshot(context) }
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
    LaunchedEffect(tasks, refreshToken, localRefresh) {
        val upcoming = withContext(Dispatchers.Default) {
            upcomingAlerts(tasks, Instant.now(), ZoneId.systemDefault()).firstOrNull()
        }
        nextAlert = upcoming
        checkedSchedule = true
    }
    LaunchedEffect(access.notificationState) {
        if (!access.notificationsAllowed) testMessage = null
    }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(uiText(R.string.loc_alert_access_dialog_c7d861db, "提醒与通知")) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                AccessSetting(
                    title = uiText(R.string.loc_alert_access_dialog_b7575d6f, "系统通知"),
                    status = when {
                        !access.runtimePermissionGranted -> uiText(R.string.loc_alert_access_dialog_3cbefc6e, "未允许")
                        !access.appNotificationsEnabled -> uiText(R.string.loc_alert_access_dialog_f628761b, "已关闭")
                        else -> uiText(R.string.loc_alert_access_dialog_d78cde07, "已开启")
                    },
                    description = when {
                        !access.runtimePermissionGranted -> uiText(R.string.loc_alert_access_dialog_998b8cf4, "允许吐司日历发送通知，才能收到提醒。")
                        !access.appNotificationsEnabled -> uiText(R.string.loc_alert_access_dialog_94c2bcdf, "请在系统设置中开启吐司日历的通知。")
                        else -> uiText(R.string.loc_alert_access_dialog_bfaf1101, "已允许吐司日历发送通知。")
                    },
                    available = access.runtimePermissionGranted && access.appNotificationsEnabled,
                    action = uiText(R.string.loc_alert_access_dialog_7e2e9eea, "开启通知").takeUnless { access.runtimePermissionGranted && access.appNotificationsEnabled },
                    onAction = onEnableNotifications,
                )
                AccessSetting(
                    title = uiText(R.string.loc_main_activity_2801f5fb, "订单提醒"),
                    status = if (access.reminderChannelEnabled) uiText(R.string.loc_alert_access_dialog_d78cde07, "已开启") else uiText(R.string.loc_alert_access_dialog_f628761b, "已关闭"),
                    description = if (access.reminderChannelEnabled) uiText(R.string.loc_alert_access_dialog_d58c809a, "截止日期与结束时间的提醒使用此通知选项。")
                        else uiText(R.string.loc_alert_access_dialog_c46a0d16, "系统中单独关闭了订单提醒，需要重新开启。"),
                    available = access.reminderChannelEnabled,
                    action = uiText(R.string.loc_main_activity_fda1d6ff, "开启订单提醒").takeUnless { access.reminderChannelEnabled },
                    onAction = onEnableNotifications,
                )
                AccessSetting(
                    title = uiText(R.string.loc_alert_access_dialog_3814d8fc, "准时提醒"),
                    status = if (access.exactAlarmsAllowed) uiText(R.string.loc_alert_access_dialog_3dec7f67, "已允许") else uiText(R.string.loc_alert_access_dialog_3cbefc6e, "未允许"),
                    description = if (access.exactAlarmsAllowed) uiText(R.string.loc_alert_access_dialog_16e70cb0, "系统已允许按设定时刻安排提醒。")
                        else uiText(R.string.loc_alert_access_dialog_82027846, "未允许时，系统可能延迟发送通知。点击下方按钮，前往系统“闹钟和提醒”设置。"),
                    available = access.exactAlarmsAllowed,
                    action = uiText(R.string.loc_main_activity_f0e5d750, "允许准时提醒").takeUnless { access.exactAlarmsAllowed },
                    onAction = onEnableExact,
                )
                HorizontalDivider(color = Line)
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(uiText(R.string.loc_alert_access_dialog_a03dd9db, "下一次提醒"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    val next = nextAlert
                    if (!checkedSchedule) Text(uiText(R.string.loc_alert_access_dialog_ddf9a6cd, "正在检查提醒时间…"), color = Muted, fontSize = 12.sp)
                    else if (next == null) {
                        Text(uiText(R.string.loc_alert_access_dialog_793efc98, "暂无待发送的提醒"), fontSize = 13.sp)
                        Text(uiText(R.string.loc_alert_access_dialog_0b3221a8, "仅对未完成且已设置提醒的订单发送通知，需要截止日期或结束时间。已错过的提醒时刻不会补发。"), color = Muted, fontSize = 12.sp)
                    } else {
                        Text(next.title, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val date = Instant.ofEpochMilli(next.triggerAtEpochMillis).atZone(ZoneId.systemDefault())
                            .format(DateTimeFormatter.ofPattern(uiText(R.string.loc_alert_access_dialog_01f7fe78, "yyyy年M月d日 HH:mm")))
                        Text("$date · ${alertOffsetLabel(next.minutesBefore)}", color = Brand, fontSize = 12.sp)
                        if (!access.notificationsAllowed) Text(uiText(R.string.loc_alert_access_dialog_60da9922, "开启系统通知与订单提醒后，才能发送这条提醒。"), color = Muted, fontSize = 12.sp)
                    }
                }
                Text(uiText(R.string.loc_alert_access_dialog_fddba7ed, "新订单默认提前 30 分钟提醒。截止日期未指定时刻时，默认以当天 23:59 为基准，提前 30 分钟就是 23:29。"),
                    color = Muted, fontSize = 12.sp)
                Text(uiText(R.string.loc_alert_access_dialog_cb2ee646, "自动提醒优先使用结束时间，未设置结束时间时使用截止日期。旧订单保留原有提醒设置。"), color = Muted, fontSize = 12.sp)
                OutlinedButton(onClick = {
                    testMessage = AlertAccess.sendTestNotification(context).fold(
                        onSuccess = { uiText(R.string.loc_alert_access_dialog_2c4e1909, "已发送测试通知，请下拉通知栏查看。") },
                        onFailure = { uiText(R.string.loc_alert_access_dialog_d7828cea, "测试通知未发送，请检查系统通知与订单提醒后重试。") },
                    )
                    localRefresh++
                }, enabled = access.notificationsAllowed, modifier = Modifier.fillMaxWidth()) {
                    Text(uiText(R.string.loc_alert_access_dialog_d171944c, "发送测试通知"))
                }
                testMessage?.let { Text(it, color = Brand, fontSize = 12.sp) }
                Text(if (access.notificationsAllowed) uiText(R.string.loc_alert_access_dialog_6e3d73eb, "可用测试通知检查声音和横幅。静音或勿扰模式可能影响测试结果。")
                    else uiText(R.string.loc_alert_access_dialog_94af8634, "开启系统通知与订单提醒后，可以发送测试通知。"), color = Muted, fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.loc_alert_access_dialog_33246f6a, "完成")) } },
    )
}

@Composable
private fun AccessSetting(title: String, status: String, description: String, available: Boolean,
    action: String?, onAction: () -> Unit) {
    Surface(color = SurfaceGray, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("$title · $status", color = if (available) Ink else Brand, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(description, color = Muted, fontSize = 12.sp)
            if (action != null) TextButton(onClick = onAction) { Text(action) }
        }
    }
}
