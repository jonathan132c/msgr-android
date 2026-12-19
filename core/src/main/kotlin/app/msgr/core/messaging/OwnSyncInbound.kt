package app.msgr.core.messaging

import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.log.Logger
import app.msgr.core.screenshots.RequirementDirection
import app.msgr.core.screenshots.ScreenshotInbound
import java.util.UUID

/**
 * What [MessageReceiver] does with a document from this account's OWN other devices (split out of it for the
 * file-size cap; MSGR-3.22-ANDROID): the 1:1 `sentSync` (MSGR-7.2-ANDROID), the group copy of a sent text, and the
 * rule for an own document this build cannot read. Only the own aci may tell this account what it sent, so every
 * entry point refuses any other source with [ReceiveResult.Ignored] and stores nothing. Logs event names only.
 */
// detekt LongParameterList: the collaborators MessageReceiver already held, each a distinct seam; none is optional.
@Suppress("LongParameterList")
internal class OwnSyncInbound(
    private val messages: MessageStore,
    private val selfAci: String,
    private val groups: GroupInbound?,
    private val screenshots: ScreenshotInbound?,
    private val wasDisbanded: (peerAci: String, timestamp: Long) -> Boolean,
    private val withPreview: (MessageRow, Content.Text) -> MessageRow,
    private val logger: Logger?,
) {
    /**
     * [sync] from [source]: the wrapped text becomes an outgoing row, status sent, in the conversation with
     * [Content.SentSync.destinationAci]; MSGR-33.9-ANDROID: a wrapped screenshotPolicy is this account's own
     * requirement. Anything else, or from any other aci, is ignored.
     */
    // detekt ReturnCount: the own-device screenshot policy, then the text-only guard, each a typed early result.
    @Suppress("ReturnCount")
    fun onSentSync(
        source: String,
        sync: Content.SentSync,
        now: Long,
        guid: String,
    ): ReceiveResult {
        val inner = ContentCodec.decodeJson(sync.content)
        if (source == selfAci && inner is Content.ScreenshotPolicy) {
            return screenshots?.onSyncedPolicy(sync.destinationAci, inner, now, guid) ?: ReceiveResult.Ignored
        }
        if (source != selfAci || inner !is Content.Text || wasDisbanded(sync.destinationAci, inner.timestamp)) {
            return ReceiveResult.Ignored
        }
        val conversation = messages.directConversation(sync.destinationAci, now)
        val row =
            MessageRow(
                id = UUID.randomUUID().toString(),
                conversationId = conversation.id,
                senderAci = selfAci,
                sentAt = inner.timestamp,
                receivedAt = now,
                body = inner.body,
                status = MessageStatus.Sent,
                quote = inner.quote,
            ).let { withPreview(it, inner) }.let { ExpiryRules.outgoing(it, inner.expireTimerSeconds) }
        val stored = messages.insertMessage(row, incoming = false, envelopeGuid = guid)
        screenshots?.onTextField(RequirementDirection.Mine, sync.destinationAci, inner)
        // A synced outgoing row counts down from its sent_at at once (MSGR-11.26-ANDROID: the expiry job must hear).
        return if (stored) ReceiveResult.Stored(row.id, row.expireAt != null) else ReceiveResult.Duplicate
    }

    /**
     * MSGR-3.22-ANDROID: the own device's copy of a GROUP text (iOS "Group sent sync", desktop `groupSentSync`). A text
     * goes to [GroupInbound.onGroupSentSync], which stores it as a sent row only in a group on record that this account
     * is an active member of; any other nested document, a source that is not this account, or no group half is ignored
     * — never filed as a 1:1 chat.
     */
    fun onGroupSentSync(
        source: String,
        sync: Content.GroupSentSync,
        now: Long,
        guid: String,
    ): ReceiveResult {
        val inner = ContentCodec.decodeJson(sync.content)
        val inbound = groups
        if (source != selfAci || inner !is Content.Text || inbound == null) {
            logger?.info(TAG, "group_sent_copy_ignored")
            return ReceiveResult.Ignored
        }
        return inbound.onGroupSentSync(sync.groupId, inner, now, guid)
    }

    /**
     * A document from this account's own device that this build cannot read (an account-state or linked-state kind of
     * another client, say) is acknowledged and stores nothing — the same exception a story has — instead of becoming a
     * body-less "Unsupported message" row in Note to Self, which only this account's other devices could have caused.
     */
    fun ignoreUnreadable(): ReceiveResult {
        logger?.info(TAG, "own_sync_unreadable_ignored")
        return ReceiveResult.Ignored
    }

    private companion object {
        const val TAG = "msgr.receive"
    }
}
