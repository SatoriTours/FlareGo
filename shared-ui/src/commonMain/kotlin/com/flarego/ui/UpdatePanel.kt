package com.flarego.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flarego.core.updates.*

private const val MaxUpdateNotesChars = 12_000

private fun formatVersionLabel(versionName: String): String =
    if (versionName.startsWith("v", ignoreCase = true)) versionName else "v$versionName"

private fun isInstallGuidanceMessage(message: String): Boolean =
    message == "下载完成，等待系统安装确认" ||
        message == "请在系统安装器中确认更新" ||
        message == "请允许 FlareGo 安装更新，然后返回应用确认"

internal fun isNormalUpdateMessage(state: UpdateState): Boolean {
    val msg = state.message
    return msg.isBlank() ||
        msg == "可检查并安装 GitHub 发布的更新" ||
        msg == "正在检查更新…" ||
        msg == "当前已是此通道的最新版本" ||
        msg == "正在下载并校验安装包…" ||
        isInstallGuidanceMessage(msg) ||
        (state.available != null && msg == "发现 ${state.available!!.versionName}，可下载更新")
}

@Composable
fun UpdatePanel(controller: UpdateController, onFeedback: ((String) -> Unit)? = null) {
    AccountsGroup { UpdateDeviceRows(controller, onFeedback) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UpdateDeviceRows(
    controller: UpdateController,
    onFeedback: ((String) -> Unit)? = null,
) {
    val state by controller.state.collectAsState()
    var notesOpen by rememberSaveable { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var manualCheckToastPending by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.busy, state.available, state.message) {
        if (!state.busy && manualCheckToastPending) {
            manualCheckToastPending = false
            if (state.available == null && state.message == "当前已是此通道的最新版本") {
                onFeedback?.invoke("已是最新版本 · v${state.installedName}")
            }
        }
    }

    val available = state.available
    val hasError = !state.busy && !isNormalUpdateMessage(state)
    val hasInstallGuidance = !state.busy && isInstallGuidanceMessage(state.message)
    val showFeedbackStrip = state.busy || hasError || hasInstallGuidance
    val updateRowTag = if (available != null) "download-update" else "check-update"
    val stacked = LocalDensity.current.fontScale >= 1.5f
    val infoTint = if (MaterialTheme.colorScheme.surface.luminance() > .5f) Color(0xFF5A6B5C)
    else MaterialTheme.colorScheme.onSurfaceVariant

    val trailingStatus: @Composable () -> Unit = {
        when {
            state.busy && state.progress != null -> {
                val pct = (state.progress!! * 100).toInt().coerceIn(0, 100)
                AccountsTailText(if (pct >= 100) "校验中…" else "下载中 $pct%")
            }
            state.busy -> AccountsTailText("检查中…")
            available != null && hasError -> AccountsStatusPill("重试更新", AccountPillTone.ERROR)
            available != null ->
                AccountsStatusPill(
                    "更新至 ${formatVersionLabel(available.versionName)}",
                    AccountPillTone.LIVE,
                )
            hasError ->
                Text(
                    "重试检查",
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.error,
                )
            state.message == "当前已是此通道的最新版本" -> AccountsTailText("已是最新")
            else -> AccountsTailText("检查更新")
        }
    }

    Column(Modifier.fillMaxWidth().testTag("update-row-container")) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 52.dp)
                    .clickable(
                        enabled = !state.busy,
                        role = Role.Button,
                        onClick = {
                            if (available != null) {
                                controller.download()
                            } else {
                                manualCheckToastPending = true
                                controller.check()
                            }
                        },
                    )
                    .padding(
                        start = 13.dp,
                        end = if (available != null) 4.dp else 13.dp,
                        top = 10.dp,
                        bottom = 10.dp,
                    )
                    .testTag(updateRowTag),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AccountsDeviceIcon(Icons.Outlined.Download)
                Column(
                    Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        "应用更新",
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = if (stacked) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (stacked) {
                        Box(Modifier.padding(top = 4.dp)) { trailingStatus() }
                    }
                }
                if (!stacked) {
                    trailingStatus()
                }
            }
            if (available != null) {
                IconButton(
                    onClick = { notesOpen = true },
                    modifier = Modifier
                        .padding(end = 2.dp)
                        .size(48.dp)
                        .testTag("update-notes-button"),
                ) {
                    Icon(
                        Icons.Outlined.Info,
                        contentDescription = "更新说明",
                        modifier = Modifier.size(18.dp),
                        tint = infoTint,
                    )
                }
            }
        }
        if (showFeedbackStrip) {
            Column(
                Modifier.fillMaxWidth()
                    .padding(start = 48.dp, end = 14.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (state.busy) {
                    state.progress?.let {
                        LinearProgressIndicator(
                            progress = { it },
                            modifier = Modifier.fillMaxWidth().testTag("update-progress"),
                        )
                    } ?: LinearProgressIndicator(
                        Modifier.fillMaxWidth().testTag("update-progress"),
                    )
                    Muted(state.message)
                } else {
                    Text(
                        state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (hasError) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = if (hasError) Modifier.testTag("update-error-message") else Modifier,
                    )
                }
            }
        }
    }

    AccountsRowDivider()

    AccountsActionRow(
        title = "应用更新设置",
        leading = { AccountsDeviceIcon(Icons.Outlined.Tune) },
        trailing = { AccountsTailText(state.preferences.channel.label) },
        showChevron = true,
        modifier = Modifier.testTag("update-settings-row"),
        onClick = { settingsOpen = true },
    )

    if (settingsOpen) {
        ModalBottomSheet(
            onDismissRequest = { settingsOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp)
                    .testTag("update-settings-sheet"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "应用更新设置",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "更新通道",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = accountsSectionTitleColor(),
                    )
                    AccountsGroup(Modifier.selectableGroup()) {
                        UpdateChannel.entries.forEachIndexed { index, channel ->
                            val selected = state.preferences.channel == channel
                            Row(
                                Modifier.fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .selectable(
                                        selected = selected,
                                        enabled = !state.busy,
                                        role = Role.RadioButton,
                                        onClick = { controller.setChannel(channel) },
                                    )
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                                    .testTag("update-channel-${channel.key}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    channel.label,
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyLarge.copy(
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    ),
                                    color = if (selected) accountsActionColor()
                                    else MaterialTheme.colorScheme.onSurface,
                                )
                                if (selected) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = null,
                                        tint = accountsActionColor(),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            if (index < UpdateChannel.entries.lastIndex) AccountsRowDivider()
                        }
                    }
                    if (state.preferences.channel == UpdateChannel.SNAPSHOT) {
                        Muted("最新提交可能包含开发中的功能。")
                    }
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        "自动检查更新",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Switch(
                        checked = state.preferences.automatic,
                        onCheckedChange = controller::setAutomatic,
                        enabled = !state.busy,
                        modifier = Modifier.testTag("update-auto-switch"),
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    FilledTonalButton(
                        onClick = { settingsOpen = false },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("update-settings-done"),
                    ) {
                        Text("完成")
                    }
                }
            }
        }
    }

    if (notesOpen) {
        AlertDialog(
            onDismissRequest = { notesOpen = false },
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("更新说明")
                    available?.let { update ->
                        Muted("${update.versionName} · ${(update.apk.size / 1024 / 1024)} MB")
                    }
                }
            },
            text = {
                val notes = state.available?.notes.orEmpty()
                Column(
                    Modifier.fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(notes.take(MaxUpdateNotesChars).ifBlank { "此版本未提供更新说明" })
                    if (notes.length > MaxUpdateNotesChars) {
                        Spacer(Modifier.height(8.dp))
                        Muted("说明过长，仅显示前 12000 个字符")
                    }
                }
            },
            confirmButton = { TextButton({ notesOpen = false }) { Text("关闭") } },
        )
    }
}
