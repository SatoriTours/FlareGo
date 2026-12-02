package com.flarego.ui.registrar

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flarego.core.model.AccountScope
import com.flarego.core.model.CloudFailureCode
import com.flarego.core.model.RegistrarDomain
import com.flarego.core.model.RegistrarIntent
import com.flarego.core.model.RegistrarSearch
import com.flarego.ui.DirectoryGroup
import com.flarego.ui.DirectoryHeading
import com.flarego.ui.Notice

/**
 * Registrar section at the bottom of the Domains directory ("注册与续费"):
 * shows Cloudflare-registered domains for renewal, or the explicit permission row / non-permission error.
 * Buying/searching new domains is initiated from the Domains top-bar "+" menu, not a permanent row here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RegistrarDirectorySection(
    state: RegistrarSearch?,
    query: String,
    onOpenSearch: () -> Unit = {},
    onOpenRenew: (String) -> Unit,
    onIntent: (RegistrarIntent) -> Unit,
    modifier: Modifier = Modifier,
    expectedScope: AccountScope? = state?.scope,
) {
    val alignedState = state?.takeIf { expectedScope == null || it.scope == expectedScope }
    val ownedPermissionDenied = isOwnedListPermissionDenied(alignedState)
    val trimmedQuery = query.trim()
    val owned = remember(alignedState?.owned, trimmedQuery) {
        val list = alignedState?.owned.orEmpty()
        if (trimmedQuery.isEmpty()) list
        else list.filter { it.name.contains(trimmedQuery, ignoreCase = true) }
    }
    var showPermissionSheet by remember(expectedScope, alignedState?.scope) { mutableStateOf(false) }
    var awaitingRetry by remember(expectedScope, alignedState?.scope) { mutableStateOf(false) }
    var retryStatus by remember(expectedScope, alignedState?.scope) { mutableStateOf<String?>(null) }

    LaunchedEffect(
        alignedState?.scope,
        alignedState?.loadingOwned,
        alignedState?.ownedError,
        alignedState?.ownedErrorCode,
    ) {
        if (alignedState == null) {
            showPermissionSheet = false
            awaitingRetry = false
            retryStatus = null
            return@LaunchedEffect
        }
        if (alignedState.loadingOwned) return@LaunchedEffect
        if (!isOwnedListPermissionDenied(alignedState)) {
            showPermissionSheet = false
            awaitingRetry = false
            retryStatus = null
        } else if (awaitingRetry) {
            awaitingRetry = false
            retryStatus = "仍无读取权限，请检查 Token 权限或账号范围后重试。"
        }
    }

    val nonPermissionError = if (ownedPermissionDenied) null else alignedState?.ownedError
    val showSection = alignedState != null && (ownedPermissionDenied || owned.isNotEmpty() || nonPermissionError != null)

    if (showSection) {
        Column(modifier.fillMaxWidth()) {
            DirectoryHeading("注册与续费", Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
            if (ownedPermissionDenied) {
                DirectoryGroup(Modifier.padding(horizontal = 16.dp).testTag("registrar-directory-group")) {
                    RegistrarOwnedPermissionRow(
                        onClick = {
                            retryStatus = null
                            awaitingRetry = false
                            showPermissionSheet = true
                        },
                    )
                }
            } else {
                if (owned.isNotEmpty()) {
                    DirectoryGroup(Modifier.padding(horizontal = 16.dp).testTag("registrar-directory-group")) {
                        owned.forEachIndexed { index, domain ->
                            RegistrarDirectoryRow(
                                title = domain.name,
                                subtitle = ownedDomainSubtitle(domain),
                                showDivider = index < owned.lastIndex,
                                onClick = { onOpenRenew(domain.name) },
                                modifier = Modifier.testTag("registrar-owned-${domain.name}"),
                            )
                        }
                    }
                }
                nonPermissionError?.let { err ->
                    Box(Modifier.padding(horizontal = 20.dp, vertical = 4.dp).testTag("registrar-owned-error")) {
                        Notice(err, onRetry = { onIntent(RegistrarIntent.LoadOwned) })
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }

    if (showPermissionSheet && alignedState != null) {
        val dismissSheet = {
            showPermissionSheet = false
            awaitingRetry = false
            retryStatus = null
        }
        ModalBottomSheet(
            onDismissRequest = dismissSheet,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp)
                    .testTag("registrar-owned-permission-sheet"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "已注册域名",
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    "当前 Token 无法读取这个账号的注册域名列表。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    "请检查 Token 的读取权限和账号范围，调整后再重新读取。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (alignedState.loadingOwned) {
                    LinearProgressIndicator(
                        Modifier
                            .fillMaxWidth()
                            .testTag("registrar-owned-permission-loading"),
                    )
                }
                retryStatus?.takeUnless { alignedState.loadingOwned }?.let { status ->
                    Text(
                        status,
                        modifier = Modifier
                            .testTag("registrar-owned-permission-status")
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(
                        onClick = dismissSheet,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("registrar-owned-permission-close"),
                    ) {
                        Text("关闭")
                    }
                    FilledTonalButton(
                        onClick = {
                            awaitingRetry = true
                            retryStatus = null
                            onIntent(RegistrarIntent.LoadOwned)
                        },
                        enabled = !alignedState.loadingOwned,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("registrar-owned-permission-retry"),
                    ) {
                        Text("重新读取")
                    }
                }
            }
        }
    }
}

@Composable
private fun RegistrarOwnedPermissionRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val stacked = LocalDensity.current.fontScale >= 1.5f
    val light = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val badgeBg = if (light) Color(0xFFF5F1E8) else MaterialTheme.colorScheme.tertiaryContainer
    val badgeFg = if (light) Color(0xFF725F3D) else MaterialTheme.colorScheme.onTertiaryContainer
    val badge: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .background(badgeBg, RoundedCornerShape(7.dp))
                .padding(horizontal = 7.dp, vertical = 3.dp)
                .testTag("registrar-owned-permission-badge"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                Icons.Outlined.Lock,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = badgeFg,
            )
            Text(
                "需授权",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = badgeFg,
                maxLines = 1,
            )
        }
    }

    Row(
        modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("registrar-owned-permission-row"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (stacked) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "已注册域名",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                badge()
            }
        } else {
            Text(
                "已注册域名",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            badge()
        }
        Icon(
            Icons.Outlined.ChevronRight,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

internal fun isOwnedListPermissionDenied(state: RegistrarSearch?): Boolean =
    state != null && state.ownedErrorCode == CloudFailureCode.PERMISSION_REQUIRED

@Composable
private fun RegistrarDirectoryRow(
    title: String,
    subtitle: String,
    showDivider: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val stacked = LocalDensity.current.fontScale >= 1.5f
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (stacked) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Text(
                    title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                Icons.Outlined.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 16.dp),
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
        }
    }
}

/**
 * Domain renewal guidance page: real accounts jump to Cloudflare official console and re-check
 * expiry on return; demo accounts clearly show a path preview dialog without external payment.
 */
