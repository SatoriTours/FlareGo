package com.flarego.core.demo

import com.flarego.core.model.*
import com.flarego.core.ports.*
import com.flarego.core.cloudflare.registrar.validRegistrarName

/** No transport, credential or external URL. Reuses this account's normal demo DNS records. */
class DemoRegistrar(
    private val connection: Connection,
    private val dns: DemoDnsManagement,
    private val journal: RegistrarJournal,
) : RegistrarSession {
    init { require(connection.demo) }
    private val renewed = mutableSetOf<String>()
    private fun owner(account: AccountScope) = ScopeGuard.requireOwned(account, connection)
    private fun initial(name: String) = connection.accountId != "sandbox" && name == "example.com"
    private fun owns(account: AccountScope, name: String) = initial(name) || journal.orders(account)[name] == RegistrarStage.SUCCEEDED
    private fun candidate(account: AccountScope, name: String): RegistrarCandidate {
        val price = when (name.substringAfterLast('.')) { "net" -> "10.11"; "org" -> "9.48"; else -> "8.57" }
        return RegistrarCandidate(name, !owns(account, name), "standard", "USD", price, price)
    }
    override suspend fun search(account: AccountScope, keyword: String, limit: Int): List<RegistrarCandidate> {
        owner(account)
        return (if ('.' in keyword) listOf(keyword) else listOf("$keyword.net", "$keyword.org"))
            .filter(::validRegistrarName).take(limit).map { candidate(account, it) }
    }
    override suspend fun check(account: AccountScope, name: String): RegistrarCandidate {
        owner(account); require(validRegistrarName(name)); return candidate(account, name)
    }
    override suspend fun requirePurchasePermission(account: AccountScope, name: String) = owner(account)
    override suspend fun register(account: AccountScope, name: String, beforeSend: RegistrarDispatch): RegistrarReceipt {
        owner(account); require(!owns(account, name)); beforeSend {}; return RegistrarReceipt(RegistrarStage.PENDING)
    }
    override suspend fun status(account: AccountScope, name: String): RegistrarReceipt {
        owner(account)
        val prior = journal.orders(account)[name] ?: throw invalidInputFailure()
        if (prior !in setOf(RegistrarStage.PENDING, RegistrarStage.SUCCEEDED)) return RegistrarReceipt(prior)
        dns.ensureRegisteredZone(account, name)
        return RegistrarReceipt(RegistrarStage.SUCCEEDED)
    }
    override suspend fun list(account: AccountScope): List<RegistrarDomain> {
        owner(account)
        val names = listOfNotNull("example.com".takeIf(::initial)) +
            journal.orders(account).filterValues { it == RegistrarStage.SUCCEEDED }.keys
        return names.distinct().map { get(account, it) }
    }
    override suspend fun get(account: AccountScope, name: String): RegistrarDomain {
        owner(account); require(owns(account, name)); dns.ensureRegisteredZone(account, name)
        return RegistrarDomain(name, if (name in renewed) "2028-06-15T00:00:00Z" else "2027-06-15T00:00:00Z", false, "active")
    }
    override fun simulateRenew(account: AccountScope, name: String) { owner(account); require(owns(account, name)); renewed += name }
    override suspend fun zone(account: AccountScope, name: String): ZoneDetails? {
        owner(account); return if (owns(account, name)) dns.ensureRegisteredZone(account, name) else null
    }
}
