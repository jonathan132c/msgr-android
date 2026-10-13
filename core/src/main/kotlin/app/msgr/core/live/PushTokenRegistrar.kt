package app.msgr.core.live

import app.msgr.core.keys.MsgrPreKeyStore
import app.msgr.core.keys.PreKeyManager
import app.msgr.core.log.Logger
import app.msgr.core.messaging.MessagingJson
import app.msgr.core.messaging.PushTokenRequest
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpTransport
import java.io.IOException

/** What one [PushTokenRegistrar.sync] did (MSGR-3.7-ANDROID). */
sealed interface PushSyncResult {
    /** The server already holds this token (key_meta push_token matches); nothing was sent. */
    data object Unchanged : PushSyncResult

    /** PUT /accounts/push answered 204 and key_meta now holds the token. */
    data object Registered : PushSyncResult

    /** The server answered [status] (null: no answer); key_meta is untouched, so the next trigger retries. */
    data class Failed(
        val status: Int?,
    ) : PushSyncResult
}

/**
 * Keeps the server's copy of this device's FCM token current (MSGR-3.7-ANDROID): compares the token Firebase reports
 * with key_meta push_token ([PreKeyManager.META_PUSH_TOKEN]) and sends PUT /accounts/push {platform: "fcm", token}
 * only when they differ, recording the token only once the server answered 204. Runs on FirebaseMessagingService's
 * onNewToken and on every app start. Never logs the token.
 */
class PushTokenRegistrar(
    private val store: MsgrPreKeyStore,
    private val transport: HttpTransport,
    private val logger: Logger? = null,
) {
    /** Registers [current] with the server unless it already holds it. Never throws [IOException]. */
    // detekt ReturnCount: each early return is one typed PushSyncResult (unchanged, offline, refused).
    @Suppress("ReturnCount")
    fun sync(current: String): PushSyncResult {
        if (store.readMeta(PreKeyManager.META_PUSH_TOKEN) == current) return PushSyncResult.Unchanged
        val body = MessagingJson.encodeToString(PushTokenRequest(platform = PLATFORM_FCM, token = current))
        val response =
            try {
                transport.execute(HttpRequest(HttpMethod.PUT, PUSH_PATH, body, authenticated = true))
            } catch (_: IOException) {
                logger?.warn(TAG, "push_token_offline")
                return PushSyncResult.Failed(null)
            }
        if (response.status != HTTP_NO_CONTENT) {
            logger?.warn(TAG, "push_token_unexpected_status")
            return PushSyncResult.Failed(response.status)
        }
        store.writeMeta(PreKeyManager.META_PUSH_TOKEN, current)
        return PushSyncResult.Registered
    }

    private companion object {
        const val TAG = "msgr.push"
        const val PUSH_PATH = "/accounts/push"
        const val PLATFORM_FCM = "fcm"
        const val HTTP_NO_CONTENT = 204
    }
}
