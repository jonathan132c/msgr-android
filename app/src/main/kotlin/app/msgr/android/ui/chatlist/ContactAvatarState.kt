package app.msgr.android.ui.chatlist

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.ProfileDao
import app.msgr.android.log.MsgrLogger
import app.msgr.android.profile.AvatarBitmaps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

/**
 * Contacts' decoded profile pictures by account (MSGR-2.14-ANDROID), for the chat list:
 * msgr.db's [ProfileDao.avatarVersions] is re-read after every profile write — a fetch that brought a new or changed
 * picture, or removed one — and each version is decoded off the main thread through [AvatarBitmaps]. Empty while
 * msgr.db opens or when it cannot be opened (logged as an event), so every tile shows initials then.
 */
@Composable
fun rememberContactAvatars(): Map<String, ImageBitmap> {
    val context = LocalContext.current.applicationContext
    val avatars by produceState(initialValue = emptyMap<String, ImageBitmap>(), context) {
        val dao = openProfileDao(context) ?: return@produceState
        dao.avatarVersions.collect { versions -> value = AvatarBitmaps.load(context, versions) }
    }
    return avatars
}

private suspend fun openProfileDao(context: Context): ProfileDao? = try {
    withContext(MsgrDb.dispatcher) { MsgrDb.get(context).profiles }
} catch (e: CancellationException) {
    throw e
} catch (
    // detekt TooGenericExceptionCaught: any open failure (SQLCipher, Keystore, I/O) is reported the same way.
    @Suppress("TooGenericExceptionCaught") e: Exception,
) {
    MsgrLogger.error(LOG_TAG, "avatar_db_open_failed", e)
    null
}

private const val LOG_TAG = "msgr.chatlist"
