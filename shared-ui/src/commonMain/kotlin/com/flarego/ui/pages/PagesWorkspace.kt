package com.flarego.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flarego.core.application.pages.*
import com.flarego.ui.Muted
import com.flarego.ui.observationTime

@Composable
internal fun pagesCanvasColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color.White
    else MaterialTheme.colorScheme.background

@Composable
internal fun pagesInkColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color(0xFF162D25)
    else MaterialTheme.colorScheme.onBackground

@Composable
internal fun pagesMastBackColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color(0xFF2C5745)
    else MaterialTheme.colorScheme.onSurface

@Composable
internal fun pagesProjectMarkBackground(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color(0xFFD4E8D8)
    else MaterialTheme.colorScheme.primaryContainer

@Composable
internal fun pagesProjectMarkBorder(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color(0xFFC5DECE)
    else MaterialTheme.colorScheme.outlineVariant

@Composable
internal fun pagesProjectMarkIconColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color(0xFF205D44)
    else MaterialTheme.colorScheme.onPrimaryContainer

@Composable
private fun pagesMutedColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color(0xFF586A60)
    else MaterialTheme.colorScheme.onSurfaceVariant

@Composable
private fun pagesHairlineColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color(0xFFE2E9E2)
    else MaterialTheme.colorScheme.outlineVariant

@Composable
private fun pagesSectionTitleColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color(0xFF284438)
    else MaterialTheme.colorScheme.onBackground

@Composable
private fun pagesSuccessIconColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color(0xFF00784F)
    else MaterialTheme.colorScheme.primary

@Composable
private fun pagesFailureIconColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color(0xFFA44333)
    else MaterialTheme.colorScheme.error

@Composable
private fun pagesRunningIconColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color(0xFF8D641A)
    else MaterialTheme.colorScheme.tertiary

@Composable
private fun pagesUnknownIconColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color(0xFF65776C)
    else MaterialTheme.colorScheme.onSurfaceVariant

@Composable
private fun pagesChevronColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color(0xFF5F7769)
    else MaterialTheme.colorScheme.onSurfaceVariant

@Composable
internal fun PagesWorkspace(
    controller: PagesController,
    state: PagesState,
    query: String = "",
) {
    val directoryScroll = rememberLazyListState()
    val projectScroll = key(state.project) { rememberLazyListState() }
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val canvas = pagesCanvasColor()

    BoxWithConstraints(Modifier.fillMaxSize().background(canvas)) {
        val horizontalPadding = if (maxWidth < 360.dp) 15.dp else 20.dp
        LazyColumn(
            state = if (state.project == null) directoryScroll else projectScroll,
            contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 16.dp),
            modifier = Modifier.fillMaxSize().testTag("pages-workspace"),
        ) {
            if (state.project == null) {
                item(key = "dir-heading") {
                    PagesSectionHeading("Pages 项目")
                    PagesHairline()
                }
                if (state.projects.loading) {
                    item(key = "dir-loading") {
                        PagesInlineNotice("正在读取项目…")
                        PagesHairline()
                    }
                }
                state.projects.problem?.let { problem ->
                    item(key = "dir-problem") {
                        PagesInlineError(
                            title = if (problem == PagesProblem.DENIED) "无法读取项目" else "项目读取失败",
                            detail = problem.label,
                            staleHint = if (state.projects.value != null) "以下为上次读取结果" else null,
                        )
                        PagesHairline()
                    }
                }
                val loadedProjects = state.projects.value
                if (loadedProjects == null && !state.projects.loading && state.projects.problem == null) {
                    item(key = "dir-unread") {
                        PagesInlineNotice("尚未读取项目")
                        PagesHairline()
                    }
                } else if (loadedProjects != null) {
                    val trimmed = query.trim()
                    val rows = loadedProjects.filter { it.contains(trimmed, ignoreCase = true) }
                    if (rows.isEmpty()) {
                        item(key = "dir-empty") {
                            PagesInlineNotice(
                                when {
                                    loadedProjects.isEmpty() -> "此账号暂无 Pages 项目"
                                    state.projects.next != null -> "已加载的项目中没有匹配项"
                                    else -> "没有匹配的项目"
                                },
                            )
                            PagesHairline()
                        }
                    } else {
                        itemsIndexed(rows, key = { _, project -> "project:$project" }) { _, project ->
                            PagesProjectRow(project = project, onClick = { controller.open(project) })
                            PagesHairline()
                        }
                    }
                }
                if (state.projects.next != null) {
                    item(key = "dir-more") {
                        TextButton(
                            onClick = { controller.projects(more = true) },
                            enabled = !state.projects.loading,
                            modifier = Modifier.padding(top = 6.dp).heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
                        ) { Text("加载更多项目") }
                    }
                }
                item(key = "dir-footer") {
                    if (largeText) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            TextButton(
                                onClick = { controller.projects() },
                                enabled = !state.projects.loading,
                                modifier = Modifier.heightIn(min = 48.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
                            ) { Text("刷新项目") }
                            state.projects.observedAtMs?.let { Muted("读取于 ${observationTime(it)}") }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = { controller.projects() },
                                enabled = !state.projects.loading,
                                modifier = Modifier.heightIn(min = 48.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
                            ) { Text("刷新项目") }
                            state.projects.observedAtMs?.let { Muted("读取于 ${observationTime(it)}") }
                        }
                    }
                }
            } else {
                // Only treat canonical as current production when explicitly confirmed production + deploy success.
                val confirmedCanonical = (state.canonical.value as? PagesProduction.Canonical)
                    ?.deployment
                    ?.takeIf { it.environment == PagesEnvironment.PRODUCTION && it.status == PagesStatus.SUCCESS }
                val rawProduction = state.production.value
                // Deduplicate only when canonical is confirmed and matches the exact same real deployment ID.
                val historyProduction = rawProduction?.let { list ->
                    if (confirmedCanonical != null) list.filterNot { it.id == confirmedCanonical.id }
                    else list
                }

                item(key = "sec-prod-header") {
                    PagesSectionHeading("生产部署")
                    PagesHairline()
                }

                if (confirmedCanonical != null) {
                    item(key = "prod-canonical") {
                        PagesDeploymentRow(
                            row = confirmedCanonical,
                            rowKey = "canonical",
                            isCanonical = true,
                            observedAtMs = state.canonical.observedAtMs,
                            expanded = state.expanded == "canonical",
                            largeText = largeText,
                            onToggle = { controller.toggle("canonical") },
                        )
                        PagesHairline()
                    }
                    state.canonical.problem?.let { problem ->
                        item(key = "prod-canonical-stale") {
                            PagesInlineError(
                                title = "当前生产刷新失败",
                                detail = "${problem.label}；以上为上次读取结果",
                            )
                            PagesHairline()
                        }
                    }
                } else if (state.canonical.problem != null) {
                    item(key = "prod-canonical-error") {
                        PagesInlineError(
                            title = if (state.canonical.problem == PagesProblem.DENIED) "无法读取当前生产" else "当前生产读取失败",
                            detail = state.canonical.problem!!.label,
                        )
                        PagesHairline()
                    }
                } else if (state.canonical.loading) {
                    item(key = "prod-canonical-loading") {
                        PagesInlineNotice("正在读取当前生产…")
                        PagesHairline()
                    }
                } else {
                    when (state.canonical.value) {
                        PagesProduction.Unconfirmed -> item(key = "prod-canonical-unconfirmed") {
                            PagesInlineStatusRow(
                                icon = Icons.Outlined.RemoveCircleOutline,
                                tint = pagesUnknownIconColor(),
                                title = "未能确认当前生产部署",
                                detail = "未返回已确认的成功生产部署，不以失败或预览记录替代。",
                            )
                            PagesHairline()
                        }
                        PagesProduction.None -> {
                            val bothEmpty = rawProduction != null && rawProduction.isEmpty() &&
                                state.production.problem == null && !state.production.loading
                            if (bothEmpty) {
                                item(key = "prod-empty") {
                                    PagesInlineNotice("尚无生产部署")
                                    PagesHairline()
                                }
                            } else if (!historyProduction.isNullOrEmpty()) {
                                item(key = "prod-none-with-history") {
                                    PagesInlineNotice("尚无当前生产部署")
                                    PagesHairline()
                                }
                            }
                        }
                        null -> item(key = "prod-canonical-unread") {
                            PagesInlineNotice("尚未读取当前生产")
                            PagesHairline()
                        }
                        is PagesProduction.Canonical -> Unit
                    }
                }

                state.production.problem?.let { problem ->
                    item(key = "prod-list-error") {
                        PagesInlineError(
                            title = if (problem == PagesProblem.DENIED) "无法读取生产部署记录" else "生产部署记录读取失败",
                            detail = problem.label,
                            staleHint = if (!historyProduction.isNullOrEmpty()) "以下为上次读取结果" else null,
                        )
                        PagesHairline()
                    }
                }
                if (state.production.loading && historyProduction.isNullOrEmpty() && confirmedCanonical == null) {
                    item(key = "prod-list-loading") {
                        PagesInlineNotice("正在读取生产部署记录…")
                        PagesHairline()
                    }
                } else if (rawProduction == null && !state.production.loading && state.production.problem == null) {
                    item(key = "prod-list-unread") {
                        PagesInlineNotice("尚未读取生产部署记录")
                        PagesHairline()
                    }
                } else if (rawProduction != null && rawProduction.isEmpty() &&
                    confirmedCanonical == null && state.canonical.value != PagesProduction.None &&
                    state.production.problem == null && !state.production.loading
                ) {
                    item(key = "prod-list-empty") {
                        PagesInlineNotice("暂无生产部署记录")
                        PagesHairline()
                    }
                }

                itemsIndexed(
                    historyProduction.orEmpty(),
                    key = { _, deployment -> "production:${deployment.id}" },
                ) { _, deployment ->
                    val rowKey = "production:${deployment.id}"
                    PagesDeploymentRow(
                        row = deployment,
                        rowKey = rowKey,
                        isCanonical = false,
                        observedAtMs = state.production.observedAtMs,
                        expanded = state.expanded == rowKey,
                        largeText = largeText,
                        onToggle = { controller.toggle(rowKey) },
                    )
                    PagesHairline()
                }

                if (state.production.loading && (!historyProduction.isNullOrEmpty() || confirmedCanonical != null)) {
                    item(key = "prod-list-loading-more") {
                        PagesInlineNotice("正在读取生产部署…")
                        PagesHairline()
                    }
                }
                if (state.production.next != null) {
                    item(key = "prod-more") {
                        TextButton(
                            onClick = { controller.deployments(PagesEnvironment.PRODUCTION, more = true) },
                            enabled = !state.production.loading,
                            modifier = Modifier.padding(top = 4.dp).heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
                        ) { Text("加载更多生产部署") }
                    }
                }

                item(key = "sec-preview-header") {
                    Spacer(Modifier.height(22.dp))
                    PagesSectionHeading("预览部署")
                    PagesHairline()
                }

                state.previews.problem?.let { problem ->
                    item(key = "preview-error") {
                        PagesInlineError(
                            title = if (problem == PagesProblem.DENIED) "无法读取预览部署" else "预览部署读取失败",
                            detail = problem.label,
                            staleHint = if (!state.previews.value.isNullOrEmpty()) "以下为上次读取结果" else null,
                        )
                        PagesHairline()
                    }
                }
                val previewRows = state.previews.value
                if (state.previews.loading && previewRows.isNullOrEmpty()) {
                    item(key = "preview-loading") {
                        PagesInlineNotice("正在读取预览部署…")
                        PagesHairline()
                    }
                } else if (previewRows == null && !state.previews.loading && state.previews.problem == null) {
                    item(key = "preview-unread") {
                        PagesInlineNotice("尚未读取预览部署")
                        PagesHairline()
                    }
                } else if (previewRows != null && previewRows.isEmpty() && state.previews.problem == null && !state.previews.loading) {
                    item(key = "preview-empty") {
                        PagesInlineNotice("暂无预览记录")
                        PagesHairline()
                    }
                }

                itemsIndexed(
                    previewRows.orEmpty(),
                    key = { _, deployment -> "preview:${deployment.id}" },
                ) { _, deployment ->
                    val rowKey = "preview:${deployment.id}"
                    PagesDeploymentRow(
                        row = deployment,
                        rowKey = rowKey,
                        isCanonical = false,
                        observedAtMs = state.previews.observedAtMs,
                        expanded = state.expanded == rowKey,
                        largeText = largeText,
                        onToggle = { controller.toggle(rowKey) },
                    )
                    PagesHairline()
                }

                if (state.previews.loading && !previewRows.isNullOrEmpty()) {
                    item(key = "preview-loading-more") {
                        PagesInlineNotice("正在读取预览部署…")
                        PagesHairline()
                    }
                }
                if (state.previews.next != null) {
                    item(key = "preview-more") {
                        TextButton(
                            onClick = { controller.deployments(PagesEnvironment.PREVIEW, more = true) },
                            enabled = !state.previews.loading,
                            modifier = Modifier.padding(top = 4.dp).heightIn(min = 48.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
                        ) { Text("加载更多预览部署") }
                    }
                }

                item(key = "project-refresh") {
                    TextButton(
                        onClick = controller::refreshProject,
                        enabled = !state.canonical.loading && !state.production.loading && !state.previews.loading,
                        modifier = Modifier.padding(top = 12.dp).heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
                    ) { Text("刷新部署") }
                }
            }
        }
    }
}

@Composable
private fun PagesSectionHeading(title: String) {
    Text(
        title,
        modifier = Modifier.padding(bottom = 8.dp),
        style = MaterialTheme.typography.titleSmall.copy(
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.2.sp,
        ),
        color = pagesSectionTitleColor(),
    )
}

@Composable
private fun PagesHairline() {
    HorizontalDivider(thickness = 1.dp, color = pagesHairlineColor())
}

@Composable
private fun PagesProjectRow(project: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp)
            .testTag("pages-project-$project"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Icon(
            Icons.Outlined.Description,
            contentDescription = null,
            modifier = Modifier.size(19.dp),
            tint = pagesSuccessIconColor(),
        )
        Text(
            project,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            color = pagesInkColor(),
        )
        Icon(
            Icons.Outlined.ChevronRight,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = pagesChevronColor(),
        )
    }
}

