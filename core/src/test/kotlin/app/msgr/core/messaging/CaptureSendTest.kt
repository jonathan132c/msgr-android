package app.msgr.core.messaging

import app.msgr.core.attachments.AttachmentOptions
import app.msgr.core.attachments.AttachmentSource
import app.msgr.core.attachments.AttachmentUploader
import app.msgr.core.camera.CaptureSendPlan
import app.msgr.core.camera.SendTarget
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.chatlist.StatusMark
import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.groups.AttachmentDelivered
import app.msgr.core.groups.AttachmentDelivery
import app.msgr.core.groups.FakeGroupServer
import app.msgr.core.groups.GroupAttachments
import app.msgr.core.groups.GroupOutcome
import app.msgr.core.groups.GroupParty
import app.msgr.core.log.Logger
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpResponse
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.message.PreKeySignalMessage
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.Base64

/**
 * MSGR-31.19-ANDROID AC2 and AC3: the fan-out send over [FakeRelay] with real libsignal parties. One capture picked for
 * several chats makes ONE upload and one separately encrypted message per chat (same pointer, same caption); My story
 * goes through the story seam after the chats are enqueued; a relay failing for one chat leaves just that chat in the
 * Outbox's usual retry state; a group is one group batch; a contact with no chat gets one.
 */
// UnusedPrivateProperty: the group server only has to be registered with the relay.
@Suppress("UnusedPrivateProperty")
class CaptureSendTest {
    @TempDir
    lateinit var outboxDir: File

    private var now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val server = FakeGroupServer(relay)
    private val a = GroupParty(A, relay, clock)
    private val b = GroupParty(B, relay, clock)
    private val c = GroupParty(C, relay, clock)
    private val d = GroupParty(D, relay, clock)
    private val deleted = mutableListOf<String>()
    private val discarded = mutableListOf<String>()
    private val kept = mutableListOf<String>()
    private val order = mutableListOf<String>()
    private var nextId = 0

    private val media =
        object : AttachmentSource {
            val bytes = ByteArray(MEDIA_SIZE) { (it * 7).toByte() }
            override val size = MEDIA_SIZE.toLong()
            override val contentType = "image/jpeg"
            override val fileName: String? = null

            override fun open(): InputStream = ByteArrayInputStream(bytes)
        }

    private fun captureSend(
        story: StoryPost = StoryPost { true },
        logger: Logger? = null,
    ) = CaptureSend(
        uploader = AttachmentUploader(a.party.http, a.party.blobs, outboxDir, logger),
        delivery =
        AttachmentDelivery(
            a.party.outbox,
            GroupAttachments(a.groups, a.party.messages, a.sender, A, clock, logger),
            { deleted += it },
            { discarded += it },
        ),
        directConversation = { aci, at -> a.party.messages.directConversation(aci, at) },
        keepCopy = { id, _, _ -> kept += id },
        deleteOutboxFile = { deleted += it },
        discardLocal = { discarded += it },
        story = story,
        protocolWork = { it() },
        clock = clock,
        newId = { "6f000000-0000-4000-8000-%012d".format(++nextId) },
        logger = logger,
    )

    private fun chat(peer: GroupParty): ConversationRow = a.party.messages.directConversation(peer.aci, T0 - 5_000)

    private fun send(
        plan: CaptureSendPlan,
        caption: String? = CAPTION,
        story: StoryPost = StoryPost { true },
        enqueued: () -> Unit = {},
    ): CaptureSendReport = runBlocking { captureSend(story).send(media, AttachmentOptions(), caption, plan, enqueued) }

    private fun runOutbox() {
        now += Outbox.ATTEMPT_AT_MS.first()
        a.party.outbox.runDue(now)
    }

    private fun calls(): List<String> = relay.calls.filter { it.callerAci == A }.map { "${it.method} ${it.path}" }