@Composable
fun DomainRenewPage(
    domainName: String,
    state: RegistrarSearch,
    onIntent: (RegistrarIntent) -> Unit,
    onOpenConsole: () -> Unit,
    demo: Boolean = false,
    modifier: Modifier = Modifier,
    expectedScope: AccountScope? = state.scope,
) {
    val scopeAligned = expectedScope == null || state.scope == expectedScope
    if (!scopeAligned) {
        Column(
            modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .testTag("registrar-scope-mismatch"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(
                "正在切换账号域名信息…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    val uriHandler = LocalUriHandler.current
    val domain = remember(state.owned, domainName) {
        state.owned.firstOrNull { it.name.equals(domainName, ignoreCase = true) }
            ?: RegistrarDomain(name = domainName, expiresAt = null, autoRenew = null, status = "")
    }
    var showDemoSheet by remember(state.scope, domainName) { mutableStateOf(false) }
    var browserError by remember(state.scope, domainName) { mutableStateOf<String?>(null) }

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (demo) {
            Text(
                "示例 · 未调用云 API · 不会扣款或修改云端",
                modifier = Modifier.testTag("registrar-renew-demo-note"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }

        DirectoryHeading(domain.name, Modifier.testTag("registrar-renew-domain"))

        DirectoryGroup {
            RegistrarKeyValueRow(
                label = "注册商",
                value = "Cloudflare Registrar",
                showDivider = true,
            )
            RegistrarKeyValueRow(
                label = "到期日",
                value = formatExpiryDate(domain.expiresAt),
                valueTag = "registrar-renew-expiry",
                showDivider = true,
            )
            RegistrarKeyValueRow(
                label = "自动续费",
                value = when (domain.autoRenew) {
                    true -> "开启"
                    false -> "关闭"
                    null -> "未提供"
                },
                valueTag = "registrar-renew-autorenew",
                showDivider = domain.status.isNotBlank(),
            )
            if (domain.status.isNotBlank()) {
                RegistrarKeyValueRow(
                    label = "状态",
                    value = domain.status,
                    showDivider = false,
                )
            }
        }

        Text(
            "续费须在官方控制台完成：选择 ${domain.name} → Manage → Renew/Extend Domain，核对年限、费用后付款；返回应用后点击「刷新到期日」核对结果。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (state.loadingOwned || state.busy) {
            LinearProgressIndicator(
                Modifier
                    .fillMaxWidth()
                    .testTag("registrar-renew-loading"),
            )
        }

        matchedRenewalNoticeFor(state, domain.name)?.let { notice ->
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("registrar-renewal-notice"),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Text(
                    notice,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }

        state.ownedError?.let { err ->
            Box(Modifier.testTag("registrar-renew-error")) {
                Notice(err, onRetry = { onIntent(RegistrarIntent.RefreshExpiry(domain.name)) })
            }
        }

        state.error?.takeIf { it != state.ownedError }?.let { err ->
            Notice(err)
        }

        browserError?.let { err ->
            Text(
                err,
                modifier = Modifier.testTag("registrar-renew-browser-error"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = {
                    if (demo) {
                        showDemoSheet = true
                    } else {
                        val url = state.consoleUrl?.takeIf { it.startsWith("https://") }
                        if (url != null) {
                            browserError = try {
                                uriHandler.openUri(url)
                                null
                            } catch (_: Exception) {
                                "无法打开浏览器，请手动访问 Cloudflare 控制台完成续费。"
                            }
                        } else {
                            onOpenConsole()
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("registrar-renew-console"),
            ) {
                Text("去 Cloudflare 续费 ↗")
            }

            OutlinedButton(
                onClick = { onIntent(RegistrarIntent.RefreshExpiry(domain.name)) },
                enabled = !state.loadingOwned && !state.busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("registrar-refresh-expiry"),
            ) {
                Text("刷新到期日")
            }
        }
    }

    if (showDemoSheet) {
        Dialog(
            onDismissRequest = { showDemoSheet = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .widthIn(max = 420.dp)
                    .testTag("registrar-demo-renew-sheet"),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        "官方控制台 · 路径示意",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    )
                    Text(
                        "真实应用将打开 Cloudflare 官方域名管理页。在此仅模拟完成续费后返回，App 不会根据跳转判断续费成功；返回后请点击「刷新到期日」核对到期日是否更新。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                showDemoSheet = false
                                onIntent(RegistrarIntent.DemoRenew(domain.name))
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("registrar-demo-renew-confirm"),
                        ) {
                            Text("模拟已付款并返回")
                        }
                        TextButton(
                            onClick = { showDemoSheet = false },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("registrar-demo-renew-cancel"),
                        ) {
                            Text("取消")
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RegistrarKeyValueRow(
    label: String,
    value: String,
    showDivider: Boolean,
    valueTag: String? = null,
) {
    val stacked = LocalDensity.current.fontScale >= 1.5f
    Column(Modifier.fillMaxWidth()) {
        if (stacked) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    value,
                    modifier = if (valueTag != null) Modifier.testTag(valueTag) else Modifier,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        } else {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 46.dp)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 12.dp),
                )
                Text(
                    value,
                    modifier = (if (valueTag != null) Modifier.testTag(valueTag) else Modifier),
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        if (showDivider) {
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
        }
    }
}

internal fun ownedDomainSubtitle(domain: RegistrarDomain): String =
    "到期日 ${formatExpiryDate(domain.expiresAt)} · 续费"

internal fun matchedRenewalNoticeFor(state: RegistrarSearch, domainName: String): String? {
    val notice = state.renewalNotice?.takeIf { it.isNotBlank() } ?: return null
    val ownerDomain = state.renewalNoticeDomain?.takeIf { it.isNotBlank() } ?: return null
    return notice.takeIf { ownerDomain.equals(domainName, ignoreCase = true) }
}

internal fun formatExpiryDate(expiresAt: String?): String {
    val raw = expiresAt?.trim().orEmpty()
    if (raw.isEmpty()) return "未提供"
    return if (raw.length >= 10 && raw[4] == '-' && raw[7] == '-' && (raw.length == 10 || raw[10] == 'T')) {
        raw.substring(0, 10)
    } else {
        raw
    }
}
