package com.flarego.ui.dns

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.Alignment
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.flarego.core.application.dns.DnsChangePreview as Preview
import com.flarego.core.application.dns.DnsWriteMode
import com.flarego.ui.SectionCard
import kotlinx.serialization.json.*

data class DnsPreviewTarget(val connection: String, val account: String, val zone: String, val recordId: String? = null)
data class DnsPreviewField(val path: String, val before: String?, val after: String?)

private fun displayValue(path: String, value: String): String = when {
    value.isEmpty() -> "（空字符串）"
    path == "ttl" -> if (value == "1") "自动" else "$value 秒"
    path == "proxied" || path == "private_routing" || path.startsWith("settings.") -> when (value) {
        "true" -> "开启"
        "false" -> "关闭"
        else -> value
    }
    path == "tags" -> runCatching {
        Json.parseToJsonElement(value).jsonArray.joinToString("、") { it.jsonPrimitive.content }.ifEmpty { "无标签" }
    }.getOrDefault(value)
    else -> value
}

@Composable
fun DnsChangePreview(
    preview: Preview,
    target: DnsPreviewTarget,
    onConfirm: () -> Unit,
    onBack: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    fields: List<DnsPreviewField> = emptyList(),
    recordType: String = "",
) {
    Column(modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            Text("确认 DNS 变更", style = MaterialTheme.typography.titleLarge)
        }
        Text(when (preview.mode) {
            DnsWriteMode.CREATE -> "POST 创建记录"
            DnsWriteMode.PATCH -> "PATCH 差量修改"
            DnsWriteMode.REPLACE -> "PUT 完整替换"
            DnsWriteMode.DELETE -> "DELETE 删除记录"
        }, Modifier.testTag("dns-preview-mode"), style = MaterialTheme.typography.titleMedium)
        SectionCard {
            Text("连接：${target.connection}\n账号：${target.account}\nZone：${target.zone}\n记录：${preview.recordName}" +
                (target.recordId?.let { "\n记录 ID：$it" } ?: ""), Modifier.testTag("dns-preview-target"))
            Text(when (preview.mode) {
                DnsWriteMode.CREATE -> "将在以上目标创建新记录。"
                DnsWriteMode.PATCH -> "仅更新下方有变动的字段，其余保持原值。"
                DnsWriteMode.REPLACE -> "PUT 将完整替换此记录；未提供的可写属性可能恢复默认值，请单独确认。"
                DnsWriteMode.DELETE -> "将删除以上目标记录，可能中断依赖它的服务。"
            }, Modifier.testTag("dns-preview-semantics"))
        }
        SectionCard {
            Text("变更字段", style = MaterialTheme.typography.titleMedium)
            // Core lists top-level keys; the comparison contains the actual changed leaves.
            if (fields.isEmpty()) preview.changedFields.sorted().forEach { Text(dnsFieldLabel(it, recordType)) }
            fields.forEach { field ->
                Text(if (field.path == "ttl") "TTL" else dnsFieldLabel(field.path, recordType),
                    style = MaterialTheme.typography.titleSmall)
                if (preview.mode != DnsWriteMode.CREATE) {
                    Text("变更前：\n${field.before?.let { displayValue(field.path, it) } ?: "未提供"}")
                }
                val omitted = when (preview.mode) {
                    DnsWriteMode.PATCH -> "未提供（保持原值）"
                    DnsWriteMode.REPLACE -> "未提供（可能恢复默认值）"
                    DnsWriteMode.CREATE -> "未提供（使用默认值）"
                    DnsWriteMode.DELETE -> "删除记录"
                }
                val after = field.after?.let { displayValue(field.path, it) } ?: omitted
                Text(if (preview.mode == DnsWriteMode.CREATE) after else "变更后：\n$after")
            }
        }
        Text("Cloudflare 不提供原子条件更新（CAS）。即使提交前已重新读取，其他人仍可能在读取与提交之间修改记录。",
            Modifier.testTag("dns-preview-cas"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        // Suppress only the two exact notices already rendered above. Preserve additional safety warnings.
        preview.warnings.forEach { warning ->
            if (warning == "预提交回读不构成强原子并发保证；Cloudflare 未提供 CAS，读取与提交之间仍可能发生竞争。") return@forEach
            if (preview.mode == DnsWriteMode.REPLACE && warning == "PUT 将完整替换记录；未提供的可写属性可能恢复默认值，须单独确认。") return@forEach
            Text(warning, color = MaterialTheme.colorScheme.error)
        }
        Button(onClick = onConfirm, modifier = Modifier.fillMaxWidth().testTag("dns-preview-confirm")) { Text("确认提交") }
        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth().testTag("dns-preview-back")) { Text("返回编辑") }
        TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().testTag("dns-preview-cancel")) { Text("取消") }
    }
}
