package com.flarego.core.cloudflare.protocol

internal fun registrarRegistrations(): Array<ActionRegistration> {
    val base = "/accounts/{account_id}/registrar"
    fun read(key: String, path: String, method: String = "GET") = ActionRegistration(
        ActionPolicy(key, ActionSemantics.READ, ResponseKind.ENVELOPE_JSON, RiskLevel.READ_ONLY,
            ReadRetryPolicy(enabled = method == "GET")), method, "$base/$path", ActionScope.ACCOUNT)
    return arrayOf(
        read("registrar-domain-discovery-search", "domain-search"),
        read("registrar-domain-discovery-check", "domain-check", "POST"),
        read("registrar-domain-registration-list", "registrations"),
        read("registrar-domain-registration-get", "registrations/{domain_name}"),
        read("registrar-domain-registration-get-status", "registrations/{domain_name}/registration-status"),
        ActionRegistration(ActionPolicy("registrar-domain-registration-create", ActionSemantics.WRITE,
            ResponseKind.ENVELOPE_JSON, RiskLevel.FINANCIAL, ReadRetryPolicy()), "POST", "$base/registrations", ActionScope.ACCOUNT),
    )
}
