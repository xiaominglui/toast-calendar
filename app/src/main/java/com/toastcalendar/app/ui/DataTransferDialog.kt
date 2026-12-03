package com.toastcalendar.app.ui

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import android.content.ContentResolver
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import com.toastcalendar.app.data.*
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Operations and large previews survive rotation without putting file contents in saved state. */
internal class DataTransferViewModel(private val repository: ToastRepository) : ViewModel() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val operations = Mutex()
    private var pending = 0
    private var recoveryChecked = false
    var working by mutableStateOf(false); private set
    var progress by mutableStateOf(""); private set
    var preview by mutableStateOf<BackupPreview?>(null); private set
    var hasRecovery by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var message by mutableStateOf<String?>(null); private set
    var imported by mutableStateOf<BackupImportPlan?>(null)

    fun refreshRecovery() {
        if (recoveryChecked) return
        recoveryChecked = true
        work(uiText(R.string.loc_data_transfer_dialog_8a76c882, "正在检查本机备份"), clearMessages = false) { hasRecovery = repository.recoveryBackup().getOrThrow() != null }
    }
    fun export(resolver: ContentResolver, uri: Uri, password: CharArray? = null) = work(uiText(R.string.loc_data_transfer_dialog_495c1f71, "正在导出备份"), cleanup = { password?.fill(Char.MIN_VALUE) }) {
        val snapshot = repository.backupSnapshot().getOrThrow()
        withContext(Dispatchers.IO) {
            val output = { resolver.openOutputStream(uri, "wt") }
            val input = { resolver.openInputStream(uri) }
            if (repository.space.isPrivate) PrivateBackup.export(snapshot, checkNotNull(password), output, input)
            else BackupFiles.export(snapshot, output, input)
        }
        message = uiText(R.string.loc_data_transfer_dialog_76969cb4, "备份已导出。将文件传到新设备后，在吐司日历中导入。")
    }
    fun open(resolver: ContentResolver, uri: Uri, password: CharArray? = null) = work(uiText(R.string.loc_data_transfer_dialog_18d8f733, "正在校验备份"), cleanup = { password?.fill(Char.MIN_VALUE) }) {
        val snapshot = withContext(Dispatchers.IO) {
            val input = resolver.openInputStream(uri) ?: error(uiText(R.string.loc_data_transfer_dialog_e821aef1, "无法读取所选文件"))
            input.use {
                if (repository.space.isPrivate) PrivateBackup.read(it, checkNotNull(password))
                else BackupFiles.read(it)
            }
        }
        preview = repository.previewBackup(snapshot, BackupImportMode.MERGE).getOrThrow()
    }
    fun recover() = work(uiText(R.string.loc_data_transfer_dialog_652b6f10, "正在读取导入前备份")) {
        val snapshot = repository.recoveryBackup().getOrThrow() ?: error(uiText(R.string.loc_data_transfer_dialog_147b9f34, "没有可恢复的导入前备份"))
        preview = repository.previewBackup(snapshot, BackupImportMode.REPLACE).getOrThrow()
    }
    fun choose(mode: BackupImportMode) {
        val incoming = preview?.incoming ?: return
        work(uiText(R.string.loc_data_transfer_dialog_aaf1a8ea, "更新导入预览")) { preview = repository.previewBackup(incoming, mode).getOrThrow() }
    }
    fun confirm() {
        val selected = preview ?: return
        work(uiText(R.string.loc_data_transfer_dialog_ea4f4958, "正在保存导入前备份并导入")) {
            val result = repository.importBackup(selected).getOrThrow()
            preview = null; hasRecovery = true; imported = result
            message = if (result.mode == BackupImportMode.REPLACE) uiText(R.string.loc_data_transfer_dialog_9404b471, "已用备份替换当前数据。可在此页恢复导入前的数据。")
                else uiText(R.string.loc_data_transfer_dialog_01b61a71, "已新增 %1\$s 条订单记录、%2\$s 个炉温时段。", result.addedTasks, result.addedFurnace)
        }
    }
    fun back() { if (!working) { preview = null; error = null; message = null } }
    fun fail(message: String) { error = message }
    private fun work(label: String, clearMessages: Boolean = true, cleanup: () -> Unit = {}, action: suspend () -> Unit) {
        // A restored document-picker result must not be dropped while the initial recovery check runs.
        pending++; working = true
        scope.launch {
            try {
                operations.withLock {
                    progress = label
                    if (clearMessages) { error = null; message = null }
                    try { action() }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (failure: Exception) { error = failure.message ?: uiText(R.string.loc_data_transfer_dialog_48d46898, "操作未完成，请检查文件与可用存储空间后重试。") }
                }
            } finally { cleanup(); pending--; working = pending > 0 }
        }
    }
    fun dispose() { scope.cancel(); preview = null; imported = null }
    override fun onCleared() { dispose() }
}

