package com.flarego.core.ports

import com.flarego.core.model.*

private val registrarTimeOrigin = kotlin.time.TimeSource.Monotonic.markNow()
internal fun registrarElapsedMs(): Long = registrarTimeOrigin.elapsedNow().inWholeMilliseconds

/** Called once, immediately before dispatch. The journal revalidates the permission lease inside its gate. */
typealias RegistrarDispatch = (validatePermission: () -> Unit) -> Unit

interface RegistrarSession {
    suspend fun search(account: AccountScope, keyword: String, limit: Int = 8): List<RegistrarCandidate>
    suspend fun check(account: AccountScope, name: String): RegistrarCandidate
    suspend fun requirePurchasePermission(account: AccountScope, name: String)
    suspend fun register(account: AccountScope, name: String, beforeSend: RegistrarDispatch): RegistrarReceipt
    suspend fun status(account: AccountScope, name: String): RegistrarReceipt
    suspend fun list(account: AccountScope): List<RegistrarDomain>
    suspend fun get(account: AccountScope, name: String): RegistrarDomain
    suspend fun zone(account: AccountScope, name: String): ZoneDetails?
    fun simulateRenew(account: AccountScope, name: String) { throw invalidInputFailure() }
}

/** Atomic device-local barrier. Reserve must reach durable storage before any real POST. */
interface RegistrarJournal {
    fun orders(account: AccountScope): Map<String, RegistrarStage>
    fun reserve(account: AccountScope, name: String): Boolean
    /** Volatile demo journals have no blocking disk commit. Durable implementations must
     * also undo their own reservation if validation fails after the commit but before send. */
    fun reserveToSend(account: AccountScope, name: String, validate: () -> Unit): Boolean {
        validate()
        return reserve(account, name)
    }
    fun record(account: AccountScope, name: String, stage: RegistrarStage)
}