@Composable
private fun PagesInlineNotice(message: String) {
    Text(
        message,
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = pagesMutedColor(),
    )
}

@Composable
private fun PagesInlineError(title: String, detail: String, staleHint: String? = null) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            color = pagesFailureIconColor(),
        )
        Text(
            detail,
            style = MaterialTheme.typography.bodySmall,
            color = pagesMutedColor(),
        )
        if (staleHint != null) {
            Text(
                staleHint,
                style = MaterialTheme.typography.bodySmall,
                color = pagesMutedColor(),
            )
        }
    }
}

@Composable
private fun PagesInlineStatusRow(
    icon: ImageVector,
    tint: Color,
    title: String,
    detail: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Box(Modifier.size(20.dp).padding(top = 2.dp), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = tint)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = pagesInkColor(),
            )
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = pagesMutedColor(),
            )
        }
    }
}

@Composable
private fun PagesDeploymentRow(
    row: PagesDeployment,
    rowKey: String,
    isCanonical: Boolean,
    observedAtMs: Long?,
    expanded: Boolean,
    largeText: Boolean,
    onToggle: () -> Unit,
) {
    val label = deploymentSummaryLabel(row, isCanonical)
    val compactTime = formatCompactDeploymentTime(row.modifiedOn ?: row.createdOn)
    val icon = when {
        isCanonical -> Icons.Outlined.WebAsset
        row.status == PagesStatus.SUCCESS -> Icons.Outlined.Check
        row.status == PagesStatus.FAILURE -> Icons.Outlined.ErrorOutline
        row.status == PagesStatus.ACTIVE -> Icons.Outlined.Schedule
        else -> Icons.Outlined.RemoveCircleOutline
    }
    val iconTint = when {
        isCanonical || row.status == PagesStatus.SUCCESS -> pagesSuccessIconColor()
        row.status == PagesStatus.FAILURE -> pagesFailureIconColor()
        row.status == PagesStatus.ACTIVE -> pagesRunningIconColor()
        else -> pagesUnknownIconColor()
    }

    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clickable(role = Role.Button, onClick = onToggle)
                .padding(vertical = 9.dp)
                .testTag("pages-deployment-$rowKey"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = iconTint)
            }
            if (largeText) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        label,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = pagesInkColor(),
                    )
                    Text(
                        compactTime,
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = pagesMutedColor(),
                    )
                }
            } else {
                Text(
                    label,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = pagesInkColor(),
                )
                Text(
                    compactTime,
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = pagesMutedColor(),
                    maxLines = 1,
                )
            }
            Icon(
                if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                contentDescription = if (expanded) "收起详情" else "展开详情",
                modifier = Modifier.size(18.dp),
                tint = pagesChevronColor(),
            )
        }

        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = if (largeText) 8.dp else 31.dp, top = 2.dp, bottom = 13.dp)
                    .testTag("pages-detail-$rowKey"),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (row.status == PagesStatus.FAILURE) {
                    Text(
                        "Cloudflare 未提供失败原因（不读取日志）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = pagesMutedColor(),
                    )
                    PagesDetailField("失败阶段", row.failedStage ?: "未提供", largeText)
                } else if (isCanonical) {
                    Text(
                        "Cloudflare 标记的生产部署，未探测实际流量。",
                        style = MaterialTheme.typography.bodySmall,
                        color = pagesMutedColor(),
                    )
                }

                when {
                    row.modifiedOn != null && row.createdOn != null && row.modifiedOn != row.createdOn -> {
                        PagesDetailField("更新时间", formatDetailDeploymentTime(row.modifiedOn), largeText)
                        PagesDetailField("创建时间", formatDetailDeploymentTime(row.createdOn), largeText)
                    }
                    row.modifiedOn != null -> {
                        val timeTitle = if (row.status == PagesStatus.ACTIVE) "更新时间" else "部署时间"
                        PagesDetailField(timeTitle, formatDetailDeploymentTime(row.modifiedOn), largeText)
                    }
                    row.createdOn != null -> {
                        PagesDetailField("创建时间", formatDetailDeploymentTime(row.createdOn), largeText)
                    }
                    else -> {
                        PagesDetailField("部署时间", "未提供", largeText)
                    }
                }

                PagesDetailField("部署 ID", row.id, largeText, monospace = true)
                row.commitHash?.let { hash ->
                    PagesDetailField("提交", hash, largeText, monospace = true)
                }
                if (row.stages.isNotEmpty()) {
                    val stageText = row.stages.joinToString(" → ") { stage ->
                        "${stage.name ?: "未知阶段"} · ${stage.status.label}"
                    }
                    PagesDetailField("阶段", stageText, largeText)
                } else if (row.status == PagesStatus.UNKNOWN) {
                    PagesDetailField("阶段", "未提供", largeText)
                }
                observedAtMs?.let { observed ->
                    PagesDetailField("读取时间", observationTime(observed), largeText)
                }
            }
        }
    }
}

