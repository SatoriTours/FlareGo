package com.flarego.core.cloudflare.registrar

import com.flarego.core.cloudflare.encodePath
import com.flarego.core.cloudflare.protocol.CloudflareGateway
import com.flarego.core.cloudflare.protocol.invalidResponse
import com.flarego.core.cloudflare.protocol.readEnvelope
import com.flarego.core.model.*
import com.flarego.core.cloudflare.HttpRequest
import com.flarego.core.cloudflare.protocol.ResponseDecoders
import com.flarego.core.cloudflare.zones.CloudflareZoneClient
import com.flarego.core.cloudflare.identity.requireRegistrarWriter
import com.flarego.core.ports.registrarElapsedMs
import com.flarego.core.cloudflare.identity.RegistrarWriterLease
import com.flarego.core.ports.RegistrarSession
import kotlin.time.Instant
import kotlinx.serialization.json.*

/** Account-bound client. Never follows provider-supplied workflow links. */
class CloudflareRegistrarClient(
    private val connection: Connection,
    private val gateway: CloudflareGateway,
    private val elapsedMs: () -> Long = ::registrarElapsedMs,
    private val utcMs: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
) : RegistrarSession {
    init { require(!connection.demo) }
    private class Writer(val name: String, val lease: RegistrarWriterLease)
    private val writer = kotlinx.coroutines.flow.MutableStateFlow<Writer?>(null)

    private fun base(account: AccountScope): String {
        ScopeGuard.requireOwned(account, connection)
        return "/accounts/${encodePath(account.accountId)}/registrar"
    }
    private fun pathName(name: String) = name.takeIf(::validRegistrarName) ?: throw invalidInputFailure()

    override suspend fun check(account: AccountScope, name: String): RegistrarCandidate {
        val path = "${base(account)}/domain-check"
        val body = buildJsonObject { put("domains", JsonArray(listOf(JsonPrimitive(pathName(name))))) }
        val response = gateway.send("registrar-domain-discovery-check", HttpRequest("POST", path, body.toString()))
        val result = accepted(response, false)["result"] as? JsonObject ?: throw invalidResponse(false)
        return (result["domains"] as? JsonArray)?.singleOrNull()?.let(::candidate)
            ?.takeIf { it.name == name } ?: throw invalidResponse(false)
    }

    override suspend fun requirePurchasePermission(account: AccountScope, name: String) {
        ScopeGuard.requireOwned(account, connection)
        writer.value = null
        pathName(name)
        writer.value = Writer(name, requireRegistrarWriter(gateway, account, elapsedMs, utcMs))
    }

    override suspend fun register(account: AccountScope, name: String, beforeSend: com.flarego.core.ports.RegistrarDispatch): RegistrarReceipt {
        val path = "${base(account)}/registrations"
        val proof = writer.value
        if (proof == null || proof.name != name ||
            !writer.compareAndSet(proof, null)) throw CloudFailure(CloudFailureCode.PERMISSION_REQUIRED, "缺少此账号与域名的有效购买权限凭据")
        val body = buildJsonObject { put("domain_name", pathName(name)); put("years", 1); put("auto_renew", false) }
        val validatePermission = proof.lease::requireCurrent
        validatePermission()
        val response = gateway.send("registrar-domain-registration-create", HttpRequest("POST", path, body.toString())) {
            validatePermission()
            beforeSend(validatePermission)
        }
        val root = accepted(response, true)
        val receipt = workflow(root, account, name)
        val terminal = receipt.stage in setOf(RegistrarStage.SUCCEEDED, RegistrarStage.FAILED)
        if (response.status !in setOf(201, 202) || (response.status == 201) != terminal) throw invalidResponse(true)
        return receipt
    }

    override suspend fun status(account: AccountScope, name: String) = workflow(readEnvelope(gateway,
        "registrar-domain-registration-get-status", "${base(account)}/registrations/${pathName(name)}/registration-status"), account, name)

    override suspend fun list(account: AccountScope): List<RegistrarDomain> {
        val path = "${base(account)}/registrations?per_page=50"
        val seen = mutableSetOf<String>()
        val result = linkedMapOf<String, RegistrarDomain>()
        var cursor = ""
        repeat(20) {
            val root = readEnvelope(gateway, "registrar-domain-registration-list",
                path + if (cursor.isEmpty()) "" else "&cursor=${encodePath(cursor)}")
            val rows = root["result"] as? JsonArray ?: throw invalidResponse(false)
            if (rows.size > 50) throw invalidResponse(false)
            for (item in rows) {
                val domain = registration(item)
                if (result.put(domain.name, domain) != null || result.size > 500) throw invalidResponse(false)
            }
            cursor = ((root["result_info"] as? JsonObject)?.get("cursor") as? JsonPrimitive)
                ?.takeIf { it.isString && it.content.length <= 1500 }?.content ?: throw invalidResponse(false)
            if (cursor.isEmpty()) return result.values.toList()
            if (rows.isEmpty() || !seen.add(cursor)) throw invalidResponse(false)
        }
        throw invalidResponse(false)
    }

    override suspend fun get(account: AccountScope, name: String): RegistrarDomain {
        val root = readEnvelope(gateway, "registrar-domain-registration-get", "${base(account)}/registrations/${pathName(name)}")
        return registration(root["result"]).takeIf { it.name == name } ?: throw invalidResponse(false)
    }

    override suspend fun zone(account: AccountScope, name: String) =
        CloudflareZoneClient(connection, gateway).forRegistrar(account, pathName(name))

    /** Searches [keyword] inside [account]; [limit] is the requested suggestion count. */
    override suspend fun search(account: AccountScope, keyword: String, limit: Int): List<RegistrarCandidate> {
        ScopeGuard.requireOwned(account, connection)
        if (limit !in MIN_LIMIT..MAX_LIMIT) throw invalidInputFailure()
        val normalized = RegistrarKeyword.normalize(keyword)
        val root = readEnvelope(
            gateway, ACTION_KEY,
            "/accounts/${encodePath(account.accountId)}/registrar/domain-search" +
                "?q=${encodePath(normalized)}&limit=$limit",
        )
        val result = root["result"] as? JsonObject ?: throw invalidResponse(false)
        val domains = result["domains"] as? JsonArray ?: throw invalidResponse(false)
        // The provider may return more rows than requested; a runaway array is refused
        // instead of being mapped into an unbounded list.
        if (domains.size > MAX_ROWS) throw invalidResponse(false)
        return domains.map(::candidate).distinctBy { it.name }
    }

    companion object {
        /** Reviewed action key; it must also be registered in ActionPolicies. */
        const val ACTION_KEY: String = "registrar-domain-discovery-search"
        const val MIN_LIMIT: Int = 1
        const val MAX_LIMIT: Int = 10
        private const val MAX_ROWS: Int = 50
    }
}

