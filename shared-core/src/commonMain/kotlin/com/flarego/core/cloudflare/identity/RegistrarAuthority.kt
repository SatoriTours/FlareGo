package com.flarego.core.cloudflare.identity

import com.flarego.core.cloudflare.HttpRequest
import com.flarego.core.cloudflare.encodePath
import com.flarego.core.cloudflare.protocol.CloudflareGateway
import com.flarego.core.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet

/** UTC is used only for credential validity. Each observed remaining lifetime can shorten,
 * never extend, the 30-second elapsed-time budget that started before self-inspection. */
internal class RegistrarWriterLease(
    private val startedElapsed: Long, startedUtc: Long, private val notBefore: Long?, private val expires: Long?,
    private val elapsedMs: () -> Long, private val utcMs: () -> Long,
) {
    private val maxAge = MutableStateFlow(30_000L)
    init { observe(startedElapsed, startedUtc) }
    fun requireCurrent() = observe(elapsedMs(), utcMs())
    private fun invalid(): Nothing {
        maxAge.value = 0
        throw CloudFailure(CloudFailureCode.PERMISSION_REQUIRED, "购买权限凭据已失效，未发送注册请求")
    }
    private fun observe(elapsed: Long, utc: Long) {
        if (startedElapsed < 0 || elapsed < startedElapsed || utc < 0 ||
            notBefore != null && utc < notBefore || expires != null && utc >= expires) invalid()
        val age = elapsed - startedElapsed
        if (age >= maxAge.value) invalid()
        val remaining = expires?.let { minOf(30_000L, it - utc) } ?: 30_000L
        val budget = maxAge.updateAndGet { minOf(it, age + remaining) }
        val latest = elapsedMs()
        if (latest < elapsed || latest - startedElapsed >= budget) invalid()
    }
}

/** Read-only discovery is not evidence of authority to spend money. Never accept sandbox groups. */
internal suspend fun requireRegistrarWriter(gateway: CloudflareGateway, account: AccountScope,
    elapsedMs: () -> Long, utcMs: () -> Long): RegistrarWriterLease {
    fun denied(): Nothing = throw CloudFailure(CloudFailureCode.PERMISSION_REQUIRED,
        "无法确认当前账号的 Registrar Domains 管理权限；未提交购买。请检查 Token 权限或前往官方控制台。")
    try {
        val started = elapsedMs()
        val initialUtc = utcMs()
        val principals = listOf("user-api-tokens" to "/user/tokens",
            "account-api-tokens" to "/accounts/${encodePath(account.accountId)}/tokens").mapNotNull { (key, path) ->
            val probe = gateway.send("$key-verify-token", HttpRequest("GET", "$path/verify"))
            if (probe.status in setOf(401, 403, 404)) return@mapNotNull null
            if (probe.status != 200) denied()
            val id = TokenPolicyEvaluation.verify(TokenPolicyEvaluation.envelope(probe.body)["result"] as? JsonObject ?: denied())
            val lease = RegistrarWriterLease(started, initialUtc, id.notBefore, id.expires, elapsedMs, utcMs)
            lease.requireCurrent()
            Triple(key, path, id to lease)
        }
        val (key, path, principal) = principals.singleOrNull() ?: denied()
        val (identity, lease) = principal
        lease.requireCurrent()
        suspend fun read(action: String, url: String): JsonObject {
            val response = gateway.send(action, HttpRequest("GET", url))
            if (response.status != 200) denied()
            return TokenPolicyEvaluation.envelope(response.body)
        }
        val token = TokenPolicyEvaluation.token(read("$key-token-details", "$path/${encodePath(identity.id)}")["result"] as? JsonObject
            ?: denied(), identity, ::registrarResources)
        lease.requireCurrent()
        val catalogKey = if (key == "user-api-tokens") "permission-groups-list-permission-groups" else "account-api-tokens-list-permission-groups"
        val catalog = TokenPolicyEvaluation.catalog(read(catalogKey, "$path/permission_groups"), setOf("Registrar Domains Admin"))
        val writer = catalog.groups["Registrar Domains Admin"]?.takeIf { it.scopes == setOf(KvTokenPolicyEvaluation.ACCOUNT) } ?: denied()
        if (identity.status != "active") denied()
        val matching = token.policies.filter { it.resources.any { r -> r.account in setOf("*", account.accountId) } }
        if (matching.any { it.deny } || matching.none { !it.deny && writer.id in it.groups }) denied()
        lease.requireCurrent()
        return lease
    } catch (cancel: CancellationException) { throw cancel }
      catch (_: Exception) { denied() }
}

/** A normal connection may also have zone-only grants. They can neither grant nor deny an
 * account's Registrar action. Unknown selectors (including unknown denies) fail closed. */
private fun registrarResources(raw: JsonObject): List<AuthorityResource> = raw.flatMap { (key, value) ->
    val user = "com.cloudflare.api.user"
    val zone = TokenPolicyEvaluation.ZONE_SCOPE
    val account = KvTokenPolicyEvaluation.ACCOUNT
    fun id(s: String) = s == "*" || s.matches(Regex("[a-f0-9]{32}"))
    when {
        key.startsWith("$user.") && id(key.removePrefix("$user.")) && value == JsonPrimitive("*") -> emptyList()
        key.startsWith("$zone.") && id(key.removePrefix("$zone.")) && value == JsonPrimitive("*") -> emptyList()
        key.startsWith("$account.") && id(key.removePrefix("$account.")) && value is JsonObject &&
            value.isNotEmpty() && value.all { (k,v) -> k.startsWith("$zone.") &&
                id(k.removePrefix("$zone.")) && v == JsonPrimitive("*") } -> emptyList()
        else -> KvTokenPolicyEvaluation.resources(JsonObject(mapOf(key to value)))
    }
}
