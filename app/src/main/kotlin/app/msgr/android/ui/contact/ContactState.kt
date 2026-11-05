package app.msgr.android.ui.contact

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.ProfileDao
import app.msgr.android.log.MsgrLogger
import app.msgr.core.profile.ContactProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext

/**
 * What msgr.db knows about [peerAci] — profile name, username and (MSGR-18.4-ANDROID) the private nickname — re-read
 * after every profile or nickname write, so the contact profile and Verify safety number follow a save at once; null
 * while unknown, while msgr.db opens, or when it cannot be opened (logged).
 */
@Composable
internal fun rememberContact(peerAci: String?): ContactProfile? {
    val context = LocalContext.current.applicationContext
    val profiles by produceState<ProfileDao?>(initialValue = null, context) { value = openProfiles(context) }
    val contact by remember(profiles, peerAci) {
        val dao = profiles
        if (dao != null && peerAci != null) dao.contactChanges(peerAci) else flowOf(null)
    }.collectAsState(initial = null)
    return contact
}

/** msgr.db's [ProfileDao], opened off the main thread; null while it opens or when it cannot be opened (logged). */
private suspend fun openProfiles(context: Context): ProfileDao? = try {
    withContext(MsgrDb.dispatcher) { MsgrDb.get(context).profiles }
} catch (e: CancellationException) {
    throw e
} catch (
    // detekt TooGenericExceptionCaught: any open failure (SQLCipher, Keystore, I/O) is reported the same way.
    @Suppress("TooGenericExceptionCaught") e: Exception,
) {
    MsgrLogger.error(LOG_TAG, "contact_db_open_failed", e)
    null
}

/**
 * msgr.db's [ConversationDao] for the contact profile (MSGR-11.90-ANDROID: ContactProfileRoute's load seam), opened
 * off the main thread; null when it cannot be opened (logged), which the route shows as an error with "Try again".
 */
internal suspend fun openConversations(context: Context): ConversationDao? = try {
    withContext(MsgrDb.dispatcher) { MsgrDb.get(context).conversations }
} catch (e: CancellationException) {
    throw e
} catch (
    // detekt TooGenericExceptionCaught: any open failure (SQLCipher, Keystore, I/O) is reported the same way.
    @Suppress("TooGenericExceptionCaught") e: Exception,
) {
    MsgrLogger.error(LOG_TAG, "contact_conversations_open_failed", e)
    null
}

private const val LOG_TAG = "msgr.contact"
