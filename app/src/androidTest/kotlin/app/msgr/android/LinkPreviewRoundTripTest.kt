package app.msgr.android

import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.LinkPreviewRuntime
import app.msgr.android.messaging.LiveDelivery
import app.msgr.android.notify.MessageNotifier
import app.msgr.android.ui.conversation.ConversationRoute
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import app.msgr.core.conversation.LinkPreviews
import app.msgr.core.messaging.AttachmentState
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import app.msgr.core.messaging.StoredLinkPreview
import app.msgr.core.previews.HostResolver
import app.msgr.core.previews.PreviewResponse
import app.msgr.core.previews.PreviewTransport
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * MSGR-5.12-ANDROID end to end through the PRODUCTION composer and receive path — no hand-built draft, preview row or
 * envelope content. [ConversationRoute] runs over the app's real msgr.db and messaging runtime:
 *
 * 1. the draft is typed into the composer; "Generate preview" is tapped, so the route's PreviewController asks the
 *    runtime's LinkPreviewRuntime, which fetches the "linked site" (a local TLS server, reached through the
 *    LinkPreviewRuntime test seam) and re-encodes, encrypts and uploads its thumbnail through the relay stand-in;
 * 2. Send is tapped: the route hands the Loaded preview to MessagingRuntime.send, and the outbox's real MessageSender
 *    opens a PQXDH session from the peer's served bundle and PUTs the ciphertext. The peer decrypts it with its own
 *    session — what its device would read — so the encrypted message itself is checked, not the app's row;
 * 3. the peer sends that same text and preview back (pointer included: its thumbnail is the blob this device
 *    uploaded); the mailbox drain decrypts it on device and the attachment runtime downloads the thumbnail from the
 *    relay;
 * 4. the route is torn down and msgr.db closed, as a new process would find it, then the route is composed again and
 *    renders both cards from the rows read back: host, title, description and the decrypted thumbnail, the original
 *    text intact; a tap on the received card opens its url through a recording LocalUriHandler.
 *
 * The linked site records every request: exactly the page and the thumbnail during Generate, and nothing after — the
 * receive and the render contact nobody. The relay's record never holds the url, title or description in plaintext.
 */
@RunWith(AndroidJUnit4::class)
class LinkPreviewRoundTripTest {
    private val peer = Peer()
    private val conversationId = "chat-${UUID.randomUUID()}"
    private val relay = MailboxServer(::relayRoute)
    private val site = LinkedSite()
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(FreshAttachmentsRule())
            .around(relay)
            .around(site)
            .around(compose)

    /** Every PUT /v1/messages/{peer} body, in arrival order; [opened] holds what the peer decrypted from them. */
    private val submitted = CopyOnWriteArrayList<String>()
    private val opened = mutableListOf<Content>()
    private var openedBodies = 0

    /** The relay's object store: blob id to the ciphertext PUT there. */
    private val blobs = ConcurrentHashMap<String, ByteArray>()

    private val uris = CopyOnWriteArrayList<String>()
    private val recorder =
        object : UriHandler {
            override fun openUri(uri: String) {
                uris += uri
            }
        }

    /** Whether the route is composed: false then true again is the "restart" around a closed msgr.db. */
    private val mounted = mutableStateOf(true)

    @Before
    fun setUp() {
        LiveDelivery.resetForTest()
        MessageNotifier.createChannel(targetContext())
        LinkPreviewRuntime.testSeams = LinkPreviewRuntime.TestSeams(site.transport(), PublicResolver)
        runBlocking { conversationDao().upsert(ConversationRow(id = conversationId, peerAci = peer.aci, title = PEER)) }
    }

    @After
    fun tearDown() {
        LinkPreviewRuntime.testSeams = null
        LiveDelivery.resetForTest()
        NotificationManagerCompat.from(targetContext()).cancelAll()
    }

    @Test
    fun aGeneratedPreviewIsSentEncryptedAndTheReceivedCardRendersAfterARestart() {
        val url = site.url("/agenda-${UUID.randomUUID()}")
        val body = "Agenda for Thursday: $url see you there"
        show()

        // 1. Generate on the real route: the only fetch, the page then its thumbnail.
        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).performTextInput(body)
        compose.awaitNode(hasTestTag(ConversationTags.PREVIEW_GENERATE))
        assertEquals("site requests before Generate", emptyList<String>(), site.requests.toList())
        compose.onNodeWithTag(ConversationTags.PREVIEW_GENERATE).performClick()
        compose.waitUntil(GENERATE_TIMEOUT_MS) { exists(hasText(TITLE)) && blobs.isNotEmpty() }
        val fetched = site.requests.toList()
        assertEquals("site requests made by Generate", listOf("GET ${pathOf(url)}", "GET $THUMB_PATH"), fetched)

