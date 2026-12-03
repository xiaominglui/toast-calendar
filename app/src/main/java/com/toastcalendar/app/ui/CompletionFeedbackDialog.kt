package com.toastcalendar.app.ui

import com.toastcalendar.app.localization.uiText

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.toastcalendar.app.R

@Composable
internal fun CompletionFeedbackDialog(
    soundEnabled: Boolean,
    animationEnabled: Boolean,
    onSoundChange: (Boolean) -> Unit,
    onAnimationChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(uiText(R.string.loc_completion_feedback_dialog_ac5f06c9, "完成反馈")) },
        text = {
            Column {
                FeedbackSwitch(uiText(R.string.loc_completion_feedback_dialog_680e365a, "完成音效"), uiText(R.string.loc_completion_feedback_dialog_a60dca24, "完成订单时播放短音效"), soundEnabled, onSoundChange)
                FeedbackSwitch(uiText(R.string.loc_completion_feedback_dialog_b000e290, "庆祝动画"), stringResource(R.string.feedback_toast_description), animationEnabled, onAnimationChange)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.loc_main_activity_6c14bd7f, "关闭")) } },
    )
}

@Composable
private fun FeedbackSwitch(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = Ink)
            Text(description, color = Muted, fontSize = 12.sp)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
