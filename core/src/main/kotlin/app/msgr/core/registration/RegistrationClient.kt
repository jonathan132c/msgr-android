package app.msgr.core.registration

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.URLEncoder
import java.util.Base64

/**
 * The four registration routes and nothing else (MSGR-1.3/1.4-SERVER): create a session for a phone number,
 * request an SMS code, verify it, then register this phone as device 1. Every refusal comes back as a typed
 * [RegistrationFailure]. Blocking — callers run it off the main thread.
 */
interface RegistrationClient {
    /** POST /registration/session {number}; [e164Number] must already be E.164-normalized. */
    fun createSession(e164Number: String): RegistrationResult<RegistrationSession>

    /** POST /registration/session/{id}/code {transport: "sms"}; returns when the next code may be requested. */
    fun requestCode(sessionId: String): RegistrationResult<CodeRequested>

    /** PUT /registration/session/{id}/verify {code}. */
    fun verifyCode(
        sessionId: String,
        code: String,
    ): RegistrationResult<Verified>

    /**
     * POST /registration: spends the verified session and returns this phone's [DeviceCredentials]. Pass
     * [registrationLockPin] only on the retry after a 423 — absent, the key is omitted from the body entirely.
     */
    fun register(
        sessionId: String,
        device: NewDevice,
        registrationLockPin: String? = null,
    ): RegistrationResult<DeviceCredentials>
}

/** A registration session: its id and the epoch-millisecond instant a (next) code may be requested. */
data class RegistrationSession(
    val sessionId: String,
    val nextCodeAtMs: Long,
)

/** A code was sent; another may be requested from [nextCodeAtMs] (epoch ms). */
data class CodeRequested(
    val nextCodeAtMs: Long,
)

/** The session is verified and may be spent by [RegistrationClient.register]. */
data object Verified

/**
 * What this phone sends to become a device: its public [identityKey] (libsignal's serialized form, sent base64),
 * its libsignal [registrationId], a display [name] and the freshly minted device [password].
 */
class NewDevice(
    val identityKey: ByteArray,
    val registrationId: Int,
    val name: String,
    val password: String,
) {
    /** Never prints the password. */
    override fun toString(): String = "NewDevice(registrationId=$registrationId)"
}

/** [RegistrationClient] over any [HttpTransport]; owns the JSON encoding and the status → failure mapping. */
class DefaultRegistrationClient(
    private val transport: HttpTransport,
) : RegistrationClient {
    override fun createSession(e164Number: String): RegistrationResult<RegistrationSession> {
        val body = encode(CreateSessionRequest(number = e164Number))
        return call(HttpMethod.POST, "/registration/session", body) {
            val reply = RegistrationJson.decodeFromString<CreateSessionResponse>(it)
            RegistrationSession(sessionId = reply.sessionId, nextCodeAtMs = reply.nextCodeAt)
        }
    }

    override fun requestCode(sessionId: String): RegistrationResult<CodeRequested> {
        val body = encode(RequestCodeRequest(transport = RequestCodeRequest.SMS))
        return call(HttpMethod.POST, "/registration/session/${pathSegment(sessionId)}/code", body) {
            CodeRequested(nextCodeAtMs = RegistrationJson.decodeFromString<RequestCodeResponse>(it).nextCodeAt)
        }
    }

    override fun verifyCode(
        sessionId: String,
        code: String,
    ): RegistrationResult<Verified> {
        val result =
            call(
                HttpMethod.PUT,
                "/registration/session/${pathSegment(sessionId)}/verify",
                encode(VerifyCodeRequest(code = code)),
            ) { RegistrationJson.decodeFromString<VerifyCodeResponse>(it).verified }
        return when (result) {
            is RegistrationResult.Success ->
                if (result.value) RegistrationResult.Success(Verified) else RegistrationFailure.Unexpected(HTTP_OK)
            // On verify, 403 means the code was wrong (on other routes it is an unexpected refusal).
            is RegistrationFailure.Unexpected ->
                if (result.status == HTTP_FORBIDDEN) RegistrationFailure.IncorrectCode else result
            is RegistrationFailure -> result
        }
    }

    override fun register(
        sessionId: String,
        device: NewDevice,
        registrationLockPin: String?,
    ): RegistrationResult<DeviceCredentials> {
        val body =
            RegisterRequest(
                sessionId = sessionId,
                identityKey = Base64.getEncoder().encodeToString(device.identityKey),
                registrationId = device.registrationId,
                device = DeviceBody(name = device.name, password = device.password),
                registrationLock = registrationLockPin?.let { RegistrationLockBody(pin = it) },
            )
        return call(HttpMethod.POST, "/registration", encode(body)) {
            val reply = RegistrationJson.decodeFromString<RegisterResponse>(it)
            DeviceCredentials(aci = reply.aci, deviceId = reply.deviceId, password = device.password)
        }
    }

    private inline fun <reified T> encode(value: T): String = RegistrationJson.encodeToString(value)

    private fun <T> call(
        method: HttpMethod,
        path: String,
        jsonBody: String,
        onSuccess: (String) -> T,
    ): RegistrationResult<T> {
        val response =
            try {
                transport.execute(HttpRequest(method, path, jsonBody, authenticated = false))
            } catch (_: IOException) {
                return RegistrationFailure.NetworkUnavailable
            }
        return try {
            if (response.status in HTTP_OK until HTTP_MULTIPLE_CHOICES) {
                RegistrationResult.Success(onSuccess(response.body))
            } else {
                failureFor(response)
            }
        } catch (_: SerializationException) {
            // A body that does not match the wire contract: surface the status, never the body.
            RegistrationFailure.Unexpected(response.status)
        }
    }

    private fun failureFor(response: HttpResponse): RegistrationFailure = when (response.status) {
        HTTP_TOO_MANY_REQUESTS ->
            RegistrationFailure.RateLimited(
                RegistrationJson.decodeFromString<RateLimitedBody>(response.body).retryAfter,
            )
        HTTP_GONE -> RegistrationFailure.SessionBurned
        HTTP_LOCKED ->
            RegistrationFailure.RegistrationLocked(
                RegistrationJson.decodeFromString<RegistrationLockedBody>(response.body).timeRemaining,
            )
        HTTP_CONFLICT -> RegistrationFailure.Conflict
        HTTP_NOT_FOUND -> RegistrationFailure.SessionNotFound
        else -> RegistrationFailure.Unexpected(response.status)
    }

    private fun pathSegment(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    private companion object {
        const val HTTP_OK = 200
        const val HTTP_MULTIPLE_CHOICES = 300
        const val HTTP_FORBIDDEN = 403
        const val HTTP_NOT_FOUND = 404
        const val HTTP_CONFLICT = 409
        const val HTTP_GONE = 410
        const val HTTP_LOCKED = 423
        const val HTTP_TOO_MANY_REQUESTS = 429
    }
}

/**
 * The registration JSON configuration. encodeDefaults = false is load-bearing: a null registrationLock is OMITTED
 * (the server rejects unknown/null shapes), and ignoreUnknownKeys lets error bodies carry their `error` envelope.
 */
internal val RegistrationJson: Json =
    Json {
        encodeDefaults = false
        ignoreUnknownKeys = true
    }
