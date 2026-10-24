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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

/**
 * Contacts' profile-picture versions by account (MSGR-2.14-ANDROID), for the chat list: msgr.db's
 * [ProfileDao.avatarVersions] (account to version), re-read after every profile write — a fetch that brought a new or
 * changed picture, or removed one. Versions only, nothing decoded: each row decodes its own peer's picture through
 * [rememberContactAvatar] while it is composed, so the decoded set follows the visible rows, not every contact. Empty
 * while msgr.db opens or when it cannot be opened (logged as an event), so every tile shows initials then.
 */
@Composable
fun rememberAvatarVersions(): Map<String, Long> {
    val context = LocalContext.current.applicationContext
    val versions by produceState(initialValue = emptyMap<String, Long>(), context) {
        val dao = openProfileDao(context) ?: return@produceState
        dao.avatarVersions.distinctUntilChanged().collect { value = it }
    }
    return versions
}

/**
 * [aci]'s decoded picture at [version] (null: no picture), decoded off the main thread through [AvatarBitmaps] when
 * the row is composed and again only when its version changes — a profile write about someone else re-emits the
 * versions map but leaves this row's key, and so its bitmap, alone. Starts from the cache, so a row scrolled back into
 * view does not flash initials.
 */
@Composable
fun rememberContactAvatar(
    aci: String,
    version: Long?,
): ImageBitmap? {
    val context = LocalContext.current.applicationContext
    val avatar by produceState(initialValue = version?.let { AvatarBitmaps.cache.peek(aci, it) }, aci, version) {
        value = version?.let { AvatarBitmaps.load(context, aci, it) }
    }
    return avatar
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
