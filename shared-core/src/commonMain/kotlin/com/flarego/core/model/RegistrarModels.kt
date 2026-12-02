package com.flarego.core.model

/**
 * Non-authoritative Registrar search suggestion. Search results are cached by the provider and
 * must never be presented as proof of availability or as a confirmed price.
 */
data class RegistrarCandidate(
    val name: String,
    val registrable: Boolean?,
    val tier: String? = null,
    val currency: String? = null,
    val registrationCost: String? = null,
    val renewalCost: String? = null,
    val reason: String? = null,
)

/** Only Check (never Search) can issue a confirmable, account-bound quote. */
data class RegistrarQuote(val account: AccountScope, val name: String, val currency: String,
    val firstYear: String, val renewal: String, val issuedElapsedMs: Long, val id: Long)

enum class RegistrarStage { UNKNOWN, PENDING, ACTION_REQUIRED, BLOCKED, SUCCEEDED, FAILED }
data class RegistrarReceipt(val stage: RegistrarStage, val actionHint: String? = null)
data class RegistrarDomain(val name: String, val expiresAt: String?, val autoRenew: Boolean?, val status: String)

/** Search, one selected purchase and the independent account-owned Registrar directory. */
data class RegistrarSearch(
    val scope: AccountScope? = null,
    val keyword: String = "",
    val searching: Boolean = false,
    val results: List<RegistrarCandidate> = emptyList(),
    val observedAtMs: Long? = null,
    val error: String? = null,
    val notice: String? = null,
    val unsupported: Boolean = false,
    val selectedName: String? = null,
    val busy: Boolean = false,
    val quote: RegistrarQuote? = null,
    val orders: Map<String, RegistrarStage> = emptyMap(),
    val orderActionHints: Map<String, String> = emptyMap(),
    val owned: List<RegistrarDomain> = emptyList(),
    val loadingOwned: Boolean = false,
    val ownedError: String? = null,
    val ownedErrorCode: CloudFailureCode? = null,
    val renewalNotice: String? = null,
    val renewalNoticeDomain: String? = null,
    val consoleUrl: String? = null,
)

sealed interface RegistrarIntent {
    data class Query(val keyword: String) : RegistrarIntent
    data class Select(val name: String) : RegistrarIntent
    data class Confirm(val quote: RegistrarQuote) : RegistrarIntent
    data class Status(val name: String) : RegistrarIntent
    data object Dismiss : RegistrarIntent
    data object LoadOwned : RegistrarIntent
    data class RefreshExpiry(val name: String) : RegistrarIntent
    data class DemoRenew(val name: String) : RegistrarIntent
    data class OpenDns(val name: String) : RegistrarIntent
    data object Retry : RegistrarIntent
    data object Clear : RegistrarIntent
}
