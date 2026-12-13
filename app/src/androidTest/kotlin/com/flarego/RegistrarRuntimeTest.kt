package com.flarego

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.flarego.core.cloudflare.*
import com.flarego.core.model.*
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.Closeable
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/** SQLiteOpenHelper can resolve the path directly or ask Context to open the database. */
private class JournalTestContext :
    ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext), Closeable {
    val directory = Files.createTempDirectory(cacheDir.toPath(), "registrar-test-").toFile().canonicalFile
    private val names = setOf("registrar.db", "demo-registrar.db")

    override fun getApplicationContext(): Context = this

    override fun getDatabasePath(name: String): File {
        require(name in names) { "Unexpected journal database" }
        return File(directory, name)
    }

    override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?) =
        openOrCreateDatabase(name, mode, factory, null)

    override fun openOrCreateDatabase(
        name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?, errorHandler: DatabaseErrorHandler?,
    ): SQLiteDatabase = super.openOrCreateDatabase(getDatabasePath(name).absolutePath, mode, factory, errorHandler)

    override fun deleteDatabase(name: String) = SQLiteDatabase.deleteDatabase(getDatabasePath(name))

    override fun close() {
        names.forEach { deleteDatabase(it) }
        check(directory.delete()) { "Journal test directory not empty" }
    }
}

