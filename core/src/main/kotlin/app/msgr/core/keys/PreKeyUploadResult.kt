package app.msgr.core.keys

/**
 * Outcome of [PreKeyManager.initialUpload] / [PreKeyManager.refresh]: a value, never an exception, so the caller
 * must decide what an identity mismatch or an offline device means. Carries no key material.
 */
sealed interface PreKeyUploadResult {
    /** Everything that was due was uploaded (possibly nothing, when the pools were full and the key was fresh). */
    data object Success : PreKeyUploadResult

    /** refresh() ran less than an hour ago (key_meta last_refresh_at); no request was sent. */
    data object Throttled : PreKeyUploadResult

    /** 409: the server holds a different identity key for this device. Remembered in key_meta; never retried. */
    data object IdentityMismatch : PreKeyUploadResult

    /** No HTTP response arrived (offline, DNS, TLS, no device credential); the next trigger retries. */
    data object NetworkUnavailable : PreKeyUploadResult

    /** Any other status, or a body (or key count) outside the wire contract; refresh() backs off for an hour. */
    data class Unexpected(
        val status: Int,
    ) : PreKeyUploadResult
}
