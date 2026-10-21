package app.msgr.android

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import app.msgr.android.attachments.EncryptedAttachmentStore
import app.msgr.android.db.MsgrDb
import app.msgr.android.net.MsgrHttp
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ViewerScale
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.StoredAttachment
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.rules.ExternalResource
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * MSGR-5.8-ANDROID: the relay and object store the app's OWN attachment runtime downloads from in ImageViewerTest — a
 * TLS MockWebServer only MsgrHttp's test seam trusts, set inside SeededCredentialsRule's default relay. GET
 * /v1/attachments/<id>/download-url answers with an https URL on this same server when [objects] holds the id (404,
 * the downloader's permanent Failed, otherwise), GET /blobs/<id> serves the ciphertext, and every request is
 * [recorded], so a test can show what the app sent. While [holdDownloads] is set, a download-url request waits for
 * [releaseDownloads] (bounded), which keeps the viewer's loading state on screen long enough to assert it.
 */
class AttachmentRelayRule : ExternalResource() {
    private val server = MockWebServer()
    val recorded = CopyOnWriteArrayList<RecordedRequest>()
    val objects = ConcurrentHashMap<String, ByteArray>()

    @Volatile
    private var hold: CountDownLatch? = null

    @Volatile
    private var blobBase = ""

    /** Download-url requests wait from now until [releaseDownloads]. */
    fun holdDownloads() {
        hold = CountDownLatch(1)
    }

    fun releaseDownloads() {
        hold?.countDown()
        hold = null
    }

    /** Requests for the download URL of [attachmentId] so far. */
    fun downloadUrlRequests(attachmentId: String): Int = recorded.count { it.path == "/v1/attachments/$attachmentId/download-url" }

    /**
     * Every request that uploaded an attachment (upload-url, an object PUT) or whose body carried any of [plaintext] —
     * a slice of up to 64 bytes from its middle, which no ciphertext or JSON would contain by chance.
     */
    fun uploads(plaintext: ByteArray): List<String> {
        val length = minOf(PROBE_BYTES, plaintext.size)
        val start = (plaintext.size - length) / 2
        val probe = plaintext.copyOfRange(start, start + length).toByteString()
        return bodies
            .filter { (request, body) ->
                val attachmentUpload =
                    request.method in UPLOAD_METHODS &&
                        (request.path.orEmpty().startsWith(ATTACHMENTS) || request.path.orEmpty().startsWith(BLOBS))
                attachmentUpload || body.indexOf(probe) >= 0
            }.map { (request, _) -> "${request.method} ${request.path}" }
    }

    /** Each recorded request with a copy of its body (the recorded Buffer is consumed when read). */
    private val bodies = CopyOnWriteArrayList<Pair<RecordedRequest, ByteString>>()

    override fun before() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        server.useHttps(serverTls.sslSocketFactory(), false)
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    recorded += request
                    bodies += request to request.body.snapshot()
                    return respond(request)
                }
            }
        server.start()
        blobBase = server.url("/blobs/").toString()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        MsgrHttp.overrideForTest(server.url("/v1").toString().trimEnd('/'), clientTls.sslSocketFactory(), clientTls.trustManager)
    }

    override fun after() {
        releaseDownloads()
        MsgrHttp.resetForTest()
        server.shutdown()
    }

    private fun respond(request: RecordedRequest): MockResponse {
        val path = request.path.orEmpty()
        val located = DOWNLOAD_URL.matchEntire(path)?.groupValues?.get(1)
        val blob = path.removePrefix(BLOBS).takeIf { path.startsWith(BLOBS) }
        return when {
            request.method == "GET" && located != null -> {
                hold?.await(HOLD_LIMIT_MS, TimeUnit.MILLISECONDS)
                if (objects.containsKey(located)) json("""{"downloadUrl":"$blobBase$located"}""") else notFound()
            }
            request.method == "GET" && blob != null ->
                objects[blob]?.let { MockResponse().setResponseCode(200).setBody(Buffer().write(it)) } ?: notFound()
            else -> notFound()
        }
    }

    private fun json(body: String) = MockResponse().setResponseCode(200).setBody(body)

    private fun notFound() = MockResponse().setResponseCode(404).setBody("{}")

    private companion object {
        val DOWNLOAD_URL = Regex("/v1/attachments/([^/]+)/download-url")
        const val BLOBS = "/blobs/"
        const val ATTACHMENTS = "/v1/attachments"
        val UPLOAD_METHODS = setOf("PUT", "POST")
        const val PROBE_BYTES = 64
        const val HOLD_LIMIT_MS = 30_000L
    }
}

