package app.msgr.core.discovery

import kotlinx.serialization.Serializable

// The discovery wire contract (MSGR-2.3-SERVER, checked against msgr-server src/discovery/routes.ts and
// src/accounts/routes.ts). Field names are the server's JSON keys and must never be renamed; request bodies are
// additionalProperties: false. A request body here holds hashes or a boolean — never a number or a name.

/** GET /discovery/pepper reply: base64 of the HMAC key's bytes. */
@Serializable
internal data class PepperResponse(
    val pepper: String,
) {
    override fun toString(): String = "PepperResponse"
}

/** POST /discovery/numbers body: 1..1,000 base64 number_hashes. */
@Serializable
internal data class NumbersRequest(
    val hashes: List<String>,
) {
    override fun toString(): String = "NumbersRequest(${hashes.size})"
}

/** One match: the hash this device sent and the discoverable account holding that number. */
@Serializable
internal data class NumberMatch(
    val numberHash: String,
    val aci: String,
) {
    override fun toString(): String = "NumberMatch"
}

/** POST /discovery/numbers reply. */
@Serializable
internal data class NumbersResponse(
    val matches: List<NumberMatch>,
) {
    override fun toString(): String = "NumbersResponse(${matches.size})"
}

/** PUT /accounts/discoverability body; [byNumber] is a JSON boolean (the server has coerceTypes off). */
@Serializable
internal data class DiscoverabilityRequest(
    val byNumber: Boolean,
)

/** A 429 body: msgr-server's {error, retryAfter} (seconds). */
@Serializable
internal data class RateLimitedBody(
    val retryAfter: Long,
)
