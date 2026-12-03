package com.toastcalendar.app.ui

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.toastcalendar.app.data.SpaceTransferSelection
import com.toastcalendar.app.data.ToastSpace

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SpaceChooser(current: ToastSpace, onDismiss: () -> Unit, onChoose: (ToastSpace) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(uiText(R.string.loc_space_controls_49a7dff4, "切换空间"), fontSize = 21.sp, fontWeight = FontWeight.Bold)
            ToastSpace.entries.forEach { space ->
                Surface(onClick = { if (space == current) onDismiss() else onChoose(space) },
                    shape = RoundedCornerShape(16.dp), color = if (space == current) BrandSoft else SurfaceGray) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(color = if (space.isPrivate) PrivateAccent else BrandSoft, shape = CircleShape) {
                            Icon(if (space.isPrivate) Icons.Rounded.Lock else Icons.Rounded.CalendarMonth, null,
                                Modifier.padding(10.dp).size(20.dp), tint = if (space.isPrivate) Color.White else Brand)
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(space.label, fontWeight = FontWeight.SemiBold)
                            Text(if (space.isPrivate) uiText(R.string.loc_space_controls_1b45fd1f, "验证身份后进入，数据独立加密存储") else uiText(R.string.loc_space_controls_9492dcdc, "日常订单与日历"), color = Muted, fontSize = 12.sp)
                        }
                        if (space == current) Icon(Icons.Rounded.Check, uiText(R.string.loc_space_controls_db2ada91, "当前空间"), tint = Brand)
                        else Icon(Icons.Rounded.ChevronRight, null, tint = Muted)
                    }
                }
            }
        }
    }
}

@Composable
internal fun PrivateLockScreen(onUnlock: () -> Unit, onExit: () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = Color(0xFF221845), contentColor = Color.White) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(24.dp)) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Surface(color = Color(0xFF3E2C6C), shape = RoundedCornerShape(24.dp)) {
                    Icon(Icons.Rounded.Lock, null, Modifier.padding(20.dp).size(34.dp), tint = Color(0xFFE3D7FF))
                }
                Text(uiText(R.string.loc_space_controls_39aecf20, "私密空间已锁定"), fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Text(uiText(R.string.loc_space_controls_cac7bc9b, "验证身份后继续"), fontSize = 14.sp, color = Color(0xFFDCD1F3))
                Button(onClick = onUnlock, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE3D7FF), contentColor = Color(0xFF301D5B))) {
                    Text(uiText(R.string.loc_space_controls_83b8e42a, "解锁私密空间"))
                }
            }
            TextButton(onClick = onExit, modifier = Modifier.align(Alignment.BottomCenter),
                colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFFDCD1F3))) {
                Text(uiText(R.string.loc_space_controls_d0e12afc, "返回普通空间"))
            }
        }
    }
}

@Composable
internal fun OrderSpaceTransferDialog(
    source: ToastSpace, selection: SpaceTransferSelection, onDismiss: () -> Unit, onTransfer: (Boolean) -> Unit,
) {
    var move by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.SwapHoriz, null, tint = Brand) },
        title = { Text(uiText(R.string.loc_space_controls_54a8ebd8, "移至或复制到%1\$s", source.other.label)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(selection.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (selection.records.size > 1 || selection.records.any { it.repeatRule != null }) {
                    Text(uiText(R.string.loc_space_controls_7b896017, "包含关联的子订单和重复记录，共 %1\$s 条记录。", selection.records.size), fontSize = 13.sp)
                }
                if (selection.detached) Text(uiText(R.string.loc_space_controls_4d627740, "目标空间中的订单会解除与本次范围外父订单的关联。"), fontSize = 13.sp)
                SpaceTransferChoice(uiText(R.string.loc_space_controls_4edd1d00, "复制"), uiText(R.string.loc_space_controls_efdfa6b2, "在目标空间创建副本"), selected = !move, onClick = { move = false })
                SpaceTransferChoice(uiText(R.string.loc_space_controls_591f3aa5, "移动"), uiText(R.string.loc_space_controls_3f77411e, "转入目标空间并从当前空间移除"), selected = move, onClick = { move = true })
                if (source.isPrivate) Text(uiText(R.string.loc_space_controls_5c61f79d, "转到普通空间后，可在普通搜索、备份和订单通知中看到。"), color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            }
        },
        confirmButton = { Button(onClick = { onTransfer(move) }) { Text(if (move) uiText(R.string.loc_space_controls_32847d3e, "确认移动") else uiText(R.string.loc_space_controls_25654ca8, "确认复制")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.loc_main_activity_4d0b4688, "取消")) } },
    )
}

@Composable
private fun SpaceTransferChoice(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Surface(shape = RoundedCornerShape(13.dp), color = if (selected) BrandSoft else SurfaceGray) {
        Row(Modifier.fillMaxWidth().selectable(selected, onClick = onClick, role = Role.RadioButton).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RadioButton(selected, onClick = null)
            Column {
                Text(title, color = Ink, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = Muted, fontSize = 12.sp)
            }
        }
    }
}