/** The pointer of a stored photo whose bytes are written straight into the encrypted store (never downloaded). */
fun storedPhotoPointer(
    id: String,
    size: Long,
): AttachmentPointer = attachmentPointer(id).copy(size = size)

/**
 * A received photo row ([MessageKind.Attachment], one attachment in [state]) from Mara in the fixture conversation.
 * [expireAt] makes it a disappearing message already read, so only an expiry pass at or after that time removes it.
 */
fun receivedPhoto(
    id: String,
    pointer: AttachmentPointer,
    state: AttachmentState,
    minute: Int = 10,
    expireAt: Long? = null,
): MessageRow = MessageRow(
    id = id,
    conversationId = "mara",
    senderAci = ConversationFixture.MARA_ACI,
    sentAt = ConversationFixture.at(14, minute),
    receivedAt = ConversationFixture.at(14, minute),
    status = MessageStatus.Read,
    kind = MessageKind.Attachment,
    attachments = listOf(StoredAttachment(0, pointer, state)),
    readAt = expireAt?.let { ConversationFixture.at(14, minute) },
    expireAt = expireAt,
    expireTimerSeconds = if (expireAt != null) ConversationFixture.WEEK_SECONDS else 0,
)

/** Writes the fixture conversation and [rows] into msgr.db through the DAOs, as already read. */
fun seedPhotoConversation(vararg rows: MessageRow) = runBlocking {
    conversationDao().upsert(ConversationFixture.conversation())
    withContext(MsgrDb.dispatcher) {
        val messages = MsgrDb.get(targetContext()).messages
        rows.forEach { check(messages.insertMessage(it, incoming = false)) { "seeding ${it.id} was refused" } }
    }
}

/** Stores [plaintext] as attachment 0 of [messageId] in the app's real encrypted store, as a finished download does. */
fun storePlaintext(
    messageId: String,
    plaintext: ByteArray,
) {
    EncryptedAttachmentStore(targetContext()).open(messageId, 0).use { it.write(plaintext) }
}

/** msgr.db's current row for [id], read on the single writer; null once it is deleted. */
fun storedMessage(id: String): MessageRow? = runBlocking {
    withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()).messages.message(id) }
}

/** The image viewer's zoomable photo. */
val viewerImage: SemanticsMatcher = hasTestTag(ConversationTags.IMAGE_VIEWER_IMAGE)

/** The viewer's photo node as it is laid out now. */
fun ComposeTestRule.viewerImageNode(): SemanticsNode = onAllNodes(viewerImage).fetchSemanticsNodes().single()

/** The scale the viewer reports for its photo right now (its ViewerScale semantics). */
fun ComposeTestRule.viewerScale(): Float = viewerImageNode().config[ViewerScale]

/**
 * Waits (bounded) until the viewer reports a scale [accept]s — gestures settle on the compose clock, not at once.
 * Like [awaitGone], each poll reads the tree only once Compose is idle.
 */
fun ComposeTestRule.awaitViewerScale(accept: (Float) -> Boolean) {
    waitUntil(ASYNC_TIMEOUT_MS) {
        waitForIdle()
        onAllNodes(viewerImage).fetchSemanticsNodes().singleOrNull()?.config?.getOrNull(ViewerScale)?.let(accept) == true
    }
}

/**
 * Waits (bounded) until no node matches [matcher]. Each poll first waits for Compose to go idle: a semantics read
 * from the test thread that overlaps a main-thread draw can trip Compose 1.8's "multithreaded access to
 * SnapshotStateObserver" check, and did once in a tight poll here while the viewer was being removed.
 */
fun ComposeTestRule.awaitGone(matcher: SemanticsMatcher) {
    waitUntil(ASYNC_TIMEOUT_MS) {
        waitForIdle()
        onAllNodes(matcher).fetchSemanticsNodes().isEmpty()
    }
}