        // 2. Send: the real encrypted message, as the peer's device reads it.
        compose.onNodeWithContentDescription("Send").assertIsEnabled().performClick()
        val sent = awaitSentText(body)
        val preview = checkNotNull(sent.linkPreview) { "the sent message carries no link preview" }
        assertEquals("sent body", body, sent.body)
        assertEquals("sent preview url", url, preview.url)
        assertEquals("sent preview title", TITLE, preview.title)
        assertEquals("sent preview description", DESCRIPTION, preview.description)
        val image = checkNotNull(preview.image) { "the sent preview has no thumbnail pointer" }
        assertTrue(
            "the thumbnail was not uploaded to the relay: ${image.attachmentId}",
            blobs.containsKey(image.attachmentId),
        )
        assertEquals("thumbnail content type", "image/jpeg", image.contentType)

        // 3. The peer sends the same text and preview back; the drain decrypts it on device and fetches the thumbnail.
        val (guid, envelope) = peer.envelope(body, preview)
        relay.enqueue(guid, envelope)
        assertNotNull(
            "the drain did not run (no runtime?)",
            runBlocking { LiveDelivery.drain(targetContext(), System.currentTimeMillis() + DRAIN_BUDGET_MS) },
        )
        compose.waitUntil(DOWNLOAD_TIMEOUT_MS) { settled(body) }

        // 4. Restart: no composition, msgr.db closed, then the route again over what was stored.
        restart()
        val rows = storedRows().filter { it.body == body }
        val outgoing = rows.single { it.senderAci == SERVED_ACI }
        val incoming = rows.single { it.senderAci == peer.aci }
        val stored = StoredLinkPreview(url, TITLE, DESCRIPTION, PREVIEW_IMAGE_INDEX)
        assertEquals("stored outgoing preview", stored, outgoing.linkPreview)
        assertEquals("stored incoming preview", stored, incoming.linkPreview)

        val host = checkNotNull(LinkPreviews.hostOf(url)) { "no host in $url" }
        listOf(outgoing, incoming).forEach { row ->
            val label = if (row == outgoing) "sent" else "received"
            // Two cards with thumbnails may not both fit on a phone screen: bring each one into view first.
            compose.scrollListToNode(ConversationTags.LIST, hasTestTag(ConversationTags.message(row.id)))
            awaitUnmerged(ConversationTags.previewImage(row.id))
            compose.onNodeWithTag(ConversationTags.previewImage(row.id), useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithTag(ConversationTags.previewHost(row.id), useUnmergedTree = true).assertTextEquals(host)
            compose.onNodeWithTag(ConversationTags.previewTitle(row.id), useUnmergedTree = true).assertTextEquals(TITLE)
            compose
                .onNodeWithTag(ConversationTags.previewDescription(row.id), useUnmergedTree = true)
                .assertTextEquals(DESCRIPTION)
            // The original text is still the message's text, shown beside its card.
            compose
                .onNode(
                    hasText(body) and hasAnyAncestor(hasTestTag(ConversationTags.message(row.id))),
                    useUnmergedTree = true,
                )
                .assertIsDisplayed()
            assertEquals("$label row body", body, row.body)
        }

        compose.onNodeWithTag(ConversationTags.previewCard(incoming.id)).performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { uris.isNotEmpty() }
        assertEquals("what the received card opened", listOf(url), uris.toList())
        assertEquals("site requests after receive, restart and render", fetched, site.requests.toList())
        assertNoPlaintextOnTheRelay(url)
    }

    @Test
    fun aRemovedPreviewFetchesNothingAndSendsTextOnly() {
        val url = site.url("/removed-${UUID.randomUUID()}")
        val body = "No card for $url please"
        show()

        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).performTextInput(body)
        compose.awaitNode(hasTestTag(ConversationTags.PREVIEW_REMOVE))
        compose.onNodeWithTag(ConversationTags.PREVIEW_REMOVE).performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { !exists(hasTestTag(ConversationTags.PREVIEW_CHIP)) }
        compose.onNodeWithContentDescription("Send").performClick()

