package app.msgr.core.config

import app.msgr.core.log.Logger
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpTransport
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.io.IOException

/** The `media` block of GET /v1/config (MSGR-31.1-SERVER): what the client needs for sending media. */
data class MediaConfig(
    val hdDefault: Boolean,
)

/** Outcome of [ConfigClient.fetch]: the media config, or a [ConfigFailure] carrying nothing from the reply. */
sealed interface ConfigResult {
    /** A 2xx reply that carries a boolean `media.hdDefault`. */
    data class Success(
        val media: MediaConfig,
    ) : ConfigResult
}

/** Why no config is available; the caller keeps whatever it cached. */
sealed interface ConfigFailure : ConfigResult {
    /** No HTTP response arrived. */
    data object NetworkUnavailable : ConfigFailure

    /** 401: the device credential was refused. */
    data object Unauthorized : ConfigFailure

    /** A 2xx outside the wire contract (not JSON, no `media`, no boolean `hdDefault`). */
    data object InvalidResponse : ConfigFailure

    /** Any other status. */
    data class Rejected(
        val status: Int,
    ) : ConfigFailure
}

/**
 * GET /config (MSGR-31.7-ANDROID, served by MSGR-31.1-SERVER): one authenticated request with no body, read for
 * `media.hdDefault`. Unknown keys are ignored so the server can add settings, but a missing or non-boolean `hdDefault`
 * is [ConfigFailure.InvalidResponse] — a field the client cannot read never turns HD on or off by accident. Blocking,
 * so callers run it off the main thread. A failure logs the event name `config_fetch_failed` only: never the reply, its
 * status text or the account.
 */
class ConfigClient(
    private val transport: HttpTransport,
    private val logger: Logger? = null,
) {
    /** One GET /config. */
    fun fetch(): ConfigResult {
        val result = request()
        if (result is ConfigFailure) logger?.warn(TAG, "config_fetch_failed")
        return result
    }

    private fun request(): ConfigResult {
        val response =
            try {
                transport.execute(HttpRequest(HttpMethod.GET, CONFIG_PATH, jsonBody = null, authenticated = true))
            } catch (_: IOException) {
                return ConfigFailure.NetworkUnavailable
            }
        return when (response.status) {
            in HTTP_OK -> parse(response.body)
            HTTP_UNAUTHORIZED -> ConfigFailure.Unauthorized
            else -> ConfigFailure.Rejected(response.status)
        }
    }

    private fun parse(body: String): ConfigResult {
        val hd =
            try {
                val media = (Json.parseToJsonElement(body) as? JsonObject)?.get("media") as? JsonObject
                val flag = media?.get("hdDefault") as? JsonPrimitive
                // A quoted "true" is a string, not a boolean: refused rather than read.
                flag?.takeIf { !it.isString }?.booleanOrNull
            } catch (_: SerializationException) {
                null
            }
        return if (hd == null) ConfigFailure.InvalidResponse else ConfigResult.Success(MediaConfig(hd))
    }

    /** The route. */
    companion object {
        /** The config route, relative to the versioned base. */
        const val CONFIG_PATH = "/config"

        private val HTTP_OK = 200..299
        private const val HTTP_UNAUTHORIZED = 401
        private const val TAG = "msgr.config"
    }
}
