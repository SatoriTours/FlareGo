package com.flarego.ui.dns

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.background
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flarego.core.application.dns.*
import com.flarego.core.cloudflare.generated.DnsSchemas
import com.flarego.core.model.OperationTask
import com.flarego.core.model.TaskState
import com.flarego.core.ports.DnsFilter
import com.flarego.ui.Notice
import com.flarego.ui.Pill
import com.flarego.ui.ReadStatus
import com.flarego.ui.SectionCard
import com.flarego.ui.taskLabel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DnsRecordsBody(
    state: DnsPageState,
    writable: Boolean,
    task: OperationTask?,
    onIntent: (DnsIntent) -> Unit,
    onBatch: (() -> Unit)? = null,
    managementActions: (@Composable () -> Unit)? = null,
    sections: DomainSections? = null,
) {
    var more by remember(state.scope) { mutableStateOf(false) }
    var filters by remember(state.scope) { mutableStateOf(false) }
    var search by rememberSaveable(state.scope) { mutableStateOf(false) }
    var name by rememberSaveable(state.scope, state.filter.name) { mutableStateOf(state.filter.name.orEmpty()) }
    var selectedId by remember(state.scope, state.detail?.id) { mutableStateOf(state.detail?.id) }
    val open: (String) -> Unit = { id -> selectedId = id; onIntent(DnsIntent.Open(id)) }
    val close: () -> Unit = { selectedId = null; onIntent(DnsIntent.CloseDetail) }
    val detail = selectedId?.let { id -> state.detail?.takeIf { it.id == id } ?: state.rows.firstOrNull { it.id == id } }
    var localFull by rememberSaveable(state.scope) { mutableStateOf(false) }
    fun setFull(full: Boolean) { if (sections != null) sections.onFullChange(full) else localFull = full }
    val full = (sections?.full ?: localFull) || state.filter != DnsFilter()
    val list = rememberLazyListState(if (sections?.focusRegistration == true) 1 else 0)
    fun showFullList() {
        if (detail != null) close()
        setFull(true)
    }
    fun leaveFullList() {
        search = false
        setFull(false)
        name = ""
        if (state.filter != DnsFilter()) state.scope?.let { onIntent(DnsIntent.Load(it)) }
    }
    com.flarego.ui.AppBackHandler(full && detail == null && !more && !filters && sections == null) { leaveFullList() }
    val readable = !state.readPermissionDenied && state.zoneName != null
    val count = when {
        !readable -> ""
        state.total == state.rows.size.toLong() && state.next == null && !state.fromCache -> " · ${state.total} 条"
        state.rows.isNotEmpty() || (!state.loading && state.error == null) -> " · 已加载 ${state.rows.size} 条"
        else -> ""
    }
    val header: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text((if (full) "全部记录" else "DNS 解析") + count,
                Modifier.weight(1f).then(if (sections == null) Modifier else Modifier
                    .testTag("zone-tab-dns").semantics { selected = true }
                    .clickable { leaveFullList() }),
                style = MaterialTheme.typography.titleSmall)
            if (full) TextButton(onClick = { leaveFullList() }, enabled = !state.loading) { Text("收起") }
            if (readable) {
                IconButton(onClick = { showFullList(); search = !search }, modifier = Modifier.testTag("dns-search-toggle")) {
                    Icon(Icons.Outlined.Search, "搜索记录")
                }
                IconButton(onClick = { more = true }, modifier = Modifier.testTag("dns-more")) {
                    Icon(Icons.Outlined.MoreHoriz, "更多 DNS 操作")
                }
            }
        }
        if (detail == null) DnsTaskSummary(task, onIntent, Modifier.fillMaxWidth().padding(horizontal = 20.dp))
        if (readable && state.rows.isEmpty() && !state.loading && state.error == null) {
            Text(if (state.filter != DnsFilter()) "没有匹配的 DNS 记录" else "暂无 DNS 记录",
                Modifier.padding(20.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (!full || !readable) {
        LazyColumn(Modifier.fillMaxSize().testTag("dns-record-list"), state = list,
            contentPadding = PaddingValues(bottom = 24.dp)) {
            item("zone") {
                Column {
                    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
                        header()
                        if (readable) {
                            state.rows.take(5).forEach { row ->
                                val expanded = detail?.id == row.id
                                DnsCompactRecord(row, state.zoneName.orEmpty(), expanded = expanded) {
                                    if (expanded) close() else open(row.id)
                                }
                                if (detail != null && expanded) {
                                    DnsRecordDetails(state, detail, writable && state.detail?.id == detail.id,
                                        task, onIntent, close, inline = true)
                                }
                            }
                            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween) {
                                if (writable) TextButton(
                                    onClick = { onIntent(DnsIntent.BeginCreate()) },
                                    modifier = Modifier.testTag("dns-add-record"),
                                ) { Text("＋ 添加记录") }
                                TextButton(onClick = ::showFullList, modifier = Modifier.testTag("dns-view-all")) {
                                    Text("查看全部记录 ›")
                                }
                            }
                        } else if (!state.loading) {
                            Column(Modifier.padding(horizontal = 20.dp)) {
                                Text(if (state.readPermissionDenied) "当前账号没有 DNS 读取权限" else "无法核实此域名的 DNS 记录")
                                TextButton(onClick = { state.scope?.let { onIntent(DnsIntent.Load(it)) } }) { Text("重新加载 DNS") }
                            }
                        }
                    }
                    sections?.navigation?.invoke()
                }
            }
            if (sections != null) item("registration") { sections.registration() }
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            header()
            if (search) Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    name,
                    { name = it },
                    singleLine = true,
                    label = { Text("名称筛选") },
                    modifier = Modifier.weight(1f).testTag("dns-search-name"),
                )
                TextButton(
                    enabled = !state.loading,
                    onClick = {
                        state.scope?.let { onIntent(DnsIntent.Load(it, state.filter.copy(name = name.takeIf(String::isNotBlank)))) }
                    },
                    modifier = Modifier.testTag("dns-search-apply"),
                ) {
                    Text("搜索")
                }
            }
            if (state.filter != DnsFilter()) Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("筛选已启用", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                TextButton(
                    enabled = !state.loading,
                    onClick = { name = ""; state.scope?.let { onIntent(DnsIntent.Load(it)) } },
                    modifier = Modifier.testTag("dns-filter-clear"),
                ) {
                    Text("清除筛选")
                }
            }
            LazyColumn(Modifier.fillMaxSize().testTag("dns-record-list"), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(state.rows, key = { it.id }) { row ->
                    DnsCompactRecord(row, state.zoneName.orEmpty(), onOpen = { open(row.id) })
                }
                if (state.next != null) item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = { onIntent(DnsIntent.LoadMore) },
                            enabled = !state.loading,
                            modifier = Modifier.testTag("dns-load-more"),
                        ) {
                            Text("加载更多记录")
                        }
                    }
                }
            }
        }
    }
    if (!readable) return
    if (more) ModalBottomSheet(
        onDismissRequest = { more = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("DNS 操作", style = MaterialTheme.typography.titleMedium)
            if (writable) Button(
                onClick = { more = false; onIntent(DnsIntent.BeginCreate()) },
                modifier = Modifier.fillMaxWidth().testTag("dns-create"),
            ) {
                Text("添加记录")
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = { more = false; filters = true },
                    modifier = Modifier.testTag("dns-filter-open"),
                ) {
                    Text("筛选记录")
                }
                if (onBatch != null && !state.fromCache && state.error == null) {
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = { more = false; onBatch() },
                        modifier = Modifier.testTag("dns-open-batch"),
                    ) {
                        Text("批量管理")
                    }
                }
                Spacer(Modifier.width(8.dp))
                TextButton(
                    enabled = !state.loading,
                    onClick = {
                        more = false
                        state.scope?.let { onIntent(DnsIntent.Load(it, state.filter)) }
                    },
                    modifier = Modifier.testTag("dns-refresh"),
                ) {
                    Text("刷新记录")
                }
            }
            managementActions?.invoke()
            Text(
                "已加载 ${state.rows.size} 条${state.total?.let { " / 共 $it 条" }.orEmpty()}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ReadStatus(state.observedAtMs, state.fromCache, state.loading)
        }
    }
    if (filters) DnsFilterDialog(state, { showFullList(); onIntent(it) }, onDismiss = { filters = false })
    if (detail != null && full) ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        DnsRecordDetails(state, detail, writable && state.detail?.id == detail.id, task, onIntent, close)
    }
}

