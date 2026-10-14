package app.msgr.core.discovery

import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import app.msgr.core.registration.RegistrationJson
import java.io.IOException

/**
 * The contact-discovery routes (MSGR-2.8-ANDROID over MSGR-2.3-SERVER), authenticated with the device's Basic
 * credential: the pepper, a hashed lookup of up to [MAX_HASHES], and this account's own discoverability flag.
 * Blocking — callers run it off the main thread. Nothing here logs a hash, a number or the pepper.
 */
interface DiscoveryClient {
    /** GET /discovery/pepper: base64 of the HMAC key ([NumberHasher.fromServerPepper] reads it). */
    fun pepper(): DiscoveryResult<String>

    /** POST /discovery/numbers {"hashes"}; none or over [MAX_HASHES] is [DiscoveryFailure.TooManyHashes], unsent. */
    fun lookup(hashes: List<String>): DiscoveryResult<List<DiscoveryMatch>>

    /** PUT /accounts/discoverability {"byNumber": [byNumber]} — false takes this account out of every lookup. */
    fun setDiscoverability(byNumber: Boolean): DiscoveryResult<Unit>

    /** The server's per-request cap. */
    companion object {
        /** msgr-server MAX_DISCOVERY_HASHES. */
        const val MAX_HASHES = 1_000
    }
}

/** A lookup match: the hash this device sent and the account that holds it. Printed without either. */
data class DiscoveryMatch(
    val numberHash: String,
    val aci: String,
) {
    override fun toString(): String = "DiscoveryMatch"
}

/** Outcome of a discovery call: [Success] or a [DiscoveryFailure] carrying no user data. */
sealed interface DiscoveryResult<out T> {
    /** Any 2xx. */
    data class Success<out T>(
        val value: T,
    ) : DiscoveryResult<T>
}

/** A failed discovery call. */
sealed interface DiscoveryFailure : DiscoveryResult<Nothing> {
    /** No HTTP response arrived. */
    data object NetworkUnavailable : DiscoveryFailure

    /** 401. */
    data object Unauthorized : DiscoveryFailure

    /** 429: wait [retryAfterSeconds] (the server's body, else 60) before the next lookup. */
    data class RateLimited(
        val retryAfterSeconds: Long,
    ) : DiscoveryFailure

    /** A lookup of zero or more than [DiscoveryClient.MAX_HASHES] hashes; refused before any request. */
    data object TooManyHashes : DiscoveryFailure

    /** A 2xx outside the wire contract. */
    data object InvalidResponse : DiscoveryFailure

    /** Any other status. */
    data class Rejected(
        val status: Int,
    ) : DiscoveryFailure
}

/** [DiscoveryClient] over any [HttpTransport]. */
class DefaultDiscoveryClient(
    private val transport: HttpTransport,
) : DiscoveryClient {
    override fun pepper(): DiscoveryResult<String> = call(HttpMethod.GET, PEPPER_PATH, null) { response ->
        parse(response) { RegistrationJson.decodeFromString(PepperResponse.serializer(), it).pepper }
            ?.takeIf { it.isNotEmpty() }
            ?.let { DiscoveryResult.Success(it) }
            ?: DiscoveryFailure.InvalidResponse
    }

    override fun lookup(hashes: List<String>): DiscoveryResult<List<DiscoveryMatch>> {
        if (hashes.isEmpty() || hashes.size > DiscoveryClient.MAX_HASHES) return DiscoveryFailure.TooManyHashes
        val body = RegistrationJson.encodeToString(NumbersRequest.serializer(), NumbersRequest(hashes))
        return call(HttpMethod.POST, NUMBERS_PATH, body) { response ->
            parse(response) { RegistrationJson.decodeFromString(NumbersResponse.serializer(), it) }
                ?.let { reply -> DiscoveryResult.Success(reply.matches.map { DiscoveryMatch(it.numberHash, it.aci) }) }
                ?: DiscoveryFailure.InvalidResponse
        }
    }

    override fun setDiscoverability(byNumber: Boolean): DiscoveryResult<Unit> {
        val body = RegistrationJson.encodeToString(DiscoverabilityRequest(byNumber))
        return call(HttpMethod.PUT, DISCOVERABILITY_PATH, body) { DiscoveryResult.Success(Unit) }
    }

    private fun <T> call(
        method: HttpMethod,
        path: String,
        jsonBody: String?,
        onSuccess: (HttpResponse) -> DiscoveryResult<T>,
    ): DiscoveryResult<T> {
        val response =
            try {
                transport.execute(HttpRequest(method, path, jsonBody, authenticated = true))
            } catch (_: IOException) {
                return DiscoveryFailure.NetworkUnavailable
            }
        return when (response.status) {
            in HTTP_OK -> onSuccess(response)
            HTTP_UNAUTHORIZED -> DiscoveryFailure.Unauthorized
            HTTP_TOO_MANY_REQUESTS -> DiscoveryFailure.RateLimited(retryAfter(response))
            else -> DiscoveryFailure.Rejected(response.status)
        }
    }

    private fun retryAfter(response: HttpResponse): Long {
        val seconds = parse(response) { RegistrationJson.decodeFromString<RateLimitedBody>(it).retryAfter }
        return seconds?.takeIf { it > 0 } ?: DEFAULT_RETRY_AFTER_S
    }

    private fun <T> parse(
        response: HttpResponse,
        decode: (String) -> T,
    ): T? = try {
        decode(response.body)
    } catch (_: IllegalArgumentException) {
        // kotlinx.serialization's SerializationException is an IllegalArgumentException.
        null
    }

    /** The routes, relative to the versioned base. */
    companion object {
        /** GET: the pepper. */
        const val PEPPER_PATH = "/discovery/pepper"

        /** POST: a hashed lookup. */
        const val NUMBERS_PATH = "/discovery/numbers"

        /** PUT: this account's discoverability. */
        const val DISCOVERABILITY_PATH = "/accounts/discoverability"

        /** A 429 without a readable retryAfter waits a whole rate-limit window. */
        const val DEFAULT_RETRY_AFTER_S = 60L

        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_TOO_MANY_REQUESTS = 429
        private val HTTP_OK = 200..299
    }
}
