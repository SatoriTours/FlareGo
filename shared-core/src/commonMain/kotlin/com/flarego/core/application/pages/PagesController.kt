package com.flarego.core.application.pages

import com.flarego.core.model.CloudFailure
import com.flarego.core.model.CloudFailureCode
import com.flarego.core.model.Connection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class PagesProblem(val label: String) {
    DENIED("权限不足（Cloudflare 拒绝读取）"), FAILED("读取失败"),
}

data class PagesRead<T>(
    val value: T? = null, val loading: Boolean = false, val next: Int? = null,
    val observedAtMs: Long? = null, val problem: PagesProblem? = null,
)

data class PagesState(
    val owner: Connection? = null,
    val epoch: Long = Long.MIN_VALUE,
    val projects: PagesRead<List<String>> = PagesRead(),
    val project: String? = null,
    val canonical: PagesRead<PagesProduction> = PagesRead(),
    val production: PagesRead<List<PagesDeployment>> = PagesRead(),
    val previews: PagesRead<List<PagesDeployment>> = PagesRead(),
    val expanded: String? = null,
)

class PagesController(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val openReads: suspend (Connection) -> PagesReads,
) {
    private val mutable = MutableStateFlow(PagesState())
    val state = mutable.asStateFlow()
    private val jobs = mutableMapOf<String, Job>()

    fun bind(owner: Connection?, epoch: Long) {
        if (mutable.value.owner == owner && (owner == null || mutable.value.epoch == epoch)) return
        jobs.keys.toList().forEach(::cancel)
        mutable.value = PagesState(owner, epoch)
        if (owner != null) projects()
    }

    fun projects(more: Boolean = false) = page("projects", more, PagesState::projects, { s, value -> s.copy(projects = value) }) { api, n ->
        api.projects(n)
    }

    fun open(project: String) {
        val current = mutable.value
        if (project !in current.projects.value.orEmpty() || current.project != null) return
        mutable.value = current.copy(project = project)
        refreshProject()
    }

    fun refreshProject() {
        val project = mutable.value.project ?: return
        runRead("canonical", PagesState::canonical, { s, value -> s.copy(canonical = value) }) {
            it.production(project)
        }
        deployments(PagesEnvironment.PRODUCTION)
        deployments(PagesEnvironment.PREVIEW)
    }

    fun deployments(env: PagesEnvironment, more: Boolean = false) {
        val project = mutable.value.project ?: return
        val production = env == PagesEnvironment.PRODUCTION
        page(env.key, more, { if (production) it.production else it.previews }, { s, value ->
            if (production) s.copy(production = value) else s.copy(previews = value)
        }) { api, n -> api.deployments(project, env, n) }
    }

    fun toggle(key: String) {
        val s = mutable.value
        if (s.project != null) mutable.value = s.copy(expanded = key.takeUnless { s.expanded == it })
    }

    fun back(): Boolean {
        val s = mutable.value
        if (s.expanded != null) {
            mutable.value = s.copy(expanded = null)
            return true
        }
        if (s.project == null) return false
        listOf("canonical", PagesEnvironment.PRODUCTION.key, PagesEnvironment.PREVIEW.key).forEach(::cancel)
        mutable.value = PagesState(owner = s.owner, epoch = s.epoch, projects = s.projects)
        return true
    }

    private fun cancel(key: String) { jobs.remove(key)?.cancel() }

    private fun <T> page(
        key: String, more: Boolean, current: (PagesState) -> PagesRead<List<T>>,
        update: (PagesState, PagesRead<List<T>>) -> PagesState, fetch: suspend (PagesReads, Int) -> PagesList<T>,
    ) {
        val before = current(mutable.value)
        val number = if (more) before.next ?: return else 1
        if (before.loading) return
        load(key, current, update) { api ->
            val response = fetch(api, number)
            val old = if (more) before.value.orEmpty() else emptyList()
            // Repeated items mean that the provider moved the page or echoed one; don't claim completion.
            if (response.items.any { item ->
                old.any { previous ->
                    if (item is PagesDeployment && previous is PagesDeployment) item.id == previous.id
                    else item == previous
                }
            }) throw CloudFailure(CloudFailureCode.INVALID_RESPONSE, "分页结果重复")
            PagesRead(old + response.items, next = response.nextPage, observedAtMs = now())
        }
    }

    private fun <T> runRead(
        key: String, current: (PagesState) -> PagesRead<T>,
        update: (PagesState, PagesRead<T>) -> PagesState, fetch: suspend (PagesReads) -> T,
    ) = load(key, current, update) { api ->
        PagesRead(fetch(api), observedAtMs = now())
    }

    private fun <T> load(
        key: String, current: (PagesState) -> PagesRead<T>,
        update: (PagesState, PagesRead<T>) -> PagesState, fetch: suspend (PagesReads) -> PagesRead<T>,
    ) {
        val start = mutable.value
        val owner = start.owner ?: return
        val prior = current(start)
        if (prior.loading) return
        mutable.value = update(start, prior.copy(loading = true, problem = null))
        cancel(key)
        jobs[key] = scope.launch {
            val result = try {
                fetch(openReads(owner))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val denied = (e as? CloudFailure)?.code in setOf(CloudFailureCode.PERMISSION_REQUIRED, CloudFailureCode.CREDENTIAL_EXPIRED)
                if (denied) PagesRead(problem = PagesProblem.DENIED)
                else prior.copy(loading = false, problem = PagesProblem.FAILED)
            }
            // Must hold even for a transport that ignores cancellation.
            ensureActive()
            val latest = mutable.value
            if (latest.owner == owner && latest.epoch == start.epoch && (key == "projects" || latest.project == start.project)) {
                mutable.value = update(latest, result)
            }
        }
    }
}
