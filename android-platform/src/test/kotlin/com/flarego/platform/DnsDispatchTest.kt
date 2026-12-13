package com.flarego.platform

import com.flarego.core.application.dns.*
import com.flarego.core.application.operations.*
import com.flarego.core.cloudflare.*
import com.flarego.core.cloudflare.dns.CloudflareDnsClient
import com.flarego.core.cloudflare.protocol.CloudflareGateway
import com.flarego.core.cloudflare.zones.CloudflareZoneClient
import com.flarego.core.model.*
import com.flarego.core.ports.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

/** Real controller, runtime, typed DNS adapter, token renewal and Android call worker.
 * Reads are synthetic. Only the guarded write can reach the loopback server. */
class DnsDispatchTest {
    private enum class Stop { TOKEN, IO, CREDENTIAL, AFTER, LOST, UNSUPPORTED }

    @Test fun invalidationDuringTokenResolutionNeverSends() = exercise(Stop.TOKEN)
    @Test fun invalidationOnCallWorkerNeverSends() = exercise(Stop.IO)
    @Test fun changedCredentialOnCallWorkerNeverSends() = exercise(Stop.CREDENTIAL)
    @Test fun afterDispatchKeepsReceiptAndCannotReplay() = exercise(Stop.AFTER)
    @Test fun uncertainReceiptIsNotMisclassifiedAsNotSent() = exercise(Stop.LOST)
    @Test fun unguardedRenewalDelegateCannotSend() = exercise(Stop.UNSUPPORTED)

    private fun exercise(stop: Stop) = runBlocking {
        withTimeout(15_000) {
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setBody("""{"success":true,"result":{"id":"r"}}"""))
                server.start()
                val wire = testTransport(server)
                val connection = Connection("local", "Synthetic", "a")
                val scope = ZoneScope(AccountScope("local", "a"), "z")
                val revision = AtomicLong()
                val paused = CompletableDeferred<Unit>()
                val resume = CompletableDeferred<Unit>()
                val resumeIo = CountDownLatch(1)
                var armToken = false
                var confirming = false
                var sent = false
                var unguardedWrites = 0
                fun ok(result: String) = HttpResponse(200,
                    """{"success":true,"result":$result,"result_info":{"page":1,"per_page":50,"total_pages":1,"total_count":1}}""")
                val delegate = object : DispatchGuardedTransport {
                    override suspend fun execute(request: HttpRequest): HttpResponse {
                        if (request.method != "GET") {
                            unguardedWrites++
                            error("unguarded DNS write")
                        }
                        val comment = if (sent) "new" else "old"
                        val row = """{"id":"r","type":"A","name":"www.example.com","content":"192.0.2.1","ttl":60,"comment":"$comment"}"""
                        return when (request.path.substringBefore('?')) {
                            "/zones/z" -> ok("""{"id":"z","name":"example.com","account":{"id":"a"}}""")
                            "/zones/z/dns_records" -> ok("[$row]")
                            "/zones/z/dns_records/r" -> {
                                // The token following the final detail read belongs to PATCH.
                                if (confirming && !sent) armToken = true
                                ok(row)
                            }
                            else -> error("unexpected route")
                        }
                    }
                    override suspend fun executeAtDispatch(request: HttpRequest, beforeDispatch: () -> Unit): HttpResponse {
                        val response = wire.executeAtDispatch(request) {
                            if (stop == Stop.IO || stop == Stop.CREDENTIAL) {
                                paused.complete(Unit)
                                check(resumeIo.await(5, TimeUnit.SECONDS))
                            }
                            beforeDispatch()
                        }
                        sent = true
                        if (stop == Stop.AFTER || stop == Stop.LOST) {
                            paused.complete(Unit)
                            resume.await()
                            if (stop == Stop.LOST) throw java.io.IOException("lost receipt")
                        }
                        return response
                    }
                }
                val gateway = CloudflareGateway(RenewingHttpTransport({
                    if (armToken && stop == Stop.TOKEN) {
                        paused.complete(Unit)
                        resume.await()
                    }
                    "synthetic"
                }) {
                    if (stop == Stop.UNSUPPORTED) HttpTransport { delegate.execute(it) } else delegate
                })
                val tasks = mutableMapOf<String, OperationTask>()
                val store = object : OperationStore {
                    override fun get(id: String) = tasks[id]
                    override fun list(connectionId: String) = tasks.values.toList()
                    override fun put(task: OperationTask) { tasks[task.id] = task }
                    override fun putWithSummary(task: OperationTask, summary: Operation) = put(task)
                    override fun removeConnection(connectionId: String) = tasks.clear()
                }
                val runtime = AppOperationRuntime(this, store, Dispatchers.Unconfined,
                    { AppState(listOf(connection), connection) }, { 0L }, { revision.get() },
                    SessionFactory { error("unexpected legacy session") }, AndroidFingerprint(), OperationClock { 100L },
                    OperationIds { "dns-fixture" }, {}, ManagementSessionFactory {
                        ManagementServices(CloudflareDnsClient(connection, gateway), CloudflareZoneClient(connection, gateway))
                    })
                val dns = runtime.management.dns
                dns.onIntent(DnsIntent.Load(scope))
                dns.state.first { !it.loading }
                val draft = DnsRecordInput("A", "www.example.com", buildJsonObject { put("comment", "new") })
                dns.onIntent(DnsIntent.Preview(draft, DnsWriteMode.PATCH, "r"))
                val preview = assertNotNull(dns.state.first { !it.loading }.preparedChange)
                val confirm = DnsIntent.Confirm(preview.id, preview.revision)
                confirming = true
                dns.onIntent(confirm)
                val dispatched = stop == Stop.AFTER || stop == Stop.LOST
                if (stop != Stop.UNSUPPORTED) {
                    try {
                        paused.await()
                        assertEquals(if (dispatched) 1 else 0, server.requestCount)
                        if (stop == Stop.CREDENTIAL) revision.incrementAndGet()
                        else {
                            dns.onIntent(DnsIntent.DraftInvalidated)
                            dns.onIntent(confirm)
                        }
                    } finally {
                        resume.complete(Unit)
                        resumeIo.countDown()
                    }
                }
                val settled = dns.state.first { !it.submitting && !it.loading }
                assertEquals(0, unguardedWrites)
                assertEquals(when (stop) {
                    Stop.AFTER -> TaskState.SUCCEEDED
                    Stop.LOST -> TaskState.UNKNOWN
                    else -> TaskState.ACTION_REQUIRED
                }, tasks.getValue(preview.id).state)
                if (dispatched) {
                    assertEquals(tasks.getValue(preview.id).state, settled.pendingTask?.state)
                    val request = assertNotNull(server.takeRequest(1, TimeUnit.SECONDS))
                    assertEquals("PATCH", request.method)
                    assertTrue(request.path!!.endsWith("/zones/z/dns_records/r"))
                    assertEquals("""{"comment":"new"}""", request.body.readUtf8())
                }
                assertNull(settled.preparedChange)
                dns.onIntent(confirm)
                assertFalse(dns.state.value.submitting)
                assertEquals(if (dispatched) 1 else 0, server.requestCount)
            }
        }
    }
}
