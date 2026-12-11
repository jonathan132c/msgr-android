package app.msgr.core.messaging

import app.msgr.core.attachments.AttachmentOptions
import app.msgr.core.attachments.AttachmentSource
import app.msgr.core.attachments.AttachmentUploader
import app.msgr.core.camera.CaptureSendPlan
import app.msgr.core.groups.AttachmentDelivery
import app.msgr.core.groups.FakeGroupServer
import app.msgr.core.groups.GroupAttachments
import app.msgr.core.groups.GroupOutcome
import app.msgr.core.groups.GroupParty
import app.msgr.core.registration.HttpMethod
import app.msgr.core.registration.HttpResponse
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.Base64

/**
 * MSGR-31.19-ANDROID AC6: a captioned send to two chats and a group writes no image content, caption or recipient
 * identity to the log sink. The codebase has no analytics SDK — [app.msgr.core.log.Logger] (event names only) is the
 * one telemetry sink — so this is the "recording analytics and log sink" proof. One [RecordingLogger] is shared by
 * the uploader, the group path and [CaptureSend], so a line from any of them would show here; the failure paths run
 * too, so the error lines are exercised, and the sink is asserted NOT empty so a silent logger cannot pass.
 */
// UnusedPrivateProperty: the relay's group server and the peers B, C and D exist only to be registered with it.
@Suppress("UnusedPrivateProperty")
class CaptureSendLogTest {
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
    private val logger = a.party.logger
    private val image =
        ByteArray(IMAGE_SIZE) { (0xFF - it % 7).toByte() }.also {
            it[0] = 0xFF.toByte()
            it[1] = 0xD8.toByte()
        }

    private val media =
        object : AttachmentSource {
            override val size = IMAGE_SIZE.toLong()
            override val contentType = "image/jpeg"
            override val fileName: String? = null

            override fun open(): InputStream = ByteArrayInputStream(image)
        }

    private fun captureSend(story: Boolean = true) = CaptureSend(
        uploader = AttachmentUploader(a.party.http, a.party.blobs, outboxDir, logger),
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
        story = StoryPost { story },
        protocolWork = { it() },
        clock = clock,
        logger = logger,
    )

    private fun assertNoLeak(secrets: Map<String, String>) {
        assertTrue(logger.lines.isNotEmpty(), "the sink recorded nothing, so it proves nothing")
        val text = logger.lines.joinToString("\n")
        secrets.forEach { (what, secret) ->
            assertTrue(secret.lowercase() !in text.lowercase(), "a log line carries $what: $text")
        }
    }

    @Test
    fun `a captioned send to two chats and a group logs no caption, recipient or content`() {
        val created = a.manager.create(GROUP_TITLE, "", listOf(B, C))
        val groupId = (created as GroupOutcome.Created).groupId
        val chats =
            listOf(
                checkNotNull(a.party.messages.conversation(groupId)),
                a.party.messages.directConversation(B, now),
                a.party.messages.directConversation(D, now),
            )
        val secrets =
            mapOf(
                "the caption" to CAPTION,
                "the group's title" to GROUP_TITLE,
                "the group's id" to groupId,
                "the first image bytes as hex" to image.take(16).joinToString("") { "%02x".format(it) },
                "the first image bytes as base64" to Base64.getEncoder().encodeToString(image.copyOf(16)),
                "FFD8FF" to "FFD8FF",
            ) + listOf(A, B, C, D).associateBy { "the aci $it" } +
                chats.associate { "the conversation ${it.id}" to it.id }

        // The success path (the shared upload, a group batch and two direct messages), then the outbox's attempts.
        sendCaptioned(CaptureSendPlan(true, chats, emptyList()))
        now += 1_000
        a.party.outbox.runDue(now)
        assertNoLeak(secrets)

        // The failure paths: the relay refuses one peer's message five times, then the object store refuses an upload.
        val routes = relay.extraRoutes
        relay.extraRoutes = { caller, device, request ->
            if (request.method == HttpMethod.PUT && request.path == "/messages/$D") {
                HttpResponse(500, """{"error":{"code":"INTERNAL"}}""")
            } else {
                routes?.invoke(caller, device, request)
            }
        }
        sendCaptioned(CaptureSendPlan(false, chats.drop(2), emptyList()))
        repeat(Outbox.ATTEMPT_AT_MS.size) {
            now += 20_000
            a.party.outbox.runDue(now)
        }
        relay.blobPutStatus = 500
        sendCaptioned(CaptureSendPlan(true, chats, emptyList()), story = false)
        assertNoLeak(secrets)
        val named = logger.lines.any { "capture_send_upload_failed" in it }
        assertTrue(named, "the refused upload was not logged by name: ${logger.lines}")
    }

    private fun sendCaptioned(
        plan: CaptureSendPlan,
        story: Boolean = true,
    ) = runBlocking { captureSend(story).send(media, AttachmentOptions(), CAPTION, plan) }
}

private const val T0 = 1_700_000_000_000L
private const val IMAGE_SIZE = 4_096
private const val A = "0a000000-0000-4000-8000-00000000000a"
private const val B = "0b000000-0000-4000-8000-00000000000b"
private const val C = "0c000000-0000-4000-8000-00000000000c"
private const val D = "0d000000-0000-4000-8000-00000000000d"
private const val CAPTION = "Lunch at Rosa’s 4417"
private const val GROUP_TITLE = "Tenants Union"