    /** What [member] decrypts from its single waiting envelope of A's: the document and the ciphertext it came in. */
    private fun decrypted(member: GroupParty): Pair<Content.Attachment, String> {
        val envelope = relay.pending(member.aci, 1).single()
        val padded =
            SessionCipher(member.party.protocol, SignalProtocolAddress(A, 1))
                .decrypt(PreKeySignalMessage(Base64.getDecoder().decode(envelope.content)))
        return (ContentCodec.decode(padded) as Content.Attachment) to envelope.content
    }

    private fun createGroup(): String {
        val created = a.manager.create("Tenants Union", "", listOf(B, C))
        assertTrue(created is GroupOutcome.Created, "create answered $created")
        b.pump()
        c.pump()
        return (created as GroupOutcome.Created).groupId
    }

    @Test
    fun `three chats and a caption make one upload and three encrypted messages with the same pointer and caption`() {
        val older = listOf(chat(b), chat(c), chat(d)) // created before the send, in the list already
        val bystanders = listOf("e", "f").map { a.party.messages.directConversation("aci-$it", T0 - 10_000) }
        val plan = CaptureSendPlan(story = false, chats = older, contacts = emptyList())

        val report = send(plan)

        assertEquals(CaptureUpload.Done, report.upload, "the upload")
        assertEquals(List(3) { AttachmentDelivered.Queued }, report.delivered, "the deliveries")
        // The chat list's order (pinned, then newest message) before any attempt: the three picked chats on top, each
        // showing the sending tick.
        val chatListOrder =
            compareByDescending<ConversationRow> { it.pinned }.thenByDescending { it.lastMessageAt ?: 0L }
        val list = a.party.messages.allConversations().sortedWith(chatListOrder)
        assertEquals(older.map { it.id }.toSet(), list.take(3).map { it.id }.toSet(), "the top of the chat list")
        assertTrue(list.drop(3).map { it.id }.containsAll(bystanders.map { it.id }), "the other chats follow")
        list.take(3).forEach {
            assertEquals(StatusMark.Sending, ChatListFormat.statusMark(it), "the sending tick of ${it.id}")
        }

        runOutbox()

        val sent = calls()
        assertEquals(1, sent.count { it == "POST /attachments/upload-url" }, "upload-url calls: $sent")
        assertEquals(1, sent.count { it.startsWith("PUT ${FakeRelay.BLOB_BASE}") }, "object PUTs: $sent")
        assertEquals(1, relay.storedBlobs.size, "stored objects")
        val messagePuts = sent.filter { it.startsWith("PUT /messages/") }
        assertEquals(setOf(B, C, D), messagePuts.map { it.removePrefix("PUT /messages/") }.toSet(), "the peers")
        assertEquals(3, messagePuts.size, "one message per chat: $sent")
        val documents = listOf(b, c, d).map { decrypted(it) }
        assertEquals(3, documents.map { it.second }.toSet().size, "the three ciphertexts are separate")
        val pointers = documents.map { it.first.attachments.single() }
        assertEquals(1, pointers.toSet().size, "the three pointers are one")
        assertEquals(setOf(pointers.first().attachmentId), relay.storedBlobs.keys, "the pointer's stored object")
        assertEquals(List(3) { CAPTION }, documents.map { it.first.body }, "the captions")
        assertEquals(3, kept.toSet().size, "one local copy per message id: $kept")
        assertEquals(3, a.party.messages.allConversations().count { it.lastStatus == MessageStatus.Sent }, "sent")
    }

    @Test
    fun `the shared encrypted outbox file is deleted once, after every chat is enqueued`() {
        send(CaptureSendPlan(false, listOf(chat(b), chat(c)), emptyList()))

        assertEquals(1, deleted.size, "outbox deletions: $deleted")
        assertTrue(deleted.single().isNotEmpty(), "the deleted name")
        assertTrue(discarded.isEmpty(), "local copies discarded: $discarded")
    }

