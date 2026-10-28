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
 * by [AvatarImage], and kept in the process-wide [ContactAvatars] cache keyed by (account, version), so the chat list
 * and the conversation header share one decode per picture and a refetched picture replaces the old one.
 */
object AvatarBitmaps {
    /**
     * The one decoded-avatar cache, byte-budgeted by each bitmap's ARGB_8888 pixel bytes (MSGR-11.52-ANDROID): width x
     * height x 4, from the Compose type alone so the sizer needs no Android Bitmap.
     */
    val cache = ContactAvatars<ImageBitmap>(sizeOf = { it.width.toLong() * it.height * BYTES_PER_ARGB_PIXEL })

    /**
     * [aci]'s avatar at [version] (from ProfileDao.avatarVersions), decoded on [io] unless cached; null
     * when the file is missing or unreadable, so the tile shows initials. One account per call: each caller (a visible
     * chat-list row, the conversation header) asks only for what it draws, so the decoded set stays within the cache's
     * capacity. Never throws but cancellation.
     */
    suspend fun load(
        context: Context,
        aci: String,
        version: Long,
        io: CoroutineDispatcher = Dispatchers.IO,
    ): ImageBitmap? {
        cache.peek(aci, version)?.let { return it }
        val store = EncryptedAvatarStore(context)
        return withContext(io) { decode(store, aci, version) }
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
    private const val BYTES_PER_ARGB_PIXEL = 4L
}
