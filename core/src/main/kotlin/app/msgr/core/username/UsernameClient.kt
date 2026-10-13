package app.msgr.core.username

import app.msgr.core.log.Logger
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import app.msgr.core.registration.RegistrationJson
import java.io.IOException
import java.util.Locale

/**
 * The username routes (MSGR-3.9-ANDROID over MSGR-2.1-SERVER), all authenticated with the device's Basic credential:
 * reserve a `nickname.NN`, confirm it, delete it, and resolve someone else's username to their account. Blocking —
 * callers run it off the main thread. The nickname and username are never logged and never put in a failure.
 */
interface UsernameClient {
    /**
     * PUT /accounts/username/reserve {"nickname"}. [nickname] is checked with [UsernameRules.checkNickname] first; an
     * invalid one is [UsernameResult.InvalidNickname] with no request sent.
     */
    fun reserve(nickname: String): UsernameResult<UsernameReservation>

    /**
     * PUT /accounts/username/confirm {"reservationToken"}; the confirmed username on success. On a 410 (the
     * reservation lapsed) it re-reserves [UsernameReservation.nickname] once and confirms the new token once, so the
     * result is the NEW username, or [UsernameResult.ReservationExpired] after exactly two confirms.
     *
     * Takes the whole [UsernameReservation] rather than only its token (the ticket's `confirm(token)`), because the
     * automatic re-reserve needs the nickname; the wire body is still exactly {"reservationToken"}.
     */
    fun confirm(reservation: UsernameReservation): UsernameResult<String>

    /** DELETE /accounts/username (no body). */
    fun delete(): UsernameResult<Unit>

    /**
     * GET /accounts/username/{hex(sha256(canonical))}: the account id holding [username], or null when nobody does
     * (404). The input is trimmed and lower-cased first; one that is not `nickname.NN` is null with no request, so
     * malformed input never spends the server's per-account lookup budget.
     */
    fun resolve(username: String): UsernameResult<String?>
}

/** A live reservation: the nickname it was made for, the assigned username, and the token that confirms it. */
data class UsernameReservation(
    val nickname: String,
    val username: String,
    val reservationToken: String,
) {
    /** The token is a bearer secret for the reservation, so it is kept out of toString (and so out of any log). */
    override fun toString(): String = "UsernameReservation(username=$username)"
}

/** Outcome of a username call: [Success] with its value, or a [UsernameFailure] that carries no user data. */
sealed interface UsernameResult<out T> {
    /** Any 2xx (or a 404 lookup, which is a successful "nobody"). */
    data class Success<out T>(
        val value: T,
    ) : UsernameResult<T>
}

/** A failed username call; it carries no nickname, username or token, so it is safe to keep and to log by type. */
sealed interface UsernameFailure : UsernameResult<Nothing> {
    /** The nickname is not 3-32 of a-z, 0-9 or _ starting with a letter or _ (checked locally), or the server's 422. */
    data object InvalidNickname : UsernameFailure

    /** 409: every two-digit discriminator for that nickname is taken. */
    data object NoDiscriminatorFree : UsernameFailure

    /** 410: the reservation lapsed, and so did the one automatic re-reserve. */
    data object ReservationExpired : UsernameFailure

    /** No HTTP response arrived (offline, DNS, TLS, or no stored credential to authenticate with). */
    data object NetworkUnavailable : UsernameFailure

    /** 401: the device credential was refused. */
    data object Unauthorized : UsernameFailure

    /** 429: too many requests (the lookup is rate-limited per account). */
    data object RateLimited : UsernameFailure

    /** Any other status, or a 2xx whose body does not have the expected shape. */
    data class Unexpected(
        val status: Int,
    ) : UsernameFailure
}

