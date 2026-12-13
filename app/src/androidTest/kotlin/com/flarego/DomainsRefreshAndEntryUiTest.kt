package com.flarego

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.flarego.core.application.AppController
import com.flarego.core.application.dns.DnsIntent
import com.flarego.core.application.dns.DnsPagePort
import com.flarego.core.application.dns.DnsPageState
import com.flarego.core.application.inventory.ProductKey
import com.flarego.core.application.management.CloudflareManagement
import com.flarego.core.application.registrar.RegistrarController
import com.flarego.core.application.zones.ZoneEditorMode
import com.flarego.core.application.zones.ZoneIntent
import com.flarego.core.application.zones.ZonePagePort
import com.flarego.core.application.zones.ZonePageState
import com.flarego.core.demo.DemoSession
import com.flarego.core.model.*
import com.flarego.core.ports.*
import com.flarego.ui.FlareGoApp
import com.flarego.ui.FlareGoTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Targeted verification for Domains directory order, "+" add menu variants, and lightweight 16dp refresh. */
class DomainsRefreshAndEntryUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val conn = Connection("dom-conn", "主账号", "0123456789abcdef0123456789abcdef")
    private val scope = AccountScope(conn.id, conn.accountId)

    private fun sampleZone(id: String, name: String) = ZoneDetails(
        ZoneScope(scope, id),
        name,
        "active",
        false,
        "full",
        listOf("ada.ns.cloudflare.com"),
        JsonObject(emptyMap()),
    )

    private fun fakeRegistrarSession(
        listBlock: suspend (AccountScope) -> List<RegistrarDomain> = {
            listOf(RegistrarDomain("renew.example", "2027-06-15T00:00:00Z", false, "active"))
        },
    ): RegistrarSession = object : RegistrarSession {
        override suspend fun search(account: AccountScope, keyword: String, limit: Int) = emptyList<RegistrarCandidate>()
        override suspend fun check(account: AccountScope, name: String) = error("unused")
        override suspend fun requirePurchasePermission(account: AccountScope, name: String) = error("unused")
        override suspend fun register(account: AccountScope, name: String, beforeSend: RegistrarDispatch) = error("unused")
        override suspend fun status(account: AccountScope, name: String) = error("unused")
        override suspend fun list(account: AccountScope) = listBlock(account)
        override suspend fun get(account: AccountScope, name: String) = error("unused")
        override suspend fun zone(account: AccountScope, name: String) = null
    }

    private fun fakeZonePort(
        initial: ZonePageState,
        onZoneIntent: (MutableStateFlow<ZonePageState>, ZoneIntent) -> Unit = { state, intent ->
            when (intent) {
                ZoneIntent.BeginCreate -> state.value = state.value.copy(editorMode = ZoneEditorMode.CREATE)
                ZoneIntent.Cancel, ZoneIntent.BackToList -> state.value = state.value.copy(editorMode = null, selected = null)
                else -> Unit
            }
        },
    ): Pair<MutableStateFlow<ZonePageState>, ZonePagePort> {
        val flow = MutableStateFlow(initial)
        val port = object : ZonePagePort {
            override val state: StateFlow<ZonePageState> = flow
            override fun onIntent(intent: ZoneIntent) = onZoneIntent(flow, intent)
        }
        return flow to port
    }

    private fun noopDnsPort(): DnsPagePort = object : DnsPagePort {
        override val state: StateFlow<DnsPageState> = MutableStateFlow(DnsPageState())
        override fun onIntent(intent: DnsIntent) = Unit
    }

    @Test
    fun bodyOrderAddMenuCapabilitiesAndOnDemandFilter() {
        var variant by mutableStateOf(0) // 0=both, 1=registrarOnly, 2=managementOnly, 3=neither
        val (_, zonePort) = fakeZonePort(
            ZonePageState(
                account = scope,
                zones = listOf(sampleZone("z-alpha", "alpha.example"), sampleZone("z-beta", "beta.example")),
                observedAtMs = 1_000L,
            ),
        )
        val registrarSession = fakeRegistrarSession {
            listOf(
                RegistrarDomain("alpha.example", "2027-06-15T00:00:00Z", false, "active"),
                RegistrarDomain("gamma.example", "2028-01-10T00:00:00Z", true, "active"),
            )
        }
        lateinit var appControllerRef: AppController

        compose.setContent {
            val coroutineScope = rememberCoroutineScope()
            val controller = remember {
                AppController(coroutineScope, SessionFactory { DemoSession(it) }, MemoryStore(), listOf(conn))
            }
            val registrar = remember {
                RegistrarController(
                    scope = coroutineScope,
                    search = { acct, kw, lim -> registrarSession.search(acct, kw, lim) },
                    enabled = { true },
                    session = { registrarSession },
                )
            }
            appControllerRef = controller
            val management = if (variant == 0 || variant == 2) CloudflareManagement(noopDnsPort(), zonePort) else null
            val reg = if (variant == 0 || variant == 1) registrar else null
            FlareGoTheme {
                FlareGoApp(
                    controller = controller,
                    disconnect = {},
                    openConsole = {},
                    management = management,
                    registrar = reg,
                )
            }
        }

        // Variant 0: both management and registrar wired.
        compose.onNodeWithTag("nav-domains").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("registrar-owned-gamma.example").fetchSemanticsNodes().isNotEmpty()
        }
        val dnsBounds = compose.onNodeWithText("DNS 托管").assertIsDisplayed().getUnclippedBoundsInRoot()
        val regBounds = compose.onNodeWithText("注册与续费").performScrollTo().assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("DNS 托管必须在注册与续费之前", dnsBounds.bottom < regBounds.top)
        compose.onNodeWithTag("zone-open-registrar").assertDoesNotExist()
        compose.onNodeWithTag("search-field").assertDoesNotExist()

        // Magnifying glass expands on demand and filters this account's loaded domains.
        compose.onNodeWithContentDescription("搜索").performClick()
        compose.onNodeWithTag("search-field").assertIsDisplayed().performTextInput("gamma")
        compose.onNodeWithTag("zone-row-z-alpha").assertDoesNotExist()
        compose.onNodeWithTag("registrar-owned-gamma.example").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("取消搜索").performClick()
        compose.onNodeWithTag("search-field").assertDoesNotExist()

        // Top-bar "+" menu offers both "搜索与购买域名" and "托管已有域名" distinctly.
        compose.onNodeWithTag("domain-add-menu").performClick()
        compose.onNodeWithTag("domain-add-buy").assertIsDisplayed()
        compose.onNodeWithTag("domain-add-host").assertIsDisplayed()
        compose.onNodeWithTag("domain-add-buy").performClick()
        compose.waitUntil(5_000) { appControllerRef.state.value.page == Page.BUY }
        compose.onNodeWithContentDescription("返回").performClick()
        compose.waitUntil(5_000) { appControllerRef.state.value.page == Page.DOMAINS }

        compose.onNodeWithTag("domain-add-menu").performClick()
        compose.onNodeWithTag("domain-add-host").performClick()
        compose.onNodeWithTag("zone-create-name").assertIsDisplayed()
        compose.onNodeWithTag("zone-form-cancel").performScrollTo().performClick()
        compose.onNodeWithTag("zone-row-z-alpha").performScrollTo().assertIsDisplayed()

        // Variant 1: registrar only -> no fake "托管已有域名".
        compose.runOnIdle { variant = 1 }
        compose.onNodeWithTag("domain-add-menu").performClick()
        compose.onNodeWithTag("domain-add-buy").assertIsDisplayed()
        compose.onNodeWithTag("domain-add-host").assertDoesNotExist()
        compose.onNodeWithTag("domain-add-buy").performClick()
        compose.onNodeWithContentDescription("返回").performClick()

        // Variant 2: management only -> no fake "搜索与购买域名".
        compose.runOnIdle { variant = 2 }
        compose.onNodeWithTag("domain-add-menu").performClick()
        compose.onNodeWithTag("domain-add-host").assertIsDisplayed()
        compose.onNodeWithTag("domain-add-buy").assertDoesNotExist()
        compose.onNodeWithTag("domain-add-host").performClick()
        compose.onNodeWithTag("zone-form-cancel").performScrollTo().performClick()

        // Variant 3: neither wired -> no "+" button.
        compose.runOnIdle { variant = 3 }
        compose.onNodeWithTag("domain-add-menu").assertDoesNotExist()
    }

    @Test fun unreadDirectoryIsNotAnEmptyResultEvenBeforeEnsureOrAfterSwitching() {
        val other = conn.copy(id = "dom-other", accountId = "b".repeat(32))
        val (flow, zones) = fakeZonePort(ZonePageState())
        lateinit var app: AppController
        compose.setContent {
            val coroutineScope = rememberCoroutineScope()
            val management = remember { CloudflareManagement(noopDnsPort(), zones) }
            app = remember { AppController(coroutineScope, SessionFactory { DemoSession(it) }, MemoryStore(), listOf(conn, other)) }
            FlareGoTheme { FlareGoApp(app, {}, {}, management = management) }
        }
        fun assertNoResult() {
            compose.onNodeWithText("DNS 托管").assertIsDisplayed()
            compose.onNodeWithText("已加载列表暂无域名").assertDoesNotExist()
            compose.onNodeWithText("检查 Zone Read 权限", substring = true).assertDoesNotExist()
            compose.onNodeWithText("0 个").assertDoesNotExist()
        }
        compose.onNodeWithTag("nav-domains").performClick()
        assertNoResult()
        compose.runOnIdle { flow.value = ZonePageState(account = scope) }
        assertNoResult()
        compose.runOnIdle { flow.value = ZonePageState(account = scope, loading = true) }
        assertNoResult()
        compose.runOnIdle { flow.value = ZonePageState(account = scope, error = "读取失败", readPermissionDenied = true) }
        assertNoResult()
        compose.onNodeWithTag("zone-page-error").assertIsDisplayed()
        compose.runOnIdle { flow.value = ZonePageState(account = scope, observedAtMs = 123L, total = 0) }
        compose.onNodeWithText("已加载列表暂无域名").assertIsDisplayed()
        compose.onNodeWithText("0 个").assertIsDisplayed()
        compose.runOnIdle { flow.value = flow.value.copy(zones = listOf(sampleZone("cached", "cached.example")),
            fromCache = true, loading = true, total = 1) }
        compose.onNodeWithTag("zone-row-cached").assertIsDisplayed()
        compose.runOnIdle { app.selectConnection(other) }
        compose.onNodeWithTag("nav-domains").performClick()
        compose.onNodeWithTag("zone-row-cached").assertDoesNotExist()
        assertNoResult()
    }

    @Test
    fun lightweightRefreshDelays250msCombinesParallelZoneAndRegistrarAndIgnoresOtherPages() {
        val (zoneFlow, zonePort) = fakeZonePort(ZonePageState(account = scope))
        var registrarGate = CompletableDeferred<List<RegistrarDomain>>()
        val registrarSession = fakeRegistrarSession { registrarGate.await() }
        val workersGate = CompletableDeferred<Unit>()
        var useManagement by mutableStateOf(true)
        lateinit var appControllerRef: AppController
        lateinit var registrarRef: RegistrarController

        compose.mainClock.autoAdvance = false
        compose.setContent {
            val coroutineScope = rememberCoroutineScope()
            val controller = remember {
                AppController(
                    coroutineScope,
                    SessionFactory { DemoSession(it) },
                    MemoryStore(),
                    listOf(conn),
                    productFactory = ProductSessionFactory {
                        ProductServices(
                            object : ProductDirectoryPort {
                                override suspend fun zones(account: AccountScope, request: PageRequest) =
                                    CloudPage(listOf(Domain("z1", "synced.example", "active", conn.id)), null, 1)

                                override suspend fun resources(
                                    account: AccountScope,
                                    kind: ResourceKind,
                                    request: PageRequest,
                                ): CloudPage<CloudResource> {
                                    workersGate.await()
                                    return CloudPage(emptyList(), null, 0)
                                }
                            },
                            object : ScopedBillingPort {
                                override suspend fun history(scope: CloudScope, request: PageRequest) =
                                    CloudPage<BillingEntry>(emptyList(), null, 0)
                            },
                            object : CapabilityPort {
                                override suspend fun status(scope: CloudScope, actionKey: String) =
                                    CapabilityStatus(actionKey, scope)
                            },
                        )
                    },
                )
            }
            val registrar = remember {
                RegistrarController(
                    scope = coroutineScope,
                    search = { acct, kw, lim -> registrarSession.search(acct, kw, lim) },
                    enabled = { true },
                    session = { registrarSession },
                )
            }
            appControllerRef = controller
            registrarRef = registrar
            FlareGoTheme {
                FlareGoApp(
                    controller = controller,
                    disconnect = {},
                    openConsole = {},
                    management = if (useManagement) CloudflareManagement(noopDnsPort(), zonePort) else null,
                    registrar = registrar,
                )
            }
        }

        // Navigate to Domains with both Zone + Registrar cold-loading in parallel.
        compose.runOnIdle {
            zoneFlow.value = ZonePageState(account = scope, loading = true, observedAtMs = null, zones = emptyList())
        }
        compose.onNodeWithTag("nav-domains").performClick()
        compose.mainClock.advanceTimeBy(150L)

        // Under 250ms: fixed 16dp slot exists, spinner has NOT flashed, zero horizontal progress bars, no premature empty state.
        val slotBounds = compose.onNodeWithTag("domains-refresh-slot").assertExists().getUnclippedBoundsInRoot()
        assertEquals(16f, (slotBounds.right - slotBounds.left).value, 1.5f)
        assertEquals(16f, (slotBounds.bottom - slotBounds.top).value, 1.5f)
        compose.onNodeWithTag("domains-refresh-indicator").assertDoesNotExist()
        compose.onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertCountEquals(0)
        compose.onNodeWithText("已加载列表暂无域名").assertDoesNotExist()
        compose.onNodeWithText("暂无域名").assertDoesNotExist()

        // Short read (< 250ms) finishing early never flashes the spinner.
        compose.runOnIdle {
            zoneFlow.value = ZonePageState(
                account = scope,
                zones = listOf(sampleZone("z-1", "fast.example")),
                loading = false,
                observedAtMs = 1_000L,
            )
            registrarGate.complete(listOf(RegistrarDomain("fast.example", "2027-06-15T00:00:00Z", false, "active")))
        }
        compose.mainClock.advanceTimeBy(300L)
        compose.onNodeWithTag("domains-refresh-indicator").assertDoesNotExist()

        // Slow parallel refresh (>= 250ms): spinner appears only in 16dp slot; stays while Registrar finishes after Zone.
        registrarGate = CompletableDeferred()
        compose.runOnIdle {
            zoneFlow.value = zoneFlow.value.copy(loading = true)
            registrarRef.onIntent(RegistrarIntent.LoadOwned)
        }
        compose.mainClock.advanceTimeBy(300L)
        compose.onNodeWithTag("domains-refresh-indicator").assertIsDisplayed()
        // Only the single 16dp circular indicator exists; no horizontal LinearProgressIndicator.
        compose.onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertCountEquals(1)

        // Zone finishes first while Registrar is still pending -> spinner MUST remain visible.
        compose.runOnIdle { zoneFlow.value = zoneFlow.value.copy(loading = false) }
        compose.mainClock.advanceTimeBy(50L)
        compose.onNodeWithTag("domains-refresh-indicator").assertIsDisplayed()

        // Registrar finishes -> spinner disappears immediately.
        compose.runOnIdle {
            registrarGate.complete(listOf(RegistrarDomain("fast.example", "2027-06-15T00:00:00Z", false, "active")))
        }
        compose.mainClock.advanceTimeBy(50L)
        compose.onNodeWithTag("domains-refresh-indicator").assertDoesNotExist()

        // Unrelated other-page request (Workers loading while on Page.DOMAINS without management) must NOT spin Domains indicator.
        compose.runOnIdle {
            useManagement = false
            appControllerRef.refreshAllProducts()
        }
        compose.mainClock.advanceTimeBy(400L)
        compose.onNodeWithTag("domains-refresh-indicator").assertDoesNotExist()
        workersGate.complete(Unit)
    }

    @Test
    fun cachedRefreshPreservesListShowsInPlaceErrorAndFitsDarkNarrowLargeFont() {
        val reloadCalls = mutableListOf<AccountScope>()
        val (zoneFlow, zonePort) = fakeZonePort(
            ZonePageState(
                account = scope,
                zones = listOf(sampleZone("z-cache", "cached.example")),
                loading = true,
                observedAtMs = 1_700_000_000_000L,
                fromCache = true,
            ),
        ) { state, intent ->
            if (intent is ZoneIntent.Load) {
                reloadCalls += intent.account
                state.value = state.value.copy(loading = false, error = null, fromCache = false)
            }
        }
        val registrarSession = fakeRegistrarSession()
        var darkNarrowLarge by mutableStateOf(false)

        compose.setContent {
            val coroutineScope = rememberCoroutineScope()
            val controller = remember {
                AppController(coroutineScope, SessionFactory { DemoSession(it) }, MemoryStore(), listOf(conn))
            }
            val registrar = remember {
                RegistrarController(
                    scope = coroutineScope,
                    search = { acct, kw, lim -> registrarSession.search(acct, kw, lim) },
                    enabled = { true },
                    session = { registrarSession },
                )
            }
            val density = LocalDensity.current
            val configuration = Configuration(LocalConfiguration.current).apply {
                if (darkNarrowLarge) uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
            }
            CompositionLocalProvider(
                LocalConfiguration provides configuration,
                LocalDensity provides Density(density.density, if (darkNarrowLarge) 2f else 1f),
            ) {
                FlareGoTheme(darkTheme = darkNarrowLarge) {
                    Box(Modifier.fillMaxSize()) {
                        Box(
                            if (darkNarrowLarge) Modifier.width(320.dp).fillMaxHeight().testTag("narrow-directory")
                            else Modifier.fillMaxSize(),
                        ) {
                            FlareGoApp(
                                controller = controller,
                                disconnect = {},
                                openConsole = {},
                                management = CloudflareManagement(noopDnsPort(), zonePort),
                                registrar = registrar,
                            )
                        }
                    }
                }
            }
        }

        compose.onNodeWithTag("nav-domains").performClick()
        // Cached refresh keeps cached row visible and shows steady cache timestamp without horizontal progress bar.
        compose.onNodeWithTag("zone-row-z-cache").assertIsDisplayed()
        compose.onNodeWithText("本地缓存", substring = true).assertIsDisplayed()

        // Failed refresh keeps cached row visible and offers in-place retry.
        compose.runOnIdle {
            zoneFlow.value = zoneFlow.value.copy(loading = false, error = "Zone 读取失败，请刷新后重试")
        }
        compose.onNodeWithTag("zone-row-z-cache").assertIsDisplayed()
        compose.onNodeWithTag("zone-page-error").assertIsDisplayed()
        compose.onNode(hasText("重试") and hasAnyAncestor(hasTestTag("zone-page-error"))).performClick()
        compose.runOnIdle { assertEquals(listOf(scope), reloadCalls) }
        compose.onNodeWithTag("zone-page-error").assertDoesNotExist()

        // Dark mode + 320dp narrow screen + 2.0x large font keeps title, 16dp slot and "+" menu clean without overflow.
        compose.runOnIdle { darkNarrowLarge = true }
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("directory-page-title").assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        compose.onNodeWithTag("narrow-directory").assertWidthIsEqualTo(320.dp)
        compose.captureDomainEvidence("narrow-directory")
        assertTrue("320dp 2.0x 下域名标题不得溢出: " + layouts.map {
            "${it.size}, ${it.layoutInput.constraints}, lineEnd=${it.getLineRight(0)}, paragraph=${it.multiParagraph.width}x${it.multiParagraph.height}, exceeded=${it.multiParagraph.didExceedMaxLines}"
        }, layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
        compose.onNodeWithTag("domains-refresh-slot").assertExists()
        compose.onNodeWithTag("domain-add-menu").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("domain-add-buy").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("domain-add-host").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }
}