    @Test
    fun `a blank caption sends no caption and a padded one is trimmed`() {
        send(CaptureSendPlan(false, listOf(chat(b)), emptyList()), caption = "   ")
        send(CaptureSendPlan(false, listOf(chat(c)), emptyList()), caption = "  hi  ")
        runOutbox()

        assertNull(decrypted(b).first.body, "a blank caption travelled")
        assertEquals("hi", decrypted(c).first.body, "the trimmed caption")
    }

    @Test
    fun `my story and one chat post the story through the story path after the chat is enqueued`() {
        val mara = chat(b)
        var posted = 0
        val story =
            StoryPost {
                posted++
                order += "story after ${a.party.messages.messages(mara.id).size} chat rows"
                true
            }

        val plan = CaptureSendPlan(story = true, chats = listOf(mara), contacts = emptyList())
        val report = send(plan, story = story, enqueued = { order += "enqueued" })
        runOutbox()

        assertEquals(1, posted, "story posts")
        assertEquals(
            listOf("enqueued", "story after 1 chat rows"),
            order,
            "the screen is released once the chat row exists, and the story goes after it",
        )
        assertTrue(report.story, "the report's story")
        assertEquals(CaptureUpload.Done, report.upload, "the upload")
        val document = decrypted(b).first
        assertEquals(CAPTION, document.body, "the chat's caption")
        assertEquals(1, calls().count { it == "POST /attachments/upload-url" }, "the chat's upload (story has its own)")
    }

    @Test
    fun `only my story posts the story and uploads nothing here`() {
        val baseline = relay.calls.size

        val report = send(CaptureSendPlan(story = true, chats = emptyList(), contacts = emptyList()))

        assertEquals(CaptureUpload.NotNeeded, report.upload, "no chat, no shared upload")
        assertTrue(report.story && report.enqueued, "the story posted and the review may close")
        assertEquals(baseline, relay.calls.size, "requests made here: ${relay.calls.drop(baseline)}")
        assertTrue(deleted.isEmpty() && kept.isEmpty(), "files touched: $deleted $kept")
    }

    @Test
    fun `a story that is not posted is reported and logged by name`() {
        val logger = RecordingLogger()
        val report =
            runBlocking {
                captureSend(StoryPost { false }, logger)
                    .send(media, AttachmentOptions(), CAPTION, CaptureSendPlan(true, listOf(chat(b)), emptyList()))
            }

        assertEquals(false, report.story, "the story")
        assertTrue("msgr.camera capture_send_story_failed" in logger.lines, "log lines: ${logger.lines}")
    }

    @Test
    fun `a relay failing for one chat leaves that chat Failed and retryable and the others Sent`() {
        val chats = listOf(chat(b), chat(c))
        val routes = relay.extraRoutes
        relay.extraRoutes = { caller, device, request ->
            if (request.method == HttpMethod.PUT && request.path == "/messages/$C") {
                HttpResponse(500, """{"error":{"code":"INTERNAL"}}""")
            } else {
                routes?.invoke(caller, device, request)
            }
        }
        var storyPosts = 0

        send(CaptureSendPlan(true, chats, emptyList()), story = StoryPost { ++storyPosts > 0 })
        // Five attempts at +1, +2, +4, +8, +16 s: each runDue is past the next gap, so the five run one per pass.
        repeat(Outbox.ATTEMPT_AT_MS.size) {
            now += 20_000
            a.party.outbox.runDue(now)
        }

        val mara = a.party.messages.messages(chats[0].id).single()
        val tenants = a.party.messages.messages(chats[1].id).single()
        assertEquals(MessageStatus.Sent, mara.status, "the chat the relay took")
        assertEquals(MessageStatus.Failed, tenants.status, "the chat the relay refused")
        val failedRow = checkNotNull(a.party.messages.conversation(chats[1].id))
        assertEquals(StatusMark.Failed, ChatListFormat.statusMark(failedRow), "its mark")
        assertEquals(5, calls().count { it == "PUT /messages/$C" }, "attempts for the refused chat")
        assertEquals(1, storyPosts, "the story was still posted")
        assertTrue(a.party.outbox.retry(tenants.id), "tap to retry puts the failed message back in the outbox")
        assertEquals(MessageStatus.Sending, a.party.messages.message(tenants.id)?.status, "after the retry")
    }

