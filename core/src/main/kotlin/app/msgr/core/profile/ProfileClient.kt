package app.msgr.core.profile

import app.msgr.core.log.Logger
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import app.msgr.core.registration.RegistrationJson
import java.io.IOException
import java.util.Base64
import java.util.Locale

/**
 * The profile routes (MSGR-2.8-ANDROID over MSGR-2.2-SERVER), all authenticated with the device's Basic credential.
 * Everything sent and received is ciphertext ([ProfileCipher]); the profile key never leaves the device here.
 * Blocking — callers run it off the main thread. Nothing here logs a field, a key or a URL.
 */
interface ProfileClient {
    /** PUT /profile with exactly [upload]'s two ciphertexts and optional avatarKey and flagsCiphertext. */
    fun put(upload: ProfileUpload): ProfileResult<Unit>

    /** GET /profile/{aci}: the stored ciphertext, or null when [aci] has no profile (404). */
    fun get(aci: String): ProfileResult<FetchedProfile?>

    /** POST /profile/avatar/upload-url for an encrypted avatar of exactly [contentLength] bytes. */
    fun avatarUploadUrl(contentLength: Long): ProfileResult<AvatarSlot>
}

/**
 * What PUT /profile stores: ciphertexts from [ProfileCipher] and, when there is an avatar, its claimed object key. The
 * [flagsCiphertext] ([ProfileFlags], MSGR-33.6-ANDROID) is sent only by the primary device's flags publish; null leaves
 * it out of the body entirely, so the relay keeps the stored value.
 */
class ProfileUpload(
    val nameCiphertext: ByteArray,
    val aboutCiphertext: ByteArray,
    val avatarKey: String?,
    val flagsCiphertext: ByteArray? = null,
) {
    override fun toString(): String = "ProfileUpload(avatar=${avatarKey != null}, flags=${flagsCiphertext != null})"
}

/**
 * A profile as GET /profile/{aci} served it: still ciphertext, plus the presigned https avatar GET when set. The
 * [flagsCiphertext] is null when the profile has none; a flags field that is not valid base64 arrives as an EMPTY
 * array, which [ProfileFlags.open] reads as unreadable — a bad flags field must never hide the name.
 */
class FetchedProfile(
    val nameCiphertext: ByteArray,
    val aboutCiphertext: ByteArray,
    val avatarUrl: String?,
    val flagsCiphertext: ByteArray? = null,
) {
    override fun toString(): String = "FetchedProfile(avatar=${avatarUrl != null}, flags=${flagsCiphertext != null})"
}

/** Where to PUT an encrypted avatar: the object [avatarKey] to claim in PUT /profile, its [uploadUrl] and headers. */
class AvatarSlot(
    val avatarKey: String,
    val uploadUrl: String,
    val uploadHeaders: Map<String, String>,
) {
    /** The URL is a bearer credential until it expires: no URL in a log line. */
    override fun toString(): String = "AvatarSlot"
}

/** Outcome of a profile call: [Success] with its value, or a [ProfileFailure] that carries no user data. */
sealed interface ProfileResult<out T> {
    /** Any 2xx (or a 404 profile fetch, a successful "nobody"). */
    data class Success<out T>(
        val value: T,
    ) : ProfileResult<T>
}

/** A failed profile call; safe to keep and to log by type. */
sealed interface ProfileFailure : ProfileResult<Nothing> {
    /** No HTTP response arrived (offline, DNS, TLS, or no stored credential). */
    data object NetworkUnavailable : ProfileFailure

    /** 401: the device credential was refused. */
    data object Unauthorized : ProfileFailure

    /** 429: too many requests (or too many unclaimed avatar uploads). */
    data object RateLimited : ProfileFailure

    /** The ACI to fetch is not a UUID; refused with no request. */
    data object InvalidAci : ProfileFailure

    /** A 2xx outside the wire contract (not JSON, bad base64, a non-https URL, an avatarKey that is not ours). */
    data object InvalidResponse : ProfileFailure

    /** Any other status. */
    data class Rejected(
        val status: Int,
    ) : ProfileFailure
}

/**
 * [ProfileClient] over any [HttpTransport]. [selfAci] is this account: the avatarKey upload-url returns must name it
 * (`avatars/<self aci>/<22 base64url>`), because that key authorizes the PUT /profile that follows.
 */
