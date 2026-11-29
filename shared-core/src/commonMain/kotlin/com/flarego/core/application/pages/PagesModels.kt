package com.flarego.core.application.pages

enum class PagesEnvironment(val key: String, val label: String) {
    PRODUCTION("production", "生产"), PREVIEW("preview", "预览"),
}

enum class PagesStatus(val label: String) {
    SUCCESS("成功"), FAILURE("失败"), ACTIVE("进行中"), CANCELED("已取消"),
    SKIPPED("已跳过"), IDLE("未开始"), UNKNOWN("状态未知"),
}

data class PagesStage(val name: String?, val status: PagesStatus)

data class PagesDeployment(
    val id: String,
    val environment: PagesEnvironment,
    val modifiedOn: String?,
    val createdOn: String?,
    val status: PagesStatus,
    val stages: List<PagesStage>,
    val failedStage: String?,
    val commitHash: String?,
)

sealed interface PagesProduction {
    data object None : PagesProduction
    data object Unconfirmed : PagesProduction
    data class Canonical(val deployment: PagesDeployment) : PagesProduction
}

data class PagesList<T>(val items: List<T>, val nextPage: Int?)

interface PagesReads {
    suspend fun projects(page: Int): PagesList<String>
    suspend fun production(project: String): PagesProduction
    suspend fun deployments(project: String, environment: PagesEnvironment, page: Int): PagesList<PagesDeployment>
}
