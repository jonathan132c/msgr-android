package app.msgr.core.messaging

import app.msgr.core.attachments.AttachmentOptions
import app.msgr.core.attachments.AttachmentSource
import app.msgr.core.attachments.AttachmentUploader
import app.msgr.core.camera.CameraDestination
import app.msgr.core.camera.SendSheetRules
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.groups.AttachmentDelivery
import app.msgr.core.groups.FakeGroupServer
import app.msgr.core.groups.GroupAttachments
import app.msgr.core.groups.GroupParty
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger

/**
 * MSGR-31.11-ANDROID: the Stories camera's story send path. The plan is built exactly as the Stories review builds it
 * ([SendSheetRules.preselected] through [SendSheetRules.plan]) and handed to [CaptureSend] over [FakeRelay] with real
 * libsignal parties: My story is posted ONCE through the story seam (which uploads through its own path), this send
 * makes no upload and no message PUT of its own, and the send is enqueued once. With View once on and Mara picked the
 * story seam is never called (it fails the test) and Mara gets one message.
 */
// UnusedPrivateProperty: the group server only has to be registered with the relay.
@Suppress("UnusedPrivateProperty")
class CaptureSendStoriesEntryTest {
    @TempDir
    lateinit var dir: File

    private var now = T0
    private val clock = { now }
    private val relay = FakeRelay()
    private val server = FakeGroupServer(relay)
    private val a = GroupParty(A, relay, clock)
    private val b = GroupParty(B, relay, clock)
    private val logger = a.party.logger
    private var nextId = 0
    private val bytes = ByteArray(MEDIA_SIZE) { (0xFF - it % 7).toByte() }.also { it[0] = 0xFF.toByte() }
    private val media =
        object : AttachmentSource {
            override val size = MEDIA_SIZE.toLong()
            override val contentType = "image/jpeg"
            override val fileName: String? = null

            override fun open(): InputStream = ByteArrayInputStream(bytes)
        }

    private fun captureSend(story: StoryPost) = CaptureSend(
        uploader = AttachmentUploader(a.party.http, a.party.blobs, File(dir, "outbox"), logger),
        delivery =
        AttachmentDelivery(
            a.party.outbox,
            GroupAttachments(a.groups, a.party.messages, a.sender, A, clock, logger),
            {},
            {},
        ),
        directConversation = { aci, at -> a.party.messages.directConversation(aci, at) },
        keepCopy = { _, _, _ -> },
        deleteOutboxFile = {},
        discardLocal = {},
        story = story,
        protocolWork = { it() },
        clock = clock,
        newId = { "6f000000-0000-4000-8000-%012d".format(++nextId) },
        logger = logger,
    )

    private fun calls(): List<String> = relay.calls.filter { it.callerAci == A }.map { "${it.method} ${it.path}" }

    @Test
    fun `the Stories entry's preselected plan posts one story and makes no upload or message of its own`() {
        val bChat: ConversationRow = a.party.messages.directConversation(b.aci, T0 - 5_000)
        val targets = SendSheetRules.targets(listOf(bChat), emptyList(), A)
        val plan = SendSheetRules.plan(SendSheetRules.preselected(CameraDestination.Stories), targets)
        val posts = AtomicInteger()
        val enqueued = AtomicInteger()

        val report = runBlocking {
            captureSend(StoryPost { posts.incrementAndGet() > 0 })
                .send(media, AttachmentOptions(), null, plan) { enqueued.incrementAndGet() }
        }

        assertEquals(1, posts.get(), "the story seam's calls")
        assertEquals(1, enqueued.get(), "the send is enqueued once")
        assertTrue(report.story, "the report's story")
        assertTrue(report.enqueued, "the report's enqueued: $report")
        assertEquals(CaptureUpload.NotNeeded, report.upload, "CaptureSend uploads nothing for a story alone")
        val sent = calls()
        assertEquals(0, sent.count { it == "POST /attachments/upload-url" }, "upload-url calls: $sent")
        assertEquals(0, sent.count { it.startsWith("PUT /messages/") }, "message PUTs: $sent")
        assertEquals(0, relay.pending(B, 1).size, "no chat message waits for B")
    }

    @Test
    fun `with view once on and a chat picked the story seam is never called and one message goes to that chat`() {
        val bChat: ConversationRow = a.party.messages.directConversation(b.aci, T0 - 5_000)
        val targets = SendSheetRules.targets(listOf(bChat), emptyList(), A)
        val picked = SendSheetRules.preselected(CameraDestination.Stories) + "chat:${bChat.id}"
        val plan = SendSheetRules.plan(picked, targets, viewOnce = true)

        val report = runBlocking {
            captureSend(StoryPost { error("a view-once send must never post My story") })
                .send(media, AttachmentOptions(), null, plan)
        }
        now += Outbox.ATTEMPT_AT_MS.first()
        a.party.outbox.runDue(now)

        assertFalse(report.story, "the report's story")
        assertEquals(CaptureUpload.Done, report.upload, "the upload")
        val sent = calls()
        val messages = sent.filter { it.startsWith("PUT /messages/") }
        assertEquals(listOf("PUT /messages/$B"), messages, "the one message: $sent")
        assertEquals(1, relay.pending(B, 1).size, "B's waiting envelopes")
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val MEDIA_SIZE = 70_000
        const val A = "0a000000-0000-4000-8000-00000000000a"
        const val B = "0b000000-0000-4000-8000-00000000000b"
    }
}
