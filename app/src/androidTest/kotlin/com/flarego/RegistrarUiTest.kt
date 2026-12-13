package com.flarego

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import com.flarego.core.application.AppController
import com.flarego.core.application.dns.DnsIntent
import com.flarego.core.application.dns.DnsPagePort
import com.flarego.core.application.dns.DnsPageState
import com.flarego.core.application.management.CloudflareManagement
import com.flarego.core.application.registrar.RegistrarController
import com.flarego.core.application.zones.ZoneIntent
import com.flarego.core.application.zones.ZonePagePort
import com.flarego.core.application.zones.ZonePageState
import com.flarego.core.cloudflare.HttpRequest
import com.flarego.core.cloudflare.HttpTransport
import com.flarego.core.demo.DemoDnsManagement
import com.flarego.core.demo.DemoRegistrar
import com.flarego.core.demo.DemoSession
import com.flarego.core.demo.demoConnections
import com.flarego.core.model.*
import com.flarego.core.ports.ByteSink
import com.flarego.core.ports.HttpResponseHead
import com.flarego.core.ports.MemoryStore
import com.flarego.core.ports.RegistrarDispatch
import com.flarego.core.ports.RegistrarSession
import com.flarego.core.ports.SessionFactory
import com.flarego.core.ports.TransferPort
import com.flarego.ui.FlareGoApp
import com.flarego.ui.FlareGoTheme
import com.flarego.ui.registrar.DomainRegisterPage
import com.flarego.ui.registrar.DomainRenewPage
import com.flarego.ui.registrar.RegistrarDirectorySection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import java.util.UUID

/**
 * Native UI regression & negative coverage using real MainActivity + FlareGoViewModel demo runtime
 * (with cloud transport strictly blocked so zero production credentials or DNS are ever touched).
 */
class RegistrarUiTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val application get() = instrumentation.targetContext.applicationContext as Application
    private val accountA = AccountScope("demo-production", "demo")
    private val accountB = AccountScope("demo-sandbox", "sandbox")

    private var model: FlareGoViewModel? = null
    private var initialConnections: List<Connection> = emptyList()

    private val callbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityPreCreated(activity: Activity, state: Bundle?) {
            if (activity !is MainActivity || model != null) return
            val blockedTransport: (String) -> HttpTransport = {
                HttpTransport { error("RegistrarUiTest demo runtime must never hit cloud transport") }
            }
            val blockedTransfers: (String) -> TransferPort = {
                object : TransferPort {
                    override suspend fun download(request: HttpRequest, sink: ByteSink): HttpResponseHead =
                        error("RegistrarUiTest demo runtime must never hit cloud transfers")
                }
            }
            val vm = FlareGoViewModel(
                application,
                Dispatchers.IO,
                transportForToken = blockedTransport,
                transfersForToken = blockedTransfers,
            )
            initialConnections = vm.controller.state.value.connections
            model = vm
            activity.viewModelStore.put(
                "androidx.lifecycle.ViewModelProvider.DefaultKey:com.flarego.FlareGoViewModel",
                vm,
            )
        }
        override fun onActivityCreated(activity: Activity, state: Bundle?) {}
        override fun onActivityStarted(activity: Activity) {}
        override fun onActivityResumed(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivityStopped(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    }

    @get:Rule(order = 1)
    val lifecycleFixture = object : ExternalResource() {
        override fun before() {
            model = null
            instrumentation.runOnMainSync { application.registerActivityLifecycleCallbacks(callbacks) }
        }
        override fun after() {
            instrumentation.runOnMainSync { application.unregisterActivityLifecycleCallbacks(callbacks) }
        }
    }

    @get:Rule(order = 2)
    val compose = createAndroidComposeRule<MainActivity>()

    @After
    fun restoreInitialConnections() {
        val vm = model ?: return
        compose.runOnIdle {
            vm.controller.reloadConnections(initialConnections)
        }
    }

    private fun seedDemoRuntimeConnections(): Pair<Connection, Connection> {
        val vm = checkNotNull(model)
        val suffix = UUID.randomUUID().toString().take(8)
        val primary = Connection("demo-ui-$suffix", "Registrar主账号-$suffix", "demo-$suffix", demo = true)
        val sandbox = Connection("demo-sandbox-$suffix", "Registrar沙箱-$suffix", "sandbox", demo = true)
        compose.runOnIdle {
            vm.controller.reloadConnections(initialConnections + listOf(primary, sandbox))
            vm.controller.selectConnection(primary)
        }
        compose.waitUntil(10_000) { vm.controller.state.value.selected?.id == primary.id }
        return primary to sandbox
    }

    @Test
    fun mainActivityDemoSearchBuySecondRowWriteFirstDnsAndReturn() {
        val vm = checkNotNull(model)
        val (primary, sandbox) = seedDemoRuntimeConnections()

        // 1. From real MainActivity Overview -> Domains directory shows DNS 托管 first, 注册与续费 second (no permanent buy row).
        compose.onNodeWithTag("nav-domains").performClick()
        compose.waitUntil(10_000) { vm.registrar.state.value.owned.any { it.name == "example.com" } }
        val dnsHeading = compose.onNodeWithText("DNS 托管").assertIsDisplayed().getUnclippedBoundsInRoot()
        val registrarHeading = compose.onNodeWithText("注册与续费").performScrollTo().assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("DNS 托管必须在注册与续费之前", dnsHeading.bottom < registrarHeading.top)
        compose.onNodeWithTag("zone-open-registrar").assertDoesNotExist()
        compose.onNodeWithTag("registrar-owned-example.com").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("到期日 2027-06-15 · 续费").assertIsDisplayed()

        compose.captureDomainEvidence("directory")
        // 2. Demo renewal on example.com: jump previews path only; expiry updates ONLY on explicit refresh.
        compose.onNodeWithTag("registrar-owned-example.com").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            vm.controller.state.value.page == Page.DNS && vm.management.dns.state.value.zoneName == "example.com"
        }
        compose.onNodeWithTag("zone-detail-name").assertTextEquals("example.com")
        compose.onNodeWithTag("registrar-renew-domain").assertIsDisplayed()
        compose.onNodeWithTag("registrar-renew-expiry").assertTextEquals("2027-06-15")
        compose.onNodeWithTag("registrar-renew-autorenew").assertTextEquals("关闭")
        compose.onNodeWithTag("registrar-renew-demo-note").assertIsDisplayed()

        compose.onNodeWithTag("registrar-refresh-expiry").performScrollTo().performClick()
        compose.waitUntil(10_000) { vm.registrar.state.value.renewalNotice != null }
        compose.onNodeWithTag("registrar-renewal-notice").assertTextContains("到期日未变", substring = true)

        compose.captureDomainEvidence("renew")
        compose.onNodeWithTag("registrar-renew-console").performScrollTo().performClick()
        compose.onNodeWithTag("registrar-demo-renew-sheet").assertIsDisplayed()
        compose.onNodeWithTag("registrar-demo-renew-confirm").performClick()
        compose.onNodeWithTag("registrar-renew-expiry").assertTextEquals("2027-06-15")

        compose.onNodeWithTag("registrar-refresh-expiry").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            vm.registrar.state.value.owned.firstOrNull { it.name == "example.com" }?.expiresAt?.startsWith("2028-06-15") == true
        }
        compose.onNodeWithTag("registrar-renew-expiry").assertTextEquals("2028-06-15")
        compose.onNodeWithTag("registrar-renewal-notice").assertTextContains("已读取新的到期日", substring = true)

        // Back to Domains directory shows updated expiry.
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("到期日 2028-06-15 · 续费").performScrollTo().assertIsDisplayed()

        // The DNS directory entry must resolve to the very same account + Zone, at the record list.
        val renewalScope = checkNotNull(vm.controller.state.value.recent.filterIsInstance<RecentVisit.Zone>()
            .firstOrNull { it.domain.name == "example.com" }).domain
        val account = AccountScope(primary.id, primary.accountId)
        compose.runOnIdle { vm.management.zones.onIntent(ZoneIntent.Load(account)) }
        compose.waitUntil(10_000) { vm.management.zones.state.value.zones.any { it.ref.zoneId == renewalScope.id } }
        compose.onNodeWithTag("zone-row-${renewalScope.id}").performScrollTo().performClick()
        compose.waitUntil(10_000) { vm.management.dns.state.value.zoneName == "example.com" }
        assertEquals(ZoneScope(account, renewalScope.id), vm.management.dns.state.value.scope)
        compose.onNodeWithTag("zone-tab-dns").assertIsDisplayed()
        compose.captureDomainEvidence("zone")
        compose.onNodeWithTag("dns-view-all").performScrollTo().performClick()
        compose.onNodeWithTag("dns-search-toggle").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("dns-view-all").assertExists()
        Espresso.pressBack()
        compose.onNodeWithTag("domain-add-menu").assertIsDisplayed()

        // 3. Search "example" via top-bar "+" menu -> "搜索与购买域名".
        compose.onNodeWithTag("domain-add-menu").performClick()
        compose.onNodeWithTag("domain-add-buy").performClick()
        compose.onNodeWithText("搜索与购买").assertIsDisplayed()
        compose.onNodeWithTag("registrar-search-field").performTextInput("example")
        compose.onNodeWithTag("registrar-search-field").performImeAction()
        compose.waitUntil(10_000) { vm.registrar.state.value.results.size >= 2 }
        compose.onNodeWithTag("registrar-result-example.net").assertIsDisplayed()
        compose.onNodeWithTag("registrar-result-example.org").assertIsDisplayed()
        compose.onAllNodesWithTag("registrar-open-console").assertCountEquals(0)

        // Editing keyword clears stale results immediately.
        compose.onNodeWithTag("registrar-search-field").performTextReplacement("other-word")
        compose.onNodeWithTag("registrar-result-example.org").assertDoesNotExist()
        compose.onNodeWithTag("registrar-idle-hint").assertIsDisplayed()

        // Re-search "example" via submit button.
        compose.onNodeWithTag("registrar-search-field").performTextReplacement("example")
        compose.onNodeWithTag("registrar-search-submit").performClick()
        compose.waitUntil(10_000) { vm.registrar.state.value.results.any { it.name == "example.org" } }

        // Tap 2nd row: example.org -> quote USD 9.48.
        compose.onNodeWithTag("registrar-result-example.org").performClick()
        compose.waitUntil(10_000) { vm.registrar.state.value.quote?.name == "example.org" }
        compose.onNodeWithTag("registrar-sheet-title").assertTextEquals("确认购买 example.org？")
        compose.onNodeWithTag("registrar-quote-account").assertTextEquals(primary.name)
        compose.onNodeWithTag("registrar-quote-price").assertTextEquals("USD 9.48")
        compose.onNodeWithTag("registrar-quote-renewal").assertTextEquals("USD 9.48 / 年")
        compose.onNodeWithTag("registrar-quote-autorenew").assertTextEquals("关闭")
        compose.onNodeWithTag("registrar-quote-nonrefundable").assert(hasAnyDescendant(hasText("不可退款", substring = true)))
        compose.onNodeWithTag("registrar-confirm-buy").assertTextContains("确认支付 USD 9.48")

        // Cancel preserves keyword & results; neither row submitted.
        compose.onNodeWithTag("registrar-sheet-cancel").performScrollTo().performClick()
        compose.onNodeWithTag("registrar-action-sheet").assertDoesNotExist()
        compose.onNodeWithTag("registrar-search-field").assertTextContains("example")
        compose.onNodeWithTag("registrar-result-example.org").assertIsDisplayed()
        compose.runOnIdle { assertTrue(vm.registrar.state.value.orders.isEmpty()) }

        // Re-open 2nd row and confirm purchase -> PENDING; 1st row (example.net) stays unsubmitted.
        compose.onNodeWithTag("registrar-result-example.org").performClick()
        compose.waitUntil(10_000) { vm.registrar.state.value.quote?.name == "example.org" }
        compose.onNodeWithTag("registrar-confirm-buy").performScrollTo().performClick()
        compose.waitUntil(10_000) { vm.registrar.state.value.orders["example.org"] == RegistrarStage.PENDING }
        compose.onNodeWithTag("registrar-sheet-title").assertTextEquals("正在注册 example.org")
        compose.onNodeWithTag("registrar-confirm-buy").assertDoesNotExist()

        // Return to list -> example.net still has NO submission; example.org shows PENDING.
        compose.onNodeWithTag("registrar-sheet-close").performScrollTo().performClick()
        compose.runOnIdle {
            assertFalse(vm.registrar.state.value.orders.containsKey("example.net"))
            assertEquals(RegistrarStage.PENDING, vm.registrar.state.value.orders["example.org"])
        }
        compose.onNodeWithText("已提交，不会重复购买").assertIsDisplayed()

        // Tap example.org -> query status -> SUCCEEDED -> open newly purchased example.org DNS!
        compose.onNodeWithTag("registrar-result-example.org").performClick()
        compose.onNodeWithTag("registrar-check-status").performScrollTo().performClick()
        compose.waitUntil(10_000) { vm.registrar.state.value.orders["example.org"] == RegistrarStage.SUCCEEDED }
        compose.onNodeWithTag("registrar-sheet-title").assertTextEquals("example.org 已注册")
        compose.onNodeWithTag("registrar-open-dns").performScrollTo().performClick()

        // 4. Real Page.DNS for newly bought example.org: write first A record and read it back!
        compose.waitUntil(10_000) {
            vm.controller.state.value.page == Page.DNS &&
                vm.management.zones.state.value.selected?.name == "example.org" &&
                vm.management.dns.state.value.scope?.zoneId == vm.management.zones.state.value.selected?.ref?.zoneId
        }
        compose.onNodeWithTag("zone-tab-dns").assertIsSelected()
        compose.onNodeWithTag("dns-add-record").performScrollTo().performClick()
        compose.onNodeWithTag("nav-domains").assertDoesNotExist()
        compose.onNodeWithTag("dns-name").performScrollTo().performTextReplacement("www")
        compose.onNodeWithTag("dns-content").performScrollTo().performTextReplacement("192.0.2.25")
        Espresso.closeSoftKeyboard()
        compose.captureDomainEvidence("edit-a")
        compose.onNodeWithTag("dns-preview").assertIsDisplayed().performClick()
        compose.waitUntil(10_000) { vm.management.dns.state.value.preparedChange != null }
        compose.onNodeWithTag("dns-preview-back").assertExists()
        compose.captureDomainEvidence("review-a")
        Espresso.pressBack()
        compose.onNodeWithTag("dns-content").assertTextContains("192.0.2.25")
        compose.onNodeWithTag("dns-preview").performClick()
        compose.waitUntil(10_000) { vm.management.dns.state.value.preparedChange != null }
        compose.onNodeWithTag("dns-preview-confirm").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            vm.management.dns.state.value.rows.any { it.content == "192.0.2.25" }
        }
        compose.onNodeWithText("192.0.2.25", substring = true).assertIsDisplayed()

        // 5. Back from new domain's DNS returns straight to Page.BUY with keyword & results intact, no stale sheet.
        compose.onNodeWithContentDescription("返回").performClick()
        compose.waitUntil(10_000) { vm.controller.state.value.page == Page.BUY }
        compose.onNodeWithTag("registrar-action-sheet").assertDoesNotExist()
        compose.onNodeWithTag("registrar-search-field").assertTextContains("example")
        compose.onNodeWithTag("registrar-result-example.org").assertIsDisplayed()
        compose.onNodeWithText("已注册 · 管理 DNS").assertIsDisplayed()

        // 6. Two-domain renewal notice isolation (example.com vs example.org) in real runtime.
        compose.onNodeWithContentDescription("返回").performClick()
        compose.waitUntil(10_000) {
            val names = vm.registrar.state.value.owned.map { it.name }.toSet()
            "example.com" in names && "example.org" in names
        }
        compose.onNodeWithTag("registrar-owned-example.org").performScrollTo().performClick()
        compose.onNodeWithTag("registrar-renewal-notice").assertDoesNotExist()
        compose.onNodeWithTag("registrar-refresh-expiry").performScrollTo().performClick()
        compose.waitUntil(10_000) { vm.registrar.state.value.renewalNoticeDomain == "example.org" }
        compose.onNodeWithTag("registrar-renewal-notice").assertTextContains("到期日未变", substring = true)

        // Go back and open example.com: must NOT inherit example.org's notice!
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithTag("registrar-owned-example.com").performScrollTo().performClick()
        compose.onNodeWithTag("registrar-renewal-notice").assertDoesNotExist()
        compose.onNodeWithContentDescription("返回").performClick()

        // 7. Account switch from Page.BUY routes to the new account's Page.DOMAINS first:
        // verify new account's directory isolation before opening its own search & purchase entry.
        compose.onNodeWithTag("domain-add-menu").performClick()
        compose.onNodeWithTag("domain-add-buy").performClick()
        compose.onNodeWithTag("registrar-result-example.net").performClick()
        compose.waitUntil(10_000) { vm.registrar.state.value.quote?.name == "example.net" }
        compose.onNodeWithTag("registrar-sheet-cancel").performScrollTo().performClick()
        compose.onNodeWithContentDescription("切换云账号").performClick()
        compose.onNodeWithText(sandbox.name).performClick()
        compose.waitUntil(10_000) {
            vm.controller.state.value.selected?.id == sandbox.id &&
                vm.controller.state.value.page == Page.DOMAINS &&
                vm.registrar.state.value.scope == AccountScope(sandbox.id, sandbox.accountId)
        }
        // Directory isolation on sandbox's own DOMAINS page (sandbox demo owns 0 domains and 0 zones).
        compose.onNodeWithTag("registrar-action-sheet").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(AccountScope(sandbox.id, sandbox.accountId), vm.registrar.state.value.scope)
            assertTrue(vm.registrar.state.value.orders.isEmpty())
            assertTrue(vm.registrar.state.value.owned.isEmpty())
            assertTrue(vm.registrar.state.value.quote == null)
        }
        compose.onNodeWithTag("registrar-owned-example.org").assertDoesNotExist()
        compose.onNodeWithTag("zone-row-zone-demo").assertDoesNotExist()

        // Enter sandbox's own registrar entry from DOMAINS top-bar "+" menu and verify clean empty search & no stale quote/orders.
        compose.onNodeWithTag("domain-add-menu").performClick()
        compose.onNodeWithTag("domain-add-buy").performClick()
        compose.waitUntil(10_000) { vm.controller.state.value.page == Page.BUY }
        compose.onNodeWithTag("registrar-action-sheet").assertDoesNotExist()
        compose.onNodeWithTag("registrar-orders-section").assertDoesNotExist()
        compose.onNodeWithTag("registrar-result-example.net").assertDoesNotExist()
        compose.onNodeWithTag("registrar-result-example.org").assertDoesNotExist()
        compose.onNodeWithTag("registrar-search-field").assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.EditableText,
                androidx.compose.ui.text.AnnotatedString(""),
            ),
        )

        // 8. Return to sandbox DOMAINS, then switch back to primary demo account: existing hosted Zone & DNS CRUD remains intact.
        compose.onNodeWithContentDescription("返回").performClick()
        compose.waitUntil(10_000) { vm.controller.state.value.page == Page.DOMAINS }
        compose.onNodeWithContentDescription("切换云账号").performClick()
        compose.onNodeWithText(primary.name).performClick()
        compose.waitUntil(10_000) {
            vm.controller.state.value.selected?.id == primary.id &&
                vm.management.zones.state.value.zones.any { it.ref.zoneId == "zone-demo" }
        }
        compose.onNodeWithTag("zone-row-zone-demo").performScrollTo().performClick()
        compose.waitUntil(10_000) { vm.management.dns.state.value.rows.isNotEmpty() }
        compose.onNodeWithTag("zone-tab-dns").assertIsSelected()
        compose.onNodeWithText("192.0.2.10", substring = true).assertIsDisplayed()
    }

    @Test
    fun persistedOrderReopenedFromSqliteStaysReachableWhenSearchingAnotherCandidateWithoutRepay() {
        val suffix = UUID.randomUUID().toString().take(8)
        val conn = Connection("demo-recover-$suffix", "恢复测试 · 演示", "recover-$suffix", demo = true)
        val owner = AccountScope(conn.id, conn.accountId)
        var registerCalls = 0
        var statusCalls = 0

        // Write PENDING order A into SQLite and close the helper cleanly before reopening.
        AndroidRegistrarJournal(application, demo = true).use { writer ->
            assertTrue(writer.reserve(owner, "recover.org"))
            writer.record(owner, "recover.org", RegistrarStage.PENDING)
        }

        // Reopen a brand-new SQLite helper and fresh RegistrarController (covers DB reopen & controller recovery, not OS process kill).
        AndroidRegistrarJournal(application, demo = true).use { reopenedJournal ->
            val demoDns = DemoDnsManagement(conn)
            val baseDemo = DemoRegistrar(conn, demoDns, reopenedJournal)
            val spySession = object : RegistrarSession by baseDemo {
                override suspend fun search(account: AccountScope, keyword: String, limit: Int): List<RegistrarCandidate> =
                    listOf(RegistrarCandidate("other-candidate.net", true, "standard", "USD", "10.11", "10.11"))

                override suspend fun register(
                    account: AccountScope,
                    name: String,
                    beforeSend: RegistrarDispatch,
                ): RegistrarReceipt {
                    registerCalls++
                    return baseDemo.register(account, name, beforeSend)
                }

                override suspend fun status(account: AccountScope, name: String): RegistrarReceipt {
                    statusCalls++
                    return RegistrarReceipt(RegistrarStage.SUCCEEDED)
                }
            }

            compose.runOnUiThread {
                compose.activity.setContent {
                    val scope = rememberCoroutineScope()
                    val recovered = remember {
                        RegistrarController(
                            scope = scope,
                            search = { acct, kw, lim -> spySession.search(acct, kw, lim) },
                            enabled = { true },
                            nowMs = { 10_000L },
                            session = { spySession },
                            journal = { reopenedJournal },
                            demo = { true },
                        ).also { it.bind(owner) }
                    }
                    val state by recovered.state.collectAsState()
                    FlareGoTheme {
                        Surface(Modifier.fillMaxSize()) {
                            DomainRegisterPage(
                                state = state,
                                onIntent = recovered::onIntent,
                                onOpenConsole = {},
                                demo = true,
                                accountName = conn.name,
                                expectedScope = owner,
                            )
                        }
                    }
                }
            }
            compose.waitForIdle()

            // 1. Empty search shows reopened persisted order A immediately.
            compose.onNodeWithTag("registrar-results-list")
                .performScrollToNode(hasTestTag("registrar-order-recover.org"))
            compose.onNodeWithTag("registrar-order-recover.org").assertIsDisplayed()

            // 2. Search returning only unrelated candidate B ("other-candidate.net") must NOT hide order A.
            compose.onNodeWithTag("registrar-search-field").performTextInput("other")
            compose.onNodeWithTag("registrar-search-submit").performClick()
            compose.onNodeWithTag("registrar-result-other-candidate.net").assertIsDisplayed()
            compose.onNodeWithTag("registrar-results-list")
                .performScrollToNode(hasTestTag("registrar-order-recover.org"))
            compose.onNodeWithTag("registrar-order-recover.org").assertIsDisplayed().performClick()

            // 3. Viewing order A and querying status performs read-only check with zero second POST/payment.
            compose.onNodeWithTag("registrar-sheet-title").assertTextEquals("正在注册 recover.org")
            compose.onNodeWithTag("registrar-confirm-buy").assertDoesNotExist()
            compose.onNodeWithTag("registrar-check-status").performScrollTo().performClick()
            compose.onNodeWithTag("registrar-sheet-title").assertTextEquals("recover.org 已注册")
            compose.runOnIdle {
                assertEquals("Read-only status check must never trigger register POST", 0, registerCalls)
                assertEquals(1, statusCalls)
            }
        }
    }

    @Test
    fun blockedToSucceededActionRequiredEmailHintAndRenewalNoticeIsolation() {
        val intents = mutableListOf<RegistrarIntent>()
        val stateHolder = mutableStateOf(
            RegistrarSearch(
                scope = accountA,
                orders = mapOf(
                    "blocked.org" to RegistrarStage.BLOCKED,
                    "verify.org" to RegistrarStage.ACTION_REQUIRED,
                ),
                orderActionHints = mapOf(
                    "verify.org" to "请核对注册邮箱中的确认邮件",
                ),
                owned = listOf(
                    RegistrarDomain("example.com", "2027-06-15T00:00:00Z", false, "active"),
                    RegistrarDomain("example.org", "2027-06-15T00:00:00Z", false, "active"),
                ),
                renewalNotice = "已读取新的到期日，请核对官方记录",
                renewalNoticeDomain = "example.com",
            ),
        )
        var renewTarget by mutableStateOf<String?>(null)

        compose.runOnUiThread {
            compose.activity.setContent {
                FlareGoTheme {
                    Surface(Modifier.fillMaxSize()) {
                        val currentRenew = renewTarget
                        if (currentRenew == null) {
                            DomainRegisterPage(
                                state = stateHolder.value,
                                onIntent = { intent ->
                                    intents += intent
                                    when (intent) {
                                        is RegistrarIntent.Select -> stateHolder.value =
                                            stateHolder.value.copy(selectedName = intent.name)
                                        is RegistrarIntent.Status -> if (intent.name == "blocked.org") {
                                            stateHolder.value = stateHolder.value.copy(
                                                orders = stateHolder.value.orders + ("blocked.org" to RegistrarStage.SUCCEEDED),
                                            )
                                        }
                                        RegistrarIntent.Dismiss -> stateHolder.value =
                                            stateHolder.value.copy(selectedName = null)
                                        else -> Unit
                                    }
                                },
                                onOpenConsole = {},
                                accountName = "主账号",
                                expectedScope = accountA,
                            )
                        } else {
                            DomainRenewPage(
                                domainName = currentRenew,
                                state = stateHolder.value,
                                onIntent = { intents += it },
                                onOpenConsole = {},
                                demo = true,
                                expectedScope = accountA,
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        // 1. BLOCKED means third-party processing (NOT "cannot buy"), offers manual status check -> SUCCEEDED.
        compose.onNodeWithTag("registrar-results-list")
            .performScrollToNode(hasTestTag("registrar-order-blocked.org"))
        compose.onNodeWithTag("registrar-order-blocked.org").assertIsDisplayed().performClick()
        compose.onNodeWithTag("registrar-sheet-title").assertTextEquals("等待第三方处理 blocked.org")
        compose.onNodeWithTag("registrar-action-hint").assertTextContains("第三方处理", substring = true)
        compose.onNodeWithTag("registrar-confirm-buy").assertDoesNotExist()
        compose.onNodeWithTag("registrar-check-status").performScrollTo().performClick()
        compose.onNodeWithTag("registrar-sheet-title").assertTextEquals("blocked.org 已注册")
        compose.onNodeWithTag("registrar-open-dns").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("registrar-sheet-close").performScrollTo().performClick()

        // 2. ACTION_REQUIRED shows safe email verification hint, does NOT guess billing errors, allows status check.
        compose.onNodeWithTag("registrar-results-list")
            .performScrollToNode(hasTestTag("registrar-order-verify.org"))
        compose.onNodeWithTag("registrar-order-verify.org").assertIsDisplayed().performClick()
        compose.onNodeWithTag("registrar-sheet-title").assertTextEquals("需要完成确认 verify.org")
        compose.onNodeWithTag("registrar-action-hint").assertTextEquals("请核对注册邮箱中的确认邮件")
        compose.onNodeWithText("账单", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("registrar-confirm-buy").assertDoesNotExist()
        compose.onNodeWithTag("registrar-check-status").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(RegistrarIntent.Status("verify.org") in intents) }
        compose.onNodeWithTag("registrar-sheet-close").performScrollTo().performClick()

        // 3. Two-domain renewal notice isolation: example.com shows notice, example.org does NOT.
        compose.runOnIdle { renewTarget = "example.com" }
        compose.onNodeWithTag("registrar-renewal-notice").assertTextContains("已读取新的到期日", substring = true)
        compose.runOnIdle { renewTarget = "example.org" }
        compose.onNodeWithTag("registrar-renewal-notice").assertDoesNotExist()
    }

    @Test
    fun pageDnsFromBuyEntryNeverExposesStaleZoneBeforeMatchingIdAndName() {
        val connection = demoConnections.first()
        val account = AccountScope(connection.id, connection.accountId)
        val oldZone = ZoneDetails(
            ZoneScope(account, "zone-old"),
            "old.example.com",
            "active",
            false,
            "full",
            listOf("ada.ns.cloudflare.com"),
            JsonObject(emptyMap()),
        )
        val targetZone = ZoneDetails(
            ZoneScope(account, "zone-new"),
            "new.example.com",
            "active",
            false,
            "full",
            listOf("ben.ns.cloudflare.com"),
            JsonObject(emptyMap()),
        )
        val wrongNameSameId = targetZone.copy(name = "wrong.example.com")

        val dnsState = MutableStateFlow(DnsPageState(scope = oldZone.ref))
        val dnsPort = object : DnsPagePort {
            override val state: StateFlow<DnsPageState> = dnsState
            override fun onIntent(intent: DnsIntent) = Unit
        }
        // Start from a real directory state (selected = null) so the Domains directory entry exists;
        // once stale oldZone is injected after entering BUY, keep it present to prove FlareGoApp masks it.
        val zoneState = MutableStateFlow(
            ZonePageState(account = account, zones = listOf(oldZone, targetZone), selected = null, demo = true),
        )
        val zonePort = object : ZonePagePort {
            override val state: StateFlow<ZonePageState> = zoneState
            override fun onIntent(intent: ZoneIntent) = Unit
        }
        lateinit var appController: AppController

        compose.runOnUiThread {
            compose.activity.setContent {
                val scope = rememberCoroutineScope()
                val controller = remember {
                    AppController(scope, SessionFactory { DemoSession(it) }, MemoryStore(), demoConnections)
                }
                val registrar = remember {
                    RegistrarController(scope, { _, _, _ -> emptyList() }, enabled = { true })
                }
                appController = controller
                FlareGoApp(
                    controller,
                    {},
                    {},
                    management = CloudflareManagement(dnsPort, zonePort),
                    registrar = registrar,
                )
            }
        }
        compose.waitForIdle()

        // Walk real DOMAINS directory (selected = null) -> top-bar "+" menu -> BUY entry first.
        compose.onNodeWithTag("nav-domains").performClick()
        compose.onNodeWithTag("domain-add-menu").performClick()
        compose.onNodeWithTag("domain-add-buy").performClick()
        compose.runOnIdle {
            assertEquals(Page.BUY, appController.state.value.page)
            // Now inject stale oldZone right before opening targetZone from the allowed BUY source.
            zoneState.value = zoneState.value.copy(selected = oldZone)
            appController.openRegistrarZone(targetZone)
            assertEquals(Page.DNS, appController.state.value.page)
        }

        // While zoneState.selected genuinely still holds oldZone, Page.DNS must show loading and hide old Zone actions.
        compose.runOnIdle { assertEquals(oldZone, zoneState.value.selected) }
        compose.onNodeWithTag("dns-zone-loading").assertDoesNotExist()
        compose.onNodeWithTag("zone-tab-dns").assertDoesNotExist()
        compose.onNodeWithText("old.example.com").assertDoesNotExist()

        // Even with matching zoneId but mismatched domain name, still must not render Zone/DNS controls.
        compose.runOnIdle { zoneState.value = zoneState.value.copy(selected = wrongNameSameId) }
        compose.onNodeWithTag("dns-zone-loading").assertDoesNotExist()
        compose.onNodeWithTag("zone-tab-dns").assertDoesNotExist()

        // Once account + zoneId + name all match, DNS management becomes available.
        compose.runOnIdle {
            zoneState.value = zoneState.value.copy(selected = targetZone)
            dnsState.value = DnsPageState(scope = targetZone.ref)
        }
        compose.onNodeWithTag("zone-tab-dns").assertIsDisplayed().assertIsSelected()
    }

    @Test
    fun confirmPreventsDoubleSubmitAndRejectsForeignAccountQuote() {
        val quote = RegistrarQuote(accountA, "example.net", "USD", "10.11", "10.11", 100L, id = 7L)
        val intents = mutableListOf<RegistrarIntent>()
        val stateHolder = mutableStateOf(
            RegistrarSearch(
                scope = accountA,
                keyword = "example",
                results = listOf(RegistrarCandidate("example.net", true, "standard", "USD", "10.11", "10.11")),
                selectedName = "example.net",
                quote = quote,
            ),
        )

        compose.runOnUiThread {
            compose.activity.setContent {
                FlareGoTheme {
                    Surface(Modifier.fillMaxSize()) {
                        DomainRegisterPage(
                            state = stateHolder.value,
                            onIntent = { intents += it },
                            onOpenConsole = {},
                            accountName = "主账号",
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag("registrar-confirm-buy").performScrollTo().performClick()
        compose.onNodeWithTag("registrar-confirm-buy").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(listOf(RegistrarIntent.Confirm(quote)), intents) }

        compose.runOnIdle {
            stateHolder.value = stateHolder.value.copy(
                scope = accountB,
                quote = quote,
                selectedName = "example.net",
                busy = false,
            )
        }
        compose.onNodeWithTag("registrar-confirm-buy").assertDoesNotExist()
    }

    @Test
    fun realAccountRenewOpensOfficialConsoleUrlWithoutDemoDialog() {
        val openedUrls = mutableListOf<String>()
        val intents = mutableListOf<RegistrarIntent>()
        val officialUrl = "https://dash.cloudflare.com/0123456789abcdef0123456789abcdef/domains/registrations"
        val realState = RegistrarSearch(
            scope = AccountScope("real-conn", "0123456789abcdef0123456789abcdef"),
            owned = listOf(RegistrarDomain("real.example", "2027-09-01T00:00:00Z", true, "active")),
            consoleUrl = officialUrl,
        )

        compose.runOnUiThread {
            compose.activity.setContent {
                CompositionLocalProvider(
                    LocalUriHandler provides object : UriHandler {
                        override fun openUri(uri: String) {
                            openedUrls += uri
                        }
                    },
                ) {
                    FlareGoTheme {
                        Surface(Modifier.fillMaxSize()) {
                            DomainRenewPage(
                                domainName = "real.example",
                                state = realState,
                                onIntent = { intents += it },
                                onOpenConsole = {},
                                demo = false,
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag("registrar-renew-demo-note").assertDoesNotExist()
        compose.onNodeWithTag("registrar-renew-expiry").assertTextEquals("2027-09-01")
        compose.onNodeWithTag("registrar-renew-autorenew").assertTextEquals("开启")
        compose.onNodeWithTag("registrar-renew-console").performScrollTo().performClick()
        compose.onNodeWithTag("registrar-demo-renew-sheet").assertDoesNotExist()
        compose.onNodeWithTag("registrar-refresh-expiry").performScrollTo().performClick()

        compose.runOnIdle {
            assertEquals(listOf(officialUrl), openedUrls)
            assertEquals(listOf(RegistrarIntent.RefreshExpiry("real.example")), intents)
        }
    }

    @Test
    fun narrowScreenAndLargeFontKeepAllPrimaryActionsReachable() {
        val quote = RegistrarQuote(accountA, "very-long-domain-example.net", "USD", "10.11", "10.11", 100L, id = 9L)
        val screenState = mutableStateOf(
            RegistrarSearch(
                scope = accountA,
                keyword = "very-long-domain-example",
                results = listOf(
                    RegistrarCandidate("very-long-domain-example.net", true, "standard", "USD", "10.11", "10.11"),
                ),
                selectedName = "very-long-domain-example.net",
                quote = quote,
                owned = listOf(RegistrarDomain("very-long-domain-example.com", "2027-06-15T00:00:00Z", false, "active")),
            ),
        )
        var showRenew by mutableStateOf(false)

        compose.runOnUiThread {
            compose.activity.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.8f)) {
                    FlareGoTheme {
                        Surface(Modifier.fillMaxSize()) {
                            Box(Modifier.width(320.dp).fillMaxHeight()) {
                                if (!showRenew) {
                                    DomainRegisterPage(
                                        state = screenState.value,
                                        onIntent = {},
                                        onOpenConsole = {},
                                        demo = true,
                                        accountName = "Production · 演示",
                                    )
                                } else {
                                    DomainRenewPage(
                                        domainName = "very-long-domain-example.com",
                                        state = screenState.value,
                                        onIntent = {},
                                        onOpenConsole = {},
                                        demo = true,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        val confirm = compose.onNodeWithTag("registrar-confirm-buy").performScrollTo().assertIsDisplayed().assertIsEnabled()
        val cancel = compose.onNodeWithTag("registrar-sheet-cancel").performScrollTo().assertIsDisplayed().assertIsEnabled()
        confirm.assertHeightIsAtLeast(48.dp)
        cancel.assertHeightIsAtLeast(48.dp)

        compose.runOnIdle { showRenew = true }
        val renewConsole = compose.onNodeWithTag("registrar-renew-console").performScrollTo().assertIsDisplayed().assertIsEnabled()
        val renewRefresh = compose.onNodeWithTag("registrar-refresh-expiry").performScrollTo().assertIsDisplayed().assertIsEnabled()
        renewConsole.assertHeightIsAtLeast(48.dp)
        renewRefresh.assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun scopeMismatchDuringAccountSwitchHidesOldDomainQuoteAndBlocksActions() {
        val intents = mutableListOf<RegistrarIntent>()
        val openedUrls = mutableListOf<String>()
        val staleQuote = RegistrarQuote(accountA, "example.net", "USD", "10.11", "10.11", 100L, id = 3L)
        val accountAState = RegistrarSearch(
            scope = accountA,
            keyword = "example",
            results = listOf(RegistrarCandidate("example.net", true, "standard", "USD", "10.11", "10.11")),
            selectedName = "example.net",
            quote = staleQuote,
            owned = listOf(RegistrarDomain("example.com", "2027-06-15T00:00:00Z", false, "active")),
            consoleUrl = "https://dash.cloudflare.com/0123456789abcdef0123456789abcdef/domains/registrations",
        )
        var viewMode by mutableStateOf(0)

        compose.runOnUiThread {
            compose.activity.setContent {
                CompositionLocalProvider(
                    LocalUriHandler provides object : UriHandler {
                        override fun openUri(uri: String) {
                            openedUrls += uri
                        }
                    },
                ) {
                    FlareGoTheme {
                        Surface(Modifier.fillMaxSize()) {
                            when (viewMode) {
                                0 -> DomainRegisterPage(
                                    state = accountAState,
                                    onIntent = { intents += it },
                                    onOpenConsole = {},
                                    demo = false,
                                    accountName = "账号 B",
                                    expectedScope = accountB,
                                )
                                1 -> DomainRenewPage(
                                    domainName = "example.com",
                                    state = accountAState,
                                    onIntent = { intents += it },
                                    onOpenConsole = {},
                                    demo = false,
                                    expectedScope = accountB,
                                )
                                else -> RegistrarDirectorySection(
                                    state = accountAState,
                                    query = "",
                                    onOpenSearch = {},
                                    onOpenRenew = {},
                                    onIntent = { intents += it },
                                    expectedScope = accountB,
                                )
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag("registrar-scope-mismatch").assertIsDisplayed()
        compose.onNodeWithTag("registrar-action-sheet").assertDoesNotExist()
        compose.onNodeWithTag("registrar-confirm-buy").assertDoesNotExist()
        compose.onNodeWithTag("registrar-result-example.net").assertDoesNotExist()

        compose.runOnIdle { viewMode = 1 }
        compose.onNodeWithTag("registrar-scope-mismatch").assertIsDisplayed()
        compose.onNodeWithTag("registrar-renew-expiry").assertDoesNotExist()
        compose.onNodeWithTag("registrar-renew-console").assertDoesNotExist()

        compose.runOnIdle { viewMode = 2 }
        compose.onNodeWithTag("registrar-owned-example.com").assertDoesNotExist()
        compose.onNodeWithTag("registrar-directory-group").assertDoesNotExist()
        compose.onNodeWithText("注册与续费").assertDoesNotExist()

        compose.runOnIdle {
            assertTrue(intents.isEmpty())
            assertTrue(openedUrls.isEmpty())
        }
    }

    @Test
    fun sameNameLocalOrderAndPendingOwnedNeverOpenDnsOrRepayAcrossCandidateAndOwnedExactPaths() {
        data class Case(
            val label: String,
            val domain: String,
            val stage: RegistrarStage,
            val hint: String?,
            val includeCandidate: Boolean,
        )

        val cases = listOf(
            Case("pending-candidate", "same-pending-a.org", RegistrarStage.PENDING, null, includeCandidate = true),
            Case("pending-owned-exact", "same-pending-b.org", RegistrarStage.PENDING, null, includeCandidate = false),
            Case(
                "action-required-candidate",
                "same-action-a.org",
                RegistrarStage.ACTION_REQUIRED,
                "请核对注册邮箱中的确认邮件",
                includeCandidate = true,
            ),
            Case(
                "action-required-owned-exact",
                "same-action-b.org",
                RegistrarStage.ACTION_REQUIRED,
                "请核对注册邮箱中的确认邮件",
                includeCandidate = false,
            ),
        )

        cases.forEach { case ->
            val suffix = UUID.randomUUID().toString().take(8)
            val conn = Connection("demo-conflict-$suffix", "同域冲突-${case.label}-$suffix", "conflict-$suffix", demo = true)
            val owner = AccountScope(conn.id, conn.accountId)
            var checkCalls = 0
            var registerCalls = 0
            var statusCalls = 0
            var zoneCalls = 0
            var openDnsCalls = 0

            AndroidRegistrarJournal(application, demo = true).use { writer ->
                assertTrue(writer.reserve(owner, case.domain))
                writer.record(owner, case.domain, case.stage)
            }

            AndroidRegistrarJournal(application, demo = true).use { journal ->
                val session = object : RegistrarSession {
                    override suspend fun search(account: AccountScope, keyword: String, limit: Int): List<RegistrarCandidate> =
                        if (case.includeCandidate) {
                            listOf(RegistrarCandidate(case.domain, false, "standard", "USD", "9.48", "9.48"))
                        } else emptyList()

                    override suspend fun check(account: AccountScope, name: String): RegistrarCandidate {
                        checkCalls++
                        error("Same-name local order must never trigger live quote check")
                    }

                    override suspend fun requirePurchasePermission(account: AccountScope, name: String) {
                        error("Same-name local order must never check purchase permission")
                    }

                    override suspend fun register(
                        account: AccountScope,
                        name: String,
                        beforeSend: RegistrarDispatch,
                    ): RegistrarReceipt {
                        registerCalls++
                        error("Same-name local order must never POST register")
                    }

                    override suspend fun status(account: AccountScope, name: String): RegistrarReceipt {
                        statusCalls++
                        return RegistrarReceipt(case.stage, case.hint)
                    }

                    override suspend fun list(account: AccountScope): List<RegistrarDomain> =
                        listOf(RegistrarDomain(case.domain, null, false, "registration_pending"))

                    override suspend fun get(account: AccountScope, name: String): RegistrarDomain =
                        RegistrarDomain(case.domain, null, false, "registration_pending")

                    override suspend fun zone(account: AccountScope, name: String): ZoneDetails? {
                        zoneCalls++
                        return null
                    }
                }

                try {
                    compose.runOnUiThread {
                        compose.activity.setContent {
                            key(case.label, owner.connectionId, owner.accountId) {
                                val scope = rememberCoroutineScope()
                                val controller = remember(case.label, owner) {
                                    RegistrarController(
                                        scope = scope,
                                        search = { acct, kw, lim -> session.search(acct, kw, lim) },
                                        enabled = { true },
                                        nowMs = { 10_000L },
                                        session = { session },
                                        journal = { journal },
                                        demo = { true },
                                        openDns = { openDnsCalls++ },
                                    ).also {
                                        it.bind(owner)
                                        it.onIntent(RegistrarIntent.LoadOwned)
                                    }
                                }
                                val state by controller.state.collectAsState()
                                FlareGoTheme {
                                    Surface(Modifier.fillMaxSize()) {
                                        DomainRegisterPage(
                                            state = state,
                                            onIntent = controller::onIntent,
                                            onOpenConsole = {},
                                            demo = true,
                                            accountName = conn.name,
                                            expectedScope = owner,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    compose.waitForIdle()

                    // Search the exact conflicting domain name (candidate path OR owned-exact path).
                    compose.onNodeWithTag("registrar-search-field").performTextReplacement(case.domain)
                    compose.onNodeWithTag("registrar-search-submit").performClick()
                    compose.onNodeWithTag("registrar-result-${case.domain}").assertIsDisplayed().performClick()

                    // Must open read-only order status sheet, never DNS or quote/payment; and must not duplicate in persisted orders.
                    compose.onNodeWithTag("registrar-order-${case.domain}").assertDoesNotExist()
                    compose.onNodeWithTag("registrar-confirm-buy").assertDoesNotExist()
                    compose.onNodeWithTag("registrar-open-dns").assertDoesNotExist()
                    compose.onNodeWithTag("registrar-check-status").performScrollTo().performClick()
                    if (case.hint != null) {
                        compose.onNodeWithTag("registrar-action-hint").assertTextEquals(case.hint)
                    }
                    compose.runOnIdle {
                        assertEquals("${case.label}: checkCalls", 0, checkCalls)
                        assertEquals("${case.label}: registerCalls", 0, registerCalls)
                        assertEquals("${case.label}: zoneCalls", 0, zoneCalls)
                        assertEquals("${case.label}: openDnsCalls", 0, openDnsCalls)
                        assertEquals("${case.label}: statusCalls", 1, statusCalls)
                    }
                } finally {
                    // Dispose this case's keyed composition & cancel its coroutine scope BEFORE closing SQLite.
                    compose.runOnUiThread { compose.activity.setContent {} }
                    compose.waitForIdle()
                }
            }
        }

        // Also verify: non-active owned without local order is non-clickable & never labeled "已注册",
        // and unsupported search still keeps persisted account orders visible.
        val emitted = mutableListOf<RegistrarIntent>()
        val mixedState = mutableStateOf(
            RegistrarSearch(
                scope = accountA,
                keyword = "pending-only.org",
                results = listOf(RegistrarCandidate("pending-only.org", false, "standard", "USD", "9.48", "9.48")),
                owned = listOf(RegistrarDomain("pending-only.org", null, false, "registration_pending")),
            ),
        )
        compose.runOnUiThread {
            compose.activity.setContent {
                key("mixed-nonactive-and-unsupported", accountA) {
                    FlareGoTheme {
                        Surface(Modifier.fillMaxSize()) {
                            DomainRegisterPage(
                                state = mixedState.value,
                                onIntent = { emitted += it },
                                onOpenConsole = {},
                                demo = false,
                                accountName = "只读核对账号",
                                expectedScope = accountA,
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("registrar-result-pending-only.org").assertIsDisplayed().performClick()
        compose.onNodeWithText("已注册", substring = true).assertDoesNotExist()
        compose.runOnIdle { assertTrue(emitted.isEmpty()) }

        // Unsupported search must NOT hide persisted account orders.
        compose.runOnIdle {
            mixedState.value = RegistrarSearch(
                scope = accountA,
                unsupported = true,
                orders = mapOf("stuck.org" to RegistrarStage.PENDING),
            )
        }
        compose.onNodeWithTag("registrar-unsupported").assertIsDisplayed()
        compose.onNodeWithTag("registrar-results-list")
            .performScrollToNode(hasTestTag("registrar-order-stuck.org"))
        compose.onNodeWithTag("registrar-order-stuck.org").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf(RegistrarIntent.Select("stuck.org")), emitted) }
    }

    @Test
    fun ownedListPermissionDeniedShowsInCardRowSheetRetryAndKeepsSearchAndHostedZonesIndependent() {
        val connA = Connection("perm-acct-a", "主账号", "0123456789abcdef0123456789abcdef")
        val scopeA = AccountScope(connA.id, connA.accountId)
        val hostedZone = ZoneDetails(
            ZoneScope(scopeA, "zone-hosted-1"),
            "example.com",
            "active",
            false,
            "full",
            listOf("ada.ns.cloudflare.com"),
            JsonObject(emptyMap()),
        )
        val listCallAccounts = mutableListOf<AccountScope>()
        var listOutcome = "denied"
        val session = object : RegistrarSession {
            override suspend fun search(account: AccountScope, keyword: String, limit: Int) = emptyList<RegistrarCandidate>()
            override suspend fun check(account: AccountScope, name: String) = error("unused")
            override suspend fun requirePurchasePermission(account: AccountScope, name: String) = error("unused")
            override suspend fun register(account: AccountScope, name: String, beforeSend: RegistrarDispatch) = error("unused")
            override suspend fun status(account: AccountScope, name: String) = error("unused")
            override suspend fun list(account: AccountScope): List<RegistrarDomain> {
                listCallAccounts += account
                return when (listOutcome) {
                    "denied" -> throw CloudFailure(
                        CloudFailureCode.PERMISSION_REQUIRED,
                        "无访问权限；请检查 Token 的服务权限和账号范围",
                    )
                    "network" -> throw CloudFailure(
                        CloudFailureCode.UNAVAILABLE,
                        "网络连接失败（非权限错误）",
                    )
                    else -> listOf(RegistrarDomain("owned.example", "2027-06-15T00:00:00Z", false, "active"))
                }
            }
            override suspend fun get(account: AccountScope, name: String) = error("unused")
            override suspend fun zone(account: AccountScope, name: String) = null
        }

        val zoneState = MutableStateFlow(ZonePageState(account = scopeA, zones = listOf(hostedZone)))
        val zonePort = object : ZonePagePort {
            override val state: StateFlow<ZonePageState> = zoneState
            override fun onIntent(intent: ZoneIntent) = Unit
        }
        val dnsPort = object : DnsPagePort {
            override val state: StateFlow<DnsPageState> = MutableStateFlow(DnsPageState())
            override fun onIntent(intent: DnsIntent) = Unit
        }
        lateinit var registrarRef: RegistrarController
        lateinit var appControllerRef: AppController

        compose.runOnUiThread {
            compose.activity.setContent {
                val scope = rememberCoroutineScope()
                val appController = remember {
                    AppController(scope, SessionFactory { DemoSession(it) }, MemoryStore(), listOf(connA))
                }
                val registrar = remember {
                    RegistrarController(
                        scope = scope,
                        search = { acct, kw, lim -> session.search(acct, kw, lim) },
                        enabled = { true },
                        session = { session },
                    )
                }
                appControllerRef = appController
                registrarRef = registrar
                FlareGoApp(
                    controller = appController,
                    disconnect = {},
                    openConsole = {},
                    management = CloudflareManagement(dnsPort, zonePort),
                    registrar = registrar,
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag("nav-domains").performClick()
        compose.waitUntil(5_000) {
            registrarRef.state.value.ownedErrorCode == CloudFailureCode.PERMISSION_REQUIRED &&
                !registrarRef.state.value.loadingOwned
        }

        // DNS 托管 precedes 注册与续费; in-card permission row replaces floating Notice/retry; buy entry is in "+" menu.
        compose.onNodeWithTag("registrar-owned-error").assertDoesNotExist()
        compose.onNodeWithTag("zone-open-registrar").assertDoesNotExist()
        val dnsTitle = compose.onNodeWithText("DNS 托管").assertIsDisplayed().getUnclippedBoundsInRoot()
        val regTitle = compose.onNodeWithText("注册与续费").performScrollTo().assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("DNS 托管必须在注册与续费之前", dnsTitle.bottom < regTitle.top)
        compose.onNodeWithTag("registrar-owned-permission-row").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("registrar-owned-permission-badge", useUnmergedTree = true).assertIsDisplayed()
        compose.captureDomainEvidence("permission-row")
        compose.onNodeWithText("已注册域名").assertIsDisplayed()
        compose.onNodeWithText("需授权").assertIsDisplayed()
        compose.onNodeWithTag("zone-row-zone-hosted-1").performScrollTo().assertIsDisplayed()

        // Top-bar "+" menu buy entry remains usable and returns cleanly.
        compose.onNodeWithTag("domain-add-menu").performClick()
        compose.onNodeWithTag("domain-add-buy").performClick()
        compose.waitUntil(5_000) { appControllerRef.state.value.page == Page.BUY }
        val beforeReturn = compose.runOnIdle { listCallAccounts.size }
        compose.onNodeWithContentDescription("返回").performClick()
        compose.waitUntil(5_000) { appControllerRef.state.value.page == Page.DOMAINS }
        // Returning triggers LoadOwned in a LaunchedEffect; the previous idle state is not its completion.
        compose.waitUntil(5_000) { listCallAccounts.size == beforeReturn + 1 && !registrarRef.state.value.loadingOwned }

        // Tap whole permission row -> opens BottomSheet with guidance, close & LoadOwned retry.
        val callsBeforeSheet = listCallAccounts.size
        compose.onNodeWithTag("registrar-owned-permission-row").performScrollTo().performClick()
        compose.onNodeWithTag("registrar-owned-permission-sheet").assertIsDisplayed()
        compose.onNodeWithText("当前 Token 无法读取这个账号的注册域名列表。").assertIsDisplayed()
        compose.onNodeWithText("请检查 Token 的读取权限和账号范围，调整后再重新读取。").assertIsDisplayed()
        compose.onNodeWithTag("registrar-owned-permission-close").performClick()
        compose.onNodeWithTag("registrar-owned-permission-sheet").assertDoesNotExist()
        compose.runOnIdle { assertEquals(callsBeforeSheet, listCallAccounts.size) }

        // Reopen and retry while still denied -> triggers LoadOwned for scopeA only and shows live feedback.
        compose.onNodeWithTag("registrar-owned-permission-row").performClick()
        compose.onNodeWithTag("registrar-owned-permission-retry").performClick()
        compose.waitUntil(5_000) { listCallAccounts.size == callsBeforeSheet + 1 && !registrarRef.state.value.loadingOwned }
        compose.onNodeWithTag("registrar-owned-permission-status").assertIsDisplayed()
            .assertTextContains("仍无读取权限", substring = true)
        compose.runOnIdle { assertTrue(listCallAccounts.all { it == scopeA }) }

        // Retry with non-permission network error closes sheet and restores normal floating Notice (not mislabeled).
        listOutcome = "network"
        compose.onNodeWithTag("registrar-owned-permission-retry").performClick()
        compose.waitUntil(5_000) { listCallAccounts.size == callsBeforeSheet + 2 && !registrarRef.state.value.loadingOwned }
        compose.onNodeWithTag("registrar-owned-permission-sheet").assertDoesNotExist()
        compose.onNodeWithTag("registrar-owned-permission-row").assertDoesNotExist()
        compose.onNodeWithTag("registrar-owned-error").assertIsDisplayed()

        // Deny again, reopen sheet, then succeed -> sheet closes and registered domain row renders.
        listOutcome = "denied"
        compose.onNodeWithText("重试").performClick()
        compose.waitUntil(5_000) {
            registrarRef.state.value.ownedErrorCode == CloudFailureCode.PERMISSION_REQUIRED &&
                !registrarRef.state.value.loadingOwned
        }
        compose.onNodeWithTag("registrar-owned-permission-row").performClick()
        listOutcome = "ok"
        compose.onNodeWithTag("registrar-owned-permission-retry").performClick()
        compose.waitUntil(5_000) {
            registrarRef.state.value.owned.any { it.name == "owned.example" } &&
                !registrarRef.state.value.loadingOwned
        }
        compose.onNodeWithTag("registrar-owned-permission-sheet").assertDoesNotExist()
        compose.onNodeWithTag("registrar-owned-permission-row").assertDoesNotExist()
        compose.onNodeWithTag("registrar-owned-owned.example").assertIsDisplayed()
    }

    @Test
    fun ownedPermissionRowIsolatesAccountsAndAdaptsToDarkNarrowLargeFont() {
        val intents = mutableListOf<RegistrarIntent>()
        val scopeHolder = mutableStateOf(accountA)
        val stateHolder = mutableStateOf(
            RegistrarSearch(
                scope = accountA,
                ownedError = "无访问权限；请检查 Token 的服务权限和账号范围",
                ownedErrorCode = CloudFailureCode.PERMISSION_REQUIRED,
            ),
        )
        val darkLargeNarrow = mutableStateOf(false)

        compose.runOnUiThread {
            compose.activity.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density.density, if (darkLargeNarrow.value) 2f else 1f),
                ) {
                    FlareGoTheme(darkTheme = darkLargeNarrow.value) {
                        Surface(
                            modifier = if (darkLargeNarrow.value) Modifier.width(320.dp).fillMaxHeight()
                            else Modifier.fillMaxSize(),
                        ) {
                            RegistrarDirectorySection(
                                state = stateHolder.value,
                                query = "",
                                onOpenSearch = {},
                                onOpenRenew = {},
                                onIntent = { intents += it },
                                expectedScope = scopeHolder.value,
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        // Open BottomSheet on account A, then switch expectedScope to account B before state updates.
        compose.onNodeWithTag("registrar-owned-permission-row").assertIsDisplayed().performClick()
        compose.onNodeWithTag("registrar-owned-permission-sheet").assertIsDisplayed()
        compose.runOnIdle { scopeHolder.value = accountB }
        compose.onNodeWithTag("registrar-owned-permission-sheet").assertDoesNotExist()
        compose.onNodeWithTag("registrar-owned-permission-row").assertDoesNotExist()
        compose.onNodeWithTag("registrar-directory-group").assertDoesNotExist()
        compose.runOnIdle { assertTrue(intents.isEmpty()) }

        // Untyped or network error containing localized "权限" text must NOT trigger the permission row.
        compose.runOnIdle {
            stateHolder.value = RegistrarSearch(
                scope = accountB,
                ownedError = "无访问权限（来自非类型化错误）",
                ownedErrorCode = CloudFailureCode.UNAVAILABLE,
            )
        }
        compose.onNodeWithTag("registrar-owned-permission-row").assertDoesNotExist()
        compose.onNodeWithTag("registrar-owned-error").assertIsDisplayed()

        // Dark mode + 320dp + 2.0x large font keeps row, badge and BottomSheet actions readable and >= 48dp.
        compose.runOnIdle {
            stateHolder.value = RegistrarSearch(
                scope = accountB,
                ownedError = "无访问权限；请检查 Token 的服务权限和账号范围",
                ownedErrorCode = CloudFailureCode.PERMISSION_REQUIRED,
            )
            darkLargeNarrow.value = true
        }
        compose.onNodeWithTag("registrar-owned-permission-row").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("registrar-owned-permission-badge", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("registrar-owned-permission-row").performClick()
        compose.onNodeWithTag("registrar-owned-permission-sheet").assertIsDisplayed()
        compose.onNodeWithTag("registrar-owned-permission-close").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("registrar-owned-permission-retry").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(listOf(RegistrarIntent.LoadOwned), intents) }
    }
}
