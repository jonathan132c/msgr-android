package app.msgr.core.registration

import kotlinx.serialization.Serializable

// The registration wire contract (MSGR-1.3/1.4-SERVER). Field names are the server's JSON keys and must never be
// renamed; the server rejects unknown keys (additionalProperties: false), so optional fields default to null and
// are OMITTED by RegistrationJson (encodeDefaults = false) rather than sent as null.

/** POST /registration/session body. [number] is already E.164-normalized by the caller. */
@Serializable
internal data class CreateSessionRequest(
    val number: String,
)

/** POST /registration/session reply: the session to use and when a code may next be requested (epoch ms). */
@Serializable
internal data class CreateSessionResponse(
    val sessionId: String,
    val nextCodeAt: Long,
)

/**
 * POST /registration/session/{id}/code body; SMS is the only transport the server offers. Deliberately no default
 * value: encodeDefaults = false would drop a defaulted field and the server requires this one.
 */
@Serializable
internal data class RequestCodeRequest(
    val transport: String,
) {
    companion object {
        const val SMS = "sms"
    }
}

/** POST /registration/session/{id}/code reply. */
@Serializable
internal data class RequestCodeResponse(
    val nextCodeAt: Long,
)

/** PUT /registration/session/{id}/verify body: the six-digit code the user typed. */
@Serializable
internal data class VerifyCodeRequest(
    val code: String,
)

/** PUT /registration/session/{id}/verify reply. */
@Serializable
internal data class VerifyCodeResponse(
    val verified: Boolean,
)

/** POST /registration body. [identityKey] is the base64 public identity key; [registrationLock] only on a retry. */
@Serializable
internal data class RegisterRequest(
    val sessionId: String,
    val identityKey: String,
    val registrationId: Int,
    val device: DeviceBody,
    val registrationLock: RegistrationLockBody? = null,
)

/** The new device's display name and the password the server stores only as an Argon2id hash. */
@Serializable
internal data class DeviceBody(
    val name: String,
    val password: String,
)

/** The registration-lock PIN, sent only after a 423. */
@Serializable
internal data class RegistrationLockBody(
    val pin: String,
)

/** POST /registration reply: the account and the device number this phone became. */
@Serializable
internal data class RegisterResponse(
    val aci: String,
    val deviceId: Int,
)

/** The 429 body's extra field: whole seconds until the request may succeed. */
@Serializable
internal data class RateLimitedBody(
    val retryAfter: Long,
)

/** The 423 body's extra field: milliseconds until the registration lock expires. */
@Serializable
internal data class RegistrationLockedBody(
    val timeRemaining: Long,
)