class DefaultProfileClient(
    private val transport: HttpTransport,
    private val selfAci: String,
    private val logger: Logger? = null,
) : ProfileClient {
    override fun put(upload: ProfileUpload): ProfileResult<Unit> {
        val body =
            RegistrationJson.encodeToString(
                PutProfileRequest(
                    b64(upload.nameCiphertext),
                    b64(upload.aboutCiphertext),
                    upload.avatarKey,
                    upload.flagsCiphertext?.let(::b64),
                ),
            )
        return call(HttpMethod.PUT, PATH, body) { response ->
            if (response.status in HTTP_OK) ProfileResult.Success(Unit) else common(response.status)
        }
    }

    override fun get(aci: String): ProfileResult<FetchedProfile?> {
        val canonical = aci.lowercase(Locale.ROOT)
        if (!ACI.matches(canonical)) return ProfileFailure.InvalidAci
        return call(HttpMethod.GET, "$PATH/$canonical", null) { response ->
            when (response.status) {
                in HTTP_OK -> decodeProfile(response)
                HTTP_NOT_FOUND -> ProfileResult.Success(null)
                else -> common(response.status)
            }
        }
    }

    override fun avatarUploadUrl(contentLength: Long): ProfileResult<AvatarSlot> {
        require(contentLength in 1..ProfileCipher.AVATAR_MAX_CIPHERTEXT_BYTES) { "avatar length out of range" }
        val body = RegistrationJson.encodeToString(AvatarUploadUrlRequest(contentLength))
        return call(HttpMethod.POST, AVATAR_UPLOAD_URL_PATH, body) { response ->
            if (response.status !in HTTP_OK) return@call common(response.status)
            val slot =
                parse(response) { RegistrationJson.decodeFromString<AvatarUploadUrlResponse>(it) }
                    ?: return@call invalid()
            val ownKey = Regex("^avatars/${Regex.escape(selfAci.lowercase(Locale.ROOT))}/[A-Za-z0-9_-]{22}$")
            val fits =
                ownKey.matches(slot.avatarKey) &&
                    slot.uploadUrl.startsWith(HTTPS) &&
                    slot.uploadHeaders.contentLength == contentLength.toString()
            if (!fits) return@call invalid()
            ProfileResult.Success(
                AvatarSlot(slot.avatarKey, slot.uploadUrl, mapOf(CONTENT_LENGTH to slot.uploadHeaders.contentLength)),
            )
        }
    }

    // detekt ReturnCount: one guard clause per field that must have the contract's shape.
    @Suppress("ReturnCount")
    private fun decodeProfile(response: HttpResponse): ProfileResult<FetchedProfile?> {
        val profile = parse(response) { RegistrationJson.decodeFromString<ProfileResponse>(it) } ?: return invalid()
        val name = unb64(profile.nameCiphertext) ?: return invalid()
        val about = unb64(profile.aboutCiphertext) ?: return invalid()
        val url = profile.avatarUrl
        if (url != null && !url.startsWith(HTTPS)) return invalid()
        // MSGR-33.6: a malformed flags field is an empty array (unreadable, so no dot), never InvalidResponse: it must
        // not hide the name the same reply carries.
        val flags = profile.flagsCiphertext?.let { unb64(it) ?: ByteArray(0) }
        return ProfileResult.Success(FetchedProfile(name, about, url, flags))
    }

    private fun invalid(): ProfileFailure {
        logger?.warn(LOG_TAG, "profile_response_invalid")
        return ProfileFailure.InvalidResponse
    }

    private fun <T> call(
        method: HttpMethod,
        path: String,
        jsonBody: String?,
        map: (HttpResponse) -> ProfileResult<T>,
    ): ProfileResult<T> {
        val response =
            try {
                transport.execute(HttpRequest(method, path, jsonBody, authenticated = true))
            } catch (_: IOException) {
                return ProfileFailure.NetworkUnavailable
            }
        return map(response)
    }

    private fun common(status: Int): ProfileFailure = when (status) {
        HTTP_UNAUTHORIZED -> ProfileFailure.Unauthorized
        HTTP_TOO_MANY_REQUESTS -> ProfileFailure.RateLimited
        else -> ProfileFailure.Rejected(status)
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
        /** PUT /profile, and the prefix of GET /profile/{aci}. */
        const val PATH = "/profile"

        /** POST route for an avatar upload slot. */
        const val AVATAR_UPLOAD_URL_PATH = "/profile/avatar/upload-url"

        private const val LOG_TAG = "msgr.profile"
        private const val HTTPS = "https://"
        private const val CONTENT_LENGTH = "content-length"
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_TOO_MANY_REQUESTS = 429
        private val HTTP_OK = 200..299

        /** An account id: a UUID, compared lower-cased. */
        internal val ACI = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

        private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

        private fun unb64(value: String): ByteArray? = try {
            Base64.getDecoder().decode(value).takeIf { it.isNotEmpty() }
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