@Composable
private fun PagesDetailField(
    label: String,
    value: String,
    largeText: Boolean,
    monospace: Boolean = false,
) {
    val valueStyle = MaterialTheme.typography.bodySmall.copy(
        fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
        fontFeatureSettings = "tnum",
    )
    if (largeText) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = pagesMutedColor())
            Text(value, style = valueStyle, color = pagesInkColor())
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                label,
                modifier = Modifier.widthIn(min = 64.dp),
                style = MaterialTheme.typography.bodySmall,
                color = pagesMutedColor(),
            )
            Text(
                value,
                modifier = Modifier.weight(1f),
                style = valueStyle,
                color = pagesInkColor(),
            )
        }
    }
}

private fun deploymentSummaryLabel(row: PagesDeployment, isCanonical: Boolean): String {
    if (isCanonical) return "当前生产"
    return when (row.status) {
        PagesStatus.SUCCESS -> "部署成功"
        PagesStatus.FAILURE -> row.failedStage?.let { "${it}失败" } ?: "失败（阶段未提供）"
        PagesStatus.ACTIVE -> row.stages.lastOrNull { it.status == PagesStatus.ACTIVE }?.name?.let { "${it}中" } ?: "进行中"
        PagesStatus.CANCELED -> "已取消"
        PagesStatus.SKIPPED -> "已跳过"
        PagesStatus.IDLE -> "未开始"
        PagesStatus.UNKNOWN -> "状态未知"
    }
}

