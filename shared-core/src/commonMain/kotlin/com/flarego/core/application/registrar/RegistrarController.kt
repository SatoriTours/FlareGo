package com.flarego.core.application.registrar

import com.flarego.core.application.safeMessage
import com.flarego.core.cloudflare.registrar.RegistrarKeyword
import com.flarego.core.cloudflare.registrar.validRegistrarName
import com.flarego.core.model.*
import com.flarego.core.ports.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.time.Instant

/** Called on the UI dispatcher. A quote and its final re-check belong to one account, view and credential. */
class RegistrarController(
    private val scope: CoroutineScope,
    private val search: suspend (AccountScope, String, Int) -> List<RegistrarCandidate>,
    private val enabled: (AccountScope) -> Boolean = { false },
    private val nowMs: () -> Long = { 0L },
    private val limit: Int = DEFAULT_LIMIT,
    private val session: ((AccountScope) -> RegistrarSession)? = null,
    private val journal: ((AccountScope) -> RegistrarJournal)? = null,
    private val context: (AccountScope) -> Any? = { it },
    private val demo: (AccountScope) -> Boolean = { false },
    private val openDns: (ZoneDetails) -> Unit = {},
    private val elapsedMs: () -> Long = ::registrarElapsedMs,
    private val currencySupported: (String) -> Boolean = { it in setOf("USD", "EUR", "GBP") },
) {
    private val mutable = MutableStateFlow(RegistrarSearch())
    val state = mutable.asStateFlow()
    val account get() = state.value.scope
    @kotlin.concurrent.Volatile private var generation = 0L
    private var directoryRead = 0L
    private var pendingRenewal: Pair<String, Any>? = null

    /** A browser launch is not a payment receipt. Consume the read-back once, on resume. */
    fun renewalOpened(name: String) {
        val owner = account ?: return
        if (state.value.owned.singleOrNull { it.name == name } == null) return
        pendingRenewal = name to (context(owner) ?: return)
    }

    fun resumeRenewal() {
        val (name, stamp) = pendingRenewal ?: return
        pendingRenewal = null
        val owner = account ?: return
        if (context(owner) == stamp) directory(name)
    }

    private var lastQuery: String? = null
    private var quoteContext: Any? = null
    private val posting = mutableSetOf<Pair<String, String>>()

    fun bind(account: AccountScope?) {
        if (account == this.account) return
        pendingRenewal = null
        generation++; directoryRead++; lastQuery = null; quoteContext = null
        mutable.value = RegistrarSearch(scope = account, unsupported = account != null && !enabled(account),
            consoleUrl = account?.takeIf { !demo(it) && Regex("[0-9a-fA-F]{32}").matches(it.accountId) }
                ?.let { "https://dash.cloudflare.com/${it.accountId}/domains/registrations" })
        if (account != null && enabled(account)) restore(account)
    }
    private fun restore(owner: AccountScope) {
        try {
            val orders = journal?.invoke(owner)?.orders(owner).orEmpty()
            mutable.update { it.copy(orders = orders, orderActionHints = it.orderActionHints.filterKeys { name ->
                orders[name] == RegistrarStage.ACTION_REQUIRED
            }) }
        }
        catch (_: Exception) { mutable.update { it.copy(error = "无法读取本机购买记录，不能提交注册") } }
    }
    private fun clearSelection() {
        generation++; quoteContext = null
        mutable.update { it.copy(selectedName = null, busy = false, quote = null, error = null, searching = false) }
    }
    fun onIntent(intent: RegistrarIntent) {
        when (intent) {
            is RegistrarIntent.Query -> query(intent.keyword)
            RegistrarIntent.Retry -> lastQuery?.let(::query)
            RegistrarIntent.Clear -> {
                clearSelection(); lastQuery = null
                mutable.update { it.copy(keyword = "", results = emptyList(), observedAtMs = null, notice = null) }
            }
            RegistrarIntent.Dismiss -> clearSelection()
            is RegistrarIntent.Select -> select(intent.name)
            is RegistrarIntent.Confirm -> confirm(intent.quote)
            is RegistrarIntent.Status -> status(intent.name)
            RegistrarIntent.LoadOwned -> directory()
            is RegistrarIntent.RefreshExpiry -> directory(intent.name)
            is RegistrarIntent.DemoRenew -> {
                val owner = account ?: return
                if (demo(owner) && enabled(owner) && mutable.value.owned.any { it.name == intent.name }) {
                    try { session?.invoke(owner)?.simulateRenew(owner, intent.name) }
                    catch (e: Exception) { mutable.update { it.copy(ownedError = safeMessage(e), ownedErrorCode = null) } }
                }
            }
            is RegistrarIntent.OpenDns -> dns(intent.name)
        }
    }
    private fun query(raw: String) {
        clearSelection()
        val owner = account ?: run { mutable.update { it.copy(error = "请先选择账号后再搜索域名") }; return }
        mutable.update { it.copy(keyword = raw.trim(), results = emptyList(), observedAtMs = null, notice = null) }
        if (!enabled(owner)) { mutable.update { it.copy(unsupported = true) }; return }
        val normalized = try { RegistrarKeyword.normalize(raw) } catch (_: CloudFailure) {
            lastQuery = null; mutable.update { it.copy(error = INVALID_KEYWORD) }; return
        }
        lastQuery = raw
        val version = generation
        val stamp = context(owner)
        mutable.update { it.copy(keyword = normalized, searching = true) }
        scope.launch {
            try {
                val rows = search(owner, normalized, limit)
                if (version == generation && context(owner) == stamp) mutable.update { it.copy(searching = false, results = rows,
                    observedAtMs = nowMs(), notice = NOTICE) }
            } catch (e: CancellationException) { throw e }
              catch (e: Exception) { if (version == generation && context(owner) == stamp) mutable.update { it.copy(searching = false, error = safeMessage(e)) } }
            finally { if (generation == version) mutable.update { it.copy(searching = false) } }
        }
    }

    private fun work(name: String, block: suspend (AccountScope, RegistrarSession, Any, () -> Boolean) -> Unit) {
        val owner = account ?: return
        if (!validRegistrarName(name) || !enabled(owner)) return
        val stamp = context(owner) ?: return
        val version = ++generation
        val current = { account == owner && generation == version && context(owner) == stamp && enabled(owner) }
        mutable.update { it.copy(selectedName = name, busy = true, quote = null, error = null) }
        scope.launch {
            try {
                val api = session?.invoke(owner) ?: throw CloudException("当前构建未启用域名管理")
                if (current()) block(owner, api, stamp, current)
            } catch (e: CancellationException) { throw e }
              catch (e: Exception) { if (current()) mutable.update { it.copy(error = safeMessage(e)) } }
            finally { if (version == generation) mutable.update { it.copy(busy = false) } }
        }
    }
    private fun checked(row: RegistrarCandidate, owner: AccountScope, name: String): RegistrarQuote {
        if (row.name != name || row.registrable != true || row.tier != "standard" || row.reason != null)
            throw CloudException("当前域名不可通过 App 注册，请更换域名或检查官方控制台")
        val currency = row.currency?.takeIf { it.matches(Regex("[A-Z]{3}")) && currencySupported(it) }
        val first = row.registrationCost?.takeIf { it.matches(PRICE) }
        val renewal = row.renewalCost?.takeIf { it.matches(PRICE) }
        if (currency == null || first == null || renewal == null) throw CloudException("实时价格或币种不完整，不能提交购买")
        return RegistrarQuote(owner, name, currency, first, renewal, elapsedMs(), generation)
    }
    private fun select(name: String) {
        if (state.value.busy && state.value.selectedName == name) return
        if (state.value.results.none { it.name == name } && name !in state.value.orders) return
        if (name in state.value.orders) {
            clearSelection(); mutable.update { it.copy(selectedName = name) }; return
        }
        work(name) { owner, api, stamp, current ->
            val quote = checked(api.check(owner, name), owner, name)
            if (current()) { quoteContext = stamp; mutable.update { it.copy(quote = quote) } }
        }
    }

    private fun confirm(quote: RegistrarQuote) {
        val owner = account ?: return
        if (state.value.busy || state.value.quote !== quote || owner != quote.account) return
        if (quoteContext != context(owner) || !fresh(quote)) {
            clearSelection(); mutable.update { it.copy(error = "报价已失效，请重新选择域名核价") }; return
        }
        work(quote.name) { account, api, stamp, current ->
            val dispatchGeneration = generation
            val store = journal?.invoke(account) ?: throw CloudException("无法保存购买记录，未提交注册")
            api.requirePurchasePermission(account, quote.name)
            if (!current()) return@work
            val live = checked(api.check(account, quote.name), account, quote.name)
            if (!current()) return@work
            if (!fresh(quote) || live.currency != quote.currency || live.firstYear != quote.firstYear || live.renewal != quote.renewal)
                throw CloudException("实时价格已变化或报价过期；未提交购买，请重新核价")
            val key = account.accountId to quote.name
            if (!posting.add(key)) throw CloudException("该域名正在提交，请勿重复付款")
            val admitted = MutableStateFlow(false)
            val job = currentCoroutineContext()[Job]
            try {
                val receipt = api.register(account, quote.name) { validatePermission ->
                    // This callback runs on the IO sender. Only read thread-safe connection stamps,
                    // StateFlow, volatile generation and the clock here, never UI-only credential caches.
                    val reserved = store.reserveToSend(account, quote.name) {
                        job?.ensureActive()
                        validatePermission()
                        if (this.account != account || generation != dispatchGeneration || context(account) != stamp || !fresh(quote))
                            throw CloudException("报价或当前连接已变化；未发送注册请求，请重新核价")
                    }
                    if (!reserved) throw CloudException("本机已有提交记录，请查询状态，不要重复付款")
                    admitted.value = true
                }
                check(admitted.value)
                store.record(account, quote.name, receipt.stage)
                if (this.account == account) hint(quote.name, receipt)
            } catch (e: CancellationException) { throw e }
              catch (e: Exception) {
                if (!admitted.value) throw CloudException(if (e is CloudException) e.publicMessage else
                    "无法安全启动注册；未发出购买请求，请重新核价并确认")
                if (e is CloudFailure && !e.uncertain && e.code in setOf(CloudFailureCode.PERMISSION_REQUIRED,
                        CloudFailureCode.CREDENTIAL_EXPIRED, CloudFailureCode.INVALID_INPUT)) {
                    store.record(account, quote.name, RegistrarStage.FAILED)
                    throw CloudException("注册请求未获接受；请核对 Registrar 权限、账单与默认联系人")
                }
                throw CloudException("注册结果尚未确认；请手动查询状态，不要重复付款")
            }
            finally { posting -= key; if (this.account == account) restore(account) }
        }
    }
    private fun fresh(quote: RegistrarQuote) = elapsedMs().let { quote.issuedElapsedMs >= 0 && it >= quote.issuedElapsedMs && it - quote.issuedElapsedMs < 60_000 }
    private fun status(name: String) {
        val owner = account ?: return
        if (name !in state.value.orders || (owner.accountId to name) in posting || state.value.busy) return
        work(name) { account, api, _, current ->
            val receipt = api.status(account, name)
            if (current()) { journal?.invoke(account)?.record(account, name, receipt.stage); restore(account); hint(name, receipt) }
        }
    }
    private fun hint(name: String, receipt: RegistrarReceipt) {
        mutable.update { state -> state.copy(orderActionHints = if (receipt.actionHint == null ||
            state.orders[name] in setOf(RegistrarStage.SUCCEEDED, RegistrarStage.FAILED))
            state.orderActionHints - name else state.orderActionHints + (name to receipt.actionHint)) }
    }
    private fun directory(name: String? = null) {
        val owner = account ?: return
        val before = name?.let { n -> state.value.owned.singleOrNull { it.name == n } ?: return }
        if (!enabled(owner) || session == null) return
        val version = ++directoryRead
        val stamp = context(owner) ?: return
        fun current() = account == owner && version == directoryRead && context(owner) == stamp
        mutable.update {
            it.copy(
                loadingOwned = true,
                ownedError = null,
                ownedErrorCode = null,
                renewalNotice = null,
                renewalNoticeDomain = null,
            )
        }
        scope.launch {
            try {
                val api = session(owner)
                if (before == null) {
                    val rows = api.list(owner)
                    if (current()) mutable.update { it.copy(owned = rows, ownedError = null, ownedErrorCode = null) }
                } else {
                    val row = api.get(owner, before.name)
                    if (row.name != before.name) throw CloudException("读取的注册域名不匹配")
                    val message = when {
                        row.expiresAt == null -> "注册商尚未提供到期日"
                        before.expiresAt == null -> "已读取当前到期日，无法确认是否续费"
                        Instant.parse(row.expiresAt) == Instant.parse(before.expiresAt) -> "到期日未变，尚未确认续费"
                        else -> "已读取新的到期日，请核对官方记录"
                    }
                    if (current()) mutable.update { it.copy(owned = it.owned.map { old -> if (old.name == row.name) row else old },
                        ownedError = null, ownedErrorCode = null, renewalNotice = message, renewalNoticeDomain = row.name) }
                }
            } catch (e: CancellationException) { throw e }
              catch (e: Exception) {
                  if (current()) {
                      val failureCode = if (before == null) (e as? CloudFailure)?.code else null
                      mutable.update { it.copy(ownedError = safeMessage(e), ownedErrorCode = failureCode) }
                  }
              }
            finally { if (account == owner && version == directoryRead) mutable.update { it.copy(loadingOwned = false) } }
        }
    }
    private fun dns(name: String) {
        if (state.value.owned.none { it.name == name } && state.value.orders[name] != RegistrarStage.SUCCEEDED) return
        work(name) { owner, api, _, current ->
            val zone = api.zone(owner, name)?.takeIf { it.ref.account == owner && it.name.equals(name, true) &&
                it.status == "active" && !it.paused } ?: throw CloudException("当前账号尚无可用的同名托管区域；请稍后重试或检查 Zone 权限")
            if (current()) openDns(zone)
        }
    }
    companion object {
        const val DEFAULT_LIMIT = 8
        const val NOTICE = "搜索结果仅供参考，点选域名后实时核价"
        const val INVALID_KEYWORD = "请输入 1–100 位、仅含字母、数字、点（.）或连字符（-）的域名关键词"
        private val PRICE = Regex("[0-9]{1,12}([.][0-9]{1,6})?")
    }
}
