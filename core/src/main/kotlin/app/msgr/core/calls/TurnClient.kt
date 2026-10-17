package app.msgr.core.calls

import app.msgr.core.log.Logger
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpTransport
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException

/**
 * GET /calling/turn reply (MSGR-8.1-SERVER src/calling/routes.ts turnCredentialSchema): a coturn use-auth-secret
 * credential for this account and the relay URIs it is good for, valid for [ttl] seconds. [password] is a bearer
 * credential until it expires, so toString prints neither it nor the username (which names the aci).
 */
@Serializable
data class TurnCredentials(
    val username: String,
    val password: String,
    val uris: List<String>,
    val ttl: Long,
) {
    override fun toString(): String = "TurnCredentials(uris=${uris.size}, ttl=$ttl)"
}

/** Outcome of [TurnClient.credentials]: the credentials, or a [TurnFailure] carrying nothing secret. */
sealed interface TurnResult {
    /** Fresh or still-cached credentials. */
    data class Success(
        val credentials: TurnCredentials,
    ) : TurnResult
}

/** Why no TURN credential is available; a call cannot start without one. */
sealed interface TurnFailure : TurnResult {
    /** No HTTP response arrived. */
    data object NetworkUnavailable : TurnFailure

    /** 401: the device credential was refused. */
    data object Unauthorized : TurnFailure

    /** 503: the server has no TURN relay configured. */
    data object Unavailable : TurnFailure

    /** A 2xx outside the wire contract (no URI, a non-positive ttl, not JSON). */
    data object InvalidResponse : TurnFailure

    /** Any other status. */
    data class Rejected(
        val status: Int,
    ) : TurnFailure
}

/**
 * Fetches TURN credentials at call start (MSGR-8.2-ANDROID) and caches them until [CACHE_MARGIN_MS] before they
 * expire (ttl − 60 s on the injected [clock]), so back-to-back calls cost one GET an hour and a call never starts on a
 * credential that lapses mid-setup. Blocking — callers run it off the main thread; thread-safe. Logs event names only.
 */
class TurnClient(
    private val transport: HttpTransport,
    private val clock: () -> Long,
    private val logger: Logger? = null,
) {
    private var cached: TurnCredentials? = null
    private var validUntil: Long = 0L

    /** The cached credentials while still valid, else one GET /calling/turn. */
    @Synchronized
    fun credentials(): TurnResult {
        val now = clock()
        cached?.takeIf { now < validUntil }?.let { return TurnResult.Success(it) }
        val result = fetch()
        if (result is TurnResult.Success) {
            cached = result.credentials
            validUntil = now + result.credentials.ttl * MILLIS_PER_SECOND - CACHE_MARGIN_MS
        } else {
            logger?.warn(TAG, "turn_fetch_failed")
        }
        return result
    }

    private fun fetch(): TurnResult {
        val response =
            try {
                transport.execute(HttpRequest(HttpMethod.GET, TURN_PATH, jsonBody = null, authenticated = true))
            } catch (_: IOException) {
                return TurnFailure.NetworkUnavailable
            }
        return when (response.status) {
            in HTTP_OK -> parse(response.body)
            HTTP_UNAUTHORIZED -> TurnFailure.Unauthorized
            HTTP_UNAVAILABLE -> TurnFailure.Unavailable
            else -> TurnFailure.Rejected(response.status)
        }
    }

    private fun parse(body: String): TurnResult {
        val credentials =
            try {
                TurnJson.decodeFromString<TurnCredentials>(body)
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        val valid = credentials != null && credentials.uris.isNotEmpty() && credentials.ttl > MIN_TTL_SECONDS
        return if (valid) TurnResult.Success(checkNotNull(credentials)) else TurnFailure.InvalidResponse
    }

    /** The route and the cache rule. */
    companion object {
        /** The TURN credential route, relative to the versioned base. */
        const val TURN_PATH = "/calling/turn"

        /** Cached credentials are dropped this long before they expire. */
        const val CACHE_MARGIN_MS = 60_000L

        /** A ttl at or under the margin would never be cacheable; the server issues an hour. */
        private const val MIN_TTL_SECONDS = 60L
        private const val MILLIS_PER_SECOND = 1_000L
        private val HTTP_OK = 200..299
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_UNAVAILABLE = 503
        private const val TAG = "msgr.turn"
    }
}

/** The TURN reply's JSON: unknown keys ignored, like the rest of the wire models. */
private val TurnJson = Json { ignoreUnknownKeys = true }