@Composable
internal fun DataTransferDialog(
    repository: ToastRepository,
    onDismiss: () -> Unit,
    onImported: (BackupImportPlan) -> Unit,
    onExternalHandoff: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val isPrivate = repository.space.isPrivate
    val owner = context as ViewModelStoreOwner
    val model = remember(owner, repository) {
        if (isPrivate) DataTransferViewModel(repository)
        else ViewModelProvider(owner, object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return DataTransferViewModel(repository) as T
            }
        })["data-transfer-${System.identityHashCode(repository)}", DataTransferViewModel::class.java]
    }
    var askExportPassword by remember { mutableStateOf(false) }
    var importUri by remember { mutableStateOf<Uri?>(null) }
    var exportPassword by remember { mutableStateOf<CharArray?>(null) }
    DisposableEffect(model) {
        onDispose {
            exportPassword?.fill(Char.MIN_VALUE)
            if (isPrivate) model.dispose()
        }
    }
    val export = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(if (isPrivate) "application/octet-stream" else "application/json"),
    ) { uri ->
        onExternalHandoff(false)
        val password = exportPassword
        exportPassword = null
        if (uri != null && (!isPrivate || password != null)) model.export(context.contentResolver, uri, password)
        else password?.fill(Char.MIN_VALUE)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        onExternalHandoff(false)
        if (uri != null) {
            if (isPrivate) importUri = uri
            else model.open(context.contentResolver, uri)
        }
    }
    fun launchExport() {
        val extension = if (isPrivate) "toastprivate" else "json"
        val name = uiText(R.string.loc_data_transfer_dialog_904dd0fd, "吐司日历备份-%1\$s.%2\$s", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")), extension)
        onExternalHandoff(true)
        runCatching { export.launch(name) }.onFailure {
            onExternalHandoff(false)
            exportPassword?.fill(Char.MIN_VALUE)
            exportPassword = null
            model.fail(uiText(R.string.loc_data_transfer_dialog_c7aa1090, "无法打开系统文件选择器，请稍后重试。"))
        }
    }
    LaunchedEffect(model) { model.refreshRecovery() }
    val imported = model.imported
    LaunchedEffect(imported) { if (imported != null) { model.imported = null; onImported(imported) } }
    val preview = model.preview
    val changes = preview?.let { it.plan.tasks != it.current.tasks || it.plan.furnace != it.current.furnace || it.plan.showFurnace != it.current.showFurnace } == true
    fun close() { if (!model.working) { model.back(); onDismiss() } }
    val picked = importUri
    if (askExportPassword || picked != null) {
        BackupPasswordDialog(exporting = askExportPassword, onDismiss = { askExportPassword = false; importUri = null }) { password ->
            if (askExportPassword) {
                askExportPassword = false
                exportPassword = password
                launchExport()
            } else if (picked != null) {
                importUri = null
                model.open(context.contentResolver, picked, password)
            } else password.fill(Char.MIN_VALUE)
        }
    }
    AlertDialog(onDismissRequest = { if (preview != null) model.back() else close() },
        title = { Text(if (preview != null) uiText(R.string.loc_data_transfer_dialog_de6433b7, "确认导入") else if (isPrivate) uiText(R.string.loc_data_transfer_dialog_e6183fd6, "私密备份") else uiText(R.string.loc_data_transfer_dialog_489ae1a1, "数据迁移")) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (preview == null) {
                    Text(if (isPrivate) uiText(R.string.loc_data_transfer_dialog_0eb38923, "在新设备的私密空间用同一备份密码导入。")
                        else uiText(R.string.loc_data_transfer_dialog_a173a3b6, "导出完整备份，在新设备选择同一文件导入。"), fontSize = 14.sp)
                    Text(uiText(R.string.loc_data_transfer_dialog_9219f809, "包含全部订单、父子关系、完成状态、重复记录、提醒与炉温设置。"), color = Muted, fontSize = 12.sp)
                    OutlinedButton(onClick = {
                        if (isPrivate) askExportPassword = true else launchExport()
                    }, enabled = !model.working, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.FileUpload, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(uiText(R.string.loc_data_transfer_dialog_d11b6684, "导出备份"))
                    }
                    Button(onClick = {
                        onExternalHandoff(true)
                        runCatching { open.launch(arrayOf("*/*")) }.onFailure {
                            onExternalHandoff(false)
                            model.fail(uiText(R.string.loc_data_transfer_dialog_c7aa1090, "无法打开系统文件选择器，请稍后重试。"))
                        }
                    }, enabled = !model.working, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.FileDownload, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(uiText(R.string.loc_data_transfer_dialog_a26f1abe, "导入备份"))
                    }
                    if (model.hasRecovery) TextButton(onClick = { model.recover() }, enabled = !model.working,
                        modifier = Modifier.fillMaxWidth()) { Text(uiText(R.string.loc_data_transfer_dialog_5df0d6ee, "恢复上次导入前的数据")) }
                    Text(uiText(R.string.loc_data_transfer_dialog_89ddd704, "文件保存到你选择的位置，不会自动上传。新设备需重新允许通知。"), color = Muted, fontSize = 12.sp)
                } else {
                    val snapshot = preview.incoming
                    val plan = preview.plan
                    val date = Instant.ofEpochMilli(snapshot.exportedAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm"))
                    Text(uiText(R.string.loc_data_transfer_dialog_1bfb3434, "%1\$s 条订单记录 · %2\$s 个炉温时段", snapshot.tasks.size, snapshot.furnace.size), fontWeight = FontWeight.SemiBold)
                    Text(uiText(R.string.loc_data_transfer_dialog_fe5ea69d, "导出于 %1\$s\n包含重复系列及已保存的单次记录。", date), color = Muted, fontSize = 12.sp)
                    TransferMode(uiText(R.string.loc_data_transfer_dialog_1b04e5f5, "合并备份"), uiText(R.string.loc_data_transfer_dialog_173f14da, "保留当前数据，只添加备份中的新记录。已有订单关联的记录和冲突的炉温时段会跳过。"), plan.mode == BackupImportMode.MERGE,
                        !model.working) { model.choose(BackupImportMode.MERGE) }
                    TransferMode(uiText(R.string.loc_data_transfer_dialog_3ec40e24, "替换当前数据"), uiText(R.string.loc_data_transfer_dialog_30ef7204, "用备份中的订单和炉温设置替换当前空间的数据。"), plan.mode == BackupImportMode.REPLACE,
                        !model.working) { model.choose(BackupImportMode.REPLACE) }
                    HorizontalDivider(color = Line)
                    if (plan.mode == BackupImportMode.MERGE) {
                        Text(uiText(R.string.loc_data_transfer_dialog_0f585c16, "新增 %1\$s 条订单记录，跳过 %2\$s 条已有或关联记录。\n新增 %3\$s 个炉温时段，跳过 %4\$s 个冲突时段。", plan.addedTasks, plan.skippedTasks, plan.addedFurnace, plan.skippedFurnace), fontSize = 13.sp)
                    } else {
                        Text(uiText(R.string.loc_data_transfer_dialog_e83e46c0, "将替换当前空间中的 %1\$s 条订单记录与 %2\$s 个炉温时段。", preview.current.tasks.size, preview.current.furnace.size), color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                    }
                    Text(if (changes) uiText(R.string.loc_data_transfer_dialog_76f0b389, "导入前会自动保存一份本机备份，可在此页面恢复。") else uiText(R.string.loc_data_transfer_dialog_bc678c7d, "与当前数据没有新增变更，无需重复导入。"), color = Muted, fontSize = 12.sp)
                }
                if (model.working) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Text(model.progress, fontSize = 12.sp)
                }
                model.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
                model.message?.let { Text(it, color = Brand, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            if (preview != null) TextButton(onClick = { model.confirm() }, enabled = !model.working && changes) {
                Text(if (preview.plan.mode == BackupImportMode.REPLACE) uiText(R.string.loc_data_transfer_dialog_8937f8e1, "替换并导入") else uiText(R.string.loc_data_transfer_dialog_de6433b7, "确认导入"),
                    color = if (preview.plan.mode == BackupImportMode.REPLACE && changes) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified)
            }
        },
        dismissButton = { TextButton(onClick = { if (preview != null) model.back() else close() }, enabled = !model.working) { Text(if (preview == null) uiText(R.string.loc_main_activity_6c14bd7f, "关闭") else uiText(R.string.loc_data_transfer_dialog_11d02415, "返回")) } },
    )
}

@Composable
private fun TransferMode(title: String, detail: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).heightIn(min = 56.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null, enabled = enabled)
        Column(Modifier.padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(detail, fontSize = 12.sp, color = Muted)
        }
    }
}

@Composable
private fun BackupPasswordDialog(exporting: Boolean, onDismiss: () -> Unit, onConfirm: (CharArray) -> Unit) {
    var password by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    val valid = if (exporting) password.length >= PrivateBackup.MIN_PASSWORD_LENGTH && password == repeated else password.isNotEmpty()
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(if (exporting) uiText(R.string.loc_data_transfer_dialog_1644c79c, "设置备份密码") else uiText(R.string.loc_data_transfer_dialog_61618da3, "输入备份密码")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (exporting) Text(uiText(R.string.loc_data_transfer_dialog_de2633d0, "至少 12 个字符。请保存密码，换机导入时需要它。"), fontSize = 13.sp)
                OutlinedTextField(password, { password = it }, label = { Text(uiText(R.string.loc_data_transfer_dialog_54ed97d2, "备份密码")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation())
                if (exporting) OutlinedTextField(repeated, { repeated = it }, label = { Text(uiText(R.string.loc_data_transfer_dialog_1d0167f6, "确认密码")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation())
            }
        },
        confirmButton = { Button(enabled = valid, onClick = {
            val entered = password.toCharArray()
            password = ""; repeated = ""
            onConfirm(entered)
        }) { Text(if (exporting) uiText(R.string.loc_data_transfer_dialog_aadf7237, "选择保存位置") else uiText(R.string.loc_data_transfer_dialog_c9d662a6, "解锁备份")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(uiText(R.string.loc_main_activity_4d0b4688, "取消")) } },
    )
}