/**
 * The only accepted search-term shape.
 *
 * Whitespace is removed (the provider treats "coffee shop" as the phrase "coffeeshop"),
 * the remainder is lowercased, and everything outside [a-z0-9.-] is refused, so an IDN,
 * a scheme, a path fragment or a control character can never reach the query.
 */
internal object RegistrarKeyword {
    const val MAX_LENGTH: Int = 100

    fun normalize(raw: String): String {
        val cleaned = buildString(raw.length) {
            for (character in raw) {
                if (!character.isWhitespace()) append(character.lowercaseChar())
            }
        }
        if (cleaned.isEmpty() || cleaned.length > MAX_LENGTH) throw invalidInputFailure()
        if (cleaned.any { it !in 'a'..'z' && it !in '0'..'9' && it != '.' && it != '-' }) throw invalidInputFailure()
        return cleaned
    }
}

private fun candidate(value: JsonElement): RegistrarCandidate {
    val row = value as? JsonObject ?: throw invalidResponse(false)
    val pricing = when (val raw = row["pricing"]) {
        null, JsonNull -> null
        is JsonObject -> raw
        else -> throw invalidResponse(false)
    }
    return RegistrarCandidate(
        name = row.requiredName(),
        registrable = row.optionalFlag("registrable"),
        tier = row.optionalText("tier", 64),
        currency = pricing?.optionalText("currency", 16),
        registrationCost = pricing?.optionalPrice("registration_cost"),
        renewalCost = pricing?.optionalPrice("renewal_cost"),
        reason = row.optionalText("reason", 500),
    )
}

/** A candidate name is a domain, not free text: bounded, ASCII and dot/hyphen only. */
private fun JsonObject.requiredName(): String {
    val name = optionalText("name", 253) ?: throw invalidResponse(false)
    if (!validRegistrarName(name.lowercase())) throw invalidResponse(false)
    return name.lowercase()
}

