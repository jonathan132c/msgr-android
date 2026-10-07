package app.msgr.core.registration

/**
 * Outcome of one registration call: [Success] or a typed [RegistrationFailure], so every server refusal the UI
 * must react to (429/410/423/409) is a value the compiler makes the caller handle, not an exception.
 */
sealed interface RegistrationResult<out T> {
    /** The call succeeded with [value]. */
    data class Success<out T>(
        val value: T,
    ) : RegistrationResult<T>
}

/** Why a registration call did not succeed. Carries no request data (number, code, PIN), so it is safe to keep. */
sealed interface RegistrationFailure : RegistrationResult<Nothing> {
    /** 429: too many requests; the next attempt may succeed after [retryAfterSeconds]. */
    data class RateLimited(
        val retryAfterSeconds: Long,
    ) : RegistrationFailure

    /** 410: too many wrong codes — this session can never verify; start a new one from the phone number. */
    data object SessionBurned : RegistrationFailure

    /** 423: the number has a registration lock; a PIN is required, and the lock lapses in [timeRemainingMs]. */
    data class RegistrationLocked(
        val timeRemainingMs: Long,
    ) : RegistrationFailure

    /** 409: the session is already verified/consumed, or no code was requested yet. */
    data object Conflict : RegistrationFailure

    /** 403 on verify: the code was wrong (the session survives until it burns). */
    data object IncorrectCode : RegistrationFailure

    /** 404: the session expired or never existed; start again. */
    data object SessionNotFound : RegistrationFailure

    /** No HTTP response arrived (offline, DNS, TLS). */
    data object NetworkUnavailable : RegistrationFailure

    /** Any other status, or a body that did not match the wire contract. */
    data class Unexpected(
        val status: Int,
    ) : RegistrationFailure
}
