package com.flarego.core.cloudflare.pages

import com.flarego.core.application.pages.*
import com.flarego.core.cloudflare.HttpTransport
import com.flarego.core.cloudflare.protocol.*
import com.flarego.core.model.*
import kotlinx.serialization.json.*
import kotlin.time.Instant

/** Separate read-only registry: this transport cannot dispatch any Pages mutation, token, or log request. */
class CloudflarePagesReads(
    connection: Connection,
    account: AccountScope,
    transport: HttpTransport,
) : PagesReads {
    init {
        ScopeGuard.requireOwned(account, connection)
        if (connection.demo || !Regex("[a-f0-9A-F]{32}").matches(account.accountId)) throw invalidInputFailure()
    }

    private val base = "/accounts/${account.accountId}/pages/projects"
    private val gateway = CloudflareGateway(transport, policies = registrations)
    private fun target(project: String): String {
        if (!projectName.matches(project)) throw invalidInputFailure()
        return "$base/$project"
    }

    override suspend fun projects(page: Int): PagesList<String> =
        list(LIST_PROJECTS, base, "", page, { it }) { row ->
            row.text("name")?.takeIf(projectName::matches) ?: throw invalidResponse(false)
        }

    override suspend fun production(project: String): PagesProduction {
        val root = readEnvelope(gateway, PROJECT, target(project))
        val result = root["result"] as? JsonObject ?: throw invalidResponse(false)
        if (result.text("name") != project) throw invalidResponse(false)
        // The authoritative project field is canonical_deployment ("most recent production deployment").
        // The API does not promise liveness. Publish a current production record only with explicit
        // production identity and successful deploy evidence; never fall back to latest_deployment/history.
        return when (val canonical = result["canonical_deployment"]) {
            null -> PagesProduction.Unconfirmed
            JsonNull -> PagesProduction.None
            is JsonObject -> if (canonical.text("environment") == "production") {
                val row = deployment(canonical, project, PagesEnvironment.PRODUCTION)
                if (row.status == PagesStatus.SUCCESS) PagesProduction.Canonical(row) else PagesProduction.Unconfirmed
            } else PagesProduction.Unconfirmed
            else -> throw invalidResponse(false)
        }
    }

    override suspend fun deployments(project: String, environment: PagesEnvironment, page: Int) =
        list(LIST_DEPLOYMENTS, "${target(project)}/deployments", "env=${environment.key}&", page, PagesDeployment::id) {
            deployment(it, project, environment)
        }

    private suspend fun <T> list(
        key: String, path: String, filter: String, page: Int, id: (T) -> String, decode: (JsonObject) -> T,
    ): PagesList<T> {
        val paging = PaginationStrategy.Number(page, 10)
        val root = readEnvelope(gateway, key, "$path?$filter${Pagination.query(paging)}")
        val items = (root["result"] as? JsonArray ?: throw invalidResponse(false))
            .map { decode(it as? JsonObject ?: throw invalidResponse(false)) }
        if (items.size > paging.perPage || items.distinctBy(id).size != items.size) throw invalidResponse(false)
        val meta = Pagination.decode(root, paging)
        val info = root["result_info"] as? JsonObject
        info?.get("page")?.let { if ((it as? JsonPrimitive)?.takeUnless { n -> n.isString }?.intOrNull != page) throw invalidResponse(false) }
        val boundedByMetadata = info?.containsKey("total_pages") == true ||
            (meta.total != null && info?.containsKey("per_page") == true)
        val next = (meta.next as? PageToken.Number)?.value
            ?: if (!boundedByMetadata && items.size == paging.perPage && page < Int.MAX_VALUE) page + 1 else null
        if (items.isEmpty() && next != null) throw invalidResponse(false)
        return PagesList(items, next)
    }

    companion object {
        private const val LIST_PROJECTS = "pages-project-get-projects"
        private const val PROJECT = "pages-project-get-project"
        private const val LIST_DEPLOYMENTS = "pages-deployment-get-deployments"
        private val projectName = Regex("[a-z0-9][a-z0-9-]{0,127}")
        private val uuid = Regex("[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}")
        private val hash = Regex("[a-fA-F0-9]{7,64}")
        private val withoutZone = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:[.][0-9]{1,9})?")
        private const val PROJECTS_PATH = "/accounts/{account_id}/pages/projects"
        private fun read(key: String, path: String) = ActionRegistration(
            ActionPolicy(key, ActionSemantics.READ, ResponseKind.ENVELOPE_JSON, RiskLevel.READ_ONLY, ReadRetryPolicy()),
            "GET", path, ActionScope.ACCOUNT,
        )
        private val registrations = ActionRegistry.of(read(LIST_PROJECTS, PROJECTS_PATH),
            read(PROJECT, "$PROJECTS_PATH/{project_name}"), read(LIST_DEPLOYMENTS, "$PROJECTS_PATH/{project_name}/deployments"))

        private fun deployment(row: JsonObject, project: String, environment: PagesEnvironment): PagesDeployment {
            val id = row.text("id")?.takeIf(uuid::matches) ?: throw invalidResponse(false)
            if (row.text("environment") != environment.key ||
                (row.containsKey("project_name") && row.text("project_name") != project)) throw invalidResponse(false)
            val latestRow = row["latest_stage"] as? JsonObject
            val latest = latestRow?.let(::stage)
            val stages = (row["stages"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::stage) }
            val status = when {
                latest?.status == PagesStatus.SUCCESS && latestRow.text("name") == "deploy" -> PagesStatus.SUCCESS
                latest?.status in setOf(PagesStatus.FAILURE, PagesStatus.ACTIVE, PagesStatus.CANCELED) -> latest!!.status
                else -> PagesStatus.UNKNOWN
            }
            val trigger = row["deployment_trigger"] as? JsonObject
            val meta = trigger?.get("metadata") as? JsonObject
            return PagesDeployment(id, environment, row.time("modified_on"), row.time("created_on"), status,
                stages + listOfNotNull(latest?.takeUnless { it in stages }), latest?.name?.takeIf { status == PagesStatus.FAILURE },
                meta?.text("commit_hash")?.takeIf(hash::matches))
        }

        private fun stage(row: JsonObject) = PagesStage(when (row.text("name")) {
            "queued" -> "排队"
            "initialize" -> "初始化"
            "clone_repo" -> "克隆仓库"
            "build" -> "构建"
            "deploy" -> "部署"
            else -> null
        }, when (row.text("status")) {
            "success" -> PagesStatus.SUCCESS
            "failure" -> PagesStatus.FAILURE
            "active" -> PagesStatus.ACTIVE
            "canceled" -> PagesStatus.CANCELED
            "skipped" -> PagesStatus.SKIPPED
            "idle" -> PagesStatus.IDLE
            else -> PagesStatus.UNKNOWN
        })

        private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
        private fun JsonObject.time(key: String): String? {
            val value = text(key)?.takeIf { it.length <= 35 } ?: return null
            return runCatching {
                if (withoutZone.matches(value)) {
                    Instant.parse("${value}Z") // Validate syntax and calendar without claiming UTC.
                    "$value（时区未提供）"
                } else Instant.parse(value).toString()
            }.getOrNull()
        }
    }
}