    @Test
    fun `a contact with no chat gets a direct conversation created and a queued message`() {
        assertNull(a.party.messages.findDirectConversation(B), "A already had a chat with B")
        val contact = SendTarget.Contact(B, "Mark Lee", "marklee")

        val report = send(CaptureSendPlan(false, emptyList(), listOf(contact)))
        runOutbox()

        assertEquals(listOf(AttachmentDelivered.Queued), report.delivered, "the delivery")
        val created = checkNotNull(a.party.messages.findDirectConversation(B)) { "no chat was created" }
        assertEquals(MessageStatus.Sent, a.party.messages.messages(created.id).single().status, "the message")
        assertEquals(CAPTION, decrypted(b).first.body, "the caption B decrypted")
    }

    @Test
    fun `a one to one chat and a group make one upload, one direct message and one group batch`() {
        val groupId = createGroup()
        val group = checkNotNull(a.party.messages.conversation(groupId))
        val baseline = relay.calls.size

        val report = send(CaptureSendPlan(false, listOf(group, chat(d)), emptyList()))
        runOutbox()

        assertEquals(listOf(AttachmentDelivered.Sent, AttachmentDelivered.Queued), report.delivered, "deliveries")
        val sent = relay.calls.drop(baseline).filter { it.callerAci == A }.map { "${it.method} ${it.path}" }
        assertEquals(1, sent.count { it == "POST /attachments/upload-url" }, "uploads: $sent")
        assertEquals(1, sent.count { it.startsWith("PUT ${FakeRelay.BLOB_BASE}") }, "object PUTs: $sent")
        assertEquals(1, sent.count { it == "PUT /messages/$D" }, "the direct message: $sent")
        assertEquals(1, sent.count { it == "PUT /groups/$groupId/messages" }, "the group batch: $sent")
        assertEquals(CAPTION, decrypted(d).first.body, "the direct caption")
    }

    @Test
    fun `a failed upload sends nothing, not even the story, and leaves no row or file behind`() {
        relay.blobPutStatus = 500
        var storyPosts = 0

        val report = send(CaptureSendPlan(true, listOf(chat(b)), emptyList()), story = StoryPost { ++storyPosts > 0 })

        assertEquals(CaptureUpload.Failed, report.upload, "the upload")
        assertTrue(!report.enqueued && !report.story, "the report: $report")
        assertEquals(0, storyPosts, "the story was posted")
        assertTrue(a.party.messages.messages(chat(b).id).isEmpty(), "a row was stored")
        assertTrue(calls().none { it.startsWith("PUT /messages/") }, "a message went out: ${calls()}")
        assertTrue(kept.isEmpty(), "local copies kept: $kept")
    }

    @Test
    fun `an upload over the cap is TooLarge with no request at all`() {
        val huge =
            object : AttachmentSource by media {
                override val size = 101L * 1024 * 1024
            }

        val plan = CaptureSendPlan(false, listOf(chat(b)), emptyList())
        val report = runBlocking { captureSend().send(huge, AttachmentOptions(), null, plan) }

        assertEquals(CaptureUpload.TooLarge, report.upload, "the upload")
        assertTrue(calls().none { it.startsWith("POST /attachments") }, "requests: ${calls()}")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val MEDIA_SIZE = 70_000
        const val A = "0a000000-0000-4000-8000-00000000000a"
        const val B = "0b000000-0000-4000-8000-00000000000b"
        const val C = "0c000000-0000-4000-8000-00000000000c"
        const val D = "0d000000-0000-4000-8000-00000000000d"
        const val CAPTION = "Lunch at Rosa’s 4417"
    }
}