/** Test-owned identifiers, synthetic transport only. Run on the designated isolated Android device. */
class RegistrarRuntimeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun journalPathsStayInsideEachFixture() {
        val directory = JournalTestContext().use { context ->
            assertEquals(context.cacheDir.canonicalFile, context.directory.parentFile)
            for ((demo, name) in listOf(false to "registrar.db", true to "demo-registrar.db")) {
                val expected = File(context.directory, name)
                assertEquals(expected, context.getDatabasePath(name).canonicalFile)
                assertFalse(expected.exists())
                AndroidRegistrarJournal(context, demo).use {
                    assertEquals(expected, File(it.writableDatabase.path).canonicalFile)
                }
                context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use {
                    assertEquals(expected, File(it.path).canonicalFile)
                }
                context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null, null).use {
                    assertEquals(expected, File(it.path).canonicalFile)
                }
            }
            context.directory
        }
        assertFalse(directory.exists())
    }

    @Test fun durableBarrierSurvivesReopeningAndReconnectButCannotCrossDemoDatabase() = JournalTestContext().use { context ->
        val id = UUID.randomUUID().toString()
        val a = AccountScope("fixture-one", id)
        val b = AccountScope("fixture-two", id)
        val domain = "journal.example"
        AndroidRegistrarJournal(context, false).use { assertTrue(it.reserve(a, domain)) }
        AndroidRegistrarJournal(context, false).use {
            assertEquals(RegistrarStage.UNKNOWN, it.orders(b)[domain])
            assertFalse(it.reserve(b, domain))
            it.record(b, domain, RegistrarStage.PENDING)
        }
        AndroidRegistrarJournal(context, false).use {
            assertEquals(RegistrarStage.PENDING, it.orders(a)[domain])
            it.record(a, domain, RegistrarStage.SUCCEEDED)
            it.record(b, domain, RegistrarStage.PENDING)
            assertEquals(RegistrarStage.SUCCEEDED, it.orders(b)[domain])
        }
        AndroidRegistrarJournal(context, true).use { assertFalse(it.orders(a).containsKey(domain)) }
    }

    @Test fun validationFailureInsideOrAfterCommitReleasesOnlyTheUnsentPurchase() = JournalTestContext().use { context ->
        val a = AccountScope("local", UUID.randomUUID().toString())
        for (failurePoint in 1..2) {
            val name = "unsent-$failurePoint.example"
            AndroidRegistrarJournal(context, false).use { journal ->
                var validations = 0
                try {
                    journal.reserveToSend(a, name) { if (++validations == failurePoint) error("expired before dispatch") }
                    fail("dispatch gate did not stop stale purchase")
                } catch (_: IllegalStateException) { }
                assertEquals(failurePoint, validations)
            }
            AndroidRegistrarJournal(context, false).use {
                assertFalse(it.orders(a).containsKey(name))
                assertTrue(it.reserveToSend(a, name) {})
            }
            // Once admitted to the wire, absence of a response is UNKNOWN even after reopening.
            AndroidRegistrarJournal(context, false).use {
                assertEquals(RegistrarStage.UNKNOWN, it.orders(a)[name])
                assertFalse(it.reserveToSend(a, name) { error("must not dispatch") })
            }
        }
    }

    @Test fun realSelectedConnectionUsesActualSearchCheckAndNeverChargesWhenPolicyIsUnavailable() = exerciseRegistrar(false)
    @Test fun accountOwnedTokenCanDispatchOneSyntheticPurchaseAndReadBackItsStatus() = exerciseRegistrar(true)

    private fun exerciseRegistrar(granted: Boolean) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val account = UUID.randomUUID().toString().replace("-", "")
        val base = "/accounts/$account/registrar"
        val calls = CopyOnWriteArrayList<Pair<String,String>>()
        lateinit var m: FlareGoViewModel
        val vm = ViewModelStore()
        fun ok(result: String, code: Int = 200) = HttpResponse(code, """{"success":true,"errors":[],"messages":[],"result":$result}""")
        try {
            compose.runOnIdle {
                m = FlareGoViewModel(app, transportForToken = {
                    object : DispatchGuardedTransport {
                        override suspend fun execute(r: HttpRequest): HttpResponse {
                            calls += r.method to r.path
                            val tokens = "/accounts/$account/tokens"
                            return when {
                                r.path == "/accounts/$account" -> ok("""{"id":"$account","name":"Registrar fixture"}""")
                                r.path.startsWith("$base/domain-search?") || r.path == "$base/domain-check" -> ok(
                                    """{"domains":[{"name":"fixture.net","tier":"standard","registrable":true,"pricing":{"currency":"EUR","registration_cost":"7.99","renewal_cost":"8.99"}}]}""")
                                granted && r.path == "$tokens/verify" -> ok("""{"id":"synthetic-principal","status":"active"}""")
                                r.path.endsWith("/tokens/verify") -> HttpResponse(403, "")
                                granted && r.path == "$tokens/synthetic-principal" -> ok("""{"id":"synthetic-principal","status":"active",
                                    "token_prefix":"cfat","token_suffix":"a1b2","policies":[{"id":"fixture-policy","effect":"allow",
                                    "permission_groups":[{"id":"reg-admin"}],"resources":{"com.cloudflare.api.account.$account":"*"}}]}""")
                                granted && r.path == "$tokens/permission_groups" -> ok("""[{"id":"reg-admin","name":"Registrar Domains Admin","scopes":["com.cloudflare.api.account"]}]""")
                                granted && r.method == "GET" && r.path == "$base/registrations/fixture.net/registration-status" ->
                                    ok("""{"completed":true,"state":"succeeded","context":{"domain_name":"fixture.net"}}""")
                                else -> error("unexpected registrar route")
                            }
                        }
                        override suspend fun executeAtDispatch(request: HttpRequest, beforeDispatch: () -> Unit): HttpResponse =
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                beforeDispatch()
                                check(granted && request.method == "POST" && request.path == "$base/registrations")
                                calls += request.method to request.path
                                ok("""{"completed":false,"state":"action_required","context":{"domain_name":"fixture.net",
                                    "action":"registrant_email_confirmation_pending","confirmation_sent_to":"unused-private-hint"}}""", 202)
                            }
                    }
                })
                vm.put("registrar", m)
                m.viewModelScope.launch { m.connect("Registrar fixture", account, "synthetic-registrar-not-real") }
            }
            compose.waitUntil(10000) { m.controller.state.value.selected?.accountId == account }
            compose.runOnIdle {
                m.controller.navigate(Page.BUY)
                m.registrar.bind(AccountScope(m.controller.state.value.selected!!.id, account))
                m.registrar.onIntent(RegistrarIntent.Query("fixture"))
            }
            compose.waitUntil(10000) { !m.registrar.state.value.searching }
            compose.runOnIdle {
                assertEquals("fixture.net", m.registrar.state.value.results.single().name)
                m.registrar.onIntent(RegistrarIntent.Select("fixture.net"))
            }
            compose.waitUntil(10000) { m.registrar.state.value.quote != null }
            compose.runOnIdle {
                val quote = m.registrar.state.value.quote!!
                assertEquals("EUR", quote.currency)
                assertEquals("8.99", quote.renewal)
                m.registrar.onIntent(RegistrarIntent.Confirm(quote))
            }
            compose.waitUntil(10000) { !m.registrar.state.value.busy }
            compose.runOnIdle {
                assertTrue(calls.contains("GET" to "$base/domain-search?q=fixture&limit=8"))
                assertTrue(calls.contains("POST" to "$base/domain-check"))
                if (granted) {
                    assertEquals(1, calls.count { it == ("POST" to "$base/registrations") })
                    assertEquals(RegistrarStage.ACTION_REQUIRED, m.registrar.state.value.orders["fixture.net"])
                    assertTrue(m.registrar.state.value.orderActionHints["fixture.net"]!!.contains("注册人邮箱"))
                    m.registrar.onIntent(RegistrarIntent.Status("fixture.net"))
                } else {
                    assertNotNull(m.registrar.state.value.error)
                    assertFalse(calls.contains("POST" to "$base/registrations"))
                    assertTrue(m.registrar.state.value.orders.isEmpty())
                }
            }
            if (granted) {
                compose.waitUntil(10000) { m.registrar.state.value.orders["fixture.net"] == RegistrarStage.SUCCEEDED }
                compose.runOnIdle { assertTrue(m.registrar.state.value.orderActionHints.isEmpty()) }
                assertEquals(1, calls.count { it == ("POST" to "$base/registrations") })
            }
        } finally {
            compose.runOnIdle { m.controller.state.value.connections.singleOrNull { it.accountId == account }?.let(m::disconnect) }
            compose.waitUntil(10000) { m.controller.state.value.connections.none { it.accountId == account } }
            compose.runOnIdle { vm.clear() }
        }
    }
}
