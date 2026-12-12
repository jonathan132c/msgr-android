package app.msgr.android

import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.attachments.ImageSanitizer
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.CaptureSendOutcome
import app.msgr.android.messaging.Messaging
import app.msgr.core.camera.CaptureSendPlan
import app.msgr.core.camera.PhotoEdits
import app.msgr.core.content.Content
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * MSGR-31.20-ANDROID AC3 on the emulator, end to end through the production send: a capture that really carries GPS,
 * device and timestamp EXIF ([CameraSendFixtures]) is sent with View once on to TWO chats by the messaging runtime's
 * own AttachmentRuntime.sendCapture over a relay that knows two peers. The relay sees exactly one upload-url request
 * and one object PUT and two separate PUT /v1/messages bodies; each peer decrypts its own with its own session to one
 * view-once image pointer (the SAME pointer, with the caption); the blob that pointer names has none of the capture's
 * metadata (ExifInterface: the strip is :app's re-encode, which :core cannot run); the sender's rows are view-once
 * rows with nothing to open; and the app's logcat holds none of the caption, ids or bytes (a supplement — :core's
 * recording Logger sink, in CaptureSendViewOnceTest, is the sink of record). Every wait is on its effect (the send's
 * answer, the relay's recorded request), bounded and named.
 */
@RunWith(AndroidJUnit4::class)
class CameraSendViewOnceFlowTest {
    private val mara = Peer()
    private val sam = Peer()
    private val relay = TwoPeerRelay(listOf(mara, sam))
    private val scratch = File(targetContext().cacheDir, "camera-send-view-once").also { it.mkdirs() }

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(relay.mailbox)
            .around(FreshSettingsRule())
            .around(FreshAttachmentsRule())

    @After
    fun clean() {
        scratch.deleteRecursively()
        captureDir().deleteRecursively()
        recordTempDir().deleteRecursively()
    }

    @Test
    fun aViewOnceCaptureToTwoChatsIsOneUploadAndTwoSeparateMessagesWithTheSamePointerAndNoMetadata() {
        val tagged = CameraSendFixtures.taggedJpeg(scratch)
        val before = ExifInterface(ByteArrayInputStream(tagged))
        CameraSendFixtures.JPEG_TAGS.forEach { assertTrue("the fixture has no $it", before.getAttribute(it) != null) }
        val logcat = UiAutomationLogcat()
        logcat.clear()
        val app = targetContext()
        val maraChat = ConversationFixture.conversation("mara").copy(peerAci = mara.aci)
        val samChat = ConversationFixture.conversation("sam").copy(peerAci = sam.aci, title = "Sam Ortega")

        runBlocking {
            val db = MsgrDb.get(app)
            db.conversations.upsert(maraChat)
            db.conversations.upsert(samChat)
            val runtime = checkNotNull(Messaging.get(app)) { "no messaging runtime" }
            val store = CaptureStore(app)
            val id = store.newId()
            store.open(id).use { it.write(tagged) }
            val plan = CaptureSendPlan(false, listOf(maraChat, samChat), emptyList(), viewOnce = true)

            val answered = CompletableDeferred<CaptureSendOutcome>()
            runtime.attachments.sendCapture(id, plan, CAPTION, PhotoEdits.None, null) { answered.complete(it.outcome) }
            val outcome = withTimeout(SEND_TIMEOUT_MS) { answered.await() }
            assertEquals("the send's answer", CaptureSendOutcome.Enqueued, outcome)
        }

        awaitThat("a message PUT for each of the two peers") { relay.submitted.size == 2 }
        val upload = relay.mailbox.received.count { it.startsWith("POST /v1/attachments/upload-url") }
        assertEquals("upload-url requests: ${relay.requests}", 1, upload)
        assertEquals("object PUTs: ${relay.requests}", 1, relay.blobPuts.get())
        val maraDoc = relay.opened(mara).filterIsInstance<Content.Attachment>().single()
        val samDoc = relay.opened(sam).filterIsInstance<Content.Attachment>().single()
        val ciphertexts = listOf(mara, sam).map { relay.ciphertextTo(it) }
        assertNotEquals("the two ciphertexts are one", ciphertexts[0], ciphertexts[1])
        val pointer = maraDoc.attachments.single()
        assertEquals("the same pointer for both chats", pointer, samDoc.attachments.single())
        assertTrue("pointer.viewOnce", pointer.viewOnce)
        assertEquals("pointer content type", "image/jpeg", pointer.contentType)
        assertEquals("the captions", listOf(CAPTION, CAPTION), listOf(maraDoc.body, samDoc.body))
        assertEquals("objects uploaded", setOf(pointer.attachmentId), relay.blobs.keys)

        val delivered = openBlob(checkNotNull(relay.blobs[pointer.attachmentId]), pointer)
        assertTrue("the peer's decrypted attachment is not a JPEG", delivered.isJpeg())
        assertFalse("the capture went out as recorded", delivered.contentEquals(tagged))
        val after = ExifInterface(ByteArrayInputStream(delivered))
        ImageSanitizer.METADATA_TAGS.forEach { assertNull("$it reached the peer", after.getAttribute(it)) }
        assertNull("a location reached the peer", after.latLong)

        // The sender keeps no copy of a view-once photo: each row is a view-once row with nothing to open.
        val rows = runBlocking { listOf(maraChat, samChat).map { MsgrDb.get(app).messages.messages(it.id).single() } }
        assertEquals("the sender's rows' kind", List(2) { MessageKind.ViewOnce }, rows.map { it.kind })
        val states = rows.map { it.attachments.single().state }
        assertEquals("the sender's rows' state", List(2) { AttachmentState.Viewed }, states)
        awaitThat("the capture deleted after the send") { captureFiles().isEmpty() }

        // Supplement: nothing of the send in this app's log (the :core sink asserts the same with a non-empty guard).
        val log = logcat.read().lowercase()
        listOf(CAPTION, mara.aci, sam.aci, pointer.attachmentId).forEach {
            assertFalse("logcat carries $it", it.lowercase() in log)
        }
    }

    /** Waits until [done] holds, checking it every [POLL_MS]; fails naming [what] after [SEND_TIMEOUT_MS]. */
    private fun awaitThat(
        what: String,
        done: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + SEND_TIMEOUT_MS
        while (!done()) {
            check(SystemClock.uptimeMillis() < deadline) { "$what: not within $SEND_TIMEOUT_MS ms" }
            SystemClock.sleep(POLL_MS)
        }
    }

    private companion object {
        const val CAPTION = "Lunch at Rosa’s 4417"
        const val SEND_TIMEOUT_MS = 45_000L
        const val POLL_MS = 50L
    }
}

/** This process's logcat through the instrumentation's shell: cleared before the send, read after it. */
private class UiAutomationLogcat {
    private val automation = InstrumentationRegistry.getInstrumentation().uiAutomation

    fun clear() {
        run("logcat -c")
    }

    fun read(): String = run("logcat -d --pid=${Process.myPid()}")

    private fun run(command: String): String {
        val output = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        return output.use { it.readBytes().toString(Charsets.UTF_8) }
    }
}

/**
 * The relay of this file only: [MailboxServer] plus two peers' key bundles, PUT /v1/messages/{aci} per peer (each body
 * kept for that peer to decrypt) and the attachment store (upload-url minting a presigned url on the same TLS server,
 * the object PUT kept in [blobs]). ShareRelay serves one peer and its share tests depend on that, so it stays as is.
 */
private class TwoPeerRelay(
    private val peers: List<Peer>,
) {
    val mailbox = MailboxServer(::route)

    /** The PUT /v1/messages/{aci} body each peer was sent, by aci. */
    val submitted = ConcurrentHashMap<String, String>()

    /** The object store: blob id to the ciphertext PUT there. */
    val blobs = ConcurrentHashMap<String, ByteArray>()

    /** Object PUTs received. */
    val blobPuts = AtomicInteger()

    /** "METHOD path" of every request routed here. */
    val requests = CopyOnWriteArrayList<String>()

    /** What [peer] decrypted from the one body sent to it (a ratchet message decrypts only once). */
    @Synchronized
    fun opened(peer: Peer): List<Content> = peer.open(bodyTo(peer))

    /** The `content` (base64 ciphertext) of the one envelope sent to [peer]. */
    fun ciphertextTo(peer: Peer): String {
        val envelope = JSONObject(bodyTo(peer)).getJSONArray("messages").getJSONObject(0)
        return envelope.getString("content")
    }

    private fun bodyTo(peer: Peer): String = checkNotNull(submitted[peer.aci]) { "nothing sent to ${peer.aci}" }

    private fun route(request: RecordedRequest): MockResponse? {
        val method = request.method
        val path = request.path.orEmpty()
        requests += "$method $path"
        val keysFor = peers.firstOrNull { method == "GET" && path.startsWith("/v1/keys/${it.aci}/") }
        val messagesTo = peers.firstOrNull { method == "PUT" && path == "/v1/messages/${it.aci}" }
        return when {
            keysFor != null -> json(keysFor.keysJson())
            messagesTo != null -> {
                submitted[messagesTo.aci] = request.body.clone().readUtf8()
                json("{}")
            }
            method == "POST" && path == "/v1/attachments/upload-url" -> {
                val id = UUID.randomUUID().toString()
                val length = JSONObject(request.body.clone().readUtf8()).getLong("contentLength")
                json(
                    """{"attachmentId":"$id","uploadUrl":"${mailbox.url("$BLOBS$id")}",""" +
                        """"uploadHeaders":{"content-length":"$length"}}""",
                )
            }
            method == "PUT" && path.startsWith(BLOBS) -> {
                blobPuts.incrementAndGet()
                blobs[path.removePrefix(BLOBS)] = request.body.clone().readByteArray()
                MockResponse().setResponseCode(200)
            }
            method == "GET" && path.startsWith(BLOBS) ->
                blobs[path.removePrefix(BLOBS)]?.let { MockResponse().setBody(Buffer().write(it)) }
            else -> null
        }
    }

    private fun json(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private companion object {
        const val BLOBS = "/blobs/"
    }
}
