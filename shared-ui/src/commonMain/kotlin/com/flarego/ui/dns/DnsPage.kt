package com.flarego.ui.dns

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.flarego.core.application.dns.*
import com.flarego.core.model.*
import com.flarego.ui.Notice
import com.flarego.ui.SectionCard
import kotlinx.serialization.json.*

class DomainSections(
    val focusRegistration: Boolean,
    val full: Boolean,
    val onFullChange: (Boolean) -> Unit,
    val navigation: @Composable () -> Unit,
    val registration: @Composable () -> Unit,
)

@Composable
fun DnsPage(
    state: DnsPageState,
    onIntent: (DnsIntent) -> Unit,
    modifier: Modifier = Modifier,
    batch: DnsBatchPagePort? = null,
    managementActions: (@Composable () -> Unit)? = null,
    externalBatchOpen: Boolean? = null,
    onBatchOpen: ((Boolean) -> Unit)? = null,
    sections: DomainSections? = null,
    hostVerified: Boolean = true,
    onCloseEditor: () -> Unit = { onIntent(DnsIntent.Cancel) },
) {
    com.flarego.ui.AppBackHandler(state.submitting) { /* A submitted change is not a draft. */ }
    val scope = state.scope
    val batchState = batch?.state?.collectAsState()?.value
    var localBatchOpen by remember(scope) { mutableStateOf(false) }
    val batchOpen = externalBatchOpen ?: localBatchOpen
    fun setBatchOpen(open: Boolean) {
        if (onBatchOpen != null) onBatchOpen(open) else localBatchOpen = open
    }
    val recordList = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    com.flarego.ui.AppBackHandler(batchOpen && externalBatchOpen == null && batch != null) {
        batch?.onIntent(DnsBatchIntent.Cancel)
        setBatchOpen(false)
    }
    DisposableEffect(batch, scope) {
        batch?.onIntent(DnsBatchIntent.Clear)
        if (scope != null) batch?.onIntent(DnsBatchIntent.Bind(scope))
        onDispose { batch?.onIntent(DnsBatchIntent.Clear) }
    }
    val zoneName = state.zoneName
    // Switching methods changes the preview, not the target or the in-progress leaf text.
    var replace by remember(scope, state.editorRevision, state.editingRecordId) { mutableStateOf(false) }
    val mode = if (replace && state.mode == DnsWriteMode.PATCH) DnsWriteMode.REPLACE else state.mode
    val task = state.pendingTask?.takeIf { it.scope == scope }
    val unsettled = task?.state in setOf(TaskState.QUEUED, TaskState.RUNNING, TaskState.ACCEPTED,
        TaskState.UNKNOWN, TaskState.PARTIAL, TaskState.RECONCILING)
    val writable = hostVerified && scope != null && zoneName != null && !state.readPermissionDenied && !state.writePermissionDenied && !unsettled && !state.loading && !state.fromCache && (state.error == null || mode != null && state.preparedChange == null)
    var draft by remember(scope, state.editorRevision, state.editingRecordId) {
        val input = state.draft
        mutableStateOf(if (input != null) DnsFormDraft(input.type, input.name, input.fields)
            else DnsFormDraft(state.detail?.type ?: "A", state.detail?.name ?: "@", state.detail?.fields ?: JsonObject(emptyMap())))
    }
    Column(modifier.fillMaxSize()) {
        if (state.demo) Box(Modifier.padding(horizontal = 20.dp, vertical = 6.dp).testTag("dns-demo-notice")) {
            Text("示例 · 未调用云 API", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
        }
        if (state.writePermissionDenied && !state.readPermissionDenied) Text(
            "当前账号只有 DNS 读取权限", Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.fromCache && !state.loading) Box(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
            Text(
                "正在显示本地缓存，修改前需重新核实。",
                Modifier.testTag("dns-cache-notice"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.loading && mode != null) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.error?.let {
            Box(Modifier.padding(horizontal = 20.dp, vertical = 6.dp).testTag("dns-page-error")) {
                Notice(it, onRetry = if (mode == null && scope != null) ({ onIntent(DnsIntent.Load(scope, state.filter)) }) else null)
            }
        }
        Box(Modifier.weight(1f)) {
            val prepared = state.preparedChange
            when {
                state.submitting -> Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator()
                        Text("正在提交 DNS 变更，请稍候", Modifier.testTag("dns-submitting"))
                    }
                }
                scope == null -> Box(Modifier.padding(20.dp)) {
                    Text("请选择当前账号的 Zone 后加载 DNS。", style = MaterialTheme.typography.bodyMedium)
                }
                state.readPermissionDenied || state.writePermissionDenied || (zoneName == null && sections != null) ->
                    DnsRecordsBody(state, false, task, onIntent, sections = sections)
                zoneName == null && state.loading -> Unit
                zoneName == null -> Column(
                    Modifier.padding(20.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        "等待供应商确认当前 Zone 完整名称；尚不能打开 DNS 表单。",
                        Modifier.testTag("dns-zone-name-required"),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedButton(onClick = { onIntent(DnsIntent.Load(scope, state.filter)) }) {
                        Text("重新加载 Zone 与 DNS")
                    }
                }
                batchOpen && batch != null && batchState != null -> Column(Modifier.fillMaxSize()) {
                    Box(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                        OutlinedButton(
                            onClick = { batch.onIntent(DnsBatchIntent.Cancel); setBatchOpen(false) },
                            modifier = Modifier.testTag("dns-close-batch"),
                        ) {
                            Text("返回单条 DNS")
                        }
                    }
                    DnsBatchPanel(scope, batchState, batch::onIntent, Modifier.weight(1f), recordsScope = scope, records = state.rows)
                }
                prepared != null -> {
                    val valid = prepared.target == scope && prepared.revision == state.revision &&
                        prepared.recordId == state.editingRecordId
                    if (valid && writable) DnsChangePreview(
                        prepared.preview,
                        DnsPreviewTarget(scope.connectionId, scope.account.accountId, zoneName, prepared.recordId),
                        onConfirm = { if (writable) onIntent(DnsIntent.Confirm(prepared.id, prepared.revision)) },
                        onBack = { onIntent(DnsIntent.BackToDraft) }, onCancel = { onIntent(DnsIntent.Cancel) },
                        fields = previewFields(prepared.before, prepared.after),
                        recordType = prepared.after?.type ?: prepared.before?.type.orEmpty(),
                    ) else Column(
                        Modifier.padding(20.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("预览已失效或上一操作尚未核对，请返回后重新检查。", style = MaterialTheme.typography.bodyMedium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                            TextButton(onClick = { onIntent(DnsIntent.BackToDraft) }) { Text("返回编辑") }
                        }
                        DnsTaskSummary(task, onIntent)
                    }
                }
                mode != null && unsettled -> Column(
                    Modifier.padding(20.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    DnsTaskSummary(task, onIntent)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        TextButton(onClick = { onIntent(DnsIntent.Cancel) }) { Text("取消编辑") }
                    }
                }
                mode == DnsWriteMode.DELETE -> Column(
                    Modifier
                        .fillMaxSize()
                        .safeDrawingPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("删除 DNS 记录", style = MaterialTheme.typography.titleLarge)
                    SectionCard {
                        Text("Zone：${state.zoneName}\n记录：${state.detail?.type.orEmpty()} · ${state.detail?.name.orEmpty()}\n目标：${state.detail?.content ?: state.detail?.fields?.get("data") ?: "未提供"}\n记录 ID：${state.editingRecordId.orEmpty()}", style = MaterialTheme.typography.bodyMedium)
                        Text("删除可能中断依赖该记录的服务。先预览，再单独确认。", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    Button(
                        enabled = writable && state.editingRecordId != null,
                        onClick = { onIntent(DnsIntent.Preview(null, DnsWriteMode.DELETE, state.editingRecordId)) },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.fillMaxWidth().testTag("dns-delete-preview"),
                    ) {
                        Text("预览删除")
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        TextButton(onClick = { onIntent(DnsIntent.Cancel) }) { Text("取消") }
                    }
                }
                mode != null -> DnsRecordForm(draft, zoneName,
                    onDraftChange = { value ->
                        if (!state.loading) {
                            onIntent(DnsIntent.DraftInvalidated)
                            draft = value
                        }
                    },
                    onPreview = { input ->
                        if (writable) {
                            // Turning proxy on changes delivery and TTL together. Include both in the preview.
                            val paths = if (draft.edits["proxied"] == "true") draft.edits.keys + "ttl" else draft.edits.keys
                            val actual = if (mode == DnsWriteMode.PATCH) input.copy(fields = editedFields(input.fields, paths)) else input
                            onIntent(DnsIntent.Preview(actual, mode, state.editingRecordId))
                        }
                    }, onCancel = onCloseEditor, busy = state.loading,
                    onReplace = if (mode == DnsWriteMode.PATCH && state.editingRecordId != null &&
                        state.detail?.let { it.id == state.editingRecordId && it.unknownFields.isEmpty() } == true) ({
                        onIntent(DnsIntent.DraftInvalidated)
                        replace = true
                    }) else null,
                    method = when (mode) {
                        DnsWriteMode.PATCH -> DnsWriteMethod.PATCH
                        DnsWriteMode.REPLACE -> DnsWriteMethod.PUT
                        else -> DnsWriteMethod.POST
                    })
                else -> recordList.SaveableStateProvider("dns-records") {
                    DnsRecordsBody(state, writable, task, onIntent,
                        if (batch != null && hostVerified) ({ setBatchOpen(true) }) else null, managementActions, sections)
                }
            }
        }
    }
}

/** Only actual edited paths enter PATCH. The complete projection remains display-only. */
private fun editedFields(validated: JsonObject, paths: Set<String>): JsonObject {
    fun add(result: JsonObject, tokens: List<String>, value: JsonElement): JsonObject {
        val key = tokens.first()
        return JsonObject(result + (key to if (tokens.size == 1) value else
            add((result[key] as? JsonObject) ?: JsonObject(emptyMap()), tokens.drop(1), value)))
    }
    var result = JsonObject(emptyMap())
    paths.forEach { path -> validated.at(path)?.let { result = add(result, path.split('.'), it) } }
    return result
}

private fun previewFields(before: DnsRecordInput?, after: DnsRecordInput?): List<DnsPreviewField> {
    fun flatten(input: DnsRecordInput?): Map<String, String> {
        input ?: return emptyMap()
        val result = linkedMapOf("type" to input.type, "name" to input.name)
        fun visit(value: JsonObject, prefix: String) {
            value.forEach { (key, item) ->
                val path = if (prefix.isEmpty()) key else "$prefix.$key"
                if (item is JsonObject) visit(item, path)
                else result[path] = if (item is JsonPrimitive && item.isString) item.content else item.toString()
            }
        }
        visit(input.fields, "")
        return result
    }
    val a = flatten(before); val b = flatten(after)
    return (a.keys + b.keys).filter { a[it] != b[it] }.map { DnsPreviewField(it, a[it], b[it]) }
}
