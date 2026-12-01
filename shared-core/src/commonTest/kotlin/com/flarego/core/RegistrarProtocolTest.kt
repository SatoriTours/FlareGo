package com.flarego.core

import com.flarego.core.cloudflare.*
import com.flarego.core.cloudflare.protocol.*
import com.flarego.core.cloudflare.registrar.CloudflareRegistrarClient
import com.flarego.core.model.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class RegistrarProtocolTest {
    private val account = AccountScope("connection", "b1".repeat(16))
    private val connection = Connection(account.connectionId, "Synthetic", account.accountId)
    private val base = "/accounts/${account.accountId}/registrar"
    private fun ok(result: String, code: Int = 200, cursor: String? = null) =
        HttpResponse(code, """{"success":true,"errors":[],"messages":[],"result":$result${cursor?.let { ""","result_info":{"cursor":"$it"}""" }.orEmpty()}}""")
    private fun workflow(state: String, completed: Boolean, subject: String = "example.net") =
        """{"state":"$state","completed":$completed,"context":{"domain_name":"$subject"},"links":{"self":"https://wrong.invalid/never-follow"}}"""
    private fun api(send: suspend (HttpRequest) -> HttpResponse) =
        CloudflareRegistrarClient(connection, CloudflareGateway(object : DispatchGuardedTransport {
            override suspend fun execute(request: HttpRequest) = send(request)
            override suspend fun executeAtDispatch(request: HttpRequest, beforeDispatch: () -> Unit): HttpResponse {
                beforeDispatch(); return send(request)
            }
        }))
    private fun authorization(request: HttpRequest, label: String = "Registrar Domains Admin",
                              resource: String = account.accountId, effect: String = "allow", accountOwned: Boolean = false): HttpResponse {
        assertEquals("GET", request.method)
        val a = "com.cloudflare.api.account"
        val tokenId = "a1".repeat(16)
        val selfResource = if (accountOwned) "$a.${account.accountId}" else "com.cloudflare.api.user.*"
        val path = if (accountOwned) "/accounts/${account.accountId}/tokens" else "/user/tokens"
        val refused = if (accountOwned) "/user/tokens" else "/accounts/${account.accountId}/tokens"
        return when (request.path) {
            "$refused/verify" -> HttpResponse(403, "")
            "$path/verify" -> ok("""{"id":"$tokenId","status":"active"}""")
            "$path/$tokenId" -> ok("""{"id":"$tokenId","status":"active","token_prefix":"cfat","token_suffix":"a1b2","policies":[{"id":"p","effect":"$effect",
                "permission_groups":[{"id":"g"}],"resources":{"$a.$resource":"*","$a.zone.*":"*"}},{"id":"read-self","effect":"allow","permission_groups":[{"id":"self-read"}],"resources":{"$selfResource":"*"}}]}""")
            "$path/permission_groups" -> ok("""[{"id":"g","name":"$label","scopes":["$a"]}]""")
            else -> error("unexpected identity request")
        }
    }

    @Test fun registrationConsumesExactDomainProofAndSendsMinimalNonrenewingOneYearBody() = runTest {
        for ((code, stage) in listOf(201 to RegistrarStage.SUCCEEDED, 202 to RegistrarStage.PENDING)) {
            val paid = mutableListOf<HttpRequest>()
            val client = api { r ->
                if (r.path != "$base/registrations") authorization(r, accountOwned = code == 202)
                else { paid += r; ok(if (code == 201) workflow("succeeded", true) else workflow("in_progress", false), code) }
            }
            assertFailsWith<CloudFailure> { client.register(account, "example.net") {} }
            client.requirePurchasePermission(account, "example.net")
            assertFailsWith<CloudFailure> { client.register(account, "other.net") {} }
            assertEquals(stage, client.register(account, "example.net") { validate -> validate() }.stage)
            assertFailsWith<CloudFailure> { client.register(account, "example.net") {} }
            assertEquals("POST", paid.single().method)
            assertEquals("""{"domain_name":"example.net","years":1,"auto_renew":false}""", paid.single().body)
        }
        val policy = assertNotNull(ActionPolicies.policy("registrar-domain-registration-create"))
        assertEquals(RiskLevel.FINANCIAL, policy.risk)
        assertEquals(ActionSemantics.WRITE, policy.semantics)
        assertFalse(policy.retry.enabled)
    }

    @Test fun readOnlySandboxWrongAccountAndDenyNeverGrantProductionPurchase() = runTest {
        for ((label, id, effect) in listOf(
            Triple("Registrar Domains Read", account.accountId, "allow"),
            Triple("Registrar Sandbox Domains Admin", account.accountId, "allow"),
            Triple("DNS Write", account.accountId, "allow"),
            Triple("Registrar Domains Admin", "aa".repeat(16), "allow"),
            Triple("Registrar Domains Admin", account.accountId, "deny"))) {
            val client = api { authorization(it, label, id, effect) }
            assertFailsWith<CloudFailure> { client.requirePurchasePermission(account, "example.net") }
            assertFailsWith<CloudFailure> { client.register(account, "example.net") {} }
        }
    }

    @Test fun wallClockRollbackCannotReviveWriterOrExtendAnObservedShorterTokenLifetime() = runTest {
        for (scenario in listOf("valid", "lease", "short-token", "before-not-before", "after-expiry")) {
            var elapsed = 100L; var utc = 1_000_000L; var paid = 0; var reserved = false
            val expiry = if (scenario == "short-token") 1_029_000L else 1_060_000L
            val transport = object : DispatchGuardedTransport {
                override suspend fun execute(request: HttpRequest): HttpResponse {
                    val r = authorization(request)
                    if (r.status != 200 || request.path.endsWith("permission_groups")) return r
                    // The verified identity and token details must agree on their UTC bounds.
                    val bounds = """"status":"active","not_before":"1970-01-01T00:16:30Z","expires_on":"${kotlin.time.Instant.fromEpochMilliseconds(expiry)}""""
                    return HttpResponse(200, r.body.replace(""""status":"active"""", bounds))
                }
                override suspend fun executeAtDispatch(request: HttpRequest, beforeDispatch: () -> Unit): HttpResponse {
                    // Now 10s after issue in wall time (inside original window), despite actual elapsed time.
                    utc = when (scenario) { "before-not-before" -> 989_999; "after-expiry" -> expiry; else -> 1_010_000 }
                    elapsed = when (scenario) { "lease" -> 30_101; "short-token" -> 3_100; else -> 2_150 }
                    beforeDispatch(); paid++
                    return ok(workflow("succeeded", true), 201)
                }
            }
            val client = CloudflareRegistrarClient(connection, CloudflareGateway(transport),
                elapsedMs = { elapsed }, utcMs = { utc })
            client.requirePurchasePermission(account, "example.net")
            // Only one second remains on the short token; the rollback at dispatch must not restore it.
            elapsed = 2_100; utc = 1_028_000
            val submit: suspend () -> RegistrarReceipt = { client.register(account, "example.net") { check -> check(); reserved = true } }
            if (scenario == "valid") {
                assertEquals(RegistrarStage.SUCCEEDED, submit().stage); assertTrue(reserved); assertEquals(1, paid)
            } else {
                assertFailsWith<CloudFailure> { submit() }; assertFalse(reserved, scenario); assertEquals(0, paid, scenario)
            }
        }
    }

    @Test fun actionHintNeverCopiesProviderTextAndBlockedMayLaterSucceed() = runTest {
        var state = "action_required"
        var action = "registrant_email_confirmation_pending"
        val api = api { r ->
            assertEquals("GET", r.method)
            ok("""{"state":"$state","completed":${state=="succeeded"},"context":{"domain_name":"example.net",
                "action":"$action","confirmation_sent_to":"synthetic-private@example.invalid"}}""")
        }
        assertContains(api.status(account, "example.net").actionHint!!, "注册人邮箱")
        action = "https://unknown.invalid/private"
        val neutral = api.status(account, "example.net").actionHint!!
        assertContains(neutral, "官方域名管理页"); assertFalse(neutral.contains("invalid"))
        state = "blocked"; assertEquals(RegistrarReceipt(RegistrarStage.BLOCKED), api.status(account, "example.net"))
        state = "succeeded"; assertEquals(RegistrarReceipt(RegistrarStage.SUCCEEDED), api.status(account, "example.net"))
    }

    @Test fun duplicatePriceFieldsDoNotProduceAQuote() = runTest {
        val client = api { ok("""{"domains":[{"name":"example.net","registrable":true,"tier":"standard",
            "pricing":{"currency":"USD","registration_cost":"1.00","registration_cost":"99.00","renewal_cost":"2.00"}}]}""") }
        assertFailsWith<CloudFailure> { client.check(account, "example.net") }
    }

    @Test fun onlyFixedStatusPathIsReadAndContradictoryOrCrossDomainResultsFailClosed() = runTest {
        for ((wire, expected) in mapOf("action_required" to RegistrarStage.ACTION_REQUIRED, "blocked" to RegistrarStage.BLOCKED,
            "pending" to RegistrarStage.PENDING, "succeeded" to RegistrarStage.SUCCEEDED, "failed" to RegistrarStage.FAILED)) {
            val client = api { r ->
                assertEquals("GET", r.method); assertEquals("$base/registrations/example.net/registration-status", r.path)
                ok(workflow(wire, expected in setOf(RegistrarStage.SUCCEEDED, RegistrarStage.FAILED)))
            }
            assertEquals(expected, client.status(account, "example.net").stage)
        }
        for (body in listOf(workflow("failed", false), workflow("pending", true), workflow("succeeded", true, "other.net"))) {
            assertFailsWith<CloudFailure> { api { ok(body) }.status(account, "example.net") }
        }
        val exact = "$base/registrations/example.net/registration-status"
        fun linksOnly(link: String) = ok("""{"state":"in_progress","completed":false,"links":{"self":"$link"}}""")
        assertEquals(RegistrarStage.PENDING, api { linksOnly(exact) }.status(account, "example.net").stage)
        assertFailsWith<CloudFailure> { api { linksOnly("https://other.invalid$exact") }.status(account, "example.net") }
        var requests = 0
        val refused = api { requests++; ok(workflow("succeeded", true)) }
        assertFailsWith<CloudFailure> { refused.check(account, "a.net/../b.net") }
        assertFailsWith<CloudFailure> { refused.status(AccountScope("other", account.accountId), "example.net") }
        assertEquals(0, requests)
    }

    @Test fun listFollowsOpaqueCursorsAndDoesNotTreatZonesAsRegistrations() = runTest {
        val expiry = "2027-06-15T00:00:00Z"
        fun row(name: String) = """{"domain_name":"$name","status":"active","auto_renew":false,"expires_at":"$expiry"}"""
        val paths = mutableListOf<String>()
        val client = api { r ->
            paths += r.path
            when (r.path) {
                "$base/registrations?per_page=50" -> ok("[${row("a.net")}]", cursor = "opaque+=")
                "$base/registrations?per_page=50&cursor=opaque%2B%3D" -> ok("[${row("b.net")}]", cursor = "")
                "$base/registrations/b.net" -> ok(row("b.net"))
                else -> error("unexpected route")
            }
        }
        assertEquals(listOf("a.net", "b.net"), client.list(account).map { it.name })
        assertEquals(expiry, client.get(account, "b.net").expiresAt)
        assertEquals(3, paths.size)
        assertFailsWith<CloudFailure> { api { ok(row("a.net")) }.get(account, "b.net") }
        assertFailsWith<CloudFailure> { api { ok("[${row("a.net")}]", cursor = "repeated") }.list(account) }
    }
}