private val isoDateTimePrefix = Regex("^(\\d{4})-(\\d{2})-(\\d{2})T(\\d{2}):(\\d{2})")

private fun formatCompactDeploymentTime(raw: String?): String {
    if (raw.isNullOrBlank()) return "时间未知"
    val match = isoDateTimePrefix.find(raw) ?: return raw
    val month = match.groupValues[2]
    val day = match.groupValues[3]
    val hour = match.groupValues[4]
    val minute = match.groupValues[5]
    return when {
        raw.endsWith("（时区未提供）") -> "$month/$day $hour:$minute（无时区）"
        raw.endsWith("Z") -> "$month/$day $hour:$minute"
        else -> "$month/$day $hour:$minute"
    }
}

private fun formatDetailDeploymentTime(raw: String?): String {
    if (raw.isNullOrBlank()) return "未提供"
    val match = isoDateTimePrefix.find(raw) ?: return raw
    val year = match.groupValues[1]
    val month = match.groupValues[2]
    val day = match.groupValues[3]
    val hour = match.groupValues[4]
    val minute = match.groupValues[5]
    return when {
        raw.endsWith("（时区未提供）") -> "$year-$month-$day $hour:$minute（时区未提供）"
        raw.endsWith("Z") -> "$year-$month-$day $hour:$minute UTC"
        else -> raw
    }
}
