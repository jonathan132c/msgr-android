package app.msgr.android.notify

import android.content.Context
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.Messaging
import app.msgr.core.screenshots.ScreenshotPrivacy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Notifications already in the shade for a chat that has just become LOCKED on this phone (MSGR-33.9-ANDROID, part 5:
 * a locked chat shows no notification text). [MessageNotifier.onOutcome] checks the lock only when it posts, so a
 * detailed notification posted earlier would otherwise keep showing its sender and text after a screenshotPolicy on,
 * a text that relearns the requirement, a group flag turned on, or Block screenshots turned off. [follow] (started by
 * Messaging.build) calls [redact] whenever one of those inputs changes; each shown notification whose chat is now
 * locked is re-posted generic through [MessageNotifier.redactShown] (original time kept, no second alert), and every
 * other chat's is left as it was. Nothing is logged.
 */
internal object LockedNotifications {
    /**
     * Calls [redact] on [scope] whenever a lock input changes: the Block screenshots setting
     * ([blockScreenshotsChanges], the runtime's one settings follower), a peer's requirement of this account, or a
     * group's flag. Each emits its
     * current value first, so the notifications shown when the runtime starts are checked once too.
     */
    fun follow(
        context: Context,
        db: MsgrDb,
        blockScreenshotsChanges: Flow<Boolean>,
        scope: CoroutineScope,
    ) {
        scope.launch {
            combine(blockScreenshotsChanges, db.screenshots.requiredPeers, db.groups.blockingGroups) { setting, _, _ ->
                setting
            }.collect { Messaging.guarded("screenshot_notification_redact_failed") { redact(context, db, it) } }
        }
    }

    /**
     * Redacts the shown notifications of the chats locked under [blockScreenshots]; the chats are read from [db] in one
     * short hop. A chat that is gone counts as locked, as [MessageNotifier.onOutcome] treats one it cannot read.
     */
    suspend fun redact(
        context: Context,
        db: MsgrDb,
        blockScreenshots: Boolean?,
    ) {
        val shown = shownTagged(context).mapNotNull { it.tag }.toSet()
        if (shown.isEmpty()) return
        val locked =
            withContext(MsgrDb.dispatcher) {
                shown.filterTo(mutableSetOf()) { id ->
                    val conversation = db.conversations.conversationNow(id)
                    conversation == null ||
                        ScreenshotPrivacy.locked(blockScreenshots, ConversationLock.requires(db, conversation))
                }
            }
        if (locked.isNotEmpty()) MessageNotifier.redactShown(context) { it in locked }
    }
}
