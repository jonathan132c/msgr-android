package app.msgr.core.registration

import java.io.IOException

/**
 * Sets or clears this account's registration-lock PIN (MSGR-3.8-ANDROID): PUT /accounts/registration-lock {pin} and
 * DELETE /accounts/registration-lock, both authenticated with the device's Basic credential. Blocking — callers
 * run it off the main thread. The PIN is sent and forgotten: it is never stored, logged or put in a result.
 */
interface RegistrationLockClient {
    /** PUT /accounts/registration-lock {"pin": [pin]}; [pin] has already passed [RegistrationLockPin.check]. */
    fun setPin(pin: String): RegistrationLockResult

    /** DELETE /accounts/registration-lock (no body). */
    fun clear(): RegistrationLockResult
}

/** Outcome of a registration-lock call; carries no PIN, so it is safe to keep and to log by type. */
sealed interface RegistrationLockResult {
    /** Any 2xx; the body is never read. */
    data object Success : RegistrationLockResult

    /** No HTTP response arrived (offline, DNS, TLS, or no stored credential to authenticate with). */
    data object NetworkUnavailable : RegistrationLockResult

    /** 401: the device credential was refused. */
    data object Unauthorized : RegistrationLockResult

    /** 429: too many requests. */
    data object RateLimited : RegistrationLockResult

    /** Any other status. */
    data class Unexpected(
        val status: Int,
    ) : RegistrationLockResult
}

/** [RegistrationLockClient] over any [HttpTransport]; reuses the registration JSON so the body is byte-exact. */
class DefaultRegistrationLockClient(
    private val transport: HttpTransport,
) : RegistrationLockClient {
    override fun setPin(pin: String): RegistrationLockResult {
        val body = RegistrationJson.encodeToString(RegistrationLockBody(pin = pin))
        return call(HttpMethod.PUT, body)
    }

    override fun clear(): RegistrationLockResult = call(HttpMethod.DELETE, null)

    private fun call(
        method: HttpMethod,
        jsonBody: String?,
    ): RegistrationLockResult {
        val response =
            try {
                transport.execute(HttpRequest(method, PATH, jsonBody, authenticated = true))
            } catch (_: IOException) {
                return RegistrationLockResult.NetworkUnavailable
            }
        return when (response.status) {
            in HTTP_OK until HTTP_MULTIPLE_CHOICES -> RegistrationLockResult.Success
            HTTP_UNAUTHORIZED -> RegistrationLockResult.Unauthorized
            HTTP_TOO_MANY_REQUESTS -> RegistrationLockResult.RateLimited
            else -> RegistrationLockResult.Unexpected(response.status)
        }
    }

    /** The route and the statuses it maps. */
    companion object {
        /** The route, relative to the versioned base. */
        const val PATH = "/accounts/registration-lock"
        private const val HTTP_OK = 200
        private const val HTTP_MULTIPLE_CHOICES = 300
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_TOO_MANY_REQUESTS = 429
    }
}

/** Why two typed PINs cannot be used, or [Ok]. */
enum class PinCheck { Ok, TooShort, TooLong, NotDigits, Mismatch }

/** The registration-lock PIN rule (MSGR-3.8-ANDROID): 4 to 8 ASCII digits, typed twice identically. */
object RegistrationLockPin {
    /** Shortest PIN the server accepts. */
    const val MIN_DIGITS = 4

    /** Longest PIN the server accepts. */
    const val MAX_DIGITS = 8

    /** Checks [first] (shape first) and then that [second] matches it exactly. */
    fun check(
        first: String,
        second: String,
    ): PinCheck = when {
        !first.all { it in '0'..'9' } -> PinCheck.NotDigits
        first.length < MIN_DIGITS -> PinCheck.TooShort
        first.length > MAX_DIGITS -> PinCheck.TooLong
        first != second -> PinCheck.Mismatch
        else -> PinCheck.Ok
    }
}
