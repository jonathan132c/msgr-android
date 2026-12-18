package app.msgr.android.profile

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.ProfileDao
import app.msgr.android.log.MsgrLogger
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.profile.ScreenshotWarning
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

/**
 * The accounts whose stored screenshot flag opened to true (MSGR-33.6-ANDROID): msgr.db's
 * [ProfileDao.screenshotFlags], re-read after every profile write, so a flag a fetch just stored shows (or clears) the
 * warning dot on every composed avatar without the screen reopening. Empty while msgr.db opens or when it cannot be
 * opened (logged as an event), so an unread flag shows no dot — never a default of "allowed".
 */
@Composable
fun rememberScreenshotFlags(): Set<String> {
    val context = LocalContext.current.applicationContext
    val flags by produceState(initialValue = emptySet<String>(), context) {
        val dao = openProfileDao(context) ?: return@produceState
        dao.screenshotFlags.distinctUntilChanged().collect { value = it }
    }
    return flags
}

/**
 * Whether the dot shows on [peerAci]'s avatar in a conversation of [kind] (MSGR-33.6-ANDROID): [ScreenshotWarning]'s
 * one rule over [rememberScreenshotFlags], so a group or Note to Self never does. Follows msgr.db while it is open.
 */
@Composable
fun rememberPeerScreenshotsAllowed(
    kind: ConversationKind?,
    peerAci: String?,
): Boolean = ScreenshotWarning.shows(kind ?: ConversationKind.Direct, peerAci, rememberScreenshotFlags())

private suspend fun openProfileDao(context: Context): ProfileDao? = try {
    withContext(MsgrDb.dispatcher) { MsgrDb.get(context).profiles }
} catch (e: CancellationException) {
    throw e
} catch (
    // detekt TooGenericExceptionCaught: any open failure (SQLCipher, Keystore, I/O) is reported the same way.
    @Suppress("TooGenericExceptionCaught") e: Exception,
) {
    MsgrLogger.error(LOG_TAG, "screenshot_flags_db_open_failed", e)
    null
}

private const val LOG_TAG = "msgr.profile"