        val sent = awaitSentText(body)
        assertNull("a removed preview was sent", sent.linkPreview)
        assertEquals("sent body", body, sent.body)
        assertEquals("site requests", emptyList<String>(), site.requests.toList())
        assertTrue("an upload was made for a removed preview: ${blobs.keys}", blobs.isEmpty())
        assertNull("stored preview", storedRows().single { it.body == body }.linkPreview)
    }

    @Test
    fun withLinkPreviewsOffTheComposerOffersNothingAndSendsTextOnly() {
        runBlocking { msgrDb().privacy.setLinkPreviews(false) }
        val url = site.url("/off-${UUID.randomUUID()}")
        val body = "Previews are off: $url"
        show()

        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).performTextInput(body)
        compose.waitForIdle()
        compose.onNodeWithTag(ConversationTags.PREVIEW_CHIP).assertDoesNotExist()
        compose.onNodeWithContentDescription("Send").performClick()

        val sent = awaitSentText(body)
        assertNull("a preview was sent with previews off", sent.linkPreview)
        assertEquals("site requests", emptyList<String>(), site.requests.toList())
    }

    private fun show() {
        compose.setContent {
            MsgrTheme {
                CompositionLocalProvider(LocalUriHandler provides recorder) {
                    if (mounted.value) {
                        ConversationRoute(
                            conversationId = conversationId,
                            lifecycle = ProcessLifecycleOwner.get().lifecycle,
                            onBack = {},
                        )
                    }
                }
            }
        }
        compose.awaitNode(hasTestTag(ConversationTags.COMPOSER_FIELD))
    }

    /** Leaves the conversation, closes msgr.db as a new process would find it, and opens the conversation again. */
    private fun restart() {
        compose.runOnIdle { mounted.value = false }
        compose.waitForIdle()
        closeMsgrDb()
        compose.runOnIdle { mounted.value = true }
        compose.awaitNode(hasTestTag(ConversationTags.COMPOSER_FIELD))
    }

    /**
     * Waits (bounded) until the peer has decrypted a text with [body] from the relay's PUTs, opening each new body
     * once in order (a ratchet message decrypts only once); the text the peer read.
     */
    private fun awaitSentText(body: String): Content.Text {
        compose.waitUntil(SEND_TIMEOUT_MS) {
            while (openedBodies < submitted.size) opened += peer.open(submitted[openedBodies++])
            opened.any { it is Content.Text && it.body == body }
        }
        return opened.filterIsInstance<Content.Text>().single { it.body == body }
    }

    /** Both rows with [body] are stored, the outgoing one has left the outbox, the incoming thumbnail is decrypted. */
    private fun settled(body: String): Boolean {
        val rows = storedRows().filter { it.body == body }
        val outgoing = rows.firstOrNull { it.senderAci == SERVED_ACI } ?: return false
        val incoming = rows.firstOrNull { it.senderAci == peer.aci } ?: return false
        check(outgoing.status != MessageStatus.Failed) { "the outgoing message failed" }
        return outgoing.status != MessageStatus.Sending &&
            incoming.attachments.singleOrNull()?.state == AttachmentState.Ready
    }

    private fun storedRows(): List<MessageRow> = runBlocking {
        val db = msgrDb()
        withContext(MsgrDb.dispatcher) { db.messages.latestMessages(conversationId, WINDOW) }
    }

    private fun exists(matcher: SemanticsMatcher): Boolean {
        val nodes = compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes()
        return nodes.isNotEmpty()
    }

    /** Waits (bounded) for a node tagged [tag] in the unmerged tree: a card's parts merge into its clickable node. */
    private fun awaitUnmerged(tag: String) = compose.waitUntil(ASYNC_TIMEOUT_MS) { exists(hasTestTag(tag)) }

    private fun assertNoPlaintextOnTheRelay(url: String) {
        val leaked = relay.received.filter { TITLE in it || DESCRIPTION in it || url in it }
        assertTrue("preview plaintext sent to the relay: $leaked", leaked.isEmpty())
        assertTrue("preview plaintext served by the relay", relay.served.none { TITLE in it || url in it })
    }

    private fun pathOf(url: String): String = url.substringAfter("://").let { it.substring(it.indexOf('/')) }

    /**
     * The relay routes beyond the mailbox: the peer's key bundle, PUT /v1/messages to the peer (recorded for it to
     * decrypt), and the attachment store — upload-url minting a presigned url on this same TLS server, the blob PUT and
     * GET, and download-url for a stored blob.
     */
    private fun relayRoute(request: RecordedRequest): MockResponse? {
        val method = request.method
        val path = request.path.orEmpty()
        val download = Regex("/v1/attachments/([^/]+)/download-url").matchEntire(path)?.groupValues?.get(1)
        return when {
            method == "GET" && path.startsWith("/v1/keys/${peer.aci}/") -> json(peer.keysJson())
            method == "PUT" && path == "/v1/messages/${peer.aci}" -> {
                submitted += request.body.clone().readUtf8()
                json("{}")
            }
            method == "POST" && path == "/v1/attachments/upload-url" -> {
                val id = UUID.randomUUID().toString()
                val length = JSONObject(request.body.clone().readUtf8()).getLong("contentLength")
                json(
                    """{"attachmentId":"$id","uploadUrl":"${relay.url("$BLOBS$id")}",""" +
                        """"uploadHeaders":{"content-length":"$length"}}""",
                )
            }
            method == "PUT" && path.startsWith(BLOBS) -> {
                blobs[path.removePrefix(BLOBS)] = request.body.clone().readByteArray()
                MockResponse().setResponseCode(200)
            }
            method == "GET" && download != null && blobs.containsKey(download) ->
                json("""{"downloadUrl":"${relay.url("$BLOBS$download")}"}""")
            method == "GET" && path.startsWith(BLOBS) ->
                blobs[path.removePrefix(BLOBS)]?.let { MockResponse().setBody(Buffer().write(it)) }
            else -> null
        }
    }

    private fun json(body: String): MockResponse {
        val response = MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json")
        return response.setBody(body)
    }

    /**
     * The "linked site": a local TLS server recording every request, serving one page with og metadata (its og:image
     * on the same site) and the JPEG thumbnail. Only the sender's Generate may reach it.
     */
    private class LinkedSite : ExternalResource() {
        private val server = MockWebServer()
        private val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()

        /** Every request the site received ("METHOD path"). */
        val requests = CopyOnWriteArrayList<String>()

        fun url(path: String): String = server.url(path).toString()

        /**
         * The preview fetch's one hop, over a client that trusts only this site's certificate and follows no
         * redirect — the production fetcher's policy (https, address, redirect count, size, deadline) still decides.
         */
        fun transport(): PreviewTransport {
            val tls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
            val client =
                OkHttpClient
                    .Builder()
                    .sslSocketFactory(tls.sslSocketFactory(), tls.trustManager)
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .build()
            return PreviewTransport { url, _ ->
                client.newCall(Request.Builder().url(url).get().build()).execute().use { response ->
                    PreviewResponse(
                        status = response.code,
                        location = response.header("Location"),
                        contentType = response.header("Content-Type"),
                        contentLength = response.header("Content-Length")?.toLongOrNull(),
                        body = ByteArrayInputStream(response.body?.bytes() ?: ByteArray(0)),
                    )
                }
            }
        }

        override fun before() {
            server.useHttps(HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory(), false)
            val thumbnail = thumbnailJpeg()
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        requests += "${request.method} ${request.path}"
                        return if (request.path == THUMB_PATH) {
                            MockResponse().setHeader("Content-Type", "image/jpeg").setBody(Buffer().write(thumbnail))
                        } else {
                            MockResponse()
                                .setHeader("Content-Type", "text/html; charset=utf-8")
                                .setBody(page(url(THUMB_PATH)))
                        }
                    }
                }
            server.start()
        }

        override fun after() = server.shutdown()

        private fun page(image: String): String {
            val meta =
                """<meta property="og:title" content="$TITLE">""" +
                    """<meta property="og:description" content="$DESCRIPTION">""" +
                    """<meta property="og:image" content="$image">"""
            return "<html><head><title>ignored</title>$meta</head><body>agenda</body></html>"
        }

        private fun thumbnailJpeg(): ByteArray {
            val bitmap = Bitmap.createBitmap(THUMB_WIDTH, THUMB_HEIGHT, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.rgb(THUMB_RED, THUMB_GREEN, THUMB_BLUE))
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            bitmap.recycle()
            return out.toByteArray()
        }
    }

    /**
     * The fetcher's resolver seam: the local site's host answered with a PUBLIC address, so AddressPolicy lets the
     * hop through (the transport above connects to the local server itself).
     */
    private object PublicResolver : HostResolver {
        override fun resolve(host: String): List<InetAddress> {
            val publicAddress = byteArrayOf(93, 184.toByte(), 216.toByte(), 34)
            return listOf(InetAddress.getByAddress(host, publicAddress))
        }
    }

    private companion object {
        const val PEER = "Peer"
        const val TITLE = "Tenants meeting agenda"
        const val DESCRIPTION = "Items for Thursday"
        const val THUMB_PATH = "/thumb.jpg"
        const val BLOBS = "/blobs/"
        const val PREVIEW_IMAGE_INDEX = 0
        const val THUMB_WIDTH = 64
        const val THUMB_HEIGHT = 48
        const val THUMB_RED = 30
        const val THUMB_GREEN = 120
        const val THUMB_BLUE = 200
        const val JPEG_QUALITY = 90
        const val WINDOW = 20

        /** Generate's own bound is 10 s (LinkPreviewFetcher.DEADLINE_MS), plus the re-encode and the upload. */
        const val GENERATE_TIMEOUT_MS = 20_000L

        /** The outbox's first attempt plus a PQXDH session from a fetched bundle. */
        const val SEND_TIMEOUT_MS = 20_000L
        const val DOWNLOAD_TIMEOUT_MS = 20_000L
        const val DRAIN_BUDGET_MS = 9_000L
    }
}
