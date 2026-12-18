package app.msgr.android.ui.chatlist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.Messaging
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.screenshots.ScreenshotPrivacy
import app.msgr.core.settings.Settings
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import app.msgr.android.ui.nav.openSettings as openPrivacySettings

/**
 * The ids of the chat-list rows locked on this phone (MSGR-33.9-ANDROID, part 5), read live from msgr.db: the direct
 * chats whose peer requires screenshot blocking, the groups whose flag is on, and the Block screenshots setting —
 * unread counts as allowing, so a required chat never shows a preview before the setting is known. The rule is :core's
 * [ScreenshotPrivacy.lockedChats]. A requirement that has not been read yet (null) fails closed the same way: until
 * msgr.db has answered, every direct or group row shows the locked line, never its preview, draft or typing — and
 * stays so if msgr.db cannot be opened at all.
 */
@Composable
internal fun rememberLockedChats(rows: List<ConversationRow>?): Set<String> {
    val context = LocalContext.current.applicationContext
    val db by produceState<MsgrDb?>(initialValue = null, context) {
        value =
            Messaging.guarded("chat_list_lock_db_open_failed") {
                withContext(MsgrDb.dispatcher) { MsgrDb.get(context) }
            }
    }
    val settings by produceState<Settings?>(initialValue = null, context) { value = openPrivacySettings(context) }
    val peers by remember(db) { db?.screenshots?.requiredPeers ?: flowOf(null) }.collectAsState(null)
    val groups by remember(db) { db?.groups?.blockingGroups ?: flowOf(null) }.collectAsState(null)
    val setting by remember(settings) {
        settings?.blockScreenshots?.map<Boolean, Boolean?> { it } ?: flowOf(null)
    }.collectAsState(initial = null)
    return remember(rows, peers, groups, setting) {
        ScreenshotPrivacy.lockedChats(rows.orEmpty(), peers, groups, setting)
    }
}
