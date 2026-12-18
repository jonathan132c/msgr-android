package app.msgr.core.messaging

import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import app.msgr.core.profile.DefaultProfileClient
import app.msgr.core.profile.FakeProfileServer
import app.msgr.core.profile.InMemoryProfileStore
import app.msgr.core.profile.ProfileKey
import app.msgr.core.profile.ProfilePublisher
import app.msgr.core.profile.ProfileSync
import app.msgr.core.profile.ProfileSyncResult
import app.msgr.core.profile.PublishResult
import app.msgr.core.profile.StoreProfileKeyShare
import app.msgr.core.screenshots.InMemoryScreenshotPolicyStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-2.8-ANDROID: the profile key rides inside the first message to each contact. Over a scripted sender the Outbox
 * puts it in every attempt until one is Sent and never after; over [FakeRelay] with real libsignal sessions B's
 * receiver hands A's key over, and with it B decrypts the profile A published.
 */
class ProfileKeyShareTest {
    private var now = T0
    private val clock = { now }

    @Test
    fun `the first message carries the key on every attempt until one is sent, and later ones do not`() {
        val store = InMemoryMessageStore().also { it.putConversation(ConversationRow(id = "c1", peerAci = B)) }
        val profiles = InMemoryProfileStore()
        val sent = mutableListOf<ProfileKey?>()
        var answer: SendResult = SendFailure.NetworkUnavailable
        val outbox =
            Outbox(
                store,
                { _, content, _ ->
                    sent += (content as Content.Text).profileKey
                    answer
                },
                A,
                clock,
                InMemoryScreenshotPolicyStore(),
                profileKeys = StoreProfileKeyShare(profiles),
            )

        outbox.enqueue("c1", "hi")
        outbox.runDue(now + Outbox.ATTEMPT_AT_MS[0])
        answer = SendResult.Sent
        outbox.runDue(now + Outbox.ATTEMPT_AT_MS[1] + 1_000)
        now += 60_000
        outbox.enqueue("c1", "again")
        outbox.runDue(now + Outbox.ATTEMPT_AT_MS[0])

        val key = profiles.selfProfileKey()
        assertEquals(listOf(key, key, null), sent, "profile keys per attempt")
        assertTrue(!profiles.needsKeyShare(B), "the key share was not recorded")
    }

    @Test
    fun `an attachment first message carries the key too`() {
        val store = InMemoryMessageStore().also { it.putConversation(ConversationRow(id = "c1", peerAci = B)) }
        val profiles = InMemoryProfileStore()
        var carried: ProfileKey? = null
        val outbox =
            Outbox(
                store,
                { _, content, _ ->
                    carried = (content as Content.Attachment).profileKey
                    SendResult.Sent
                },
                A,
                clock,
                InMemoryScreenshotPolicyStore(),
                profileKeys = StoreProfileKeyShare(profiles),
            )
        val pointer =
            app.msgr.core.content.AttachmentPointer(
                attachmentId = "a1",
                key = ByteArray(32),
                nonce = ByteArray(12),
                digest = ByteArray(32),
                size = 1,
                contentType = "image/jpeg",
            )

        val stored = listOf(StoredAttachment(0, pointer, AttachmentState.Ready))
        outbox.enqueueAttachment("c1", MessageKind.Attachment, stored)
        outbox.runDue(now + Outbox.ATTEMPT_AT_MS[0])

        assertEquals(profiles.selfProfileKey(), carried, "attachment document's profile key")
    }

    @Test
    fun `B receives A's key in A's first message and then decrypts A's profile`() {
        val relay = FakeRelay()
        val server = FakeProfileServer()
        val aProfiles = InMemoryProfileStore()
        val bProfiles = InMemoryProfileStore()
        val received = mutableListOf<String>()
        val alice = Party(A, relay, clock, profileKeys = StoreProfileKeyShare(aProfiles))
        val bob =
            Party(B, relay, clock) { source, key ->
                received += source
                bProfiles.setContactProfileKey(source, key)
            }
        val published =
            ProfilePublisher(DefaultProfileClient(server.transport(A), A), server.blobs(), aProfiles, A, { null })
                .publish("Ada Lovelace", "")
        assertEquals(PublishResult.Published, published, "A's publish")
        val bClient = DefaultProfileClient(server.transport(B), B)
        val bSync = ProfileSync(bClient, bProfiles, server.blobs(), NoAvatars, clock)
        assertEquals(ProfileSyncResult.Undecryptable, bSync.fetchContact(A), "B before A's first message")

        val conversation = alice.messages.directConversation(B, now)
        alice.outbox.enqueue(conversation.id, "hi")
        alice.outbox.runDue(now + Outbox.ATTEMPT_AT_MS[0])
        bob.pump()
        alice.pump()
        alice.outbox.enqueue(conversation.id, "there")
        alice.outbox.runDue(now + Outbox.ATTEMPT_AT_MS[0])
        bob.pump()

        assertEquals(listOf(A), received, "B's onProfileKey calls (the second message carries no key)")
        assertEquals(aProfiles.selfProfileKey(), bProfiles.contact(A)?.profileKey, "B's stored key for A")
        assertEquals(ProfileSyncResult.Updated, bSync.fetchContact(A), "B after A's first message")
        assertEquals("Ada Lovelace", bProfiles.contact(A)?.title, "B's title for A")
        assertNull(bob.logger.lines.firstOrNull { "Ada" in it }, "a log line carried the name")
    }

    /** No avatar in these profiles. */
    private object NoAvatars : app.msgr.core.profile.AvatarCache {
        override fun put(
            aci: String,
            jpeg: ByteArray,
        ): String = error("no avatar expected")

        override fun delete(aci: String) = Unit

        override fun contains(aci: String): Boolean = false
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val A = "00000000-0000-4000-8000-0000000000a1"
        const val B = "00000000-0000-4000-8000-0000000000b0"
    }
}
