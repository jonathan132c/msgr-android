package app.msgr.android

import app.msgr.android.db.MsgrDb
import app.msgr.android.keys.PreKeySync
import app.msgr.android.messaging.LiveDelivery
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.content.Content
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.StoredAttachment
import app.msgr.core.messaging.StoredReaction
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

// Shared pieces of the MSGR-19.4-ANDROID reaction-notification tests: messages seeded into msgr.db as this account's
// own (or a peer's) sent rows, a peer's reaction to one of them served by the relay stand-in, and the stored reactions.

/** What a seeded message is: a text, a photo (image/jpeg) or a file (application/pdf). */
enum class SeededKind(
    val contentType: String?,
) {
    Text(null),
    Photo("image/jpeg"),
    File("application/pdf"),
}

/**
 * One message in conversation [conversationId] sent by [senderAci] (this account, [SERVED_ACI], by default), written
 * through the app's MessageDao on its single-writer dispatcher; returns the stored row. Each call gets its own sentAt,
 * the timestamp a reaction names its target by.
 */
fun seedMessage(
    conversationId: String,
    kind: SeededKind = SeededKind.Text,
    senderAci: String = SERVED_ACI,
): MessageRow {
    val sentAt = nextSentAt.incrementAndGet()
    val attachments =
        kind.contentType?.let { type ->
            val pointer =
                AttachmentPointer(
                    attachmentId = "seeded-${UUID.randomUUID()}",
                    key = ByteArray(KEY_BYTES),
                    nonce = ByteArray(NONCE_BYTES),
                    digest = ByteArray(DIGEST_BYTES),
                    size = 1_024,
                    contentType = type,
                )
            listOf(StoredAttachment(0, pointer, AttachmentState.Ready))
        }.orEmpty()
    val own = senderAci == SERVED_ACI
    val row =
        MessageRow(
            id = UUID.randomUUID().toString(),
            conversationId = conversationId,
            senderAci = senderAci,
            sentAt = sentAt,
            receivedAt = sentAt,
            body = if (kind == SeededKind.Text) "seeded-${UUID.randomUUID()}" else null,
            status = if (own) MessageStatus.Sent else MessageStatus.Delivered,
            kind = if (kind == SeededKind.Text) MessageKind.Text else MessageKind.Attachment,
            attachments = attachments,
        )
    val stored =
        runBlocking {
            val db = msgrDb()
            withContext(MsgrDb.dispatcher) { db.messages.insertMessage(row, incoming = !own) }
        }
    check(stored) { "the seeded message was refused" }
    return row
}

/** A peer's reaction document to [target]: [emoji] set, or removed when [remove]. */
fun reactionTo(
    target: MessageRow,
    emoji: String = REACTION_EMOJI,
    remove: Boolean = false,
): Content.Reaction = Content.Reaction(target.sentAt, target.senderAci, emoji, remove = remove)

/** The reactions msgr.db holds on [messageId] right now. */
fun storedReactions(messageId: String): List<StoredReaction> = runBlocking {
    val db = msgrDb()
    withContext(MsgrDb.dispatcher) { db.messages.reactions(listOf(messageId)) }[messageId].orEmpty()
}

/**
 * Stores [profileName] as [peer]'s decrypted profile and [nickname] as the nickname this account gave them — the
 * production writers, which retitle the chat by the ONE title rule (nickname first).
 */
fun storeProfileNameAndNickname(
    peer: Peer,
    profileName: String,
    nickname: String,
) = runBlocking {
    val db = msgrDb()
    val now = System.currentTimeMillis()
    withContext(MsgrDb.dispatcher) {
        db.profiles.setContactProfile(peer.aci, profileName, about = null, avatar = null, fetchedAt = now)
        check(db.nicknames.apply(peer.aci, nickname, now)) { "the nickname was refused" }
    }
}

/** The stored title of conversation [id]. */
fun storedTitle(id: String): String? = runBlocking {
    val db = msgrDb()
    withContext(MsgrDb.dispatcher) { db.conversations.conversationNow(id)?.title }
}

/**
 * Serves [document] from [peer] as ciphertext and drains the mailbox once on the calling thread, as a socket or wake
 * drain does: decrypted on this device and handed to MessageNotifier before this returns.
 */
fun MailboxServer.drainFrom(
    peer: Peer,
    document: Content,
) {
    val (guid, json) = peer.envelopeOf(document)
    enqueue(guid, json)
    val result = runBlocking { LiveDelivery.drain(targetContext(), null) }
    assertNotNull("the drain did not run (no runtime?)", result)
}

/**
 * Waits, bounded, until the protocol lock (PreKeySync.mutex) is free. A pre-key refresh a previous test's activity
 * launch started holds it, and in the fresh msgr.db FreshMsgrDbRule leaves it generates the whole pool under it, so
 * a decrypt queued behind it can outlast the wake's ack wait. Settled here first, the wait on each ack measures only
 * this test's own wake.
 */
fun awaitProtocolLockFree() = runBlocking {
    val settled = withTimeoutOrNull(ASYNC_TIMEOUT_MS) { PreKeySync.mutex.withLock { } } != null
    assertTrue("the protocol lock was still held after $ASYNC_TIMEOUT_MS ms (a pre-key refresh in flight?)", settled)
}

/** An emoji no other fixture uses as a body, so a plaintext search for it is meaningful. */
const val REACTION_EMOJI = "👏"

private val nextSentAt = AtomicLong(1_700_000_000_000L)
private const val KEY_BYTES = 32
private const val NONCE_BYTES = 12
private const val DIGEST_BYTES = 32
