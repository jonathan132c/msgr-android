package app.msgr.android.notify

import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.screenshots.ScreenshotPrivacy
import kotlinx.coroutines.withContext

/**
 * Whether a conversation is LOCKED on this phone (MSGR-33.9-ANDROID, part 5), for the code that builds a notification,
 * an in-app banner or a reaction notice: the chat requires screenshot blocking — a direct chat's peer requires it, or
 * the group's flag is on — while the Block screenshots setting is off (or not read yet: fail closed, via
 * [ScreenshotPrivacy.locked]). A locked chat renders no message content, preview or sender text.
 */
internal object ConversationLock {
    /** Whether [conversation] itself requires screenshot blocking, read from [db] in one short hop. */
    suspend fun requires(
        db: MsgrDb,
        conversation: ConversationRow,
    ): Boolean = withContext(MsgrDb.dispatcher) {
        when (conversation.kind) {
            ConversationKind.Direct -> conversation.peerAci?.let { db.screenshots.theirs(it) } == true
            // The one column, not the group record and its roster: this runs for every incoming group message.
            ConversationKind.Group -> db.groups.blocksScreenshotters(conversation.id)
            ConversationKind.Self -> false
        }
    }

    /** [requires] together with the device's [blockScreenshots] setting (null: not read yet, counts as allowing). */
    suspend fun locked(
        runtime: MessagingRuntime,
        conversation: ConversationRow,
        blockScreenshots: Boolean?,
    ): Boolean = ScreenshotPrivacy.locked(blockScreenshots, requires(runtime.db, conversation))
}
