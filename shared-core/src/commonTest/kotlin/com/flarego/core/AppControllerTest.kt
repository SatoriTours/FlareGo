package com.flarego.core

import com.flarego.core.application.AppController
import com.flarego.core.application.operations.*
import com.flarego.core.demo.DemoSession
import com.flarego.core.model.*
import com.flarego.core.ports.*
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AppControllerTest {
    private val a = Connection("a", "Production", "aa", true)
    private val b = Connection("b", "Sandbox", "bb", true)

    @Test
    fun emptyInstallationDoesNotCreateAnyCloudSession() = runTest {
        val controller = AppController(
            backgroundScope,
            SessionFactory { error("No credentials have been bound") },
            MemoryStore(),
            emptyList(),
        )
        controller.refresh()
        controller.navigate(Page.RESOURCES)
        controller.loadDns(Domain("z", "example.com", "active", "removed"))
        runCurrent()
        assertNull(controller.state.value.selected)
        assertTrue(controller.state.value.connections.isEmpty())
        assertTrue(controller.state.value.inventory.resources.isEmpty())
        assertNull(controller.state.value.billing)
        assertFalse(controller.state.value.loading)
        assertNull(controller.state.value.error)
    }

    @Test
    fun firstBoundAccountCanLoadAndLastDisconnectClearsAllCloudData() = runTest {
        val controller = AppController(
            backgroundScope, SessionFactory { DemoSession(it) }, MemoryStore(), emptyList(),
        )
        controller.reloadConnections(listOf(a))
        runCurrent()
        assertEquals(a, controller.state.value.selected)
        assertTrue(controller.state.value.inventory.domains.isNotEmpty())
        controller.openDomain(controller.state.value.inventory.domains.first())
        runCurrent()
        assertTrue(controller.state.value.dns.isNotEmpty())

        controller.reloadConnections(emptyList())
        controller.refresh()
        runCurrent()
        val state = controller.state.value
        assertNull(state.selected)
        assertEquals(Page.OVERVIEW, state.page)
        assertTrue(state.inventory.domains.isEmpty())
        assertTrue(state.inventory.resources.isEmpty())
        assertTrue(state.dns.isEmpty())
        assertNull(state.domain)
        assertNull(state.resource)
        assertNull(state.billing)
        assertFalse(state.loading)
        assertFalse(state.dnsLoading)
    }

    @Test
    fun lateReadsAfterLastDisconnectCannotRepopulateEmptyState() = runTest {
        val inventory = CompletableDeferred<Inventory>()
        val billing = CompletableDeferred<Billing>()
        val dns = CompletableDeferred<List<DnsRecord>>()
        val controller = AppController(
            backgroundScope,
            SessionFactory {
                object : CloudSession by DemoSession(a) {
                    override suspend fun inventory() = inventory.await()
                    override suspend fun billing() = billing.await()
                    override suspend fun records(zoneId: String) = dns.await()
                }
            },
            MemoryStore(), listOf(a),
        )
        controller.refresh()
        controller.openDomain(Domain("z", "old.example", "active", a.id))
        runCurrent()
        controller.reloadConnections(emptyList())
        inventory.complete(Inventory(listOf(Domain("z", "old.example", "active", a.id)), emptyList()))
        billing.complete(Billing(emptyList(), estimate = "48.62"))
        dns.complete(listOf(DnsRecord("r", "A", "old.example", "192.0.2.1")))
        runCurrent()
        assertNull(controller.state.value.selected)
        assertTrue(controller.state.value.inventory.domains.isEmpty())
        assertNull(controller.state.value.billing)
        assertTrue(controller.state.value.dns.isEmpty())
    }

    @Test
    fun disconnectingSelectedAccountChoosesRemainingAccount() = runTest {
        val controller = AppController(
            backgroundScope, SessionFactory { DemoSession(it) }, MemoryStore(), listOf(a, b),
        )
        controller.refresh()
        runCurrent()
        controller.reloadConnections(listOf(b))
        runCurrent()
        assertEquals(b, controller.state.value.selected)
        assertTrue(controller.state.value.inventory.domains.isEmpty())
    }

    @Test
    fun removingAnotherAccountPreservesCurrentSelectionAndPage() = runTest {
        val controller = AppController(
            backgroundScope, SessionFactory { DemoSession(it) }, MemoryStore(), listOf(a, b),
        )
        controller.navigate(Page.RESOURCES)
        controller.reloadConnections(listOf(a))
        runCurrent()
        assertEquals(a, controller.state.value.selected)
        assertEquals(Page.RESOURCES, controller.state.value.page)
    }

    @Test
    fun writeSurvivesCancelledUiAndHasDurablePendingRecord() = runTest {
        val gate = CompletableDeferred<Unit>()
        var writes = 0
        val session =
            object : CloudSession by DemoSession(a) {
                override suspend fun save(zoneId: String, recordId: String?, draft: DnsDraft) {
                    writes++
                    gate.await()
                }
            }
        val store = MemoryStore()
        val controller =
            AppController(backgroundScope, SessionFactory { session }, store, listOf(a))
        controller.refresh()
        runCurrent()
        val uiJob = launch {
            controller.saveDns(
                Domain("z", "example.com", "active", "a"),
                null,
                DnsDraft("A", "@", "192.0.2.1"),
            )
        }
        runCurrent()
        assertEquals(OperationStatus.UNKNOWN, store.operations().single().status)
        uiJob.cancel()
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        assertEquals(1, writes)
        assertEquals(OperationStatus.SUCCESS, store.operations().single().status)
    }

    @Test
    fun switchKeepsRootTabAndClearsDetail() = runTest {
        val controller =
            AppController(
                backgroundScope,
                SessionFactory { DemoSession(it) },
                MemoryStore(),
                listOf(a, b),
            )
        controller.navigate(Page.RESOURCES)
        controller.selectConnection(b)
        runCurrent()
        assertEquals(Page.RESOURCES, controller.state.value.page)
        assertEquals(b, controller.state.value.selected)
        assertTrue(controller.state.value.inventory.resources.isEmpty())
    }

    @Test
    fun lateOldRequestCannotReplaceNewAccount() = runTest {
        val slow = CompletableDeferred<Inventory>()
        val controller =
            AppController(
                backgroundScope,
                SessionFactory { connection ->
                    object : CloudSession by DemoSession(connection) {
                        override suspend fun inventory() =
                            if (connection.id == "a") slow.await()
                            else Inventory(emptyList(), emptyList())
                    }
                },
                MemoryStore(),
                listOf(a, b),
            )
        controller.refresh()
        runCurrent()
        controller.selectConnection(b)
        runCurrent()
        slow.complete(Inventory(listOf(Domain("old", "old.example", "active", "a")), emptyList()))
        runCurrent()
        assertEquals(b, controller.state.value.selected)
        assertTrue(controller.state.value.inventory.domains.isEmpty())
    }

    @Test
    fun invalidDnsDoesNotWrite() = runTest {
        var writes = 0
        val session =
            object : CloudSession by DemoSession(a) {
                override suspend fun save(zoneId: String, recordId: String?, draft: DnsDraft) {
                    writes++
                }
            }
        val controller =
            AppController(backgroundScope, SessionFactory { session }, MemoryStore(), listOf(a))
        controller.refresh()
        runCurrent()
        val outcome =
            controller.saveDns(
                Domain("z", "example.com", "active", "a"),
                null,
                DnsDraft("A", "@", "999.1.1.1"),
            )
        assertEquals(OperationStatus.FAILED, outcome.status)
        assertEquals(0, writes)
    }

    @Test
    fun uncertainWriteIsNotRetried() = runTest {
        var writes = 0
        val session =
            object : CloudSession by DemoSession(a) {
                override suspend fun save(zoneId: String, recordId: String?, draft: DnsDraft) {
                    writes++
                    throw CloudException("网络中断，结果待核对", true)
                }
            }
        val store = MemoryStore()
        val controller =
            AppController(backgroundScope, SessionFactory { session }, store, listOf(a))
        controller.refresh()
        runCurrent()
        val outcome =
            controller.saveDns(
                Domain("z", "example.com", "active", "a"),
                null,
                DnsDraft("A", "@", "192.0.2.1"),
            )
        assertEquals(OperationStatus.UNKNOWN, outcome.status)
        assertEquals(1, writes)
        assertEquals(OperationStatus.UNKNOWN, store.operations().single().status)
    }

    @Test
    fun cannotWriteZoneFromOtherConnection() = runTest {
        val controller =
            AppController(
                backgroundScope,
                SessionFactory { DemoSession(it) },
                MemoryStore(),
                listOf(a, b),
            )
        controller.refresh()
        runCurrent()
        assertEquals(
            OperationStatus.FAILED,
            controller
                .saveDns(
                    Domain("z", "example.com", "active", "b"),
                    null,
                    DnsDraft("A", "@", "192.0.2.1"),
                )
                .status,
        )
    }

    @Test
    fun demoEditPersistsWithinSession() = runTest {
        val demo = DemoSession(a)
        val first = demo.records("zone-demo").first()
        demo.save("zone-demo", first.id, DnsDraft("A", first.name, "192.0.2.99", proxied = true))
        assertEquals("192.0.2.99", demo.records("zone-demo").first().content)
    }

    @Test
    fun invalidatedCredentialCannotBeRecachedByOldFactory() = runTest {
        val gate = CompletableDeferred<Unit>()
        var count = 0
        val controller =
            AppController(
                backgroundScope,
                SessionFactory { connection ->
                    val old = count++ < 2
                    if (old) gate.await()
                    object : CloudSession by DemoSession(connection) {
                        override suspend fun inventory() =
                            Inventory(
                                listOf(
                                    Domain(
                                        if (old) "old" else "new",
                                        if (old) "old.example" else "new.example",
                                        "active",
                                        connection.id,
                                    )
                                ),
                                emptyList(),
                            )
                    }
                },
                MemoryStore(),
                listOf(a),
            )
        controller.refresh()
        runCurrent()
        controller.invalidateSession(a.id)
        controller.refresh()
        runCurrent()
        gate.complete(Unit)
        runCurrent()
        controller.refresh()
        runCurrent()
        assertEquals("new.example", controller.state.value.inventory.domains.single().name)
    }

    // ------------------------------------------- tracked publication contracts (real receipt path)

    private class CoordinationStore : OperationStore {
        private val lock = Any()
        private val rows = linkedMapOf<String, OperationTask>()

        /** Immutable snapshot: the internal container is never exposed. */
        val tasks: Map<String, OperationTask> get() = synchronized(lock) { rows.toMap() }

        fun clearAll() = synchronized(lock) { rows.clear() }

        override fun get(id: String): OperationTask? = synchronized(lock) { rows[id] }
        override fun list(connectionId: String): List<OperationTask> = synchronized(lock) { rows.values.filter { it.connectionId == connectionId } }
        override fun put(task: OperationTask) { synchronized(lock) { rows[task.id] = task } }
        override fun removeConnection(connectionId: String) { synchronized(lock) { rows.entries.removeAll { it.value.connectionId == connectionId } } }
        override fun putWithSummary(task: OperationTask, summary: Operation) { synchronized(lock) { rows[task.id] = task } }
    }

    /**
     * A receipt source that really runs the write: it must call [beforeSend] and then the
     * session, so a suspended gate is genuinely inside the confirmed-write path.
     */
    private inner class ReceiptPath(
        private val session: CloudSession,
        private val gate: CompletableDeferred<Unit>? = null,
    ) : DnsReceiptSource {
        val entered = CompletableDeferred<Unit>()
        val sends = java.util.concurrent.atomic.AtomicInteger(0)
        var failure: (() -> Throwable)? = null
        private val commandLock = Any()
        private var commandSnapshot: DnsWriteCommand? = null
        val lastCommand: DnsWriteCommand? get() = synchronized(commandLock) { commandSnapshot }
        /** When set, the write runs against a replaced credential for the same connection. */
        var alternate: CloudSession? = null

        override suspend fun write(command: DnsWriteCommand, beforeSend: () -> Unit): ExecutionReceipt {
            synchronized(commandLock) { commandSnapshot = command }
            entered.complete(Unit)
            gate?.await()
            failure?.let { throw it() }
            // The guard is evaluated immediately before the typed send.
            beforeSend()
            sends.incrementAndGet()
            val target = alternate ?: session
            val recordId = command.recordId
            if (recordId == null) target.save(command.scope.zoneId, null, command.draft)
            else target.delete(command.scope.zoneId, recordId)
            return ExecutionReceipt.Completed()
        }
    }

    /** A dispatcher that really holds queued work until it is explicitly drained. */
    private inner class PausableDispatcher : CoroutineDispatcher() {
        private val lock = Any()
        private val queued = ArrayDeque<Runnable>()
        private var held = false

        init { activeResources?.drainWith { drain() } }

        var paused: Boolean
            get() = synchronized(lock) { held }
            set(value) { synchronized(lock) { held = value } }

        fun drain() {
            synchronized(lock) { held = false }
            while (true) {
                val next: Runnable
                synchronized(lock) { next = if (queued.isEmpty()) return else queued.removeFirst() }
                next.run()
            }
        }

        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
            val hold: Boolean
            synchronized(lock) {
                hold = held
                if (hold) queued.addLast(block)
            }
            if (!hold) block.run()
        }
    }

    /** A coordination store whose read can be held on a queued dispatcher and then fail. */
    private class FailingGetStore(private val onFail: () -> Unit) : OperationStore {
        private val lock = Any()
        private val rows = linkedMapOf<String, OperationTask>()
        private var nextFails = false
        private var readCount = 0

        /** Immutable snapshot; the internal container never escapes. */
        val tasks: Map<String, OperationTask> get() = synchronized(lock) { rows.toMap() }

        var failNext: Boolean
            get() = synchronized(lock) { nextFails }
            set(value) { synchronized(lock) { nextFails = value } }

        val reads: Int get() = synchronized(lock) { readCount }

        override fun get(id: String): OperationTask? {
            val fails: Boolean
            synchronized(lock) {
                readCount++
                fails = nextFails
            }
            // The collaborating callback runs outside the lock: it may touch the same fixture.
            if (fails) {
                onFail()
                throw IllegalStateException("synthetic store failure")
            }
            return synchronized(lock) { rows[id] }
        }
        override fun list(connectionId: String): List<OperationTask> = synchronized(lock) { rows.values.filter { it.connectionId == connectionId } }
        override fun put(task: OperationTask) { synchronized(lock) { rows[task.id] = task } }
        override fun removeConnection(connectionId: String) { synchronized(lock) { rows.entries.removeAll { it.value.connectionId == connectionId } } }
        override fun putWithSummary(task: OperationTask, summary: Operation) { synchronized(lock) { rows[task.id] = task } }
    }

    private val real1 = Connection("a", "Production", "aa", demo = false)
    private val real2 = Connection("b", "Sandbox", "bb", demo = false)

    /** Opt-in wiring for real (non-demo) connections: only there is the confirmed path active. */
    private fun optIn(
        scope: kotlinx.coroutines.CoroutineScope,
        receipts: ReceiptPath,
        coordination: OperationStore = CoordinationStore(),
        storeDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
    ): DnsOperationLifecycle {
        val zone = ZoneScope(AccountScope(real1.id, real1.accountId), "z")
        val live = LiveOperationContext(real1, zone, 7, "a".repeat(64))
        val resolver =
            object : OperationContextResolver {
                override fun current() = live
                override fun liveConnections() = listOf(real1, real2)
                override fun isLive(scope: CloudScope, credentialRevision: Long?) = true
            }
        val plans = ChangePlans(resolver, { 1_000 }, OperationIds { java.util.UUID.randomUUID().toString() })
        val coordinator = OperationCoordinator(plans, coordination, resolver, { 1_000 }, scope, storeDispatcher)
        return DnsOperationLifecycle(resolver, plans, coordinator, { 1_000 }, { "a".repeat(64) }, { true }, receipts)
    }

    private fun zoneFor(connection: Connection) = ZoneScope(AccountScope(connection.id, connection.accountId), "z")

    private fun domain() = Domain("z", "example.com", "active", real1.id)

    private fun draft() = DnsDraft("A", "@", "192.0.2.1")

    private fun marker() = Operation("marker", real1.id, "marker", OperationStatus.SUCCESS, "marker")

    @Test
    fun lateSaveFailureInsideTheReceiptPathNeverPublishesOrPersists() = runTest {
        val gate = CompletableDeferred<Unit>()
        val store = MemoryStore()
        val session = DemoSession(real1)
        val receipts = ReceiptPath(session, gate)
        receipts.failure = { IllegalStateException("synthetic provider failure") }
        val controller = AppController(backgroundScope, SessionFactory { session }, store, listOf(real1, real2), optIn(backgroundScope, receipts))
        controller.refresh()
        runCurrent()
        val deferred = async { controller.saveDns(domain(), null, draft()) }
        runCurrent()
        assertTrue(receipts.entered.isCompleted, "the write must really be suspended inside the receipt path")
        assertFalse(deferred.isCompleted, "the save must still be in flight")
        controller.selectConnection(real2)
        runCurrent()
        controller.selectConnection(real1)
        runCurrent()
        val frozen = controller.state.value.operations.map { it.id }
        store.putOperation(marker())
        gate.complete(Unit)
        runCurrent()
        val operation = deferred.await()
        assertEquals(0, receipts.sends.get(), "no session write may happen after a pre-send failure")
        // A failure inside the receipt is a post-send uncertainty: the engine returns the
        // original task conservatively, never a fabricated FAILED.
        assertEquals(OperationStatus.UNKNOWN, operation.status, "the conservative canonical result must be returned")
        assertEquals(frozen, controller.state.value.operations.map { it.id }, "a late failure must not refresh the frozen UI")
        assertEquals(listOf("marker"), store.operations().map { it.id }, "no caller-side summary may be persisted")
    }

    @Test
    fun lateDeleteFailureInsideTheReceiptPathNeverPublishesOrPersists() = runTest {
        val gate = CompletableDeferred<Unit>()
        val store = MemoryStore()
        val record = DnsRecord("rec-1", "A", "@", "192.0.2.1", 300, false)
        val session = DemoSession(real1)
        val receipts = ReceiptPath(session, gate)
        receipts.failure = { IllegalStateException("synthetic provider failure") }
        val controller = AppController(backgroundScope, SessionFactory { session }, store, listOf(real1, real2), optIn(backgroundScope, receipts))
        controller.refresh()
        runCurrent()
        val deferred = async { controller.deleteDns(domain(), record) }
        runCurrent()
        assertTrue(receipts.entered.isCompleted, "the delete must really be suspended inside the receipt path")
        assertFalse(deferred.isCompleted, "the delete must still be in flight")
        controller.reloadConnections(listOf(real2))
        runCurrent()
        controller.reloadConnections(listOf(real1, real2))
        runCurrent()
        val frozen = controller.state.value.operations.map { it.id }
        store.putOperation(marker())
        gate.complete(Unit)
        runCurrent()
        val operation = deferred.await()
        assertEquals(0, receipts.sends.get(), "no session write may happen after a pre-send failure")
        // A failure inside the receipt is a post-send uncertainty: the engine returns the
        // original task conservatively, never a fabricated FAILED.
        assertEquals(OperationStatus.UNKNOWN, operation.status, "the conservative canonical result must be returned")
        assertEquals(frozen, controller.state.value.operations.map { it.id }, "a late failure must not refresh the frozen UI")
        assertEquals(listOf("marker"), store.operations().map { it.id }, "no caller-side summary may be persisted")
    }

    @Test
    fun lateSaveSuccessAfterANavigationKeepsTheFrozenUiAndNeverWrites() = runTest {
        val gate = CompletableDeferred<Unit>()
        val store = MemoryStore()
        val session = DemoSession(real1)
        val receipts = ReceiptPath(session, gate)
        val fixture = optInFixture(backgroundScope, receipts)
        val controller = AppController(backgroundScope, SessionFactory { session }, store, listOf(real1, real2), fixture.lifecycle)
        controller.refresh()
        runCurrent()
        val deferred = async { controller.saveDns(domain(), null, draft()) }
        runCurrent()
        assertTrue(receipts.entered.isCompleted)
        assertFalse(deferred.isCompleted, "the write must still be in flight")
        assertEquals(0, receipts.sends.get(), "the pause must still be before the typed send")
        val preSend = fixture.tasks.tasks.values.single()
        val commandBefore = requireNotNull(receipts.lastCommand)
        assertRunningCommand(preSend, commandBefore, DnsOperationLifecycle.ACTION_CREATE)
        controller.navigate(Page.RESOURCES)
        runCurrent()
        controller.navigate(Page.DOMAINS)
        runCurrent()
        val frozenUi = controller.state.value
        val frozen = frozenUi.operations.map { it.id }
        val sentinel = marker()
        store.putOperation(sentinel)
        gate.complete(Unit)
        runCurrent()
        val operation = deferred.await()
        assertEquals(frozenUi, controller.state.value)
        assertEquals(listOf(sentinel), store.operations())
        assertOriginalResult(expectedCompleted(preSend), fixture.tasks.tasks.values.single(), operation)
        assertEquals(commandBefore, receipts.lastCommand)
        assertEquals(OperationStatus.SUCCESS, operation.status, "the legitimate result must succeed")
        assertEquals(1, receipts.sends.get(), "the legitimate session write must happen exactly once")
        assertEquals(
            ZoneScope(AccountScope(real1.id, real1.accountId), "z"),
            receipts.lastCommand?.scope,
            "the write must stay bound to the original scope",
        )
        assertEquals(frozen, controller.state.value.operations.map { it.id }, "a late success must not refresh the frozen UI")
        assertEquals(listOf("marker"), store.operations().map { it.id }, "no caller-side summary may be persisted")
        val stored = fixture.tasks.tasks.values.single()
        assertEquals(operation.id, stored.id, "the published result must be the original task identity")
        assertEquals(TaskState.SUCCEEDED, stored.state)
        assertEquals(ZoneScope(AccountScope(real1.id, real1.accountId), "z"), stored.scope)
    }

    @Test
    fun lateSaveSuccessAfterASessionRevisionChangeKeepsTheFrozenUi() = runTest {
        val gate = CompletableDeferred<Unit>()
        val store = MemoryStore()
        val session = DemoSession(real1)
        val receipts = ReceiptPath(session, gate)
        val controller = AppController(backgroundScope, SessionFactory { session }, store, listOf(real1, real2), optIn(backgroundScope, receipts))
        controller.refresh()
        runCurrent()
        val deferred = async { controller.saveDns(domain(), null, draft()) }
        runCurrent()
        assertTrue(receipts.entered.isCompleted)
        assertFalse(deferred.isCompleted)
        controller.invalidateSession(real1.id)
        runCurrent()
        val frozen = controller.state.value.operations.map { it.id }
        store.putOperation(marker())
        gate.complete(Unit)
        runCurrent()
        val operation = deferred.await()
        assertEquals(OperationStatus.SUCCESS, operation.status)
        assertEquals(1, receipts.sends.get())
        assertEquals(frozen, controller.state.value.operations.map { it.id }, "a late success must not refresh a new session revision's UI")
        assertEquals(listOf("marker"), store.operations().map { it.id }, "no caller-side summary may be persisted")
    }

    @Test
    fun aPublicationControlStillRefreshesTheCurrentUi() = runTest {
        val store = MemoryStore()
        val session = DemoSession(real1)
        val receipts = ReceiptPath(session)
        val controller = AppController(backgroundScope, SessionFactory { session }, store, listOf(real1, real2), optIn(backgroundScope, receipts))
        controller.refresh()
        runCurrent()
        store.putOperation(marker())
        controller.saveDns(domain(), null, draft())
        runCurrent()
        assertEquals(1, receipts.sends.get())
        assertTrue(
            controller.state.value.operations.any { it.id == "marker" },
            "a legitimate result must still refresh the current UI",
        )
    }

    @Test
    fun optInValidationFailurePersistsNoCallerSummaryAndReportsFailed() = runTest {
        val store = MemoryStore()
        val session = DemoSession(real1)
        val receipts = ReceiptPath(session)
        val controller = AppController(backgroundScope, SessionFactory { session }, store, listOf(real1), optIn(backgroundScope, receipts))
        controller.refresh()
        runCurrent()
        val operation = controller.saveDns(domain(), null, DnsDraft("SRV", "@", "192.0.2.1"))
        runCurrent()
        assertEquals(OperationStatus.FAILED, operation.status, "a synchronous input error stays a deterministic FAILED")
        assertEquals(0, receipts.sends.get())
        assertEquals(0, store.operations().size, "the opt-in path must not persist a caller-side summary")
    }

    @Test
    fun legacyValidationFailureStillPersistsAFailureSummary() = runTest {
        val store = MemoryStore()
        val session = DemoSession(a)
        val controller = AppController(backgroundScope, SessionFactory { session }, store, listOf(a))
        controller.refresh()
        runCurrent()
        val operation = controller.saveDns(domain(), null, DnsDraft("SRV", "@", "192.0.2.1"))
        runCurrent()
        assertEquals(OperationStatus.FAILED, operation.status)
        assertEquals(1, store.operations().size, "the default path keeps its historical behaviour")
    }

    @Test
    fun queuedSavePreSendFailureIsReportedFailedAndNeverPublished() = runTest {
        val store = MemoryStore()
        val session = DemoSession(real1)
        val receipts = ReceiptPath(session)
        var markerInserted = false
        val dispatcher = PausableDispatcher()
        dispatcher.paused = true
        val coordination = FailingGetStore { store.putOperation(marker()); markerInserted = true }
        val controller =
            AppController(
                backgroundScope,
                SessionFactory { session },
                store,
                listOf(real1, real2),
                optIn(backgroundScope, receipts, coordination, dispatcher),
            )
        controller.refresh()
        runCurrent()
        val deferred = async { controller.saveDns(domain(), null, draft()) }
        runCurrent()
        assertFalse(deferred.isCompleted, "the save must still be queued on the store dispatcher")
        assertEquals(0, coordination.reads, "the queued store read must not have run yet")
        assertFalse(markerInserted)
        controller.selectConnection(real2)
        runCurrent()
        controller.selectConnection(real1)
        runCurrent()
        val frozen = controller.state.value.operations.map { it.id }
        coordination.failNext = true
        dispatcher.drain()
        advanceUntilIdle()
        val operation = deferred.await()
        assertEquals(OperationStatus.FAILED, operation.status, "a pre-send store failure is a deterministic FAILED")
        assertEquals(0, receipts.sends.get(), "no session write may happen")
        assertEquals(frozen, controller.state.value.operations.map { it.id }, "the frozen UI must not be republished")
        assertEquals(listOf("marker"), store.operations().map { it.id }, "no caller-side summary may be persisted")
        assertTrue(coordination.tasks.isEmpty(), "no task row may be created by a failed pre-send read")
    }

    @Test
    fun queuedDeletePreSendFailureIsReportedFailedAndNeverPublished() = runTest {
        val store = MemoryStore()
        val record = DnsRecord("rec-1", "A", "@", "192.0.2.1", 300, false)
        val session = DemoSession(real1)
        val receipts = ReceiptPath(session)
        var markerInserted = false
        val dispatcher = PausableDispatcher()
        dispatcher.paused = true
        val coordination = FailingGetStore { store.putOperation(marker()); markerInserted = true }
        val controller =
            AppController(
                backgroundScope,
                SessionFactory { session },
                store,
                listOf(real1, real2),
                optIn(backgroundScope, receipts, coordination, dispatcher),
            )
        controller.refresh()
        runCurrent()
        val deferred = async { controller.deleteDns(domain(), record) }
        runCurrent()
        assertFalse(deferred.isCompleted, "the delete must still be queued on the store dispatcher")
        assertEquals(0, coordination.reads, "the queued store read must not have run yet")
        assertFalse(markerInserted)
        controller.reloadConnections(listOf(real2))
        runCurrent()
        controller.reloadConnections(listOf(real1, real2))
        runCurrent()
        val frozen = controller.state.value.operations.map { it.id }
        coordination.failNext = true
        dispatcher.drain()
        advanceUntilIdle()
        val operation = deferred.await()
        assertEquals(OperationStatus.FAILED, operation.status, "a pre-send store failure is a deterministic FAILED")
        assertEquals(0, receipts.sends.get(), "no session write may happen")
        assertEquals(frozen, controller.state.value.operations.map { it.id }, "the frozen UI must not be republished")
        assertEquals(listOf("marker"), store.operations().map { it.id }, "no caller-side summary may be persisted")
        assertTrue(coordination.tasks.isEmpty(), "no task row may be created by a failed pre-send read")
    }

    /** The opt-in wiring, exposed so a test can observe the real coordination state. */
    private class OptInFixture(
        val lifecycle: DnsOperationLifecycle,
        val coordinator: OperationCoordinator,
        val plans: ChangePlans,
        val tasks: CoordinationStore,
        val receipts: ReceiptPath,
    )

    private fun optInFixture(
        scope: kotlinx.coroutines.CoroutineScope,
        receipts: ReceiptPath = ReceiptPath(DemoSession(real1)),
        coordination: CoordinationStore = CoordinationStore(),
        dispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
    ): OptInFixture {
        val zone = ZoneScope(AccountScope(real1.id, real1.accountId), "z")
        val live = LiveOperationContext(real1, zone, 7, "a".repeat(64))
        val resolver =
            object : OperationContextResolver {
                override fun current() = live
                override fun liveConnections() = listOf(real1, real2)
                override fun isLive(scope: CloudScope, credentialRevision: Long?) = true
            }
        val plans = ChangePlans(resolver, { 1_000 }, OperationIds { java.util.UUID.randomUUID().toString() })
        val coordinator = OperationCoordinator(plans, coordination, resolver, { 1_000 }, scope, dispatcher)
        val lifecycle = DnsOperationLifecycle(resolver, plans, coordinator, { 1_000 }, { "a".repeat(64) }, { true }, receipts)
        return OptInFixture(lifecycle, coordinator, plans, coordination, receipts)
    }

    @Test
    fun cooperativeDeletionThenInvalidDraftIsFailedWithoutResurrection() = runTest {
        val store = MemoryStore()
        val fixture = optInFixture(backgroundScope)
        val controller =
            AppController(backgroundScope, SessionFactory { DemoSession(real1) }, store, listOf(real1, real2), fixture.lifecycle)
        controller.refresh()
        runCurrent()
        // The collaboration delete runs through the same metadata latch as the writes.
        fixture.coordinator.withInvalidatedConnection(real1.id) {
            fixture.tasks.clearAll()
            store.removeConnection(real1.id)
        }
        val operation = controller.saveDns(domain(), null, DnsDraft("SRV", "@", "192.0.2.1"))
        runCurrent()
        assertEquals(OperationStatus.FAILED, operation.status, "an invalid draft stays a deterministic FAILED")
        assertEquals(0, fixture.receipts.sends.get(), "no session write may happen")
        assertTrue(fixture.tasks.tasks.isEmpty(), "the deleted task must not be resurrected")
        assertEquals(0, store.operations().size, "no caller-side summary may be persisted")
    }

    @Test
    fun lateSaveSuccessAfterACredentialReplacementKeepsTheFrozenUi() = runTest {
        val gate = CompletableDeferred<Unit>()
        val store = MemoryStore()
        var first = true
        val factory =
            SessionFactory {
                if (first) {
                    first = false
                    DemoSession(real1)
                } else {
                    object : CloudSession by DemoSession(real1) {
                        override suspend fun inventory() = Inventory(emptyList(), emptyList())
                    }
                }
            }
        val receipts = ReceiptPath(DemoSession(real1), gate)
        var replacedSends = java.util.concurrent.atomic.AtomicInteger(0)
        val replaced =
            object : CloudSession by DemoSession(real1) {
                override suspend fun save(zoneId: String, recordId: String?, draft: DnsDraft) {
                    replacedSends.incrementAndGet()
                }
            }
        val fixture = optInFixture(backgroundScope, receipts)
        val controller = AppController(backgroundScope, factory, store, listOf(real1, real2), fixture.lifecycle)
        controller.refresh()
        runCurrent()
        val deferred = async { controller.saveDns(domain(), null, draft()) }
        runCurrent()
        assertTrue(receipts.entered.isCompleted, "the write must be inside the receipt path")
        assertFalse(deferred.isCompleted)
        // The same connection id gets a brand new credential/session while the write is in flight.
        controller.invalidateSession(real1.id)
        runCurrent()
        controller.reloadConnections(listOf(real1, real2))
        runCurrent()
        val frozen = controller.state.value.operations.map { it.id }
        store.putOperation(marker())
        // The credential identity is swapped only now, while the write is provably suspended.
        receipts.alternate = replaced
        gate.complete(Unit)
        runCurrent()
        val operation = deferred.await()
        assertEquals(OperationStatus.SUCCESS, operation.status)
        assertEquals(1, receipts.sends.get())
        assertEquals(1, replacedSends.get(), "the write must really have used the replaced credential")
        assertEquals(frozen, controller.state.value.operations.map { it.id }, "a replaced credential must not publish the old result")
        assertEquals(listOf("marker"), store.operations().map { it.id }, "no caller-side summary may be persisted")
    }

    // ------------------------------------------ fix 22: independent authority + real acquisition

    /** Trusted authority for these tests: never derived from the UI selection or page. */
    private class CredentialState(
        private val connection: Connection,
        private val zoneId: String,
        private var revision: Long,
        private var inputFingerprint: String,
        private var live: Boolean = true,
    ) {
        private val lock = Any()

        fun snapshot(): LiveOperationContext? =
            synchronized(lock) {
                if (!live) null
                else LiveOperationContext(connection, ZoneScope(AccountScope(connection.id, connection.accountId), zoneId), revision, inputFingerprint)
            }

        fun bumpRevision() { synchronized(lock) { revision += 1 } }

        fun changeFingerprint() { synchronized(lock) { inputFingerprint = "b".repeat(64) } }

        fun revoke() { synchronized(lock) { live = false } }

        fun connections(): List<Connection> = listOf(connection)

        val isLive: Boolean get() = synchronized(lock) { live }
    }

    private class AuthorityResolver(private val authority: CredentialState) : OperationContextResolver {
        override fun current(): LiveOperationContext? = authority.snapshot()

        override fun liveConnections(): List<Connection> = authority.connections()

        override fun isLive(scope: CloudScope, credentialRevision: Long?): Boolean {
            val snapshot = authority.snapshot() ?: return false
            // The trusted snapshot must cover exactly this scope, connection, account and zone.
            // Zone scope equality already covers connection, account and zone.
            if (snapshot.scope != scope) return false
            if (credentialRevision != null && snapshot.credentialRevision != credentialRevision) return false
            return true
        }
    }

    private class AuthorityFixture(
        val lifecycle: DnsOperationLifecycle,
        val coordinator: OperationCoordinator,
        val plans: ChangePlans,
        val tasks: CoordinationStore,
        val resolver: AuthorityResolver,
        val authority: CredentialState,
    )

    private fun authorityFixture(
        scope: kotlinx.coroutines.CoroutineScope,
        authority: CredentialState,
        receipts: DnsReceiptSource,
    ): AuthorityFixture {
        val resolver = AuthorityResolver(authority)
        val tasks = CoordinationStore()
        val plans = ChangePlans(resolver, { 1_000 }, OperationIds { java.util.UUID.randomUUID().toString() })
        val coordinator = OperationCoordinator(plans, tasks, resolver, { 1_000 }, scope, kotlinx.coroutines.Dispatchers.Unconfined)
        val lifecycle = DnsOperationLifecycle(resolver, plans, coordinator, { 1_000 }, { "a".repeat(64) }, { true }, receipts)
        return AuthorityFixture(lifecycle, coordinator, plans, tasks, resolver, authority)
    }

    /** Test-only completed receipt: the guard runs first, then the typed write is dispatched. */
    private class CompletedReceipt(private val session: CountingSession) : DnsReceiptSource {
        private val lock = Any()
        private var commandSnapshot: DnsWriteCommand? = null
        val sends = java.util.concurrent.atomic.AtomicInteger(0)
        val lastCommand: DnsWriteCommand? get() = synchronized(lock) { commandSnapshot }

        override suspend fun write(command: DnsWriteCommand, beforeSend: () -> Unit): ExecutionReceipt {
            synchronized(lock) { commandSnapshot = command }
            beforeSend()
            sends.incrementAndGet()
            when (command.actionKey) {
                DnsOperationLifecycle.ACTION_CREATE, DnsOperationLifecycle.ACTION_PATCH ->
                    session.save(command.scope.zoneId, command.recordId, command.draft)
                else -> session.delete(command.scope.zoneId, command.recordId.orEmpty())
            }
            return ExecutionReceipt.Completed()
        }
    }

    /** A test session that counts, signals and can gate the typed write it receives. */
    private class CountingSession(private val base: CloudSession) : CloudSession by base, InMemoryDnsSession {
        private val lock = Any()
        private var saves = 0
        private var deletes = 0
        val entered = java.util.concurrent.CountDownLatch(1)
        private var pendingGate: CompletableDeferred<Unit>? = null
        var gate: CompletableDeferred<Unit>?
            get() = synchronized(lock) { pendingGate }
            set(value) { synchronized(lock) { pendingGate = value } }

        val saveCount: Int get() = synchronized(lock) { saves }
        val deleteCount: Int get() = synchronized(lock) { deletes }

        override suspend fun save(zoneId: String, recordId: String?, draft: DnsDraft) {
            synchronized(lock) { saves++ }
            entered.countDown()
            gate?.await()
        }

        override suspend fun delete(zoneId: String, recordId: String) {
            synchronized(lock) { deletes++ }
            entered.countDown()
            gate?.await()
        }
    }

    private fun newSessionFactory(counter: java.util.concurrent.atomic.AtomicInteger, identities: MutableList<CloudSession>): SessionFactory =
        SessionFactory {
            val fresh = CountingSession(DemoSession(it))
            counter.incrementAndGet()
            identities += fresh
            fresh
        }

    @Test
    fun postSendSaveSelectionRoundTripKeepsTheFrozenUiAndTheWholeRow() = runTest {
        val store = MemoryStore()
        val authority = CredentialState(real1, "z", 7, "a".repeat(64))
        val session = CountingSession(DemoSession(real1))
        val receipts = CompletedReceipt(session)
        val fixture = authorityFixture(backgroundScope, authority, receipts)
        val controller = AppController(backgroundScope, SessionFactory { session }, store, listOf(real1, real2), fixture.lifecycle)
        controller.refresh()
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        session.gate = gate
        val deferred = async { controller.saveDns(domain(), null, draft()) }
        runCurrent()
        // The typed write really happened before the UI changes.
        assertTrue(session.entered.await(5, java.util.concurrent.TimeUnit.SECONDS), "the typed save must have happened")
        assertEquals(1, session.saveCount, "exactly one typed save")
        assertFalse(deferred.isCompleted, "the write must still be in flight")
        val preSend = fixture.tasks.tasks.values.single()
        assertEquals(TaskState.RUNNING, preSend.state, "the pre-send metadata row must be RUNNING")
        val commandBefore = requireNotNull(receipts.lastCommand)
        assertRunningCommand(preSend, commandBefore, DnsOperationLifecycle.ACTION_CREATE)
        controller.selectConnection(real2)
        runCurrent()
        controller.selectConnection(real1)
        runCurrent()
        val frozenUi = controller.state.value
        val frozenOperations = frozenUi.operations
        val sentinel = marker()
        store.putOperation(sentinel)
        gate.complete(Unit)
        runCurrent()
        val operation = deferred.await()
        assertEquals(frozenUi, controller.state.value)
        assertEquals(listOf(sentinel), store.operations())
        val expectedTask = expectedCompleted(preSend)
        assertOriginalResult(expectedTask, fixture.tasks.tasks.values.single(), operation)
        assertEquals(commandBefore, receipts.lastCommand)
        assertEquals(1, receipts.sends.get())
        assertEquals(1, session.saveCount)
        assertEquals(frozenOperations, controller.state.value.operations, "the frozen UI must not be republished")
        assertEquals(listOf("marker"), store.operations().map { it.id }, "no caller-side summary may be persisted")
        val stored = fixture.tasks.tasks.values.single()
        assertEquals(preSend.id, stored.id)
        assertEquals(preSend.scope, stored.scope)
        assertEquals(preSend.connectionId, stored.connectionId)
        assertEquals(TaskState.SUCCEEDED, stored.state)
        assertEquals(OperationTaskPersistence.summaryFor(stored), operation, "the returned summary must match the stored row")
        val command = receipts.lastCommand
        assertNotNull(command)
        assertEquals(stored.scope, command.scope, "the write must stay bound to the original scope")
    }

    @Test
    fun postSendDeleteSelectionRoundTripKeepsTheFrozenUiAndTheWholeRow() = runTest {
        val store = MemoryStore()
        val record = DnsRecord("rec-1", "A", "@", "192.0.2.1", 300, false)
        val authority = CredentialState(real1, "z", 7, "a".repeat(64))
        val session = CountingSession(DemoSession(real1))
        val receipts = CompletedReceipt(session)
        val fixture = authorityFixture(backgroundScope, authority, receipts)
        val controller = AppController(backgroundScope, SessionFactory { session }, store, listOf(real1, real2), fixture.lifecycle)
        controller.refresh()
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        session.gate = gate
        val deferred = async { controller.deleteDns(domain(), record) }
        runCurrent()
        assertTrue(session.entered.await(5, java.util.concurrent.TimeUnit.SECONDS), "the typed delete must have happened")
        assertEquals(1, session.deleteCount, "exactly one typed delete")
        assertFalse(deferred.isCompleted)
        val preSend = fixture.tasks.tasks.values.single()
        val commandBefore = requireNotNull(receipts.lastCommand)
        assertRunningCommand(preSend, commandBefore, DnsOperationLifecycle.ACTION_DELETE, record.id)
        controller.selectConnection(real2)
        runCurrent()
        controller.selectConnection(real1)
        runCurrent()
        val frozenUi = controller.state.value
        val frozenOperations = frozenUi.operations
        val sentinel = marker()
        store.putOperation(sentinel)
        gate.complete(Unit)
        runCurrent()
        val operation = deferred.await()
        assertEquals(frozenUi, controller.state.value)
        assertEquals(listOf(sentinel), store.operations())
        assertOriginalResult(expectedCompleted(preSend), fixture.tasks.tasks.values.single(), operation)
        assertEquals(commandBefore, receipts.lastCommand)
        assertEquals(1, receipts.sends.get())
        assertEquals(0, session.saveCount)
        assertEquals(1, session.deleteCount)
        assertEquals(frozenOperations, controller.state.value.operations)
        assertEquals(listOf("marker"), store.operations().map { it.id })
        val stored = fixture.tasks.tasks.values.single()
        assertEquals(OperationTaskPersistence.summaryFor(stored), operation)
        assertEquals(ZoneScope(AccountScope(real1.id, real1.accountId), "z"), stored.scope)
    }

    @Test
    fun legacyFreshFactoryAcquisitionIsRealAndUnchangedControlReportsUnknown() = runTest {
        val store = MemoryStore()
        val authority = CredentialState(real1, "z", 7, "a".repeat(64))
        val created = java.util.concurrent.atomic.AtomicInteger(0)
        val identities = mutableListOf<CloudSession>()
        val factory = newSessionFactory(created, identities)
        val acquired = java.util.concurrent.CountDownLatch(1)
        val release = CompletableDeferred<Unit>()
        val legacy = LegacyDnsReceiptSource {
            val fresh = factory.create(real1)
            acquired.countDown()
            release.await()
            fresh
        }
        val fixture = authorityFixture(backgroundScope, authority, legacy)
        val controller = AppController(backgroundScope, factory, store, listOf(real1, real2), fixture.lifecycle)
        controller.refresh()
        runCurrent()
        val initial = created.get()
        assertTrue(initial >= 1, "the controller refresh must have acquired a session")
        val deferred = async { controller.saveDns(domain(), null, draft()) }
        runCurrent()
        assertTrue(acquired.await(5, java.util.concurrent.TimeUnit.SECONDS), "the fresh factory acquisition must be entered")
        assertEquals(initial + 1, created.get(), "the legacy path must acquire its own fresh session")
        val fresh = identities.last() as CountingSession
        assertEquals(0, fresh.saveCount, "no typed write may happen before the acquisition completes")
        release.complete(Unit)
        runCurrent()
        val operation = deferred.await()
        assertEquals(1, fresh.saveCount, "the acquired session must receive the typed write")
        assertEquals(OperationStatus.UNKNOWN, operation.status, "the legacy Unit adapter reports UNKNOWN")
        val stored = fixture.tasks.tasks.values.single()
        assertEquals(OperationTaskPersistence.summaryFor(stored), operation)
        assertEquals(ZoneScope(AccountScope(real1.id, real1.accountId), "z"), stored.scope)
    }

    @Test
    fun legacyFreshAcquisitionWithARevokedAuthoritySendsNothing() = runTest {
        val store = MemoryStore()
        val authority = CredentialState(real1, "z", 7, "a".repeat(64))
        val created = java.util.concurrent.atomic.AtomicInteger(0)
        val identities = mutableListOf<CloudSession>()
        val factory = newSessionFactory(created, identities)
        val acquired = java.util.concurrent.CountDownLatch(1)
        val release = CompletableDeferred<Unit>()
        val legacy = LegacyDnsReceiptSource {
            val fresh = factory.create(real1)
            acquired.countDown()
            release.await()
            fresh
        }
        val fixture = authorityFixture(backgroundScope, authority, legacy)
        val controller = AppController(backgroundScope, factory, store, listOf(real1, real2), fixture.lifecycle)
        controller.refresh()
        runCurrent()
        val deferred = async { controller.saveDns(domain(), null, draft()) }
        runCurrent()
        try {
            assertTrue(acquired.await(5, java.util.concurrent.TimeUnit.SECONDS), "the fresh acquisition must be entered")
            assertFalse(deferred.isCompleted, "the write must still be in flight")
            // The authority is revoked while the fresh session is still being acquired.
            authority.revoke()
        } finally {
            release.complete(Unit)
        }
        val operation = deferred.await()
        val fresh = identities.last() as CountingSession
        assertEquals(0, fresh.saveCount, "a revoked authority must not reach the typed write")
        assertEquals(OperationStatus.UNKNOWN, operation.status, "the refusal stays conservative, never a fabricated FAILED")
        val stored = fixture.tasks.tasks.values.single()
        assertTrue(stored.state == TaskState.RUNNING || stored.state == TaskState.UNKNOWN)
        assertEquals(OperationTaskPersistence.summaryFor(stored), operation)
    }

    @Test
    fun optInSelectionRoundTripWithACompletedReceiptKeepsTheFrozenUi() = runTest {
        val store = MemoryStore()
        val authority = CredentialState(real1, "z", 7, "a".repeat(64))
        val session = CountingSession(DemoSession(real1))
        val receipts = CompletedReceipt(session)
        val fixture = authorityFixture(backgroundScope, authority, receipts)
        val controller = AppController(backgroundScope, SessionFactory { session }, store, listOf(real1, real2), fixture.lifecycle)
        controller.refresh()
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        session.gate = gate
        val deferred = async { controller.saveDns(domain(), null, draft()) }
        runCurrent()
        assertTrue(session.entered.await(5, java.util.concurrent.TimeUnit.SECONDS), "the typed save must have happened")
        assertEquals(1, session.saveCount)
        assertFalse(deferred.isCompleted, "the write must still be in flight")
        controller.selectConnection(real2)
        runCurrent()
        controller.selectConnection(real1)
        runCurrent()
        val frozen = controller.state.value.operations
        store.putOperation(marker())
        gate.complete(Unit)
        runCurrent()
        val operation = deferred.await()
        assertEquals(OperationStatus.SUCCESS, operation.status, "a completed receipt must report SUCCESS")
        assertEquals(1, receipts.sends.get())
        assertEquals(frozen, controller.state.value.operations, "the frozen UI must not be republished")
        assertEquals(listOf("marker"), store.operations().map { it.id }, "no caller-side summary may be persisted")
        val stored = fixture.tasks.tasks.values.single()
        assertEquals(TaskState.SUCCEEDED, stored.state)
        assertEquals(OperationTaskPersistence.summaryFor(stored), operation)
        assertEquals(ZoneScope(AccountScope(real1.id, real1.accountId), "z"), stored.scope)
    }

    @Test
    fun legacyFactoryAcquisitionUnchangedControlReturnsUnknown() = runTest {
        val store = MemoryStore()
        val authority = CredentialState(real1, "z", 7, "a".repeat(64))
        val session = CountingSession(DemoSession(real1))
        val acquisitions = java.util.concurrent.atomic.AtomicInteger(0)
        val acquired = java.util.concurrent.CountDownLatch(1)
        val release = CompletableDeferred<Unit>()
        // The legacy adapter acquires its session through the supplier and then guards and writes.
        val legacy = LegacyDnsReceiptSource {
            acquisitions.incrementAndGet()
            acquired.countDown()
            release.await()
            session
        }
        val fixture = authorityFixture(backgroundScope, authority, legacy)
        val controller = AppController(backgroundScope, SessionFactory { session }, store, listOf(real1, real2), fixture.lifecycle)
        controller.refresh()
        runCurrent()
        val deferred = async { controller.saveDns(domain(), null, draft()) }
        runCurrent()
        assertTrue(acquired.await(5, java.util.concurrent.TimeUnit.SECONDS), "the supplier acquisition must be entered")
        assertFalse(deferred.isCompleted, "the write must still be in flight")
        assertEquals(0, session.saveCount, "no typed write may happen before the acquisition completes")
        release.complete(Unit)
        runCurrent()
        val operation = deferred.await()
        assertEquals(1, acquisitions.get())
        assertEquals(1, session.saveCount, "the acquired session must receive the typed write")
        assertEquals(OperationStatus.UNKNOWN, operation.status, "the legacy Unit adapter reports UNKNOWN")
        val stored = fixture.tasks.tasks.values.single()
        assertEquals(TaskState.UNKNOWN, stored.state, "the settled legacy row is the literal UNKNOWN state")
        assertEquals(OperationTaskPersistence.summaryFor(stored), operation)
        assertEquals(ZoneScope(AccountScope(real1.id, real1.accountId), "z"), stored.scope)
    }

    @Test
    fun postSendSaveMembershipRoundTripKeepsTheFrozenUi() = runTest {
        val store = MemoryStore()
        val authority = CredentialState(real1, "z", 7, "a".repeat(64))
        val session = CountingSession(DemoSession(real1))
        val receipts = CompletedReceipt(session)
        val fixture = authorityFixture(backgroundScope, authority, receipts)
        val controller = AppController(backgroundScope, SessionFactory { session }, store, listOf(real1, real2), fixture.lifecycle)
        controller.refresh()
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        session.gate = gate
        val deferred = async { controller.saveDns(domain(), null, draft()) }
        runCurrent()
        assertTrue(session.entered.await(5, java.util.concurrent.TimeUnit.SECONDS), "the typed save must have happened")
        assertEquals(1, session.saveCount)
        assertFalse(deferred.isCompleted)
        val preSend = fixture.tasks.tasks.values.single()
        val commandBefore = requireNotNull(receipts.lastCommand)
        assertRunningCommand(preSend, commandBefore, DnsOperationLifecycle.ACTION_CREATE)
        // Membership changes while the write is parked, then returns to the original set.
        controller.reloadConnections(listOf(real2))
        runCurrent()
        controller.reloadConnections(listOf(real1, real2))
        runCurrent()
        val frozenUi = controller.state.value
        val frozen = frozenUi.operations
        val sentinel = marker()
        store.putOperation(sentinel)
        gate.complete(Unit)
        runCurrent()
        val operation = deferred.await()
        assertEquals(frozenUi, controller.state.value)
        assertEquals(listOf(sentinel), store.operations())
        assertOriginalResult(expectedCompleted(preSend), fixture.tasks.tasks.values.single(), operation)
        assertEquals(commandBefore, receipts.lastCommand)
        assertEquals(1, receipts.sends.get())
        assertEquals(0, session.deleteCount)
        assertEquals(1, session.saveCount)
        assertEquals(frozen, controller.state.value.operations, "a membership change must not be republished into")
        assertEquals(listOf("marker"), store.operations().map { it.id })
        val stored = fixture.tasks.tasks.values.single()
        assertEquals(TaskState.SUCCEEDED, stored.state)
        assertEquals(OperationTaskPersistence.summaryFor(stored), operation)
    }

    @Test
    fun postSendDeleteMembershipRoundTripKeepsTheFrozenUi() = runTest {
        val store = MemoryStore()
        val record = DnsRecord("rec-1", "A", "@", "192.0.2.1", 300, false)
        val authority = CredentialState(real1, "z", 7, "a".repeat(64))
        val session = CountingSession(DemoSession(real1))
        val receipts = CompletedReceipt(session)
        val fixture = authorityFixture(backgroundScope, authority, receipts)
        val controller = AppController(backgroundScope, SessionFactory { session }, store, listOf(real1, real2), fixture.lifecycle)
        controller.refresh()
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        session.gate = gate
        val deferred = async { controller.deleteDns(domain(), record) }
        runCurrent()
        assertTrue(session.entered.await(5, java.util.concurrent.TimeUnit.SECONDS), "the typed delete must have happened")
        assertEquals(1, session.deleteCount)
        assertFalse(deferred.isCompleted)
        val preSend = fixture.tasks.tasks.values.single()
        val commandBefore = requireNotNull(receipts.lastCommand)
        assertRunningCommand(preSend, commandBefore, DnsOperationLifecycle.ACTION_DELETE, record.id)
        controller.reloadConnections(listOf(real2))
        runCurrent()
        controller.reloadConnections(listOf(real1, real2))
        runCurrent()
        val frozenUi = controller.state.value
        val frozen = frozenUi.operations
        val sentinel = marker()
        store.putOperation(sentinel)
        gate.complete(Unit)
        runCurrent()
        val operation = deferred.await()
        assertEquals(frozenUi, controller.state.value)
        assertEquals(listOf(sentinel), store.operations())
        assertOriginalResult(expectedCompleted(preSend), fixture.tasks.tasks.values.single(), operation)
        assertEquals(commandBefore, receipts.lastCommand)
        assertEquals(1, receipts.sends.get())
        assertEquals(0, session.saveCount)
        assertEquals(1, session.deleteCount)
        assertEquals(frozen, controller.state.value.operations)
        assertEquals(listOf("marker"), store.operations().map { it.id })
        val stored = fixture.tasks.tasks.values.single()
        assertEquals(TaskState.SUCCEEDED, stored.state)
        assertEquals(OperationTaskPersistence.summaryFor(stored), operation)
        assertEquals(ZoneScope(AccountScope(real1.id, real1.accountId), "z"), stored.scope)
    }

    private enum class FactoryStage { OWNED_SCOPE, FIXTURE, REFRESH, INITIAL_ASSERTIONS, CALLER, PARKED, RELEASED, AWAITED, FINAL_ASSERTIONS }

    @Test
    fun factoryFailuresFromFixtureThroughFinalAssertionsCompleteEveryOwnedJob() = runTest {
        for (failedStage in FactoryStage.entries) {
            val owner = ManagedResources()
            val primary = AssertionError()
            var owned = emptyList<Job>()
            var appJob: Job? = null
            val caught = runCatching {
                withManagedResources(owner) {
                    owner.drainWith { testScheduler.runCurrent() }
                    val app = owner.scope(coroutineContext)
                    appJob = app.coroutineContext[Job]
                    fun checkpoint(stage: FactoryStage) {
                        if (stage == failedStage) {
                            owned = owner.jobsSnapshot()
                            throw primary
                        }
                    }
                    checkpoint(FactoryStage.OWNED_SCOPE)
                    val cell = runLegacyFactoryAwaitCell(AuthorityMutation.NONE, false, app, testScheduler, ::checkpoint)
                    assertEquals(cell.preSend.copy(state = TaskState.UNKNOWN), cell.fixture.tasks.tasks.values.single())
                    assertEquals(1, cell.fresh.saveCount)
                    checkpoint(FactoryStage.FINAL_ASSERTIONS)
                }
            }.exceptionOrNull()
            assertTrue(caught === primary, "the original phase failure must survive cleanup")
            assertTrue(requireNotNull(appJob).isCompleted, "the app owner must complete even before a caller exists")
            assertTrue(owned.isNotEmpty())
            assertTrue(owned.all { it.isCompleted }, "all gates and callers created before the failure must complete")
            assertEquals(0, owner.registeredCount, "the registry is cleared after completion checks")
        }
    }

    @Test
    fun factoryFailureKeepsCleanupFailuresAndStillCompletesTheRealAcquisition() = runTest {
        val owner = ManagedResources()
        val primary = AssertionError()
        val cleanup = IllegalStateException()
        var owned = emptyList<Job>()
        var laterDrainRan = false
        val caught = runCatching {
            withManagedResources(owner) {
                owner.drainWith { throw cleanup }
                owner.drainWith { testScheduler.runCurrent(); laterDrainRan = true }
                val app = owner.scope(coroutineContext)
                runLegacyFactoryAwaitCell(AuthorityMutation.NONE, false, app, testScheduler) { stage ->
                    if (stage == FactoryStage.PARKED) {
                        owned = owner.jobsSnapshot()
                        throw primary
                    }
                }
            }
        }.exceptionOrNull()
        assertTrue(caught === primary)
        assertTrue(primary.suppressedExceptions.any { it === cleanup }, "cleanup failure must be attached without replacing the assertion")
        assertTrue(laterDrainRan)
        assertTrue(owned.all { it.isCompleted })
        assertEquals(0, owner.registeredCount)
    }

    @Test
    fun managedCleanupDrainsCancellationBeforeJoiningTheOwnedAppJob() {
        val scheduler = TestCoroutineScheduler()
        var emergencyJob: Job? = null
        try {
            val appJob = kotlinx.coroutines.SupervisorJob().also { emergencyJob = it }
            val app = kotlinx.coroutines.CoroutineScope(StandardTestDispatcher(scheduler) + appJob)
            val resources = ManagedResources()
            resources.job(appJob)
            resources.drainWith { scheduler.runCurrent() }
            val entered = CompletableDeferred<Unit>()
            val caller = app.launch { entered.complete(Unit); kotlinx.coroutines.awaitCancellation() }
            resources.job(caller)
            scheduler.runCurrent()
            assertTrue(entered.isCompleted)
            val failure = runCatching { resources.teardown() }.exceptionOrNull()
            assertTrue(failure == null, "cancelled work must be drained before the real join")
            assertTrue(appJob.isCompleted)
            assertTrue(caller.isCompleted)
        } finally {
            emergencyJob?.cancel()
            scheduler.runCurrent()
        }
    }

    @Test
    fun managedCleanupReportsDrainFailureAndStillRunsEveryDrain() {
        val resources = ManagedResources()
        val failure = IllegalStateException()
        var laterDrainRan = false
        resources.drainWith { throw failure }
        resources.drainWith { laterDrainRan = true }
        val caught = runCatching { resources.teardown() }.exceptionOrNull()
        assertTrue(caught === failure, "the cleanup failure must remain available in memory")
        assertTrue(laterDrainRan, "a failed drain must not skip the remaining resources")
    }

    private var activeResources: ManagedResources? = null
    private val resources: ManagedResources get() = checkNotNull(activeResources)

    /** Keep existing test bodies intact while giving app work and UI callers owned jobs. */
    private fun runTest(body: suspend ManagedTestScope.() -> Unit) = kotlinx.coroutines.test.runTest {
        val owner = ManagedResources()
        withManagedResources(owner) {
            owner.drainWith { testScheduler.runCurrent() }
            ManagedTestScope(this, owner).body()
        }
    }

    private suspend fun <T> withManagedResources(owner: ManagedResources, body: suspend () -> T): T {
        val previous = activeResources
        var primary: Throwable? = null
        activeResources = owner
        try {
            return body()
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            try {
                owner.teardown()
            } catch (cleanup: Throwable) {
                val first = primary
                if (first == null) throw cleanup
                if (first !== cleanup) first.addSuppressed(cleanup)
            } finally {
                activeResources = previous
            }
        }
    }

    private class ManagedTestScope(test: kotlinx.coroutines.test.TestScope, private val owner: ManagedResources) : CoroutineScope {
        // The test body runs on runTest's job, never inside either of these owned jobs.
        // Use the foreground test context: no inherited BackgroundWork marker.
        private val callers = owner.scope(test.coroutineContext)
        override val coroutineContext = callers.coroutineContext
        val appScope = owner.scope(test.coroutineContext)
        val appJob: Job = requireNotNull(appScope.coroutineContext[Job])
        // Compatibility name for the preserved bodies; this is our owned appScope.
        val backgroundScope: CoroutineScope get() = appScope
        val testScheduler = test.testScheduler
        fun runCurrent() = testScheduler.runCurrent()
        fun advanceUntilIdle() = testScheduler.advanceUntilIdle()

        fun launch(
            context: kotlin.coroutines.CoroutineContext = kotlin.coroutines.EmptyCoroutineContext,
            start: CoroutineStart = CoroutineStart.DEFAULT,
            block: suspend CoroutineScope.() -> Unit,
        ): Job = owner.job(callers.launch(context, start, block))

        fun <T> async(
            context: kotlin.coroutines.CoroutineContext = kotlin.coroutines.EmptyCoroutineContext,
            start: CoroutineStart = CoroutineStart.DEFAULT,
            block: suspend CoroutineScope.() -> T,
        ): Deferred<T> = owner.job(callers.async(context, start, block))
    }

    /** Register deferred gates at creation, including the unchanged legacy test bodies. */
    private inline fun <reified T> CompletableDeferred(): CompletableDeferred<T> {
        val gate = kotlinx.coroutines.CompletableDeferred<T>()
        activeResources?.job(gate)
        if (T::class == Unit::class) {
            activeResources?.releaseWith {
                @Suppress("UNCHECKED_CAST")
                gate.complete(Unit as T)
            }
        }
        return gate
    }

    /** Callbacks run outside the monitor; every failure survives in memory. */
    private class ManagedResources(private val joinTimeoutMs: Long = 10_000) {
        private val lock = Any()
        private val releases = mutableListOf<() -> Unit>()
        private val jobs = mutableListOf<Job>()
        private val drains = mutableListOf<() -> Unit>()
        fun jobsSnapshot(): List<Job> = synchronized(lock) { jobs.toList() }
        val registeredCount: Int get() = synchronized(lock) { releases.size + jobs.size + drains.size }

        fun gate(gate: CompletableDeferred<Unit>) { job(gate); releaseWith { gate.complete(Unit) } }
        fun <T : Job> job(job: T): T = job.also { synchronized(lock) { jobs += it } }
        fun releaseWith(action: () -> Unit) { synchronized(lock) { releases += action } }
        fun drainWith(action: () -> Unit) { synchronized(lock) { drains += action } }
        fun scope(context: kotlin.coroutines.CoroutineContext): CoroutineScope {
            val appJob = job(SupervisorJob(context[Job]))
            return CoroutineScope(context + appJob)
        }

        fun teardown() {
            val release = synchronized(lock) { releases.toList() }
            val owned = synchronized(lock) { jobs.toList() }
            val drain = synchronized(lock) { drains.toList() }
            var failure: Throwable? = null
            fun attempt(action: () -> Unit) {
                try { action() } catch (next: Throwable) {
                    val first = failure
                    if (first == null) failure = next
                    else if (first !== next) first.addSuppressed(next)
                }
            }
            try {
                // No suspension before all cancellation continuations have been drained
                // on the test thread. A blocking join here would starve TestScheduler.
                release.forEach { attempt(it) }
                owned.forEach { job -> attempt { job.cancel() } }
                drain.forEach { attempt(it) }
                attempt {
                    // This independent bridge has a real clock and cannot inherit test
                    // cancellation or join the job executing the test body itself.
                    val finished = runBlocking(NonCancellable + Dispatchers.Default) {
                        withTimeoutOrNull(joinTimeoutMs) { owned.forEach { it.join() }; true }
                    }
                    assertTrue(finished == true, "all owned jobs must join within the real bound")
                }
                owned.forEach { job -> attempt { assertTrue(job.isCompleted, "each owned job must be completed") } }
            } finally {
                synchronized(lock) { releases.clear(); jobs.clear(); drains.clear() }
            }
            failure?.let { throw it }
        }
    }

    /** A real SessionFactory whose fresh create awaits its gate *inside* create. */
    private class ManagedFactory : SessionFactory {
        private val lock = Any()
        private var creates = 0
        private val identities = mutableListOf<CloudSession>()
        private val parameters = mutableListOf<Connection>()
        private var freshGate: CompletableDeferred<Unit>? = null
        val freshEntered = java.util.concurrent.CountDownLatch(1)

        val createCount: Int get() = synchronized(lock) { creates }
        val lastIdentity: CloudSession get() = synchronized(lock) { identities.last() }
        val firstIdentity: CloudSession get() = synchronized(lock) { identities.first() }
        val lastParameter: Connection get() = synchronized(lock) { parameters.last() }

        fun gateTheFreshAcquisition(gate: CompletableDeferred<Unit>) { synchronized(lock) { freshGate = gate } }

        override suspend fun create(connection: Connection): CloudSession {
            val session = CountingSession(DemoSession(connection))
            val gate: CompletableDeferred<Unit>?
            val count: Int
            synchronized(lock) {
                creates++
                count = creates
                identities += session
                parameters += connection
                gate = freshGate
            }
            if (count >= 2 && gate != null) {
                freshEntered.countDown()
                // The gate is awaited inside create, so create has not returned yet.
                gate.await()
            }
            return session
        }
    }

    private enum class AuthorityMutation { NONE, REVISION, FINGERPRINT, REVOKE, UI_EPOCH_ONLY }

    /** Independent metadata and summary expectations for the original confirmed command. */
    private fun assertRunningCommand(task: OperationTask, command: DnsWriteCommand, action: String, recordId: String? = null) {
        assertTrue(task.id.isNotBlank())
        assertEquals(TaskState.RUNNING, task.state)
        assertEquals(real1.id, task.connectionId)
        assertEquals(zoneFor(real1), task.scope)
        assertEquals(action, task.actionKey)
        assertEquals(action, command.actionKey)
        assertEquals(zoneFor(real1), command.scope)
        assertEquals(recordId, command.recordId)
        val ref = recordId?.let { ResourceRef(zoneFor(real1), "dns_record", it) }
        assertEquals(ref, task.resourceRef)
        assertEquals(ref, command.resourceRef)
        assertEquals("a".repeat(64), task.requestFingerprint)
        assertEquals("a".repeat(64), command.requestFingerprint)
        assertEquals("a".repeat(64), task.desiredHash)
        assertEquals("a".repeat(64), command.desiredHash)
        assertEquals(7, command.credentialRevision)
        assertEquals("结果待核对，请刷新后检查", task.safeDetail)
        assertEquals(1_000L, task.createdAtMs)
        assertEquals(1_000L, task.updatedAtMs)
        assertNull(task.providerRequestId)
        assertNull(task.pollPath)
    }

    private fun expectedCompleted(preSend: OperationTask) = preSend.copy(
        state = TaskState.SUCCEEDED,
        safeDetail = "已确认完成",
        updatedAtMs = 1_000,
        providerRequestId = null,
        pollPath = null,
    )

    private fun assertOriginalResult(expected: OperationTask, stored: OperationTask, operation: Operation) {
        assertEquals(expected, stored, "the complete original task must survive settlement")
        assertEquals(expected.id, operation.id)
        assertEquals(real1.id, stored.connectionId)
        assertEquals(zoneFor(real1), stored.scope)
        assertEquals("a".repeat(64), stored.requestFingerprint)
        assertEquals("a".repeat(64), stored.desiredHash)
        assertEquals(1_000L, stored.createdAtMs)
        assertEquals(1_000L, stored.updatedAtMs)
        assertNull(stored.providerRequestId)
        assertNull(stored.pollPath)
        val succeeded = expected.state == TaskState.SUCCEEDED
        val summary = Operation(expected.id, real1.id, "Cloudflare 操作",
            if (succeeded) OperationStatus.SUCCESS else OperationStatus.UNKNOWN,
            if (succeeded) "已确认完成" else "结果待核对，请刷新后检查")
        assertEquals(summary, operation, "the caller must receive the literal canonical summary")
        assertEquals(OperationTaskPersistence.summaryFor(expected), operation)
    }

    private class LegacyAwaitCell(
        val controller: AppController,
        val fixture: AuthorityFixture,
        val store: MemoryStore,
        val factory: ManagedFactory,
        val authority: CredentialState,
        val actualInitial: CloudSession,
        val fresh: CountingSession,
        val operation: Operation,
        val preSend: OperationTask,
        val command: DnsWriteCommand,
        val frozenUi: AppState,
        val marker: Operation,
    )

    private suspend fun runLegacyFactoryAwaitCell(
        mutation: AuthorityMutation,
        uiRoundTrip: Boolean,
        scope: kotlinx.coroutines.CoroutineScope,
        scheduler: kotlinx.coroutines.test.TestCoroutineScheduler,
        checkpoint: (FactoryStage) -> Unit = {},
    ): LegacyAwaitCell {
        val store = MemoryStore()
        // Seed once before controller creation: the unchanged-authority control may
        // legitimately refresh the current UI, but must not replace this full record.
        val sentinel = marker()
        store.putOperation(sentinel)
        val authority = CredentialState(real1, "z", 7, "a".repeat(64))
        val factory = ManagedFactory()
        val adapter = LegacyDnsReceiptSource { factory.create(real1) }
        val commandLock = Any()
        var commandSnapshot: DnsWriteCommand? = null
        val legacy = DnsReceiptSource { command, beforeSend ->
            synchronized(commandLock) { commandSnapshot = command }
            adapter.write(command, beforeSend)
        }
        val fixture = authorityFixture(scope, authority, legacy)
        val controller = AppController(scope, factory, store, listOf(real1, real2), fixture.lifecycle)
        checkpoint(FactoryStage.FIXTURE)
        controller.refresh()
        checkpoint(FactoryStage.REFRESH)
        scheduler.runCurrent()
        // The session the controller really acquired during refresh.
        val actualInitial = factory.firstIdentity
        assertEquals(1, factory.createCount, "the refresh must acquire exactly one session")
        assertEquals(real1, factory.lastParameter, "the factory must be asked for the trusted connection")
        checkpoint(FactoryStage.INITIAL_ASSERTIONS)
        val gate = CompletableDeferred<Unit>()
        resources.gate(gate)
        factory.gateTheFreshAcquisition(gate)
        val caller = kotlinx.coroutines.CoroutineScope(scope.coroutineContext).async { controller.saveDns(domain(), null, draft()) }
        resources.job(caller)
        checkpoint(FactoryStage.CALLER)
        scheduler.runCurrent()
        assertTrue(factory.freshEntered.await(5, java.util.concurrent.TimeUnit.SECONDS), "the fresh create must be entered")
        assertEquals(2, factory.createCount, "the fresh acquisition must be the second create")
        assertFalse(caller.isCompleted, "the write must still be in flight")
        val freshNow = factory.lastIdentity as CountingSession
        assertNotSame(actualInitial, freshNow, "the fresh acquisition must be a different session identity")
        assertEquals(0, freshNow.saveCount, "no typed write may happen while create is still parked")
        assertEquals(0, freshNow.deleteCount, "no typed delete may happen while create is still parked")
        assertEquals(real1, factory.lastParameter, "the fresh acquisition must use the trusted connection")
        // The metadata row that exists before any settlement decision.
        val captured = fixture.tasks.tasks.values.single()
        val command = synchronized(commandLock) { requireNotNull(commandSnapshot) }
        assertEquals(TaskState.RUNNING, captured.state, "the captured row must be the pre-send RUNNING row")
        assertEquals(zoneFor(real1), captured.scope, "the captured row must keep the original scope")
        assertRunningCommand(captured, command, DnsOperationLifecycle.ACTION_CREATE)
        checkpoint(FactoryStage.PARKED)
        when (mutation) {
            AuthorityMutation.REVISION -> authority.bumpRevision()
            AuthorityMutation.FINGERPRINT -> authority.changeFingerprint()
            AuthorityMutation.REVOKE -> authority.revoke()
            AuthorityMutation.NONE, AuthorityMutation.UI_EPOCH_ONLY -> Unit
        }
        if (uiRoundTrip) {
            // A pure UI epoch change: navigation only, so the original authority stays live.
            controller.navigate(Page.RESOURCES)
            scheduler.runCurrent()
            controller.navigate(Page.DOMAINS)
            scheduler.runCurrent()
        }
        val frozenUi = controller.state.value
        gate.complete(Unit)
        checkpoint(FactoryStage.RELEASED)
        scheduler.runCurrent()
        val operation = caller.await()
        checkpoint(FactoryStage.AWAITED)
        val fresh = factory.lastIdentity as CountingSession
        return LegacyAwaitCell(controller, fixture, store, factory, authority, actualInitial, fresh, operation, captured, command, frozenUi, sentinel)
    }

    private fun assertFactoryCell(cell: LegacyAwaitCell, expected: OperationTask, saves: Int) {
        assertRunningCommand(cell.preSend, cell.command, DnsOperationLifecycle.ACTION_CREATE)
        assertOriginalResult(expected, cell.fixture.tasks.tasks.values.single(), cell.operation)
        assertEquals(cell.frozenUi, cell.controller.state.value)
        assertEquals(listOf(cell.marker), cell.store.operations())
        assertEquals(real1, cell.factory.lastParameter)
        assertEquals(2, cell.factory.createCount)
        assertNotSame(cell.actualInitial, cell.fresh)
        assertEquals(saves, cell.fresh.saveCount)
        assertEquals(0, cell.fresh.deleteCount)
        assertEquals(zoneFor(real1), cell.command.scope)
    }

    @Test
    fun legacyFactoryAwaitUnchangedControlReportsUnknownWithTheWholeRow() = runTest {
        val cell = runLegacyFactoryAwaitCell(AuthorityMutation.NONE, uiRoundTrip = false, backgroundScope, testScheduler)
        assertFactoryCell(cell, cell.preSend.copy(state = TaskState.UNKNOWN), saves = 1)
        assertNotSame(cell.actualInitial, cell.fresh, "the fresh acquisition must be a different session identity")
        assertEquals(2, cell.factory.createCount, "one initial and one fresh acquisition")
        assertEquals(1, cell.fresh.saveCount, "the fresh session must receive the typed write")
        assertEquals(OperationStatus.UNKNOWN, cell.operation.status, "the legacy Unit adapter reports UNKNOWN")
        val stored = cell.fixture.tasks.tasks.values.single()
        assertEquals(TaskState.UNKNOWN, stored.state, "the settled legacy row is the literal UNKNOWN state")
        assertEquals(cell.preSend.copy(state = TaskState.UNKNOWN), stored, "only the state may change on settlement")
        assertEquals(OperationTaskPersistence.summaryFor(stored), cell.operation)
        assertEquals(ZoneScope(AccountScope(real1.id, real1.accountId), "z"), stored.scope)
        assertEquals(listOf("marker"), cell.store.operations().map { it.id }, "no caller-side summary may be persisted")
    }

    @Test
    fun legacyFactoryAwaitWithARevisionChangeSendsNothing() = runTest {
        val cell = runLegacyFactoryAwaitCell(AuthorityMutation.REVISION, uiRoundTrip = false, backgroundScope, testScheduler)
        assertFactoryCell(cell, cell.preSend, saves = 0)
        assertNotSame(cell.actualInitial, cell.fresh)
        assertEquals(0, cell.fresh.saveCount, "a revoked revision must not reach the typed write")
        assertEquals(0, cell.fresh.deleteCount)
        assertEquals(OperationStatus.UNKNOWN, cell.operation.status, "the refusal stays conservative")
        val stored = cell.fixture.tasks.tasks.values.single()
        assertEquals(cell.preSend, stored, "a refused send must leave the pre-send row unchanged")
        assertEquals(OperationTaskPersistence.summaryFor(stored), cell.operation)
        assertEquals(ZoneScope(AccountScope(real1.id, real1.accountId), "z"), stored.scope)
    }

    @Test
    fun legacyFactoryAwaitWithAFingerprintChangeSendsNothing() = runTest {
        val cell = runLegacyFactoryAwaitCell(AuthorityMutation.FINGERPRINT, uiRoundTrip = false, backgroundScope, testScheduler)
        assertFactoryCell(cell, cell.preSend, saves = 0)
        assertEquals(0, cell.fresh.saveCount, "a changed input fingerprint must not reach the typed write")
        assertEquals(OperationStatus.UNKNOWN, cell.operation.status)
        val stored = cell.fixture.tasks.tasks.values.single()
        assertEquals(cell.preSend, stored, "a refused send must leave the pre-send row unchanged")
        assertEquals(OperationTaskPersistence.summaryFor(stored), cell.operation)
    }

    @Test
    fun legacyFactoryAwaitWithARevokedAuthoritySendsNothing() = runTest {
        val cell = runLegacyFactoryAwaitCell(AuthorityMutation.REVOKE, uiRoundTrip = false, backgroundScope, testScheduler)
        assertFactoryCell(cell, cell.preSend, saves = 0)
        assertEquals(0, cell.fresh.saveCount, "a revoked authority must not reach the typed write")
        assertEquals(OperationStatus.UNKNOWN, cell.operation.status)
        val stored = cell.fixture.tasks.tasks.values.single()
        assertEquals(cell.preSend, stored, "a revoked authority must leave the pre-send row unchanged")
        assertEquals(OperationTaskPersistence.summaryFor(stored), cell.operation)
    }

    @Test
    fun legacyFactoryAwaitWithOnlyAuiEpochChangeStillWritesOnce() = runTest {
        val cell = runLegacyFactoryAwaitCell(AuthorityMutation.UI_EPOCH_ONLY, uiRoundTrip = true, backgroundScope, testScheduler)
        assertFactoryCell(cell, cell.preSend.copy(state = TaskState.UNKNOWN), saves = 1)
        assertEquals(1, cell.fresh.saveCount, "a UI-only change must not revoke the authority")
        assertEquals(OperationStatus.UNKNOWN, cell.operation.status)
        val stored = cell.fixture.tasks.tasks.values.single()
        assertEquals(cell.preSend.copy(state = TaskState.UNKNOWN), stored, "only the state may change on settlement")
        assertEquals(OperationTaskPersistence.summaryFor(stored), cell.operation)
        assertEquals(listOf("marker"), cell.store.operations().map { it.id })
    }
}
