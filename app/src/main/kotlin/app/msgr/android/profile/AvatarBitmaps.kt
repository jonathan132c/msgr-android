package app.msgr.android.profile

import android.content.Context
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.msgr.android.log.MsgrLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Contacts' avatars for display (MSGR-2.14-ANDROID): decrypted from [EncryptedAvatarStore] into memory only, decoded
 * by [AvatarImage], and kept in the process-wide [ContactAvatars] cache keyed by (account, fetchedAt), so the chat list
 * and the conversation header share one decode per picture and a refetched picture replaces the old one.
 */
object AvatarBitmaps {
    /** The one decoded-avatar cache. */
    val cache = ContactAvatars<ImageBitmap>()

    /**
     * The avatars of [versions] (account to fetchedAt, from ProfileDao.avatarVersions), decoded on [io]; an account
     * whose file is missing or unreadable is simply absent, so its tile shows initials. Never throws but cancellation.
     */
    suspend fun load(
        context: Context,
        versions: Map<String, Long>,
        io: CoroutineDispatcher = Dispatchers.IO,
    ): Map<String, ImageBitmap> {
        if (versions.isEmpty()) return emptyMap()
        val store = EncryptedAvatarStore(context)
        return withContext(io) {
            buildMap {
                versions.forEach { (aci, version) -> decode(store, aci, version)?.let { put(aci, it) } }
            }
        }
    }

    private fun decode(
        store: EncryptedAvatarStore,
        aci: String,
        version: Long,
    ): ImageBitmap? = try {
        cache.get(aci, version) { store.read(aci)?.let(AvatarImage::decode)?.asImageBitmap() }
    } catch (e: CancellationException) {
        throw e
    } catch (
        // detekt TooGenericExceptionCaught: Keystore, I/O or a malformed account id; that tile shows initials.
        @Suppress("TooGenericExceptionCaught") e: Exception,
    ) {
        MsgrLogger.error(LOG_TAG, "avatar_decode_failed", e)
        null
    }

    private const val LOG_TAG = "msgr.profile"
}
