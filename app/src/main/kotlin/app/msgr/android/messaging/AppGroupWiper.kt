package app.msgr.android.messaging

import android.content.Context
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.notify.MessageNotifier
import app.msgr.core.groups.GroupStore
import app.msgr.core.groups.GroupWipe
import app.msgr.core.groups.GroupWiper

/**
 * MSGR-33.13-ANDROID: the app's ONE group-wipe entry point ([GroupRuntime.wipe]; the later Disband action reuses it).
 * msgr.db's one-transaction [GroupStore.wipeGroup] first; only once it committed are the deleted messages' attachment
 * files (filesDir/attachments/<messageId>/) deleted and the conversation's notifications cancelled — files before rows
 * would leave rows pointing at nothing if the transaction rolled back. A group no longer held changes nothing.
 *
 * Blocking: runs on the caller's thread (the protocol lock's IO thread); [store] hops onto msgr.db's single writer.
 */
internal class AppGroupWiper(
    private val store: GroupStore,
    private val deleteFiles: (messageId: String) -> Unit,
    private val cancelNotifications: (conversationId: String) -> Unit,
) : GroupWiper {
    override fun wipe(groupId: String): GroupWipe? {
        val wiped = store.wipeGroup(groupId) ?: return null
        wiped.messageIds.forEach(deleteFiles)
        cancelNotifications(wiped.conversationId)
        return wiped
    }

    /** The production wiring. */
    companion object {
        /** Over [store], [app]'s encrypted attachment directory and the message notifications. */
        fun of(
            app: Context,
            store: GroupStore,
        ): AppGroupWiper {
            val files = EncryptedAttachmentStore(app)
            return AppGroupWiper(store, files::deleteMessage) { MessageNotifier.cancel(app, it) }
        }
    }
}
