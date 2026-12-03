package com.toastcalendar.app.ui

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.toastcalendar.app.ai.*
import com.toastcalendar.app.data.ToastRepository
import com.toastcalendar.app.data.ToastTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun AiSettingsSheet(store: AiConnectionStore, client: AiClient, onDismiss: () -> Unit, onSaved: () -> Unit) {
    var provider by remember { mutableStateOf(AiProvider.OPEN_AI) }
    var model by remember { mutableStateOf(provider.defaultModel) }
    var address by remember { mutableStateOf(provider.baseUrl) }
    var token by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf<AiConnection?>(null) }
    var hasSavedConnection by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    LaunchedEffect(store) {
        try {
            saved = store.load()
            hasSavedConnection = saved != null
            saved?.let { provider = it.provider; model = it.model; address = it.baseUrl }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            hasSavedConnection = true
            error = uiText(R.string.loc_ai_order_sheets_ea97a194, "无法读取本机 AI 连接，可移除旧连接或输入新的 API Key")
        } finally { loading = false }
    }

    fun connection(): AiConnection {
        val original = saved
        val savedToken = original?.takeIf { it.provider == provider && it.baseUrl == address.trim().trimEnd('/') }?.token
        return AiConnection.create(provider, model, address, token.ifBlank { savedToken.orEmpty() })
    }
    fun perform(test: Boolean) {
        if (busy) return
        val candidate = try { connection() } catch (failure: IllegalArgumentException) {
            error = failure.message
            return
        }
        focus.clearFocus()
        busy = true
        error = null
        result = null
        scope.launch {
            try {
                if (test) {
                    val tested = withTimeoutOrNull(55_000) { client.test(candidate); true }
                    check(tested == true) { uiText(R.string.loc_ai_order_sheets_9b8f98de, "测试连接超时，请重试") }
                    result = uiText(R.string.loc_ai_order_sheets_d7d65c5f, "连接正常，模型返回了有效的测试建议。")
                } else {
                    store.save(candidate)
                    token = ""
                    onSaved()
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = if (test) failure.message ?: uiText(R.string.loc_ai_order_sheets_6ef134f7, "连接测试失败") else uiText(R.string.loc_ai_order_sheets_3c35fb59, "无法保存 AI 连接，请重试") }
            finally { busy = false }
        }
    }

    AiSheet(uiText(R.string.loc_ai_order_sheets_645c2fb9, "AI 连接"), onDismiss = { if (!busy) onDismiss() }, footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = { perform(true) }, enabled = !loading && !busy, modifier = Modifier.weight(1f)) {
                Text(uiText(R.string.loc_ai_order_sheets_10b7d8ec, "测试连接"))
            }
            Button(onClick = { perform(false) }, enabled = !loading && !busy, modifier = Modifier.weight(1f)) { Text(uiText(R.string.loc_ai_order_sheets_8c0d2519, "保存连接")) }
        }
    }) {
        Text(uiText(R.string.loc_ai_order_sheets_f17182b4, "使用你自己的 API Key 生成子订单。密钥加密保存在此设备。"), color = Muted, fontSize = 13.sp)
        if (loading || busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (!loading) {
            val original = saved
            val canReuse = original?.provider == provider && original.baseUrl == address.trim().trimEnd('/')
            Box(Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth(), enabled = !busy,
                    shape = RoundedCornerShape(12.dp)) {
                    Text(provider.label, modifier = Modifier.weight(1f))
                    Icon(Icons.Rounded.ExpandMore, uiText(R.string.loc_ai_order_sheets_4b022a65, "选择服务商"))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    AiProvider.entries.forEach { choice ->
                        DropdownMenuItem(text = { Text(choice.label) }, onClick = {
                            if (choice != provider) {
                                provider = choice
                                model = if (choice == saved?.provider) saved?.model.orEmpty() else choice.defaultModel
                                address = if (choice == saved?.provider) saved?.baseUrl.orEmpty() else choice.baseUrl
                                token = ""
                                error = null
                                result = null
                            }
                            menu = false
                        })
                    }
                }
            }
            if (provider.editableUrl) OutlinedTextField(address, { address = it; result = null; error = null },
                label = { Text(uiText(R.string.loc_ai_order_sheets_490cb26e, "HTTPS 接口地址")) }, placeholder = { Text("https://example.com/v1") },
                enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            OutlinedTextField(model, { model = it; result = null; error = null }, label = { Text(uiText(R.string.loc_ai_order_sheets_2b7c96b2, "模型 ID")) }, enabled = !busy,
                singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
            NoPersonalizedLearning {
                OutlinedTextField(token, { token = it; result = null; error = null }, label = { Text("API Key") },
                    placeholder = if (canReuse) ({ Text(uiText(R.string.loc_ai_order_sheets_e26354c0, "已保存，留空沿用")) }) else null,
                    enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            }
            Text(uiText(R.string.loc_ai_order_sheets_e52c5717, "测试只发送示例内容，可能计入服务商用量。"), fontSize = 12.sp, color = Muted)
            if (hasSavedConnection) TextButton(onClick = { confirmRemove = true }, enabled = !busy) {
                Text(uiText(R.string.loc_ai_order_sheets_c5d624f9, "移除已保存的连接"), color = MaterialTheme.colorScheme.error)
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
        result?.let { Text(it, color = Brand, fontSize = 13.sp) }
    }
    if (confirmRemove) AlertDialog(
        onDismissRequest = { confirmRemove = false },
        title = { Text(uiText(R.string.loc_ai_order_sheets_63cf0f8b, "移除 AI 连接？")) },
        text = { Text(uiText(R.string.loc_ai_order_sheets_d693b8e9, "再次使用 AI 拆分时，需要重新填写 API Key。")) },
        confirmButton = { TextButton(onClick = {
            confirmRemove = false
            busy = true
            scope.launch {
                try {
                    store.clear()
                    saved = null
                    hasSavedConnection = false
                    token = ""
                    error = null
                    result = uiText(R.string.loc_ai_order_sheets_4b956b55, "已移除设备上的 API Key。")
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { error = uiText(R.string.loc_ai_order_sheets_821cad06, "无法移除 AI 连接，请重试") }
                finally { busy = false }
            }
        }) { Text(uiText(R.string.loc_ai_order_sheets_2f752c00, "移除")) } },
        dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(uiText(R.string.loc_main_activity_4d0b4688, "取消")) } },
    )
}

private data class AiReview(val steps: List<AiStep>, val selected: Set<Int>) {
    companion object {
        val saver = listSaver<AiReview?, Any>(
            save = { review ->
                if (review == null) emptyList()
                else listOf(true) + review.steps.flatMapIndexed { index, step ->
                    listOf(step.title, step.notes, index in review.selected)
                }
            },
            restore = { fields ->
                val rows = fields.drop(1).chunked(3)
                AiReview(rows.map { AiStep(it[0] as String, it[1] as String) },
                    rows.indices.filterTo(mutableSetOf()) { rows[it][2] as Boolean })
            },
        )
    }
}

@Composable
internal fun AiBreakdownSheet(
    parent: ToastTask,
    existingTitles: List<String>,
    repository: ToastRepository,
    store: AiConnectionStore,
    client: AiClient,
    onConfigure: () -> Unit,
    onDismiss: () -> Unit,
    onAdded: (Int) -> Unit,
) {
    var connection by remember { mutableStateOf<AiConnection?>(null) }
    var loadingConnection by remember { mutableStateOf(true) }
    var includeNotes by rememberSaveable { mutableStateOf(!repository.space.isPrivate && parent.notes.isNotBlank()) }
    var review by rememberSaveable(stateSaver = AiReview.saver) { mutableStateOf<AiReview?>(null) }
    val suggestions = review?.steps
    val selected = review?.selected.orEmpty()
    var error by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf<Job?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val lastTitles by rememberUpdatedState(existingTitles)
    val lastParent by rememberUpdatedState(parent)
    val activeConnection = connection
    val scroll = rememberScrollState()
    val destination = activeConnection?.let { if (it.provider.editableUrl) it.endpoint.host else it.provider.label }

    LaunchedEffect(store) {
        try { connection = store.load() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error = uiText(R.string.loc_ai_order_sheets_7af42e4e, "无法读取连接，请重新配置 API Key") }
        finally { loadingConnection = false }
    }

    fun generate() {
        val configured = connection ?: return
        if (running != null) return
        error = null
        val input = AiBreakdownInput(lastParent, lastTitles, includeNotes)
        running = scope.launch {
            try {
                val steps = withTimeoutOrNull(55_000) { client.generate(configured, input) }
                    ?: throw IllegalStateException(uiText(R.string.loc_ai_order_sheets_e0e528b7, "生成超时，请重试"))
                val current = (lastTitles + lastParent.title).mapTo(HashSet(), ::stepTitleKey)
                val newSteps = steps.filter { stepTitleKey(it.title) !in current }
                review = AiReview(newSteps, newSteps.indices.toSet())
                scroll.scrollTo(0)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: uiText(R.string.loc_ai_order_sheets_f37e8112, "无法生成建议，请重试") }
            finally { running = null }
        }
    }

    fun commit() {
        if (saving || selected.isEmpty()) return
        saving = true
        error = null
        val approved = suggestions.orEmpty().filterIndexed { index, _ -> index in selected }
        scope.launch {
            try {
                repository.addAiChildren(parent.id, approved).fold(
                    onSuccess = {
                        if (it > 0) onAdded(it)
                        else {
                            review = AiReview(emptyList(), emptySet())
                            error = uiText(R.string.loc_ai_order_sheets_620822d0, "这些步骤已存在，可重新生成其他建议。")
                        }
                    },
                    onFailure = { error = it.message ?: uiText(R.string.loc_ai_order_sheets_80030250, "无法添加子订单，请重试") },
                )
            } finally { saving = false }
        }
    }

    val generating = running != null
    AiSheet(uiText(R.string.loc_ai_order_sheets_30c869d8, "AI 拆分"), { if (!saving) onDismiss() }, swipeEnabled = false, scroll = scroll, footer = {
        when {
            loadingConnection && suggestions.isNullOrEmpty() -> Unit
            generating -> OutlinedButton(onClick = { running?.cancel() }, modifier = Modifier.fillMaxWidth()) { Text(uiText(R.string.loc_ai_order_sheets_4268b9f8, "取消生成")) }
            suggestions.isNullOrEmpty() && activeConnection == null ->
                Button(onClick = onConfigure, modifier = Modifier.fillMaxWidth()) { Text(uiText(R.string.loc_ai_order_sheets_0d897c94, "配置 AI 连接")) }
            suggestions.isNullOrEmpty() -> Button(onClick = ::generate, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(17.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (suggestions == null) uiText(R.string.loc_ai_order_sheets_af303b02, "生成建议") else uiText(R.string.loc_ai_order_sheets_2e190570, "重新生成"))
            }
            else -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = ::generate, enabled = !saving && activeConnection != null) { Text(uiText(R.string.loc_ai_order_sheets_2e190570, "重新生成")) }
                Button(onClick = ::commit, enabled = selected.isNotEmpty() && !saving, modifier = Modifier.weight(1f)) {
                    Text(if (saving) uiText(R.string.loc_ai_order_sheets_12c5c83f, "正在添加…") else if (selected.isEmpty()) uiText(R.string.loc_ai_order_sheets_04a5747f, "添加子订单") else uiText(R.string.loc_ai_order_sheets_67aaff45, "添加 %1\$s 项", selected.size))
                }
            }
        }
    }) {
        Text(parent.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        when {
            loadingConnection && suggestions.isNullOrEmpty() -> LinearProgressIndicator(Modifier.fillMaxWidth())
            activeConnection == null && suggestions.isNullOrEmpty() ->
                Text(uiText(R.string.loc_ai_order_sheets_2d22326d, "连接 AI 服务后，即可生成子订单建议。你选中的建议才会加入订单。"), color = Muted, fontSize = 13.sp)
            else -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(destination.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), color = Brand, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                    TextButton(onClick = onConfigure, enabled = !loadingConnection && !generating && !saving) {
                        Text(if (!loadingConnection && activeConnection == null) uiText(R.string.loc_ai_order_sheets_0d897c94, "配置 AI 连接") else uiText(R.string.loc_ai_order_sheets_3eee1086, "更换连接"))
                    }
                }
                if (suggestions.isNullOrEmpty()) {
                    Text(uiText(R.string.loc_ai_order_sheets_76dab30f, "生成时会将父订单标题、已填的时间和任务属性、已有子订单标题发送给 %1\$s。", destination),
                        color = Muted, fontSize = 13.sp)
                    if (repository.space.isPrivate) Text(uiText(R.string.loc_ai_order_sheets_0a796af1, "即使在私密空间，生成建议时也会把上述内容发给所选 AI 服务。"), color = Brand, fontSize = 13.sp)
                    if (parent.notes.isNotBlank()) Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(includeNotes, enabled = !generating,
                            role = Role.Switch, onValueChange = { includeNotes = it }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(uiText(R.string.loc_ai_order_sheets_bb17baec, "同时发送父订单备注"), modifier = Modifier.weight(1f), fontSize = 14.sp)
                        Switch(checked = includeNotes, onCheckedChange = null, enabled = !generating)
                    }
                    if (suggestions != null && !generating) Text(uiText(R.string.loc_ai_order_sheets_f6672562, "没有新的子订单建议。可重新生成，或先在父订单里补充目标。"), color = Muted, fontSize = 13.sp)
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(uiText(R.string.loc_ai_order_sheets_79fe297b, "已选 %1\$s / %2\$s", selected.size, suggestions.size), color = Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            review = AiReview(suggestions, if (selected.size == suggestions.size) emptySet() else suggestions.indices.toSet())
                        }, enabled = !saving && !generating) {
                            Text(if (selected.size == suggestions.size) uiText(R.string.loc_ai_order_sheets_78fe5b03, "取消全选") else uiText(R.string.loc_ai_order_sheets_3e44b2a9, "全选"))
                        }
                    }
                    suggestions.forEachIndexed { index, step ->
                        val checked = index in selected
                        Surface(color = if (checked) BrandSoft else SurfaceGray, shape = RoundedCornerShape(15.dp),
                            modifier = Modifier.fillMaxWidth().toggleable(checked, enabled = !saving && !generating, role = Role.Checkbox) {
                                review = AiReview(suggestions, if (it) selected + index else selected - index)
                            }) {
                            Row(Modifier.padding(13.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                                Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(top = 2.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text(step.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    if (step.notes.isNotBlank()) Text(step.notes, color = Muted, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                    if (parent.repeatRule != null || parent.repeatSeriesId != null) {
                        Text(uiText(R.string.loc_ai_order_sheets_d43b0afc, "子订单将添加到整个重复系列。"), color = Muted, fontSize = 12.sp)
                    }
                }
                if (generating) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(uiText(R.string.loc_ai_order_sheets_842b821e, "正在生成子订单建议…"), color = Muted, fontSize = 13.sp)
                }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiSheet(
    title: String, onDismiss: () -> Unit, swipeEnabled: Boolean = true,
    scroll: ScrollState = rememberScrollState(), footer: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetGesturesEnabled = swipeEnabled,
        dragHandle = if (swipeEnabled) ({ BottomSheetDefaults.DragHandle() }) else null,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().imePadding()) {
            val limit = maxHeight * .93f
            Column(Modifier.fillMaxWidth().heightIn(max = limit).padding(horizontal = 20.dp)
                .padding(top = if (swipeEnabled) 0.dp else 12.dp, bottom = 14.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Surface(color = BrandSoft, shape = RoundedCornerShape(13.dp)) {
                        Icon(Icons.Rounded.AutoAwesome, null, Modifier.padding(9.dp).size(19.dp), tint = Brand)
                    }
                    Text(title, fontSize = 21.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f).padding(start = 12.dp).semantics { heading() })
                    IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, uiText(R.string.loc_main_activity_6c14bd7f, "关闭")) }
                }
                val overscrollFactory = if (swipeEnabled) LocalOverscrollFactory.current else null
                CompositionLocalProvider(LocalOverscrollFactory provides overscrollFactory) {
                    Column(Modifier.weight(1f, fill = false).verticalScroll(scroll).padding(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
                }
                footer()
            }
        }
    }
}