/** [UsernameClient] over any [HttpTransport]; reuses the registration JSON so the bodies are byte-exact. */
class DefaultUsernameClient(
    private val transport: HttpTransport,
    private val logger: Logger? = null,
) : UsernameClient {
    override fun reserve(nickname: String): UsernameResult<UsernameReservation> {
        val folded = UsernameRules.checkNickname(nickname) ?: return UsernameFailure.InvalidNickname
        val body = RegistrationJson.encodeToString(ReserveUsernameRequest.serializer(), ReserveUsernameRequest(folded))
        return call(HttpMethod.PUT, RESERVE_PATH, body) { response ->
            when (response.status) {
                in HTTP_OK until HTTP_MULTIPLE_CHOICES ->
                    decode(response) { RegistrationJson.decodeFromString(ReserveUsernameResponse.serializer(), it) }
                        ?.takeIf { UsernameRules.isUsername(it.username) && it.reservationToken.isNotEmpty() }
                        ?.let { UsernameResult.Success(UsernameReservation(folded, it.username, it.reservationToken)) }
                        ?: UsernameFailure.Unexpected(response.status)
                HTTP_CONFLICT -> UsernameFailure.NoDiscriminatorFree
                HTTP_UNPROCESSABLE -> UsernameFailure.InvalidNickname
                else -> common(response.status)
            }
        }
    }

    override fun confirm(reservation: UsernameReservation): UsernameResult<String> {
        val first = confirmOnce(reservation)
        if (first != UsernameFailure.ReservationExpired) return first
        logger?.info(LOG_TAG, "username_reservation_expired_retry")
        return when (val again = reserve(reservation.nickname)) {
            is UsernameResult.Success -> confirmOnce(again.value)
            is UsernameFailure -> again
        }
    }

    override fun delete(): UsernameResult<Unit> = call(HttpMethod.DELETE, PATH, null) { response ->
        when (response.status) {
            in HTTP_OK until HTTP_MULTIPLE_CHOICES -> UsernameResult.Success(Unit)
            else -> common(response.status)
        }
    }

    override fun resolve(username: String): UsernameResult<String?> {
        val canonical = UsernameRules.canonical(username)
        if (!UsernameRules.isUsername(canonical)) return UsernameResult.Success(null)
        return call(HttpMethod.GET, "$PATH/${UsernameRules.hashHex(canonical)}", null) { response ->
            when (response.status) {
                // The aci authorizes a local conversation write, so it is re-derived against the UUID shape here and
                // anything else is refused as Unexpected rather than trusted.
                in HTTP_OK until HTTP_MULTIPLE_CHOICES ->
                    decode(response) { RegistrationJson.decodeFromString(ResolveUsernameResponse.serializer(), it) }
                        ?.aci
                        ?.lowercase(Locale.ROOT)
                        ?.takeIf { ACI.matches(it) }
                        ?.let { UsernameResult.Success(it) }
                        ?: UsernameFailure.Unexpected(response.status)
                HTTP_NOT_FOUND -> UsernameResult.Success(null)
                else -> common(response.status)
            }
        }
    }

    private fun confirmOnce(reservation: UsernameReservation): UsernameResult<String> {
        val body =
            RegistrationJson.encodeToString(
                ConfirmUsernameRequest.serializer(),
                ConfirmUsernameRequest(reservation.reservationToken),
            )
        return call(HttpMethod.PUT, CONFIRM_PATH, body) { response ->
            when (response.status) {
                in HTTP_OK until HTTP_MULTIPLE_CHOICES -> UsernameResult.Success(reservation.username)
                HTTP_GONE -> UsernameFailure.ReservationExpired
                else -> common(response.status)
            }
        }
    }

    private fun <T> call(
        method: HttpMethod,
        path: String,
        jsonBody: String?,
        map: (HttpResponse) -> UsernameResult<T>,
    ): UsernameResult<T> {
        val response =
            try {
                transport.execute(HttpRequest(method, path, jsonBody, authenticated = true))
            } catch (_: IOException) {
                return UsernameFailure.NetworkUnavailable
            }
        return map(response)
    }

    private fun common(status: Int): UsernameFailure = when (status) {
        HTTP_UNAUTHORIZED -> UsernameFailure.Unauthorized
        HTTP_TOO_MANY_REQUESTS -> UsernameFailure.RateLimited
        else -> UsernameFailure.Unexpected(status)
    }

    /** Decodes a 2xx body, or null when it is not the expected JSON (the caller maps that to Unexpected). */
    private fun <T> decode(
        response: HttpResponse,
        parse: (String) -> T,
    ): T? = try {
        parse(response.body)
    } catch (_: IllegalArgumentException) {
        // kotlinx.serialization's SerializationException is an IllegalArgumentException.
        null
    }

    /** The routes, relative to the versioned base, and the statuses they map. */
    companion object {
        /** DELETE route, and the prefix of the lookup route (`/accounts/username/{hash}`). */
        const val PATH = "/accounts/username"

        /** Reserve route. */
        const val RESERVE_PATH = "$PATH/reserve"

        /** Confirm route. */
        const val CONFIRM_PATH = "$PATH/confirm"

        private const val LOG_TAG = "msgr.username"
        private const val HTTP_OK = 200
        private const val HTTP_MULTIPLE_CHOICES = 300
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_CONFLICT = 409
        private const val HTTP_GONE = 410
        private const val HTTP_UNPROCESSABLE = 422
        private const val HTTP_TOO_MANY_REQUESTS = 429

        /** An account id: a UUID, compared lower-cased. */
        private val ACI = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
    }
}
