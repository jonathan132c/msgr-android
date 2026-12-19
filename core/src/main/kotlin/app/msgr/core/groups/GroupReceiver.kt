package app.msgr.core.groups

import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.content.UnsupportedKinds
import app.msgr.core.log.Logger
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.DecryptFailure
import app.msgr.core.messaging.ExpiryRules
import app.msgr.core.messaging.GroupInbound
import app.msgr.core.messaging.IncomingEnvelope
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.StoredAttachment
import app.msgr.core.messaging.StoryInbound
import app.msgr.core.messaging.StoryRefusal
import app.msgr.core.messaging.TypingScope
import app.msgr.core.messaging.TypingState
import app.msgr.core.messaging.attachmentKind
import org.signal.libsignal.protocol.DuplicateMessageException
import org.signal.libsignal.protocol.InvalidKeyException
import org.signal.libsignal.protocol.InvalidMessageException
import org.signal.libsignal.protocol.InvalidVersionException
import org.signal.libsignal.protocol.LegacyMessageException
import org.signal.libsignal.protocol.NoSessionException
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.groups.GroupCipher
import org.signal.libsignal.protocol.groups.GroupSessionBuilder
import org.signal.libsignal.protocol.message.SenderKeyDistributionMessage
import org.signal.libsignal.protocol.state.SignalProtocolStore
import java.util.Base64
import java.util.UUID

/**
 * Sender-key group messaging, receiving side (MSGR-6.2-ANDROID), all cryptography libsignal's:
 *
 * - a groupKey document is checked against the relay (GET /groups/{id}: the sender must be an active member, and the
 *   key must open the current state) and then adopted — roster, permissions, revision, the decrypted state, and the
 *   group conversation titled by its name. A key older than the revision on record, or one that cannot be checked
 *   because GET /groups/{id} failed, is ignored and never stored;
 * - a senderKeyDistribution document is processed with GroupSessionBuilder, so that member's group messages open;
 * - a group-tagged envelope is decrypted with GroupCipher under the sender's sender key and stored in the group's
 *   conversation (whose id is the group id). A sender not on the roster on record triggers one re-read of the roster;
 *   still not a member, the envelope is ignored. A text that lists this account in `mentions` is stored with
 *   [MessageRow.mentionsSelf], which puts the "@" badge and "@you" on the chat-list row;
 * - a group attachment (MSGR-6.14-ANDROID, MSGR-6.12-IOS's contract) is stored there too, its files Pending and
 *   downloaded after the ack like a 1:1 attachment — only when its document's groupId names this same group;
 * - a typing document naming the group (MSGR-22.1-ANDROID) updates that group's entry in the shared [TypingState] —
 *   never a row — and a stored message from a member clears that member's entry;
 * - a story (MSGR-23.2-ANDROID) goes to the same [StoryInbound] gate as a 1:1 one, never a row;
 * - a groupDisband (MSGR-33.13-ANDROID) is confirmed by GET /groups/{id} and wipes the group only on 404
 *   ([onGroupDisband]); a group envelope for a wiped group finds no record, its refresh answers 404, and it is
 *   acknowledged and dropped with no row written.
 *
 * Group messages send no delivery receipts (each would be one 1:1 send per member). Blocking and NOT thread-safe.
 */
