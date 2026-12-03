package com.toastcalendar.app.ui

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun OrderDeleteDialog(
    title: String,
    orderName: String?,
    message: String,
    deleteLabel: String,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    limitedAction: Pair<String, () -> Unit>? = null,
) {
    val colors = MaterialTheme.colorScheme
    val actionShape = RoundedCornerShape(14.dp)
    val outline = BorderStroke(1.dp, colors.outline)

    val deleteAction: @Composable (Modifier) -> Unit = { modifier ->
        Button(onClick = onDelete, modifier = modifier.heightIn(min = 48.dp), shape = actionShape,
            colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.DeleteOutline, null, Modifier.size(18.dp))
                Text(deleteLabel, textAlign = TextAlign.Center)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        icon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = colors.error) },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (orderName != null) {
                    Text(orderName, style = MaterialTheme.typography.titleSmall, color = colors.onSurface,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text(message, color = colors.onSurfaceVariant)
            }
        },
        confirmButton = {
            if (limitedAction == null) {
                deleteAction(Modifier)
            } else {
                val (label, onLimitedDelete) = limitedAction
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onLimitedDelete, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = actionShape, border = outline, colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onSurface)) {
                        Text(label, textAlign = TextAlign.Center)
                    }
                    deleteAction(Modifier.fillMaxWidth())
                    TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        colors = ButtonDefaults.textButtonColors(contentColor = colors.onSurfaceVariant)) {
                        Text(uiText(R.string.loc_main_activity_4d0b4688, "取消"))
                    }
                }
            }
        },
        dismissButton = if (limitedAction != null) null else {
            {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp),
                    shape = actionShape, border = outline, colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onSurface)) {
                    Text(uiText(R.string.loc_main_activity_4d0b4688, "取消"))
                }
            }
        },
    )
}
