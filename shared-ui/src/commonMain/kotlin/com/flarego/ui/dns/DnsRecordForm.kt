package com.flarego.ui.dns

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.flarego.core.application.dns.validateDnsInput
import com.flarego.core.cloudflare.generated.DnsSchemas
import com.flarego.core.model.*
import com.flarego.ui.SectionCard
import kotlinx.serialization.json.*

/**
 * Caller-owned outgoing fields, never a provider's raw document. For PATCH, supply
 * only intentional changes. Unknown input fields are retained and rejected, never dropped.
 * Edits retain incomplete/invalid text; keep this draft while displaying the preview.
 */
data class DnsFormDraft(
    val type: String = "A",
    val name: String = "@",
    val fields: JsonObject = JsonObject(emptyMap()),
    val edits: Map<String, String> = emptyMap(),
    val customTtl: Boolean = false,
    val lastCustomTtl: String = "",
)

private val ttlPresets = mapOf("1" to "自动", "60" to "1 分钟", "300" to "5 分钟", "3600" to "1 小时")

@Composable
fun DnsRecordForm(
    draft: DnsFormDraft,
    zoneName: String,
    onDraftChange: (DnsFormDraft) -> Unit,
    onPreview: (DnsRecordInput) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    method: DnsWriteMethod = DnsWriteMethod.POST,
    constraints: DnsConstraints = DnsConstraints(),
    actionLabel: String = "核对变更",
    busy: Boolean = false,
    onReplace: (() -> Unit)? = null,
) {
    val schema = remember(draft.type, method) { DnsSchemas.forType(draft.type, method) }
    val specs = remember(schema) { schema?.let { DnsFormSchema(it).fields() }.orEmpty() }
    var error by remember(draft, zoneName, method, constraints) { mutableStateOf<String?>(null) }
    val (advanced, main) = remember(specs) {
        specs.partition { it.path in setOf("comment", "tags", "private_routing") || it.path.startsWith("settings.") }
    }
    var expanded by remember(draft.type, method) { mutableStateOf(false) }
    val ttlHelp = "自定义 TTL 可填写 ${constraints.minTtl}–${constraints.maxTtl} 秒"
    val ttlError = "自定义 TTL 请输入 ${constraints.minTtl}–${constraints.maxTtl} 秒"
    val focus = LocalFocusManager.current
    val edit: (String, String) -> Unit = { path, value ->
        onDraftChange(draft.copy(edits = draft.edits + (path to value), customTtl = draft.customTtl || path == "ttl"))
    }
    val proxyAllowed = draft.type in constraints.proxyTypes && specs.any { it.path == "proxied" }
    val proxied = proxyAllowed && (draft.edits["proxied"] ?: draft.fields["proxied"]?.toString()) == "true"
    Column(modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(when (method) {
                    DnsWriteMethod.PATCH -> "编辑记录"
                    DnsWriteMethod.PUT -> "完整替换"
                    DnsWriteMethod.POST -> "添加记录"
                }, style = MaterialTheme.typography.titleMedium)
                val context = if (method == DnsWriteMethod.POST) zoneName else draft.name
                Text("${draft.type} · $context", Modifier.testTag("dns-editor-context"), style = MaterialTheme.typography.bodySmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { focus.clearFocus(); onCancel() }, enabled = !busy,
                modifier = Modifier.testTag("dns-form-cancel")) { Icon(Icons.Default.Close, "关闭编辑") }
        }
        HorizontalDivider()
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (schema == null) {
                SectionCard {
                    Text("${draft.type} 目前仅支持查看；尚无受信任的可写 Schema，请使用官方控制台编辑。",
                        Modifier.testTag("dns-readonly-reason"))
                    Text("记录名称：${draft.name}")
                    Text(draft.fields.toString(), style = MaterialTheme.typography.bodySmall)
                }
            } else {
                if (method != DnsWriteMethod.PATCH) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val quick = listOf("A", "AAAA", "CNAME", "TXT", "MX")
                        (quick.filter { it in DnsSchemas.types } + DnsSchemas.types.filter { it !in quick }.sorted()).forEach { type ->
                            FilterChip(
                                selected = draft.type == type,
                                onClick = {
                                    if (draft.type != type) {
                                        // Keep the owner name; every type-specific field/edit is discarded,
                                        // including identically named content/data fields from the old type.
                                        onDraftChange(DnsFormDraft(type = type, name = draft.name))
                                    }
                                },
                                label = { Text(type) },
                                modifier = Modifier.testTag("dns-type-$type"),
                            )
                        }
                    }
                    if (method == DnsWriteMethod.PUT) Text("完整替换将覆盖整条记录，未提供的属性可能恢复默认值。",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                @Composable fun Field(spec: DnsFormField) {
                    if (spec.path == "proxied" && !proxyAllowed) return
                    if (spec.path == "ttl" && proxied) {
                        Text("TTL 自动", style = MaterialTheme.typography.bodyMedium)
                        return
                    }
                    val value = draft.edits[spec.path] ?: draft.fields.at(spec.path)?.let {
                        if (it is JsonPrimitive) it.content else it.toString()
                    }.orEmpty()
                    val tag = "dns-${spec.path.replace('.', '-')}"
                    if (spec.path == "ttl") {
                        val seconds = value.ifBlank { "1" }
                        val custom = draft.customTtl || seconds !in ttlPresets
                        Text("TTL", style = MaterialTheme.typography.labelLarge)
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ttlPresets.forEach { (ttl, label) ->
                                FilterChip(selected = !custom && seconds == ttl,
                                    enabled = !busy && (ttl == "1" || ttl.toInt() in constraints.minTtl..constraints.maxTtl),
                                    onClick = {
                                        focus.clearFocus()
                                        onDraftChange(draft.copy(
                                            customTtl = false,
                                            lastCustomTtl = if (custom) value else draft.lastCustomTtl,
                                            edits = draft.edits + ("ttl" to ttl),
                                        ))
                                    }, label = { Text(label) }, modifier = Modifier.testTag("dns-ttl-$ttl"))
                            }
                            FilterChip(selected = custom, enabled = !busy, onClick = {
                                if (!custom) onDraftChange(draft.copy(customTtl = true, edits = draft.edits + ("ttl" to draft.lastCustomTtl)))
                            }, label = { Text("自定义") }, modifier = Modifier.testTag("dns-ttl-custom"))
                        }
                        if (!custom) return
                    }
                    if (spec.kind == "boolean") {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .toggleable(value == "true", role = Role.Switch, onValueChange = { edit(spec.path, it.toString()) })
                                .testTag(tag),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(dnsFieldLabel(spec.path, draft.type))
                                if (spec.path == "proxied") Text(if (proxied) "流量经 Cloudflare 代理" else "仅 DNS 直连解析",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = value == "true", onCheckedChange = null)
                        }
                    } else {
                        val numeric = spec.kind == "number" || spec.kind == "integer"
                        val fieldLabel = dnsFieldLabel(spec.path, draft.type)
                        // Reuse draft parsing for syntax feedback; the trusted validator still
                        // enforces record/schema/range constraints before any preview.
                        val fieldError = remember(spec, value, fieldLabel, spec.path in draft.edits) {
                            if (numeric && spec.path in draft.edits)
                                runCatching {
                                    DnsFormDraft(edits = mapOf(spec.path to value)).payload(listOf(spec), complete = false)
                                }.exceptionOrNull()?.let { "${fieldLabel}请输入有效数字；不会自动转换为 0" }
                            else null
                        }
                        OutlinedTextField(
                            value = value,
                            onValueChange = { edit(spec.path, it) },
                            label = { Text(fieldLabel) },
                            modifier = Modifier.fillMaxWidth().testTag(tag),
                            minLines = if (spec.path == "content" && draft.type == "TXT") 3 else 1,
                            maxLines = if (numeric) 1 else 4,
                            singleLine = numeric,
                            isError = fieldError != null || (spec.path == "ttl" && error == ttlError),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text,
                                imeAction = if (numeric) ImeAction.Done else ImeAction.Default,
                            ),
                            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                            supportingText = if (spec.path == "ttl" && error == ttlError) ({
                                Text(ttlError, Modifier.testTag("dns-form-error"))
                            }) else if (fieldError != null) ({ Text(fieldError) })
                                else if (spec.path == "ttl") ({ Text(ttlHelp) })
                                else if (spec.kind == "array") ({ Text("仅编辑此字段的 JSON 数组，例如 [\"team:dns\"]") })
                                else if (spec.path == "content" && draft.type == "TXT") ({ Text("保留空格、引号和换行") })
                                else if (spec.choices.isNotEmpty()) ({ Text("允许值：${spec.choices.joinToString()}") })
                                else null,
                        )
                    }
                }

                SectionCard {
                    OutlinedTextField(draft.name, { onDraftChange(draft.copy(name = it)) },
                        label = { Text("主机名") },
                        supportingText = { Text("@ 表示根域名，也可填写相对名称") },
                        modifier = Modifier.fillMaxWidth().testTag("dns-name"), maxLines = 3)
                    main.filterNot { it.path == "proxied" || it.path == "ttl" }
                        .sortedBy { if (it.path == "content" || it.path.startsWith("data.")) 0 else 1 }
                        .forEach { Field(it) }
                }
                val delivery = main.filter { it.path == "ttl" || (it.path == "proxied" && proxyAllowed) }
                if (delivery.isNotEmpty()) SectionCard {
                    delivery.sortedBy { it.path == "ttl" }.forEach { Field(it) }
                }
                if (advanced.isNotEmpty()) SectionCard {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("dns-advanced")
                            .clickable(enabled = !busy, role = Role.Button) {
                                focus.clearFocus()
                                expanded = !expanded
                            }
                            .semantics { stateDescription = if (expanded) "已展开" else "已收起" },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("高级选项", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                    }
                    if (expanded) advanced.forEach { Field(it) }
                }
                if (method == DnsWriteMethod.PATCH) {
                    Text("仅修改已编辑的字段。", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (onReplace != null) {
                        TextButton(onClick = { focus.clearFocus(); onReplace() }, enabled = !busy,
                            modifier = Modifier.testTag("dns-switch-replace")) {
                            Text("更换类型 · 完整替换将覆盖整条记录，未填项将恢复默认值")
                        }
                    } else Text("此记录无法完整替换。", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        error?.takeUnless { it == ttlError }?.let { Text(it, Modifier.fillMaxWidth().heightIn(max = 90.dp).verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp).testTag("dns-form-error"), color = MaterialTheme.colorScheme.error) }
        Button(onClick = {
            focus.clearFocus()
            val validated = try {
                if (!proxied && draft.customTtl) {
                    require(draft.edits["ttl"]?.toIntOrNull()?.let { it in constraints.minTtl..constraints.maxTtl } == true) {
                        ttlError
                    }
                }
                validateDnsInput(zoneName, DnsRecordInput(draft.type, draft.name,
                    (if (proxied) draft.copy(edits = draft.edits + ("ttl" to "1")) else draft)
                        .payload(specs, complete = method != DnsWriteMethod.PATCH)), constraints, method)
            } catch (failure: IllegalArgumentException) {
                error = failure.message ?: "请检查记录字段"; null
            } catch (failure: CloudException) {
                error = failure.message ?: "请检查记录字段"; null
            }
            if (validated != null) onPreview(validated)
            else if (advanced.any { it.path in draft.edits }) expanded = true
        }, enabled = schema != null && !busy, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            .heightIn(min = 48.dp).testTag("dns-preview")) {
            Text(actionLabel)
        }
    }
}