// detekt LongParameterList: each collaborator is a distinct seam the tests replace.
// ReturnCount: each handler is a guard-clause sequence ending in one typed result.
// TooManyFunctions: one handler per GroupInbound kind (MSGR-33.13-ANDROID added the disband's) plus their shared steps.
@Suppress("LongParameterList", "ReturnCount", "TooManyFunctions")
class GroupReceiver(
    private val protocol: SignalProtocolStore,
    private val store: GroupStore,
    private val messages: MessageStore,
    private val manager: GroupManager,
    private val client: GroupClient,
    private val selfAci: String,
    private val clock: () -> Long,
    private val logger: Logger? = null,
    /** MSGR-22.1-ANDROID: the shared typing map group typing documents land in; null: they are ignored. */
    private val typing: TypingState? = null,
    /** MSGR-23.2-ANDROID: where a story inside a group envelope goes; null: dropped. */
    private val stories: StoryInbound? = null,
    /** MSGR-33.13-ANDROID: the one group wipe a confirmed groupDisband runs (:app adds files and notifications). */
    private val wiper: GroupWiper = GroupWiper.of(store),
) : GroupInbound {
    /**
     * MSGR-22.1-ANDROID: a typing document naming a group, 1:1 or inside that group's own envelope. It changes the
     * group's entry only when the group is on record (never fetched for it: an unknown groupId changes nothing), not
     * left, and [sourceAci] is an active member of it.
     */
    override fun onGroupTyping(
        sourceAci: String,
        document: Content.Typing,
        at: Long,
    ): ReceiveResult {
        val groupId = document.groupId?.lowercase() ?: return ReceiveResult.Ignored
        val record = store.group(groupId)
        val member = record != null && record.status != GroupStatus.Left && record.roleOf(sourceAci)?.isActive == true
        if (!member) {
            logger?.info(TAG, "group_typing_ignored")
            return ReceiveResult.Ignored
        }
        return applyGroupTyping(groupId, sourceAci, document, at)
    }

    /**
     * MSGR-11.150-ANDROID: files a typing document under group [groupId] for [sourceAci], whom the caller has ALREADY
     * found to be an active member of that group on record — so the group envelope path, which validated the record
     * in [memberRecord], does not read the store a second time.
     */
    private fun applyGroupTyping(
        groupId: String,
        sourceAci: String,
        document: Content.Typing,
        at: Long,
    ): ReceiveResult {
        val state = typing
        if (state == null) {
            logger?.info(TAG, "group_typing_ignored")
            return ReceiveResult.Ignored
        }
        state.onReceived(TypingScope.Group(groupId), sourceAci, document.action, at)
        return ReceiveResult.TypingUpdated
    }

    /**
     * MSGR-3.22-ANDROID: the own device's copy of a group text, stored as this account's own sent row in the group's
     * conversation (status sent, counting down from its sent_at when it has a timer). The group must be on record, not
     * left, with this account an active member; otherwise nothing is created, so a copy can never open a placeholder
     * group. A copy already held under the same timestamp is a [ReceiveResult.Duplicate] (the guid is recorded).
     */
    override fun onGroupSentSync(
        groupId: String,
        text: Content.Text,
        now: Long,
        guid: String,
    ): ReceiveResult {
        val id = groupId.lowercase()
        val record = if (store.isWiped(id)) null else store.group(id)
        if (record == null || record.status == GroupStatus.Left || record.roleOf(selfAci)?.isActive != true) {
            logger?.info(TAG, "group_sent_copy_unknown_group_ignored")
            return ReceiveResult.Ignored
        }
        val conversation = store.groupConversation(id, record.title, record.state?.timerSeconds ?: 0, now)
        val row =
            MessageRow(
                id = UUID.randomUUID().toString(),
                conversationId = conversation.id,
                senderAci = selfAci,
                sentAt = text.timestamp,
                receivedAt = now,
                body = text.body,
                status = MessageStatus.Sent,
                quote = text.quote,
            ).let { ExpiryRules.outgoing(it, text.expireTimerSeconds) }
        val stored = messages.insertMessage(row, incoming = false, envelopeGuid = guid)
        return if (stored) ReceiveResult.Stored(row.id, row.expireAt != null) else ReceiveResult.Duplicate
    }

    override fun onGroupKey(
        sourceAci: String,
        document: Content.GroupKey,
    ): ReceiveResult {
        if (store.isWiped(document.groupId)) return ReceiveResult.Ignored
        val existing = store.group(document.groupId)
        if (existing != null && document.revision < existing.revision) return ReceiveResult.Ignored
        // A key is only ever stored once checked against a fetched snapshot: when the relay cannot be asked (offline,
        // 5xx, 403, 404) the sender's word is all there is, and any 1:1 sender could otherwise replace the key.
        val snapshot =
            (client.fetch(document.groupId) as? GroupOutcome.Fetched)?.snapshot
                ?: return ReceiveResult.Ignored.also { logger?.warn(TAG, "group_key_unverified") }
        val sender = snapshot.members.firstOrNull { it.aci == sourceAci }
        val opens = GroupStateCipher.open(snapshot.stateCiphertext, document.key) != null
        if (sender == null || !sender.role.isActive || !opens) {
            logger?.warn(TAG, "group_key_refused")
            return ReceiveResult.Ignored
        }
        manager.adopt(snapshot, document.key)
        logger?.info(TAG, "group_key_adopted")
        return ReceiveResult.GroupUpdated
    }

    override fun onSenderKeyDistribution(
        sourceAci: String,
        sourceDeviceId: Int,
        document: Content.SenderKeyDistribution,
    ): ReceiveResult {
        if (store.isWiped(document.groupId)) return ReceiveResult.Ignored
        val message =
            try {
                SenderKeyDistributionMessage(document.distributionMessage)
            } catch (_: InvalidMessageException) {
                null
            } catch (_: InvalidVersionException) {
                null
            } catch (_: LegacyMessageException) {
                null
            } catch (_: InvalidKeyException) {
                null
            } ?: return ReceiveResult.Ignored.also { logger?.warn(TAG, "sender_key_unreadable") }
        GroupSessionBuilder(protocol).process(SignalProtocolAddress(sourceAci, sourceDeviceId), message)
        // MSGR-33.13-ANDROID: so a wipe of this group can find this member's sender key, whatever id it rotated to —
        // filed only for a group held here whose roster lists the sender as active, and per (address, device), so a
        // 1:1 sender cannot name another group's distribution id under a group it can get wiped.
        val groupId = document.groupId.lowercase()
        val record = store.group(groupId)
        if (record != null && record.status != GroupStatus.Left && record.roleOf(sourceAci)?.isActive == true) {
            store.recordDistribution(groupId, sourceAci, sourceDeviceId, message.distributionId)
        } else {
            logger?.info(TAG, "sender_key_unfiled")
        }
        return ReceiveResult.GroupUpdated
    }

    /**
     * MSGR-33.13-ANDROID: a groupDisband is never acted on alone. For a group this device holds, GET /groups/{id}
     * decides: 404 wipes it through [wiper] ([ReceiveResult.GroupWiped]); 200, 403 or any other answer drops the
     * document with nothing deleted; no answer (offline, or a 5xx) marks it pending, and [retryPendingDisbands] asks
     * again on the next connect — the 1:1 envelope is acknowledged either way, since its spent ratchet key could not
     * decrypt a redelivery. A group not held is ignored with no request. Nothing here reads or writes a 1:1
     * conversation, a message request or a row, so no notification can follow.
     *
     * MSGR-11.230-ANDROID: each GET is authenticated and blocking under the protocol lock, so before asking, the
     * sender must be an active member on the held record's roster (as for a sender-key distribution), and a group whose
     * disband is already pending is not asked again — [retryPendingDisbands] owns that confirmation, so N copies in
     * one drain cost one timeout, not N. The relay's 404 still alone decides a wipe. Declined: the SKDM gate's
     * `status != Left` sub-clause — a group held read-only after a 403 is never refreshed again, so this document is
     * its only route to a wipe; its last-known roster still has to list the sender. A disband from an admin a stale
     * roster does not list is dropped here; the group still goes on the next 404 from any other group route.
     */
    override fun onGroupDisband(
        sourceAci: String,
        document: Content.GroupDisband,
    ): ReceiveResult {
        val groupId = document.groupId.lowercase()
        val record = store.group(groupId)
        if (record == null) {
            logger?.info(TAG, "group_disband_unknown")
            return ReceiveResult.Ignored
        }
        if (record.roleOf(sourceAci)?.isActive != true) {
            logger?.info(TAG, "group_disband_nonmember")
            return ReceiveResult.Ignored
        }
        // A full-list read: only groups awaiting a disband confirmation are in it, and a keyed lookup would add a
        // store method to every GroupStore for no measurable gain.
        if (groupId in store.disbandsPending()) {
            logger?.info(TAG, "group_disband_already_pending")
            return ReceiveResult.Ignored
        }
        return if (confirmDisband(groupId) == Disband.Wiped) ReceiveResult.GroupWiped else ReceiveResult.Ignored
    }

    /**
     * MSGR-33.13-ANDROID: re-asks GET /groups/{id} for the groupDisbands an earlier connect could not confirm
     * ([GroupStore.disbandsPending]); :app calls it on each connect, before the mailbox drain, under the protocol lock.
     * It stops at the first GET that goes unanswered — the link is bad, so the rest stay pending for the next connect
     * instead of holding the lock and the drain for one more timeout each. Returns how many groups were wiped.
     */
    fun retryPendingDisbands(): Int {
        var wiped = 0
        for (groupId in store.disbandsPending()) {
            when (confirmDisband(groupId)) {
                Disband.Wiped -> wiped++
                Disband.Unanswered -> break
                Disband.Refused -> Unit
            }
        }
        return wiped
    }

    private fun confirmDisband(groupId: String): Disband {
        val answer = client.fetch(groupId)
        val unanswered = answer == GroupFailure.NetworkUnavailable ||
            (answer is GroupFailure.Rejected && answer.status >= HTTP_SERVER_ERROR)
        return when {
            answer == GroupFailure.NotFound -> {
                // GroupClient already told the wiper; this second call is the idempotent no-op that makes the wipe
                // independent of how the client is wired.
                wiper.wipe(groupId)
                logger?.info(TAG, "group_disband_wiped")
                Disband.Wiped
            }
            unanswered -> {
                store.markDisbandPending(groupId)
                logger?.warn(TAG, "group_disband_unconfirmed")
                Disband.Unanswered
            }
            else -> {
                store.clearDisbandPending(groupId)
                logger?.info(TAG, "group_disband_refused")
                Disband.Refused
            }
        }
    }

    /** What one GET /groups/{id} decided for a groupDisband. */
    private enum class Disband { Wiped, Unanswered, Refused }

    override fun onGroupEnvelope(envelope: IncomingEnvelope): ReceiveResult {
        val source = envelope.sourceAci ?: return ReceiveResult.DecryptFailed(DecryptFailure.Malformed)
        val groupId = envelope.groupId?.lowercase() ?: return ReceiveResult.Ignored
        val record = memberRecord(groupId, source) ?: return ReceiveResult.Ignored
        val address = SignalProtocolAddress(source, envelope.sourceDeviceId ?: PRIMARY_DEVICE_ID)
        val plaintext =
            when (val decrypted = decrypt(address, envelope.content)) {
                is Decrypted.Bytes -> decrypted.bytes
                is Decrypted.Failed -> {
                    logger?.warn(TAG, "group_decrypt_failed")
                    return ReceiveResult.DecryptFailed(decrypted.reason)
                }
            }
        val now = clock()
        val content = ContentCodec.decode(plaintext)
        stateOutcome(groupId, source, content, now)?.let { return it }
        val conversation = store.groupConversation(groupId, record.title, record.state?.timerSeconds ?: 0, now)
        val row = rowOf(conversation.id, source, content, envelope.timestamp, now)
        if (!messages.insertMessage(row, incoming = true, envelopeGuid = envelope.guid)) return ReceiveResult.Duplicate
        // MSGR-22.1-ANDROID: a message from a member ends that member's typing in this group, nowhere else.
        typing?.clear(TypingScope.Group(groupId), source)
        return if (row.kind == MessageKind.Unsupported) {
            // MSGR-3.22-ANDROID: say it, with the document's kind from the closed UnsupportedKinds set (a readable
            // document the group path has no row for is tagged `readable`, never its class or content).
            logger?.warn(TAG, "content_unsupported")
            val event = (content as? Content.Unsupported)?.let { UnsupportedKinds.event(it.kind) }
            logger?.warn(TAG, event ?: "content_unsupported_readable")
            ReceiveResult.Unsupported(row.id)
        } else {
            ReceiveResult.Stored(row.id, startedCountdown = false)
        }
    }

    /**
     * MSGR-22.1-ANDROID: a typing document inside group [groupId]'s own envelope — state, never a row — counts only
     * when it names that same group; one naming another group or none is ignored. [source] was already found an
     * active member of the group on record by [memberRecord], so the record is not read again (MSGR-11.150-ANDROID).
     */
    private fun onEnvelopeTyping(
        groupId: String,
        source: String,
        content: Content.Typing,
        now: Long,
    ): ReceiveResult = if (content.groupId?.lowercase() == groupId) {
        applyGroupTyping(groupId, source, content, now)
    } else {
        ReceiveResult.Ignored
    }

    /**
     * Content inside a group's own envelope that is never a message row: a typing document (MSGR-22.1-ANDROID,
     * [onEnvelopeTyping]); and (MSGR-23.2-ANDROID) a story, through the SAME gate as a 1:1 one ([stories], which checks
     * the document's groupId against the roster), or an unreadable story document, acknowledged and dropped; and
     * (MSGR-6.14-ANDROID, MSGR-6.12-IOS's rule) an attachment whose groupId names another group, or none — ignored,
     * only the guid recorded. Null for any other content.
     */
    private fun stateOutcome(
        groupId: String,
        source: String,
        content: Content,
        now: Long,
    ): ReceiveResult? = when {
        content is Content.Attachment && content.groupId?.lowercase() != groupId ->
            ReceiveResult.Ignored.also { logger?.info(TAG, "group_attachment_ignored") }
        content is Content.Attachment && ExpiryRules.videoExpired(content, now) -> ReceiveResult.Ignored
        content is Content.Typing -> onEnvelopeTyping(groupId, source, content, now)
        content is Content.Story ->
            stories?.onStory(source, content, now) ?: ReceiveResult.StoryDropped(StoryRefusal.Unwired)
        content is Content.Unsupported && content.kind == ContentCodec.KIND_STORY ->
            ReceiveResult.StoryDropped(StoryRefusal.Unreadable)
        else -> null
    }

    /** The row a group message from [source] makes in [conversationId]; anything but a text or attachment is shown. */
    private fun rowOf(
        conversationId: String,
        source: String,
        content: Content,
        envelopeTimestamp: Long,
        now: Long,
    ): MessageRow = when (content) {
        is Content.Text ->
            message(conversationId, source, content.timestamp, now)
                .copy(body = content.body, quote = content.quote, mentionsSelf = selfAci in content.mentions)
                .let { ExpiryRules.incoming(it, content.expireTimerSeconds) }
        is Content.Attachment -> attachmentRow(message(conversationId, source, content.timestamp, now), content)
        // Receipts and the rest are a later ticket's: shown, never dropped.
        else -> message(conversationId, source, envelopeTimestamp, now).copy(kind = MessageKind.Unsupported)
    }

    /**
     * MSGR-6.14-ANDROID: [base] as the row a 1:1 attachment makes (MessageReceiver's rule): its kind from the pointers,
     * a voice note's duration as body, every file Pending — so :app downloads it after the ack exactly like a 1:1 one —
     * and the sender's timer counted from first read. The caption is not stored, as for a 1:1 attachment.
     */
    private fun attachmentRow(
        base: MessageRow,
        document: Content.Attachment,
    ): MessageRow {
        val kind = attachmentKind(document)
        return base
            .copy(
                kind = kind,
                body = if (kind == MessageKind.Voice) document.attachments.single().durationMs.toString() else null,
                attachments =
                document.attachments.mapIndexed { index, pointer ->
                    StoredAttachment(index, pointer, AttachmentState.Pending)
                },
            ).let { ExpiryRules.incoming(it, document.expireTimerSeconds) }
    }

    /** Group [groupId] when [source] is an active member of it, re-reading the roster once when it is not. */
    private fun memberRecord(
        groupId: String,
        source: String,
    ): GroupRecord? {
        if (store.isWiped(groupId)) return null
        val onRecord = store.group(groupId)
        if (onRecord != null && onRecord.status == GroupStatus.Left) return null
        if (onRecord?.roleOf(source)?.isActive == true) return onRecord
        val fresh = manager.refresh(groupId) ?: return null
        return fresh.takeIf { it.status != GroupStatus.Left && it.roleOf(source)?.isActive == true }
    }

    private fun message(
        conversationId: String,
        source: String,
        sentAt: Long,
        now: Long,
    ): MessageRow = MessageRow(
        id = UUID.randomUUID().toString(),
        conversationId = conversationId,
        senderAci = source,
        sentAt = sentAt,
        receivedAt = now,
        status = MessageStatus.Delivered,
    )

    private fun decrypt(
        address: SignalProtocolAddress,
        content: String,
    ): Decrypted = try {
        Decrypted.Bytes(GroupCipher(protocol, address).decrypt(Base64.getDecoder().decode(content)))
    } catch (_: IllegalArgumentException) {
        Decrypted.Failed(DecryptFailure.Malformed)
    } catch (_: DuplicateMessageException) {
        Decrypted.Failed(DecryptFailure.Duplicate)
    } catch (_: NoSessionException) {
        Decrypted.Failed(DecryptFailure.NoSession)
    } catch (_: InvalidMessageException) {
        Decrypted.Failed(DecryptFailure.Invalid)
    } catch (_: LegacyMessageException) {
        Decrypted.Failed(DecryptFailure.Invalid)
    }

    private sealed interface Decrypted {
        class Bytes(
            val bytes: ByteArray,
        ) : Decrypted

        class Failed(
            val reason: DecryptFailure,
        ) : Decrypted
    }

    private companion object {
        const val TAG = "msgr.groups"
        const val PRIMARY_DEVICE_ID = 1
        const val HTTP_SERVER_ERROR = 500
    }
}
