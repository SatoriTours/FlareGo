package com.flarego.ui.registrar

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flarego.core.model.AccountScope
import com.flarego.core.model.RegistrarCandidate
import com.flarego.core.model.RegistrarIntent
import com.flarego.core.model.RegistrarQuote
import com.flarego.core.model.RegistrarSearch
import com.flarego.core.model.RegistrarStage
import com.flarego.ui.DirectoryGroup
import com.flarego.ui.DirectoryHeading
import com.flarego.ui.EmptyState
import com.flarego.ui.Notice

@Composable
fun DomainRegisterPage(
    state: RegistrarSearch,
    onIntent: (RegistrarIntent) -> Unit,
    onOpenConsole: () -> Unit,
    demo: Boolean = false,
    accountName: String? = null,
    expectedScope: AccountScope? = state.scope,
) {
    val scopeAligned = expectedScope == null || state.scope == expectedScope
    if (!scopeAligned) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .testTag("registrar-scope-mismatch"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(
                "正在切换账号…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    val scopeKey = "${state.scope?.connectionId.orEmpty()}:${state.scope?.accountId.orEmpty()}"
    var queryText by rememberSaveable(scopeKey) { mutableStateOf(state.keyword) }

    LaunchedEffect(scopeKey) {
        queryText = state.keyword
    }

    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val submitSearch = {
        val text = queryText.trim()
        if (text.isNotEmpty()) {
            keyboard?.hide()
            focusManager.clearFocus()
            onIntent(RegistrarIntent.Query(text))
        }
    }

    val normalizedInput = remember(queryText) { normalizeForComparison(queryText) }
    val normalizedSubmitted = remember(state.keyword) { normalizeForComparison(state.keyword) }
    val hasFreshResults = normalizedSubmitted.isNotEmpty() && normalizedInput == normalizedSubmitted

    val ownedExactMatch = remember(state.owned, normalizedSubmitted) {
        if (normalizedSubmitted.isEmpty()) null
        else state.owned.firstOrNull { it.name.equals(normalizedSubmitted, ignoreCase = true) }
    }

    val activeSheetDomain = state.selectedName

    val dismissSheet = {
        if (state.selectedName != null) {
            onIntent(RegistrarIntent.Dismiss)
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (demo) {
            Text(
                "示例 · 未调用云 API",
                modifier = Modifier
                    .padding(horizontal = 20.dp, vertical = 6.dp)
                    .testTag("registrar-demo-banner"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }

        // 统一圆角搜索栏（键盘搜索键与搜索按钮均可触发）
        OutlinedTextField(
            value = queryText,
            onValueChange = { queryText = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .heightIn(min = 48.dp)
                .semantics { contentDescription = "域名或关键词" }
                .testTag("registrar-search-field"),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surface,
                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            ),
            placeholder = {
                Text(
                    "输入域名或关键词",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                imeAction = ImeAction.Search,
                autoCorrectEnabled = false,
                capitalization = KeyboardCapitalization.None,
            ),
            keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
            trailingIcon = {
                IconButton(
                    onClick = submitSearch,
                    modifier = Modifier
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("registrar-search-submit"),
                ) {
                    Icon(Icons.Default.Search, contentDescription = "搜索域名", modifier = Modifier.size(20.dp))
                }
            },
        )

        if (state.searching) {
            LinearProgressIndicator(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .testTag("registrar-searching"),
            )
        }

        // 无弹窗时展示搜索/跳转错误；弹窗打开时错误归属弹窗内部
        val inlineError = state.error?.takeIf {
            activeSheetDomain == null && (hasFreshResults || state.keyword.isBlank())
        }
        if (inlineError != null) {
            Box(Modifier.padding(horizontal = 20.dp, vertical = 4.dp).testTag("registrar-error")) {
                Notice(
                    inlineError,
                    onRetry = if (state.keyword.isNotBlank() && state.results.isEmpty()) ({ onIntent(RegistrarIntent.Retry) }) else null,
                )
            }
        }

        val primaryRows = remember(state, hasFreshResults, ownedExactMatch) {
            when {
                state.unsupported -> emptyList()
                !state.searching && hasFreshResults && state.results.isEmpty() && ownedExactMatch != null && state.error == null ->
                    listOf(resolveRegistrarEntry(ownedExactMatch.name, state))
                hasFreshResults && state.results.isNotEmpty() ->
                    state.results.map { candidate -> resolveRegistrarEntry(candidate.name, state, candidate) }
                else -> emptyList()
            }
        }
        val primaryActionByName = remember(primaryRows) {
            primaryRows.associate { it.name.lowercase() to it.action }
        }
        val persistedOrderRows = remember(state, primaryActionByName) {
            state.orders.keys
                .sortedBy { it.lowercase() }
                .map { orderName -> resolveRegistrarEntry(orderName, state) }
                .filter { orderSpec -> primaryActionByName[orderSpec.name.lowercase()] != orderSpec.action }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).testTag("registrar-results-list"),
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                state.unsupported -> {
                    item(key = "unsupported") {
                        Box(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                            EmptyState(
                                title = "域名搜索需要具备 Registrar 读取权限",
                                subtitle = state.error ?: "当前连接未启用域名搜索或购买：API Token 需配置 Cloudflare Registrar 权限，或前往官方控制台搜索与注册。",
                                action = "打开 Cloudflare 控制台",
                                onAction = onOpenConsole,
                                modifier = Modifier.fillMaxWidth().testTag("registrar-unsupported"),
                            )
                        }
                    }
                }
                !hasFreshResults && !state.searching -> {
                    item(key = "idle") {
                        Column(
                            Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                if (queryText.isBlank()) "试试 example，或输入完整域名。"
                                else "按搜索键查询「${queryText.trim()}」候选域名。",
                                modifier = Modifier.testTag("registrar-idle-hint"),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (demo) {
                                Text(
                                    "示例账号，不会扣款或修改云端。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                !state.searching && hasFreshResults && primaryRows.isEmpty() && state.error == null -> {
                    item(key = "empty") {
                        Box(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                            EmptyState(
                                title = "未找到匹配的域名",
                                subtitle = if (demo) "更换关键词或后缀再试。示例可检索 example。"
                                else "更换关键词或后缀再试，或前往官方控制台搜索。",
                                action = if (!demo) "打开 Cloudflare 控制台" else null,
                                onAction = onOpenConsole,
                                modifier = Modifier.fillMaxWidth().testTag("registrar-empty"),
                            )
                        }
                    }
                }
                primaryRows.isNotEmpty() -> {
                    item(key = "results-heading") {
                        DirectoryHeading(
                            if (primaryRows.size == 1) "搜索结果" else "搜索结果 · ${primaryRows.size} 个",
                            Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                        )
                    }
                    item(key = "results-group") {
                        DirectoryGroup(Modifier.padding(horizontal = 16.dp)) {
                            primaryRows.forEachIndexed { index, spec ->
                                RegistrarResultRow(
                                    spec = spec,
                                    showDivider = index < primaryRows.lastIndex,
                                    onClick = { spec.toIntent()?.let(onIntent) },
                                    modifier = Modifier.testTag("registrar-result-${spec.name}"),
                                )
                            }
                        }
                    }
                    if (state.results.isNotEmpty()) {
                        item(key = "results-hint") {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    "点选域名查看当前价格，不会立即扣款。",
                                    modifier = Modifier.testTag("registrar-results-hint"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (demo) {
                                    Text(
                                        "示例账号，不会扣款或修改云端。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (persistedOrderRows.isNotEmpty()) {
                item(key = "persisted-orders") {
                    PersistedOrdersSection(
                        rows = persistedOrderRows,
                        onIntent = onIntent,
                    )
                }
            }
        }
    }

    if (activeSheetDomain != null) {
        RegistrarActionSheet(
            domainName = activeSheetDomain,
            state = state,
            accountName = accountName,
            demo = demo,
            onIntent = onIntent,
            onDismiss = dismissSheet,
            onOpenConsole = onOpenConsole,
        )
    }
}

internal enum class RegistrarRowAction {
    OPEN_ORDER,
    OPEN_DNS,
    QUOTE,
    NONE,
}

internal data class RegistrarRowSpec(
    val name: String,
    val subtitle: String,
    val statusText: String,
    val highlight: Boolean,
    val action: RegistrarRowAction,
) {
    val clickable: Boolean get() = action != RegistrarRowAction.NONE
    fun toIntent(): RegistrarIntent? = when (action) {
        RegistrarRowAction.OPEN_ORDER -> RegistrarIntent.Select(name)
        RegistrarRowAction.OPEN_DNS -> RegistrarIntent.OpenDns(name)
        RegistrarRowAction.QUOTE -> RegistrarIntent.Select(name)
        RegistrarRowAction.NONE -> null
    }
}

/**
 * Single source of truth for candidate, owned-exact, and persisted-order rows:
 * drives copy, click intent, and equivalent-action deduplication from one order-first rule.
 */
internal fun resolveRegistrarEntry(
    name: String,
    state: RegistrarSearch,
    candidate: RegistrarCandidate? = null,
): RegistrarRowSpec {
    val stage = state.orders.findStage(name)
    val actionHint = state.orderActionHints.findHint(name)
    val ownedDomain = state.owned.firstOrNull { it.name.equals(name, ignoreCase = true) }
    val ownedActive = ownedDomain != null && ownedDomain.status.equals("active", ignoreCase = true)

    if (stage != null) {
        return when (stage) {
            RegistrarStage.SUCCEEDED -> RegistrarRowSpec(
                name = name,
                subtitle = "已注册 · 管理 DNS",
                statusText = "管理 DNS",
                highlight = true,
                action = RegistrarRowAction.OPEN_DNS,
            )
            RegistrarStage.PENDING -> RegistrarRowSpec(
                name = name,
                subtitle = "已提交，不会重复购买",
                statusText = "查看进度",
                highlight = true,
                action = RegistrarRowAction.OPEN_ORDER,
            )
            RegistrarStage.UNKNOWN -> RegistrarRowSpec(
                name = name,
                subtitle = "结果待确认，请勿重复付款",
                statusText = "查看状态",
                highlight = true,
                action = RegistrarRowAction.OPEN_ORDER,
            )
            RegistrarStage.ACTION_REQUIRED -> RegistrarRowSpec(
                name = name,
                subtitle = actionHint ?: "需要完成确认后查询状态",
                statusText = "查看指引",
                highlight = true,
                action = RegistrarRowAction.OPEN_ORDER,
            )
            RegistrarStage.BLOCKED -> RegistrarRowSpec(
                name = name,
                subtitle = "第三方处理中，请勿重复付款",
                statusText = "查看进度",
                highlight = true,
                action = RegistrarRowAction.OPEN_ORDER,
            )
            RegistrarStage.FAILED -> RegistrarRowSpec(
                name = name,
                subtitle = "上次注册未成功 · 查看状态或控制台",
                statusText = "查看详情",
                highlight = false,
                action = RegistrarRowAction.OPEN_ORDER,
            )
        }
    }

    if (ownedDomain != null) {
        return if (ownedActive) {
            RegistrarRowSpec(
                name = name,
                subtitle = "当前账号已注册 · 管理 DNS",
                statusText = "管理 DNS",
                highlight = true,
                action = RegistrarRowAction.OPEN_DNS,
            )
        } else {
            val statusNote = ownedDomain.status.takeIf { it.isNotBlank() }?.let { "当前账号状态：$it" }
                ?: "当前账号域名状态待确认"
            RegistrarRowSpec(
                name = name,
                subtitle = "$statusNote · 请在官方控制台核对",
                statusText = "状态待定",
                highlight = false,
                action = RegistrarRowAction.NONE,
            )
        }
    }

    if (candidate == null || candidate.registrable == false) {
        return RegistrarRowSpec(
            name = name,
            subtitle = candidate?.reason?.takeIf { it.isNotBlank() } ?: "已被注册或不可注册",
            statusText = "不可注册",
            highlight = false,
            action = RegistrarRowAction.NONE,
        )
    }

    val pricePart = candidate.registrationCost?.let { cost ->
        "首年参考价 · ${formatRegistrarPrice(candidate.currency, cost)}"
    } ?: "点选查看实时报价"
    return RegistrarRowSpec(
        name = name,
        subtitle = pricePart,
        statusText = if (candidate.registrable == true) "可注册" else "待核价",
        highlight = true,
        action = RegistrarRowAction.QUOTE,
    )
}

@Composable
private fun PersistedOrdersSection(
    rows: List<RegistrarRowSpec>,
    onIntent: (RegistrarIntent) -> Unit,
) {
    if (rows.isEmpty()) return

    Column(Modifier.fillMaxWidth().testTag("registrar-orders-section")) {
        DirectoryHeading("已提交的注册订单", Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        DirectoryGroup(Modifier.padding(horizontal = 16.dp).testTag("registrar-orders-group")) {
            rows.forEachIndexed { index, spec ->
                RegistrarResultRow(
                    spec = spec,
                    showDivider = index < rows.lastIndex,
                    onClick = { spec.toIntent()?.let(onIntent) },
                    modifier = Modifier.testTag("registrar-order-${spec.name}"),
                )
            }
        }
        Text(
            "点选订单只读查看进度或查询最新状态，不会重复提交付款。",
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun RegistrarResultRow(
    spec: RegistrarRowSpec,
    showDivider: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val stacked = LocalDensity.current.fontScale >= 1.5f
    val statusColor = if (spec.highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant

    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (spec.clickable) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
                .heightIn(min = 60.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    spec.name,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = if (stacked) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    spec.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (stacked) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (stacked) {
                    Text(
                        spec.statusText,
                        style = MaterialTheme.typography.labelLarge,
                        color = statusColor,
                    )
                }
            }
            if (!stacked) {
                Text(
                    spec.statusText,
                    style = MaterialTheme.typography.labelLarge,
                    color = statusColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (spec.clickable) {
                Icon(
                    Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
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

@Composable
private fun RegistrarActionSheet(
    domainName: String,
    state: RegistrarSearch,
    accountName: String?,
    demo: Boolean,
    onIntent: (RegistrarIntent) -> Unit,
    onDismiss: () -> Unit,
    onOpenConsole: () -> Unit,
) {
    val stage = state.orders.findStage(domainName)
    val isOwned = state.owned.any { it.name.equals(domainName, ignoreCase = true) && it.status.equals("active", ignoreCase = true) }
    val quote: RegistrarQuote? = state.quote?.takeIf {
        it.name.equals(domainName, ignoreCase = true) && it.account == state.scope
    }
    val sheetError = state.error?.takeIf {
        state.selectedName?.equals(domainName, ignoreCase = true) == true
    }
    val busy = state.busy
    var submittedQuoteId by remember(quote?.id, quote?.account) { mutableStateOf<Long?>(null) }
    val submittingConfirm = (quote != null && (busy || submittedQuoteId == quote.id)) ||
        (stage == RegistrarStage.UNKNOWN && busy)

    Dialog(
        onDismissRequest = { if (!submittingConfirm) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = !submittingConfirm,
            dismissOnBackPress = !submittingConfirm,
        ),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 420.dp)
                .testTag("registrar-action-sheet"),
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
                when {
                    stage == RegistrarStage.SUCCEEDED -> {
                        Text(
                            "$domainName 已注册",
                            modifier = Modifier.testTag("registrar-sheet-title"),
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            "为新域名添加第一条解析记录，或返回列表继续搜索。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (busy) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        if (sheetError != null) {
                            SheetErrorBlock(sheetError)
                        }
                        if (demo) DemoSheetFootnote()
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onIntent(RegistrarIntent.OpenDns(domainName)) },
                                enabled = !busy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("registrar-open-dns"),
                            ) {
                                Text("配置 DNS 解析")
                            }
                            if (sheetError != null && !demo) {
                                OutlinedButton(
                                    onClick = onOpenConsole,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("registrar-sheet-console"),
                                ) {
                                    Text("打开官方控制台")
                                }
                            }
                            TextButton(
                                onClick = onDismiss,
                                enabled = !busy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("registrar-sheet-close"),
                            ) {
                                Text("返回列表")
                            }
                        }
                    }

                    stage == RegistrarStage.PENDING -> {
                        Text(
                            "正在注册 $domainName",
                            modifier = Modifier.testTag("registrar-sheet-title"),
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            "请求已受理，不要重复付款。可以返回搜索，稍后从此域名查看结果。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (busy) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        if (sheetError != null) {
                            SheetErrorBlock(sheetError)
                        }
                        if (demo) DemoSheetFootnote()
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onIntent(RegistrarIntent.Status(domainName)) },
                                enabled = !busy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("registrar-check-status"),
                            ) {
                                Text("查询注册结果")
                            }
                            TextButton(
                                onClick = onDismiss,
                                enabled = !busy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("registrar-sheet-close"),
                            ) {
                                Text("返回列表")
                            }
                        }
                    }

                    stage == RegistrarStage.UNKNOWN -> {
                        Text(
                            if (busy) "正在提交注册 $domainName" else "注册结果暂未确认",
                            modifier = Modifier.testTag("registrar-sheet-title"),
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        )
                        if (!busy) {
                            Text(
                                domainName,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Text(
                            if (busy) "正在向 Cloudflare 提交注册请求，请勿关闭或重复付款。"
                            else "请求状态不明，请勿重复付款。请先查询订单状态，或在 Cloudflare 官方控制台核对。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (busy) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        if (sheetError != null) {
                            SheetErrorBlock(sheetError)
                        }
                        if (!busy) {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { onIntent(RegistrarIntent.Status(domainName)) },
                                    enabled = !busy,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("registrar-check-status"),
                                ) {
                                    Text("查询注册结果")
                                }
                                OutlinedButton(
                                    onClick = onOpenConsole,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("registrar-sheet-console"),
                                ) {
                                    Text("打开官方控制台")
                                }
                                TextButton(
                                    onClick = onDismiss,
                                    enabled = !busy,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("registrar-sheet-close"),
                                ) {
                                    Text("返回列表")
                                }
                            }
                        }
                    }

                    stage == RegistrarStage.ACTION_REQUIRED -> {
                        val actionHint = state.orderActionHints.findHint(domainName)
                        Text(
                            "需要完成确认 $domainName",
                            modifier = Modifier.testTag("registrar-sheet-title"),
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            actionHint ?: "注册请求已受理，请按安全指引完成确认后再查询最新状态；请勿重复付款。",
                            modifier = Modifier.testTag("registrar-action-hint"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (busy) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        if (sheetError != null) {
                            SheetErrorBlock(sheetError)
                        }
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onIntent(RegistrarIntent.Status(domainName)) },
                                enabled = !busy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("registrar-check-status"),
                            ) {
                                Text("查询注册结果")
                            }
                            OutlinedButton(
                                onClick = onOpenConsole,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("registrar-sheet-console"),
                            ) {
                                Text("打开官方控制台")
                            }
                            TextButton(
                                onClick = onDismiss,
                                enabled = !busy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("registrar-sheet-close"),
                            ) {
                                Text("返回列表")
                            }
                        }
                    }

                    stage == RegistrarStage.BLOCKED -> {
                        val actionHint = state.orderActionHints.findHint(domainName)
                        Text(
                            "等待第三方处理 $domainName",
                            modifier = Modifier.testTag("registrar-sheet-title"),
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            actionHint ?: "注册请求已提交，当前正在等待注册局或第三方处理。请勿重复付款，可稍后手动查询最新状态。",
                            modifier = Modifier.testTag("registrar-action-hint"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (busy) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        if (sheetError != null) {
                            SheetErrorBlock(sheetError)
                        }
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onIntent(RegistrarIntent.Status(domainName)) },
                                enabled = !busy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("registrar-check-status"),
                            ) {
                                Text("查询注册结果")
                            }
                            OutlinedButton(
                                onClick = onOpenConsole,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("registrar-sheet-console"),
                            ) {
                                Text("打开官方控制台")
                            }
                            TextButton(
                                onClick = onDismiss,
                                enabled = !busy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("registrar-sheet-close"),
                            ) {
                                Text("返回列表")
                            }
                        }
                    }

                    quote != null && (stage == null || (stage == RegistrarStage.FAILED && sheetError == null)) -> {
                        val totalText = formatRegistrarPrice(quote.currency, quote.firstYear)
                        val renewText = "${formatRegistrarPrice(quote.currency, quote.renewal)} / 年"
                        val displayAccount = accountName?.takeIf { it.isNotBlank() } ?: quote.account.accountId

                        Text(
                            "确认购买 ${quote.name}？",
                            modifier = Modifier.testTag("registrar-sheet-title"),
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        )
                        DirectoryGroup {
                            RegistrarKeyValueRow(
                                label = "付款账号",
                                value = displayAccount,
                                showDivider = true,
                                valueTag = "registrar-quote-account",
                            )
                            RegistrarKeyValueRow(
                                label = "实时核价 · 注册 1 年",
                                value = totalText,
                                showDivider = true,
                                valueTag = "registrar-quote-price",
                            )
                            RegistrarKeyValueRow(
                                label = "当前续费价",
                                value = renewText,
                                showDivider = true,
                                valueTag = "registrar-quote-renewal",
                            )
                            RegistrarKeyValueRow(
                                label = "自动续费",
                                value = "关闭",
                                showDivider = false,
                                valueTag = "registrar-quote-autorenew",
                            )
                        }
                        Surface(
                            modifier = Modifier.fillMaxWidth().testTag("registrar-quote-nonrefundable"),
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                        ) {
                            Text(
                                "确认后从账号默认付款方式扣款，注册成功后不可退款。",
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                        if (submittingConfirm) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(
                                "正在提交注册请求，请勿重复操作…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (sheetError != null) {
                            SheetErrorBlock(sheetError)
                        }
                        if (demo) DemoSheetFootnote()
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    if (!busy && submittedQuoteId != quote.id) {
                                        submittedQuoteId = quote.id
                                        onIntent(RegistrarIntent.Confirm(quote))
                                    }
                                },
                                enabled = !submittingConfirm,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("registrar-confirm-buy"),
                            ) {
                                Text(if (submittingConfirm) "正在提交…" else "确认支付 $totalText")
                            }
                            TextButton(
                                onClick = onDismiss,
                                enabled = !submittingConfirm,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("registrar-sheet-cancel"),
                            ) {
                                Text("取消")
                            }
                        }
                    }

                    stage == RegistrarStage.FAILED -> {
                        Text(
                            "$domainName 注册未成功",
                            modifier = Modifier.testTag("registrar-sheet-title"),
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            sheetError ?: "注册未能完成。可查询最新订单状态，或前往 Cloudflare 官方控制台核对权限、账单与联系人信息。",
                            modifier = Modifier.testTag("registrar-sheet-error"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        if (busy) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onIntent(RegistrarIntent.Status(domainName)) },
                                enabled = !busy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("registrar-check-status"),
                            ) {
                                Text("查询注册结果")
                            }
                            OutlinedButton(
                                onClick = onOpenConsole,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("registrar-sheet-console"),
                            ) {
                                Text("打开官方控制台")
                            }
                            TextButton(
                                onClick = onDismiss,
                                enabled = !busy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("registrar-sheet-close"),
                            ) {
                                Text("返回列表")
                            }
                        }
                    }

                    isOwned && quote == null && stage == null -> {
                        Text(
                            if (busy) "正在打开 $domainName 的 DNS" else "无法打开 $domainName 的 DNS",
                            modifier = Modifier.testTag("registrar-sheet-title"),
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        )
                        if (busy) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(
                                "正在匹配当前账号的同名托管区域…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Text(
                                sheetError ?: "当前账号尚无可用的同名托管区域；请稍后重试或检查 Zone 权限。",
                                modifier = Modifier.testTag("registrar-sheet-error"),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!busy) {
                                Button(
                                    onClick = { onIntent(RegistrarIntent.OpenDns(domainName)) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("registrar-open-dns"),
                                ) {
                                    Text("重试打开 DNS")
                                }
                                if (!demo) {
                                    OutlinedButton(
                                        onClick = onOpenConsole,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("registrar-sheet-console"),
                                    ) {
                                        Text("打开官方控制台")
                                    }
                                }
                            }
                            TextButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("registrar-sheet-close"),
                            ) {
                                Text(if (busy) "取消" else "返回列表")
                            }
                        }
                    }

                    busy -> {
                        Text(
                            "正在核价 $domainName",
                            modifier = Modifier.testTag("registrar-sheet-title"),
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        )
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(
                            "正在查询实时可用性与报价，不会扣款。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("registrar-sheet-cancel"),
                        ) {
                            Text("取消")
                        }
                    }

                    else -> {
                        Text(
                            "无法获取 $domainName 报价",
                            modifier = Modifier.testTag("registrar-sheet-title"),
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            sheetError ?: "未能取得实时报价，请稍后重试或前往 Cloudflare 官方控制台核对。",
                            modifier = Modifier.testTag("registrar-sheet-error"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onIntent(RegistrarIntent.Select(domainName)) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("registrar-retry-quote"),
                            ) {
                                Text("重试核价")
                            }
                            OutlinedButton(
                                onClick = onOpenConsole,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("registrar-sheet-console"),
                            ) {
                                Text("打开官方控制台")
                            }
                            TextButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("registrar-sheet-close"),
                            ) {
                                Text("返回列表")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetErrorBlock(error: String) {
    Text(
        error,
        modifier = Modifier.testTag("registrar-sheet-error"),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
}

@Composable
private fun DemoSheetFootnote() {
    Text(
        "示例账号，不会扣款或修改云端。",
        modifier = Modifier.testTag("registrar-demo-note"),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.tertiary,
    )
}

internal fun formatRegistrarPrice(currency: String?, amount: String): String {
    val cleanAmount = amount.trim()
    val cleanCurrency = currency?.trim().orEmpty()
    if (cleanCurrency.isEmpty()) return cleanAmount
    if (cleanAmount.contains(cleanCurrency, ignoreCase = true)) return cleanAmount
    return "$cleanCurrency $cleanAmount"
}

internal fun normalizeForComparison(input: String): String =
    input.filterNot(Char::isWhitespace).lowercase()

internal fun Map<String, RegistrarStage>.findStage(name: String): RegistrarStage? =
    this[name] ?: entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

internal fun Map<String, String>.findHint(name: String): String? =
    (this[name] ?: entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