private fun JsonObject.optionalText(key: String, maxLength: Int): String? {
    val value = this[key]
    if (value == null || value == JsonNull) return null
    val primitive = value as? JsonPrimitive ?: throw invalidResponse(false)
    if (!primitive.isString) throw invalidResponse(false)
    val content = primitive.content
    if (content.length > maxLength) throw invalidResponse(false)
    return content.takeIf { it.isNotBlank() }
}

/** A price keeps its exact lexical decimal text; no Double, no rounding, no currency math. */
private fun JsonObject.optionalPrice(key: String): String? {
    val content = optionalText(key, 32) ?: return null
    if (!PricePattern.matches(content)) throw invalidResponse(false)
    return content
}

private fun JsonObject.optionalFlag(key: String): Boolean? {
    val value = this[key]
    if (value == null || value == JsonNull) return null
    val primitive = value as? JsonPrimitive ?: throw invalidResponse(false)
    if (primitive.isString) throw invalidResponse(false)
    return primitive.booleanOrNull ?: throw invalidResponse(false)
}

private val PricePattern = Regex("[0-9]{1,12}([.][0-9]{1,6})?")

internal fun validRegistrarName(name: String) = name.length in 3..253 && '.' in name &&
    name.split('.').all { label -> label.length in 1..63 && label.first() != '-' && label.last() != '-' &&
        label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' } }

/** Duplicate keys (including two prices) or partial success are not valid financial evidence. */
private fun accepted(response: com.flarego.core.cloudflare.HttpResponse, writing: Boolean): JsonObject {
    if (response.status !in 200..299) return ResponseDecoders.envelope(response, writing)
    return try { com.flarego.core.cloudflare.identity.TokenPolicyEvaluation.envelope(response.body) }
    catch (_: com.flarego.core.cloudflare.identity.AuthorityDecodeFailure) { throw invalidResponse(writing) }
}

private fun registration(item: JsonElement?): RegistrarDomain {
    val row = item as? JsonObject ?: throw invalidResponse(false)
    val name = row.optionalText("domain_name", 253)?.takeIf(::validRegistrarName) ?: throw invalidResponse(false)
    val expires = row.optionalText("expires_at", 64)
    if (expires != null && runCatching { Instant.parse(expires) }.isFailure) throw invalidResponse(false)
    return RegistrarDomain(name, expires, row.optionalFlag("auto_renew"), row.optionalText("status", 64) ?: throw invalidResponse(false))
}

private fun workflow(root: JsonObject, account: AccountScope, expected: String): RegistrarReceipt {
    val row = root["result"] as? JsonObject ?: throw invalidResponse(true)
    val context = row["context"] as? JsonObject
    val names = listOfNotNull(row.optionalText("domain_name", 253), context?.optionalText("domain_name", 253),
        (context?.get("registration") as? JsonObject)?.optionalText("domain_name", 253))
    if (names.any { it != expected }) throw invalidResponse(true)
    // Workflow context is optional in the API reference. An exact, fixed self link can
    // identify the subject when context is missing; it is compared as text, never followed.
    if (names.isEmpty()) {
        val self = (row["links"] as? JsonObject)?.optionalText("self", 512)
        if (self != "/accounts/${encodePath(account.accountId)}/registrar/registrations/$expected/registration-status")
            throw invalidResponse(true)
    }
    val stage = when (row.optionalText("state", 32)) {
        "pending", "in_progress" -> RegistrarStage.PENDING
        "succeeded" -> RegistrarStage.SUCCEEDED
        "failed" -> RegistrarStage.FAILED
        "blocked" -> RegistrarStage.BLOCKED
        "action_required" -> RegistrarStage.ACTION_REQUIRED
        else -> throw invalidResponse(true)
    }
    if (row.optionalFlag("completed") != (stage == RegistrarStage.SUCCEEDED || stage == RegistrarStage.FAILED))
        throw invalidResponse(true)
    val hint = if (stage != RegistrarStage.ACTION_REQUIRED) null else {
        val action = context?.get("action")
        if (action == JsonPrimitive("registrant_email_confirmation_pending")) "请在注册人邮箱中完成确认，再查询注册结果"
        else "请在 Cloudflare 官方域名管理页核对并完成所需操作，再查询注册结果"
    }
    return RegistrarReceipt(stage, hint)
}
