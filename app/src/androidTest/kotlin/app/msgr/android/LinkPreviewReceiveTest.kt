package app.msgr.android

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.LiveDelivery
import app.msgr.android.notify.MessageNotifier
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.content.LinkPreview
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.conversation.LinkPreviews
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.StoredLinkPreview
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * MSGR-5.12-ANDROID over the REAL incoming path: a peer's PQXDH ciphertext carrying a link preview is served by the TLS
 * relay stand-in, LiveDelivery's drain fetches it, msgr.db's protocol store decrypts it on this device and
 * MessageReceiver stores the row and its message_link_previews row. msgr.db is then closed and reopened (as a new
 * process would), and the conversation screen renders the card ONLY from the rows read back — no hand-built preview —
 * with a recording LocalUriHandler standing in for the browser.
 *
 * The linked site is a second local TLS server that records every request it gets: receiving and rendering must
 * leave it at ZERO, while the relay's own record shows the mailbox traffic and never the preview's plaintext.
 */
@RunWith(AndroidJUnit4::class)
class LinkPreviewReceiveTest {
    private val mailbox = MailboxServer()
    private val site = LinkedSite()

    @get:Rule
    val rules: RuleChain =
        RuleChain.outerRule(FreshMsgrDbRule()).around(SeededCredentialsRule()).around(mailbox).around(site)

    @get:Rule
    val compose = createComposeRule()

    private val context = targetContext()
    private val opened = mutableListOf<String>()
    private val recorder =
        object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        }

    private val actions =
        object : ConversationActions {
            override fun onBack() = Unit

            override fun onComposerChange(text: String) = Unit

            override fun onSend() = Unit

            override fun onReply(message: MessageRow) = Unit

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) = Unit
        }

    @Before
    fun background() {
        LiveDelivery.resetForTest()
        MessageNotifier.createChannel(context)
    }

    @After
    fun clear() {
        LiveDelivery.resetForTest()
        NotificationManagerCompat.from(context).cancelAll()
    }

    @Test
    fun aReceivedPreviewRendersFromMsgrDbAfterARestartOpensItsLinkAndTheSiteSeesNothing() {
        val url = site.url("/agenda-${UUID.randomUUID()}")
        val body = "Agenda: $url"
        val (conversationId, _) = receive(body, LinkPreview(url, TITLE, DESCRIPTION))

        closeMsgrDb()
        val rows = storedRows(conversationId)
        val row = rows.single { it.body == body }
        assertEquals("stored preview", StoredLinkPreview(url, TITLE, DESCRIPTION, null), row.linkPreview)
        show(rows)

        // The card is one clickable (merged) node; its lines are read from the unmerged tree.
        compose
            .onNodeWithTag(ConversationTags.previewTitle(row.id), useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals(TITLE)
        compose
            .onNodeWithTag(ConversationTags.previewDescription(row.id), useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals(DESCRIPTION)
        val host = checkNotNull(LinkPreviews.hostOf(url)) { "no host in $url" }
        compose
            .onNodeWithTag(ConversationTags.previewHost(row.id), useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals(host)
        val card = compose.onNodeWithTag(ConversationTags.previewCard(row.id)).getBoundsInRoot()
        val bubble = compose.onNodeWithTag(ConversationTags.message(row.id)).getBoundsInRoot()
        assertTrue("the card has no size: $card", card.right - card.left > 0.dp && card.bottom - card.top > 0.dp)
        assertTrue(
            "the card $card is not inside its message $bubble",
            card.left >= bubble.left &&
                card.right <= bubble.right &&
                card.top >= bubble.top &&
                card.bottom <= bubble.bottom,
        )

        compose.onNodeWithTag(ConversationTags.previewCard(row.id)).performClick()
        compose.waitForIdle()

        assertEquals("what the card opened", listOf(url), opened)
        assertEquals("requests the linked site received", emptyList<String>(), site.requests.toList())
        val leaked = mailbox.received.filter { TITLE in it || DESCRIPTION in it || url in it }
        assertTrue("preview plaintext sent to the relay: $leaked", leaked.isEmpty())
        assertTrue("preview plaintext served by the relay", mailbox.served.none { TITLE in it || url in it })
    }

    @Test
    fun aPreviewForALinkTheBodyDoesNotHoldIsDroppedOnTheDevice() {
        val url = site.url("/elsewhere")
        val body = "no link here ${UUID.randomUUID()}"
        val (conversationId, _) = receive(body, LinkPreview(url, TITLE))

        val row = storedRows(conversationId).single { it.body == body }
        show(listOf(row))

        assertEquals("a preview not in the body was stored", null, row.linkPreview)
        compose.onNodeWithTag(ConversationTags.previewCard(row.id)).assertDoesNotExist()
        assertEquals("requests the linked site received", emptyList<String>(), site.requests.toList())
    }

    /** Serves [body] with [preview] from a new peer and drains it as an FCM wake does; the conversation id/title. */
    private fun receive(
        body: String,
        preview: LinkPreview,
    ): Pair<String, String?> {
        val peer = Peer()
        val (guid, json) = peer.envelope(body, preview)
        mailbox.enqueue(guid, json)
        val result = runBlocking { LiveDelivery.drain(context, System.currentTimeMillis() + DRAIN_BUDGET_MS) }
        assertNotNull("the drain did not run (no runtime?)", result)
        return conversationOf(peer)
    }

    private fun storedRows(conversationId: String): List<MessageRow> = runBlocking {
        val db = msgrDb()
        withContext(MsgrDb.dispatcher) { db.messages.latestMessages(conversationId, WINDOW) }
    }

    private fun show(rows: List<MessageRow>) {
        val state = ConversationUiState(title = "Peer", selfAci = SERVED_ACI, messages = rows)
        compose.setContent {
            MsgrTheme {
                CompositionLocalProvider(LocalUriHandler provides recorder) {
                    ConversationScreen(state, ComposerState(), actions, ConversationFormat(ZoneOffset.UTC))
                }
            }
        }
    }

    /** The "linked site": a local TLS server that records every request it receives, and answers each with a page. */
    private class LinkedSite : ExternalResource() {
        private val server = MockWebServer()

        /** Every request the site received ("METHOD path"); the receiver must leave this empty. */
        val requests = CopyOnWriteArrayList<String>()

        fun url(path: String): String = server.url(path).toString()

        override fun before() {
            val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
            server.useHttps(HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory(), false)
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse {
                        requests += "${request.method} ${request.path}"
                        return MockResponse().setBody("<title>$TITLE</title>")
                    }
                }
            server.start()
        }

        override fun after() = server.shutdown()
    }

    private companion object {
        const val TITLE = "Tenants meeting agenda"
        const val DESCRIPTION = "Items for Thursday"
        const val DRAIN_BUDGET_MS = 9_000L
        const val WINDOW = 20
    }
}
