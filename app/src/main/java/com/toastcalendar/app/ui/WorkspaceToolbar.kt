package com.toastcalendar.app.ui

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.AppLanguage
import com.toastcalendar.app.localization.uiText
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.toastcalendar.app.data.AppStartPage
import com.toastcalendar.app.data.ToastSpace

/** The enclosing screen handles system bars, including the status-bar inset. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ToastTopBar(
    title: @Composable () -> Unit,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val privateSpace = LocalPrivateSpace.current
    val foreground = if (privateSpace) Color.White else Ink
    TopAppBar(
        title = title,
        navigationIcon = {
            if (onBack != null) IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, uiText(R.string.loc_data_transfer_dialog_11d02415, "返回"))
            }
        },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = if (privateSpace) PrivateHeader else MaterialTheme.colorScheme.surface,
            navigationIconContentColor = foreground,
            titleContentColor = foreground,
            actionIconContentColor = foreground,
        ),
        windowInsets = WindowInsets(0, 0, 0, 0),
    )
}

@Composable
private fun WorkspaceTitle(title: String, privateSpace: Boolean, showToast: Boolean = false) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showToast && !privateSpace && (LocalToastPalette.current.toasted || LocalToastPalette.current.arcade)) {
                ToastMark(Modifier.size(if (LocalToastPalette.current.arcade) 34.dp else 28.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(title, modifier = Modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = FontWeight.SemiBold)
        }
        if (privateSpace) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val tint = Color(0xFFE3D7FF)
            Icon(Icons.Rounded.Lock, null, Modifier.size(12.dp), tint = tint)
            Text(uiText(R.string.loc_toast_space_da5e33b4, "私密空间"), color = tint, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
    }
}

internal enum class WorkspaceMenu { VIEW, MORE }

@Composable
internal fun WorkspaceToolbar(
    space: ToastSpace,
    board: Boolean,
    structure: Boolean,
    showFurnace: Boolean,
    menu: WorkspaceMenu?,
    onMenu: (WorkspaceMenu?) -> Unit,
    onStructure: (Boolean) -> Unit,
    onFurnaceVisibility: () -> Unit,
    switchSpaceEnabled: Boolean,
    onSwitchSpace: (() -> Unit)?,
    onSettings: () -> Unit,
    onHelp: () -> Unit,
    onGuide: () -> Unit,
) {
    ToastTopBar(title = { WorkspaceTitle(if (board) uiText(R.string.loc_app_start_page_9dc1a19f, "看板") else uiText(R.string.loc_app_start_page_2ecbc116, "日历"), space.isPrivate, showToast = true) }) {
        if (board) {
            Box {
                IconButton(onClick = { onMenu(WorkspaceMenu.VIEW) },
                    modifier = Modifier.semantics { stateDescription = if (structure) uiText(R.string.loc_workspace_toolbar_a6bb6bf9, "结构视图") else uiText(R.string.loc_workspace_toolbar_76b6a13d, "看板视图") }) {
                    Icon(if (structure) Icons.Rounded.AccountTree else Icons.Rounded.Dashboard, uiText(R.string.loc_workspace_toolbar_4aaf51f7, "切换视图"))
                }
                DropdownMenu(expanded = menu == WorkspaceMenu.VIEW, onDismissRequest = { onMenu(null) }) {
                    listOf(false, true).forEach { useStructure ->
                        val selected = useStructure == structure
                        DropdownMenuItem(
                            text = { Text(if (useStructure) uiText(R.string.loc_workspace_toolbar_a6bb6bf9, "结构视图") else uiText(R.string.loc_workspace_toolbar_76b6a13d, "看板视图")) },
                            onClick = { onMenu(null); onStructure(useStructure) },
                            leadingIcon = { Icon(if (useStructure) Icons.Rounded.AccountTree else Icons.Rounded.Dashboard, null) },
                            trailingIcon = { if (selected) Icon(Icons.Rounded.Check, uiText(R.string.loc_workspace_toolbar_3949f4b2, "当前视图"), tint = Brand) },
                        )
                    }
                }
            }
        } else {
            IconToggleButton(checked = showFurnace, onCheckedChange = { onFurnaceVisibility() },
                colors = IconButtonDefaults.iconToggleButtonColors(
                    contentColor = if (space.isPrivate) Color.White else Ink,
                    checkedContainerColor = if (space.isPrivate) Color(0xFF493775) else BrandSoft,
                    checkedContentColor = if (space.isPrivate) Color(0xFFE3D7FF) else Brand,
                ),
                modifier = Modifier.semantics { stateDescription = if (showFurnace) uiText(R.string.loc_workspace_toolbar_6bf018da, "已显示") else uiText(R.string.loc_workspace_toolbar_5fce4fb2, "已隐藏") }) {
                Icon(Icons.Rounded.LocalFireDepartment, uiText(R.string.loc_workspace_toolbar_22c812ef, "日历炉温"))
            }
        }
        Box {
            IconButton(onClick = { onMenu(WorkspaceMenu.MORE) }) { Icon(Icons.Rounded.MoreVert, uiText(R.string.loc_task_editor_dfd99945, "更多选项")) }
            DropdownMenu(expanded = menu == WorkspaceMenu.MORE, onDismissRequest = { onMenu(null) }) {
                if (onSwitchSpace != null) DropdownMenuItem(
                    text = { Text(uiText(R.string.loc_space_controls_49a7dff4, "切换空间")) },
                    leadingIcon = { Icon(if (space.isPrivate) Icons.Rounded.Lock else Icons.Rounded.Layers, null) },
                    enabled = switchSpaceEnabled,
                    onClick = { onMenu(null); onSwitchSpace() },
                )
                DropdownMenuItem(text = { Text(uiText(R.string.loc_task_editor_7debf9cb, "设置")) }, leadingIcon = { Icon(Icons.Rounded.Settings, null) },
                    onClick = { onMenu(null); onSettings() })
                DropdownMenuItem(text = { Text(stringResource(R.string.welcome_guide)) }, leadingIcon = { Icon(Icons.Rounded.School, null) },
                    onClick = { onMenu(null); onGuide() })
                DropdownMenuItem(text = { Text(uiText(R.string.loc_workspace_toolbar_15683f6c, "使用说明")) }, leadingIcon = { Icon(Icons.Rounded.Info, null) },
                    onClick = { onMenu(null); onHelp() })
            }
        }
    }
}

@Composable
internal fun WorkspaceSettingsScreen(
    space: ToastSpace,
    notificationFeatures: Boolean,
    canReadOrders: Boolean,
    busy: Boolean,
    startPage: AppStartPage,
    highlightTopThree: Boolean,
    onHighlightTopThree: (Boolean) -> Unit,
    onStartPage: (AppStartPage) -> Unit,
    onBack: () -> Unit,
    onFurnace: () -> Unit,
    onAi: () -> Unit,
    onAlertAccess: () -> Unit,
    onDailyReview: () -> Unit,
    onFeedback: () -> Unit,
    onTransfer: () -> Unit,
    onGuide: () -> Unit,
    onAbout: () -> Unit,
) {
    var startPagePickerOpen by rememberSaveable { mutableStateOf(false) }
    var languagePickerOpen by rememberSaveable { mutableStateOf(false) }
    var themePickerOpen by rememberSaveable { mutableStateOf(false) }
    val themeMode = LocalThemeMode.current
    val setThemeMode = LocalSetThemeMode.current
    val context = LocalContext.current
    val language = AppLanguage.selection(context)
    val systemLabel = stringResource(R.string.system_language)
    Column(Modifier.fillMaxSize().background(SurfaceGray)) {
        ToastTopBar(title = { WorkspaceTitle(uiText(R.string.loc_task_editor_7debf9cb, "设置"), space.isPrivate) }, onBack = onBack)
        HorizontalDivider(color = Line, thickness = .5.dp)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)) {
            SettingsGroup(uiText(R.string.loc_workspace_toolbar_1a0fdce8, "通用")) {
                SettingsEntry(uiText(R.string.loc_workspace_toolbar_27a383b6, "默认起始页"), Icons.Rounded.Home, true, { startPagePickerOpen = true }, value = startPage.label)
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Line)
                SettingsEntry(stringResource(R.string.app_language), Icons.Rounded.Language, !busy,
                    { languagePickerOpen = true }, value = AppLanguage.choices[language] ?: systemLabel)
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Line)
                SettingsEntry(stringResource(R.string.appearance), Icons.Rounded.Palette, true,
                    { themePickerOpen = true }, value = stringResource(themeMode.label))
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Line)
                Row(Modifier.fillMaxWidth().toggleable(value = highlightTopThree, role = Role.Switch, onValueChange = onHighlightTopThree)
                    .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Icon(Icons.Rounded.StarOutline, null, Modifier.size(20.dp), tint = Muted)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(uiText(R.string.loc_workspace_toolbar_db32dc37, "Top 3 高亮"), style = MaterialTheme.typography.bodyLarge, color = Ink)
                        Text(uiText(R.string.loc_workspace_toolbar_b0a42aef, "按当前看板筛选与顺序，高亮前三个未完成主订单和每组前三个未完成子订单，并标在日历上。"), style = MaterialTheme.typography.bodySmall, color = Muted)
                    }
                    Switch(checked = highlightTopThree, onCheckedChange = null)
                }
            }
            SettingsGroup(uiText(R.string.loc_workspace_toolbar_1e9a1b0a, "订单与日历")) {
                SettingsEntry(uiText(R.string.loc_workspace_toolbar_3268de56, "炉温模板"), Icons.Rounded.LocalFireDepartment, canReadOrders, onFurnace)
                SettingsEntry(uiText(R.string.loc_ai_order_sheets_645c2fb9, "AI 连接"), Icons.Rounded.AutoAwesome, !busy, onAi)
            }
            SettingsGroup(if (notificationFeatures) uiText(R.string.loc_workspace_toolbar_7546e13c, "提醒与反馈") else uiText(R.string.loc_workspace_toolbar_42a36e94, "反馈")) {
                if (notificationFeatures) {
                    SettingsEntry(uiText(R.string.loc_alert_access_dialog_c7d861db, "提醒与通知"), Icons.Rounded.NotificationsActive, canReadOrders, onAlertAccess)
                    SettingsEntry(uiText(R.string.loc_main_activity_6bea36fc, "每日回顾"), Icons.Rounded.Today, !busy, onDailyReview)
                }
                SettingsEntry(uiText(R.string.loc_completion_feedback_dialog_ac5f06c9, "完成反馈"), Icons.Rounded.CheckCircle, !busy, onFeedback)
            }
            SettingsGroup(uiText(R.string.loc_workspace_toolbar_54b8a90b, "数据")) {
                SettingsEntry(uiText(R.string.loc_workspace_toolbar_408b2790, "导出与导入"), Icons.Rounded.ImportExport, canReadOrders, onTransfer)
            }
            SettingsGroup(stringResource(R.string.help_and_about)) {
                SettingsEntry(stringResource(R.string.welcome_guide), Icons.Rounded.School, true, onGuide)
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Line)
                SettingsEntry(stringResource(R.string.about_app), Icons.Rounded.Info, true, onAbout)
            }
        }
    }
    if (themePickerOpen) ThemePicker(themeMode, setThemeMode, onDismiss = { themePickerOpen = false })
    if (languagePickerOpen) AlertDialog(
        onDismissRequest = { languagePickerOpen = false },
        title = { Text(stringResource(R.string.app_language)) },
        text = {
            Column(Modifier.selectableGroup()) {
                (listOf(AppLanguage.SYSTEM to systemLabel) + AppLanguage.choices.toList()).forEach { (tag, label) ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = language == tag, role = Role.RadioButton,
                            onClick = {
                                languagePickerOpen = false
                                AppLanguage.select(context, tag)
                            }).heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label, Modifier.weight(1f))
                        RadioButton(selected = language == tag, onClick = null)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { languagePickerOpen = false }) { Text(stringResource(R.string.language_close)) } },
    )
    if (startPagePickerOpen) AlertDialog(
        onDismissRequest = { startPagePickerOpen = false },
        title = { Text(uiText(R.string.loc_workspace_toolbar_27a383b6, "默认起始页")) },
        text = {
            Column {
                Text(uiText(R.string.loc_workspace_toolbar_451e98f4, "下次启动时生效，普通空间与私密空间共用。"), style = MaterialTheme.typography.bodyMedium, color = Muted)
                Column(Modifier.fillMaxWidth().selectableGroup().padding(top = 12.dp)) {
                    AppStartPage.entries.forEach { page ->
                        Row(Modifier.fillMaxWidth()
                            .selectable(selected = page == startPage, role = Role.RadioButton, onClick = {
                                onStartPage(page)
                                startPagePickerOpen = false
                            }).heightIn(min = 56.dp).padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(if (page == AppStartPage.BOARD) Icons.Rounded.Dashboard else Icons.Rounded.CalendarMonth,
                                null, tint = if (page == startPage) Brand else Muted)
                            Text(page.label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = Ink)
                            RadioButton(selected = page == startPage, onClick = null)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { startPagePickerOpen = false }) { Text(uiText(R.string.loc_main_activity_6c14bd7f, "关闭")) } },
    )
}

@Composable
private fun ThemePicker(
    selected: ToastThemeMode,
    onSelect: (ToastThemeMode) -> Unit,
    onDismiss: () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val privateSpace = LocalPrivateSpace.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.appearance)) },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ToastThemeMode.entries.forEach { mode ->
                    val active = mode == selected
                    val preview = toastPaletteFor(mode, systemDark, privateSpace)
                    Row(
                        Modifier.fillMaxWidth().background(if (active) BrandSoft else Color.Transparent, RoundedCornerShape(12.dp))
                            .selectable(selected = active, role = Role.RadioButton, onClick = {
                                onSelect(mode)
                                onDismiss()
                            }).heightIn(min = 58.dp).padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ThemeSwatch(preview)
                        Text(stringResource(mode.label), Modifier.weight(1f), color = Ink)
                        RadioButton(selected = active, onClick = null)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.language_close)) } },
    )
}

@Composable
private fun ThemeSwatch(palette: ToastPalette) {
    val shape = if (palette.arcade) CutCornerShape(6.dp) else RoundedCornerShape(7.dp)
    Column(
        Modifier.size(52.dp, 36.dp).background(palette.background, shape)
            .border(1.dp, palette.outline, shape).padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(15.dp, 4.dp).background(palette.brand, RoundedCornerShape(2.dp)))
        Column(
            Modifier.fillMaxWidth().weight(1f).background(palette.soft, RoundedCornerShape(3.dp))
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Box(Modifier.fillMaxWidth(.65f).height(2.dp).background(palette.ink, RoundedCornerShape(1.dp)))
        }
    }
}

@Composable
private fun SettingsGroup(title: String, entries: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = Brand, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 12.dp).semantics { heading() })
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxWidth().padding(vertical = 3.dp), content = entries)
        }
    }
}

@Composable
private fun SettingsEntry(title: String, icon: ImageVector, enabled: Boolean, onClick: () -> Unit, value: String? = null) {
    val textColor = if (enabled) Ink else Muted
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(icon, null, Modifier.size(20.dp), tint = Muted)
        Text(title, color = textColor, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (value != null) Text(value, color = Muted, style = MaterialTheme.typography.bodyMedium)
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(21.dp), tint = Muted)
    }
}
