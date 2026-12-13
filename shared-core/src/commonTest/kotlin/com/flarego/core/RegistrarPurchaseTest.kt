package com.flarego.core

import com.flarego.core.application.registrar.RegistrarController
import com.flarego.core.cloudflare.registrar.CloudflareRegistrarClient
import com.flarego.core.cloudflare.protocol.CloudflareGateway
import com.flarego.core.cloudflare.HttpTransport
import com.flarego.core.demo.*
import com.flarego.core.model.*
import com.flarego.core.ports.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class RegistrarPurchaseTest {
    val owner = AccountScope("demo-production", "demo")
    val name = "example.net"
    private class Orders : RegistrarJournal {
        val map = mutableMapOf<Pair<String, String>, RegistrarStage>()
        var reject = false
        override fun orders(account: AccountScope) = map.filterKeys { it.first == account.accountId }.mapKeys { it.key.second }
        override fun reserve(account: AccountScope, name: String): Boolean {
            if (reject) error("storage failure")
            val key = account.accountId to name
            if (key in map) return false
            map[key] = RegistrarStage.UNKNOWN
            return true
        }
        override fun record(account: AccountScope, name: String, stage: RegistrarStage) { map[account.accountId to name] = stage }
    }

    private inner class Fixture(val test: TestScope) {
        val orders = Orders()
        val dns = DemoDnsManagement(demoConnections.first())
        val offline = DemoRegistrar(demoConnections.first(), dns, orders)
        var checks = 0
        var statusResult: RegistrarReceipt? = null
        var posts = 0
        var stamp = 1L
        var now = 42L // elapsed, independent of UTC
        var utc = 1_000_000L
        var allow = true
        var uncertain = false
        var overwrite: (RegistrarCandidate) -> RegistrarCandidate = { it }
        var dispatchGate: CompletableDeferred<Unit>? = null
        var checkGate: CompletableDeferred<Unit>? = null
        var lastZone: ZoneDetails? = null
        var zoneOverride: ((ZoneDetails?) -> ZoneDetails?)? = null
        val api = object : RegistrarSession by offline {
            override suspend fun check(account: AccountScope, name: String): RegistrarCandidate {
                checks++; checkGate?.await()
                return overwrite(offline.check(account, name))
            }
            override suspend fun requirePurchasePermission(account: AccountScope, name: String) {
                if (!allow) throw CloudFailure(CloudFailureCode.PERMISSION_REQUIRED, "无权限")
            }
            override suspend fun register(account: AccountScope, name: String, beforeSend: RegistrarDispatch): RegistrarReceipt {
                dispatchGate?.await()
                beforeSend {}
                posts++
                assertEquals(RegistrarStage.UNKNOWN, orders.orders(account)[name])
                if (uncertain) error("synthetic-provider-content")
                return RegistrarReceipt(RegistrarStage.PENDING)
            }
            override suspend fun status(account: AccountScope, name: String) =
                statusResult ?: offline.status(account, name)
            override suspend fun zone(account: AccountScope, name: String): ZoneDetails? {
                val row = offline.zone(account, name)
                return zoneOverride?.invoke(row) ?: row
            }
        }
        fun create() = RegistrarController(test.backgroundScope, offline::search, { true }, { utc }, elapsedMs = { now },
            session = { api }, journal = { orders }, context = { stamp }, demo = { true }, openDns = { lastZone = it })
            .apply { bind(owner) }
        var ui = create()
        fun intent(i: RegistrarIntent) { ui.onIntent(i); test.runCurrent() }
        fun select() { intent(RegistrarIntent.Query("example")); intent(RegistrarIntent.Select(name)) }
        fun quote(): RegistrarQuote { select(); return assertNotNull(ui.state.value.quote) }
    }

    @Test fun onlyExplicitReviewChargesOnceAndRestartOnlyGetsStatus() = runTest {
        val f = Fixture(this)
        val q = f.quote()
        assertEquals(0, f.posts)
        f.ui.onIntent(RegistrarIntent.Confirm(q)); f.ui.onIntent(RegistrarIntent.Confirm(q)); runCurrent()
        assertEquals(2, f.checks)
        assertEquals(1, f.posts)
        assertEquals(RegistrarStage.PENDING, f.ui.state.value.orders[name])
        f.ui = f.create()
        f.select()
        assertNull(f.ui.state.value.quote)
        f.intent(RegistrarIntent.Confirm(q))
        f.intent(RegistrarIntent.Status(name))
        assertEquals(RegistrarStage.SUCCEEDED, f.ui.state.value.orders[name])
        f.intent(RegistrarIntent.OpenDns(name))
        val zone = assertNotNull(f.lastZone)
        assertEquals(owner, zone.ref.account)
        assertEquals(name, zone.name)
        assertTrue(f.dns.list(zone.ref, DnsFilter(), PageRequest()).items.isEmpty())
        f.dns.create(zone.ref, DnsRecordInput("A", "www.$name", buildJsonObject { put("content", "192.0.2.10"); put("ttl", 1) }))
        assertEquals(1, f.dns.list(zone.ref, DnsFilter(), PageRequest()).items.size)
        assertEquals(1, f.posts)
    }

    @Test fun changedOrIncompletePricesAndPremiumNeverReserveOrPost() = runTest {
        val variants: List<(RegistrarCandidate) -> RegistrarCandidate> = listOf(
            { it.copy(name = "other.net") }, { it.copy(registrable = false) }, { it.copy(tier = "premium") },
            { it.copy(currency = null) }, { it.copy(currency = "EUR") }, { it.copy(currency = "dollars") },
            { it.copy(registrationCost = "11.22") }, { it.copy(renewalCost = null) },
            { it.copy(renewalCost = "13.00") }, { it.copy(registrationCost = "1e2") })
        for (variant in variants) {
            val f = Fixture(this)
            val q = f.quote()
            f.overwrite = variant
            f.intent(RegistrarIntent.Confirm(q))
            assertEquals(0, f.posts)
            assertTrue(f.orders.map.isEmpty())
            assertNull(f.ui.state.value.quote)
            assertNotNull(f.ui.state.value.error)
        }
    }

    @Test fun expiredForgedWrongCredentialAndDeniedQuotesNeverCharge() = runTest {
        for (mode in listOf("expiry", "clock", "clone", "credential", "denied", "storage")) {
            val f = Fixture(this)
            val q = f.quote()
            when (mode) {
                "expiry" -> f.now += 60_001
                "clock" -> f.now--
                "credential" -> f.stamp++
                "denied" -> f.allow = false
                "storage" -> f.orders.reject = true
            }
            f.intent(RegistrarIntent.Confirm(if (mode == "clone") q.copy(firstYear = "0.01") else q))
            assertEquals(0, f.posts, mode)
            assertTrue(f.orders.map.isEmpty(), mode)
        }
    }

    @Test fun switchingWhileFinalCheckIsInFlightDropsThePurchase() = runTest {
        val f = Fixture(this); val q = f.quote()
        f.checkGate = CompletableDeferred()
        f.intent(RegistrarIntent.Confirm(q))
        f.ui.bind(AccountScope("second", "other"))
        f.checkGate!!.complete(Unit); runCurrent()
        assertEquals(0, f.posts)
        assertNull(f.ui.state.value.quote)
        assertTrue(f.ui.state.value.orders.isEmpty())
    }

    @Test fun wallClockRollbackIntoOriginalWindowCannotReviveExpiredQuote() = runTest {
        for (elapsedAge in listOf(59_999L, 60_001L)) {
            val f = Fixture(this)
            val quote = f.quote()
            val baseline = f.now
            f.now = baseline + 30_000; f.utc += 30_000
            f.dispatchGate = CompletableDeferred()
            f.intent(RegistrarIntent.Confirm(quote)); assertEquals(2, f.checks)
            // An IO-queued purchase resumes after sleep. Wall time appears only 10 s past issue.
            f.utc -= 20_000; f.now = baseline + elapsedAge
            f.dispatchGate!!.complete(Unit); runCurrent()
            val expectedPosts = if (elapsedAge < 60_000) 1 else 0
            assertEquals(expectedPosts, f.posts)
            assertEquals(expectedPosts, f.orders.map.size)
        }
    }

    @Test fun queuedDispatchChecksOwnerCredentialAndPriceBeforeReservingOrSending() = runTest {
        for (mode in listOf("price", "credential", "owner", "selection")) {
            val f = Fixture(this); val q = f.quote(); f.dispatchGate = CompletableDeferred()
            f.intent(RegistrarIntent.Confirm(q)); assertEquals(2, f.checks)
            when (mode) {
                "price" -> f.now += 60_001
                "credential" -> f.stamp++
                "owner" -> f.ui.bind(AccountScope("other", "other"))
                "selection" -> f.intent(RegistrarIntent.Dismiss)
            }
            f.dispatchGate!!.complete(Unit); runCurrent()
            assertEquals(0, f.posts, mode); assertTrue(f.orders.map.isEmpty(), mode)
            f.ui = f.create()
            val next = f.quote()
            f.intent(RegistrarIntent.Confirm(q)); assertEquals(0, f.posts)
            f.intent(RegistrarIntent.Confirm(next)); assertEquals(1, f.posts)
        }
    }

    @Test fun uncertainResultNeverReplaysEvenOnAnotherControllerForSameAccount() = runTest {
        val f = Fixture(this); val q = f.quote(); f.uncertain = true
        f.intent(RegistrarIntent.Confirm(q))
        assertEquals(RegistrarStage.UNKNOWN, f.ui.state.value.orders[name])
        assertFalse(f.ui.state.value.error.orEmpty().contains("synthetic-provider-content"))
        f.ui = f.create(); f.select(); f.intent(RegistrarIntent.Confirm(q))
        assertEquals(1, f.posts)
        f.intent(RegistrarIntent.Status(name)); assertEquals(1, f.posts)
    }

    @Test fun pausedActionIsScopedAndRecoveredOnlyByManualStatus() = runTest {
        val f = Fixture(this); f.intent(RegistrarIntent.Confirm(f.quote()))
        f.statusResult = RegistrarReceipt(RegistrarStage.ACTION_REQUIRED, "请在注册人邮箱中完成确认，再查询注册结果")
        f.intent(RegistrarIntent.Status(name))
        assertEquals(setOf(name), f.ui.state.value.orderActionHints.keys)
        f.ui = f.create()
        assertTrue(f.ui.state.value.orderActionHints.isEmpty())
        assertEquals(RegistrarStage.ACTION_REQUIRED, f.ui.state.value.orders[name])
        f.intent(RegistrarIntent.Status(name)); assertNotNull(f.ui.state.value.orderActionHints[name])
        f.statusResult = RegistrarReceipt(RegistrarStage.BLOCKED)
        f.intent(RegistrarIntent.Status(name)); assertTrue(f.ui.state.value.orderActionHints.isEmpty())
        f.statusResult = RegistrarReceipt(RegistrarStage.SUCCEEDED)
        f.intent(RegistrarIntent.Status(name)); assertEquals(RegistrarStage.SUCCEEDED, f.ui.state.value.orders[name])
        assertEquals(1, f.posts)
    }

    @Test fun browserReturnReadsOnceAndOnlyForTheSameCredential() = runTest {
        val f = Fixture(this)
        f.intent(RegistrarIntent.LoadOwned)
        val domain = f.ui.state.value.owned.single()
        f.ui.renewalOpened(domain.name)
        assertNull(f.ui.state.value.renewalNotice)
        f.stamp++
        f.ui.resumeRenewal()
        runCurrent()
        assertNull(f.ui.state.value.renewalNotice)
        f.ui.renewalOpened(domain.name)
        f.ui.resumeRenewal()
        runCurrent()
        assertContains(f.ui.state.value.renewalNotice!!, "到期日未变")
        f.intent(RegistrarIntent.DemoRenew(domain.name))
        f.ui.resumeRenewal()
        runCurrent()
        assertEquals(domain, f.ui.state.value.owned.single())
        assertEquals(0, f.posts)
    }

    @Test fun renewalIsComparedOnlyAfterReadAndDnsRequiresTheExactLiveZone() = runTest {
        val f = Fixture(this); f.intent(RegistrarIntent.LoadOwned)
        assertNull(f.ui.state.value.consoleUrl)
        val baseline = f.ui.state.value.owned.single()
        assertEquals("example.com", baseline.name)
        f.intent(RegistrarIntent.RefreshExpiry(baseline.name))
        assertContains(f.ui.state.value.renewalNotice!!, "到期日未变")
        assertEquals(baseline.name, f.ui.state.value.renewalNoticeDomain)
        f.intent(RegistrarIntent.DemoRenew(baseline.name))
        assertEquals(baseline, f.ui.state.value.owned.single())
        f.intent(RegistrarIntent.RefreshExpiry(baseline.name))
        assertNotEquals(baseline.expiresAt, f.ui.state.value.owned.single().expiresAt)
        for (alter in listOf<(ZoneDetails) -> ZoneDetails>(
            { it.copy(name = "sub.example.com") }, { it.copy(status = "pending") }, { it.copy(paused = true) },
            { it.copy(ref = ZoneScope(AccountScope("other", "demo"), "same-id")) })) {
            f.zoneOverride = { z -> alter(z!!) }
            f.intent(RegistrarIntent.OpenDns(baseline.name))
            assertNull(f.lastZone)
        }
        assertFailsWith<IllegalArgumentException> {
            CloudflareRegistrarClient(demoConnections.first(), CloudflareGateway(HttpTransport { error("must not send") }))
        }
    }
}
