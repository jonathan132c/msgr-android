package app.msgr.core.groups

import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.MessageStore
import app.msgr.core.screenshots.ScreenshotPrivacy
import java.util.UUID

/**
 * The two system rows a group's screenshot requirement leaves (MSGR-33.9-ANDROID, part 6 (b)), split out of
 * [GroupManager]:
 *
 * - the admin who changed it writes ONE outgoing [MessageKind.GroupScreenshotPolicy] row, which reads "You required
 *   screenshot blocking" (or "You stopped …");
 * - every other device — and an admin's second device — writes ONE system row when a fetched snapshot's flag differs
 *   from the one on record ([changed]): "Screenshot blocking is now required in this group" (or "no longer"). Its
 *   sender is the group id, which is never an account, so it can never read as this account's own.
 *
 * Both are unread-neutral for the admin (outgoing); the members' row is a plain incoming system row with no status, so
 * no read receipt names it. A first adopt of a group, or a fetch that shows the value on record, writes none.
 */
internal object GroupScreenshotRows {
    /**
     * True when [snapshotFlag] is a CHANGE of the flag on [existing]. A group with no record yet, or only the
     * placeholder a link join saves before its first fetch (revision 0), has no earlier value to change from — so a
     * newly joined group that already requires blocking writes no row.
     */
    fun changed(
        existing: GroupRecord?,
        snapshotFlag: Boolean,
    ): Boolean = existing != null && existing.revision > 0 && existing.blockScreenshotters != snapshotFlag

    /** The system row a member's device writes after a fetch showed the flag turn [required]. */
    fun memberRow(
        messages: MessageStore,
        groupId: String,
        required: Boolean,
        now: Long,
    ) {
        messages.insertMessage(row(groupId, groupId, required, now, status = null), incoming = true)
    }

    /** The admin's own outgoing row after its PATCH turned the flag [required]. */
    fun adminRow(
        messages: MessageStore,
        groupId: String,
        selfAci: String,
        required: Boolean,
        now: Long,
    ) {
        messages.insertMessage(row(groupId, selfAci, required, now, MessageStatus.Sent), incoming = false)
    }

    private fun row(
        groupId: String,
        senderAci: String,
        required: Boolean,
        now: Long,
        status: MessageStatus?,
    ) = MessageRow(
        id = UUID.randomUUID().toString(),
        conversationId = groupId,
        senderAci = senderAci,
        sentAt = now,
        receivedAt = now,
        body = ScreenshotPrivacy.body(required),
        status = status,
        kind = MessageKind.GroupScreenshotPolicy,
    )
}