@Composable
private fun DnsCompactRecord(row: DnsRecordView, zoneName: String, expanded: Boolean = false, onOpen: () -> Unit) {
    val display = dnsRowPresentation(row, zoneName)
    val large = LocalDensity.current.fontScale >= 1.5f
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp)
            .testTag("dns-record-${row.id}")
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(row.type, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary)
                Text(display.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!large) ProxyStatus(row, display.status)
            }
            Text(display.content, Modifier.testTag("dns-record-content-${row.id}"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (large) ProxyStatus(row, display.status)
        }
        IconButton(onClick = onOpen, modifier = Modifier.testTag("dns-record-menu-${row.id}")) {
            Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                if (expanded) "收起记录" else "查看记录及操作", Modifier.size(18.dp))
        }
    }
    HorizontalDivider(Modifier.padding(start = 20.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun ProxyStatus(row: DnsRecordView, status: String) {
    Text(if (row.type in setOf("MX", "TXT")) "仅 DNS" else status,
        style = MaterialTheme.typography.labelMedium,
        color = if (row.proxied == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun DnsRecordDetails(
    state: DnsPageState,
    detail: DnsRecordView,
    writable: Boolean,
    task: OperationTask?,
    onIntent: (DnsIntent) -> Unit,
    onClose: () -> Unit,
    inline: Boolean = false,
) {
    var rawVisible by remember(state.scope, detail.id) { mutableStateOf(false) }
    val editable = writable && detail.type in DnsSchemas.types && detail.readOnlyReason == null
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (inline) Modifier else Modifier.verticalScroll(rememberScrollState()))
            .padding(horizontal = 20.dp)
            .padding(bottom = 12.dp)
            .testTag("dns-record-detail"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("${detail.type} · ${detail.name}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = onClose, modifier = Modifier.testTag("dns-detail-close")) {
                Icon(Icons.Outlined.Close, "关闭记录详情")
            }
        }
        state.error?.let { Notice(it) }
        if (state.fromCache) {
            Text("本地快照仅供查看；修改前需重新核实。", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(detail.content ?: "此类型使用结构化字段", Modifier.testTag("dns-detail-content"),
                style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("TTL：${when (detail.ttl) { null -> "未提供"; 1 -> "自动"; else -> "${detail.ttl} 秒" }}",
                    Modifier.testTag("dns-detail-ttl"), style = MaterialTheme.typography.bodyMedium)
                detail.priority?.let {
                    Text("优先级：$it", Modifier.testTag("dns-detail-priority"), style = MaterialTheme.typography.bodyMedium)
                }
                if (!inline) ProxyStatus(detail, dnsRowPresentation(detail, state.zoneName.orEmpty()).status)
            }
            detail.fields["data"]?.let {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("结构化字段：", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("$it", style = MaterialTheme.typography.bodySmall)
                }
            }
            detail.readOnlyReason?.let {
                Text(it, modifier = Modifier.testTag("dns-detail-readonly"), color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
            }
            if (detail.unknownFields.isNotEmpty()) {
                Text(
                    "含未知字段，无法完整替换（仅查看）：${detail.unknownFields.sorted().joinToString()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        DnsTaskSummary(task, onIntent)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (editable) {
                TextButton(onClick = { onIntent(DnsIntent.BeginEdit(detail.id, DnsWriteMode.PATCH)) },
                    modifier = Modifier.testTag("dns-detail-patch")) { Text("编辑") }
                if (detail.unknownFields.isEmpty()) {
                    TextButton(onClick = { onIntent(DnsIntent.BeginEdit(detail.id, DnsWriteMode.REPLACE)) },
                        modifier = Modifier.testTag("dns-detail-replace")) { Text("完整替换") }
                }
                TextButton(onClick = { onIntent(DnsIntent.BeginDelete(detail.id)) },
                    modifier = Modifier.testTag("dns-detail-delete")) {
                    Text("删除记录", color = MaterialTheme.colorScheme.error)
                }
            }
            TextButton(onClick = { rawVisible = !rawVisible }, modifier = Modifier.testTag("dns-raw-toggle")) {
                Text("供应商元数据（只读）")
            }
        }
        if (rawVisible) {
            SectionCard {
                Text("供应商元数据", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    state.selected?.takeIf { it.id == detail.id && it.scope == state.scope }?.raw?.toString()
                        ?: state.records.firstOrNull { it.id == detail.id && it.scope == state.scope }?.raw?.toString().orEmpty(),
                    modifier = Modifier.testTag("dns-raw-readonly"),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
internal fun DnsTaskSummary(task: OperationTask?, onIntent: (DnsIntent) -> Unit, modifier: Modifier = Modifier) {
    task ?: return
    SectionCard(modifier) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("DNS 任务", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Pill(taskLabel(task.state), warning = task.state != TaskState.SUCCEEDED)
        }
        Text("操作状态：${task.state}\n${task.safeDetail}", Modifier.testTag("dns-task-status"), style = MaterialTheme.typography.bodyMedium)
        if (task.state in setOf(TaskState.UNKNOWN, TaskState.PARTIAL, TaskState.ACCEPTED, TaskState.RECONCILING)) {
            Text("结果尚未确定；只读核对，不重复发送。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(
                enabled = task.state != TaskState.RECONCILING,
                onClick = { onIntent(DnsIntent.Reconcile(task.id)) },
                modifier = Modifier.fillMaxWidth().testTag("dns-task-reconcile"),
            ) {
                Text(if (task.state == TaskState.RECONCILING) "核对中" else "只读核对结果")
            }
        }
    }
}

@Composable
private fun DnsFilterDialog(state: DnsPageState, onIntent: (DnsIntent) -> Unit, onDismiss: () -> Unit) {
    var name by remember(state.scope, state.filter) { mutableStateOf(state.filter.name.orEmpty()) }
    var type by remember(state.scope, state.filter) { mutableStateOf(state.filter.type.orEmpty()) }
    var content by remember(state.scope, state.filter) { mutableStateOf(state.filter.content.orEmpty()) }
    var comment by remember(state.scope, state.filter) { mutableStateOf(state.filter.comment.orEmpty()) }
    var tags by remember(state.scope, state.filter) { mutableStateOf(state.filter.tags.joinToString(",")) }
    var advanced by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("筛选 DNS 记录") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("名称筛选") }, modifier = Modifier.fillMaxWidth().testTag("dns-filter-name"))
                OutlinedTextField(type, { type = it }, label = { Text("类型筛选") }, modifier = Modifier.fillMaxWidth().testTag("dns-filter-type"))
                TextButton(onClick = { advanced = !advanced }) { Text("内容、备注与标签筛选") }
                if (advanced) {
                    OutlinedTextField(content, { content = it }, label = { Text("内容筛选") }, modifier = Modifier.fillMaxWidth().testTag("dns-filter-content"))
                    OutlinedTextField(comment, { comment = it }, label = { Text("备注筛选") }, modifier = Modifier.fillMaxWidth().testTag("dns-filter-comment"))
                    OutlinedTextField(tags, { tags = it }, label = { Text("标签筛选（逗号分隔）") }, modifier = Modifier.fillMaxWidth().testTag("dns-filter-tags"))
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !state.loading,
                onClick = {
                    state.scope?.let {
                        onIntent(
                            DnsIntent.Load(
                                it,
                                DnsFilter(
                                    name.takeIf(String::isNotBlank),
                                    type.trim().uppercase().takeIf(String::isNotBlank),
                                    content.takeIf(String::isNotBlank),
                                    comment.takeIf(String::isNotBlank),
                                    tags.split(',').map(String::trim).filter(String::isNotEmpty),
                                ),
                            )
                        )
                    }
                    onDismiss()
                },
                modifier = Modifier.testTag("dns-filter-apply"),
            ) {
                Text("应用筛选")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
