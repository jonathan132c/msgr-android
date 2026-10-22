package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.messaging.LinkPreviewRuntime
import app.msgr.android.messaging.LiveDelivery
import app.msgr.android.ui.conversation.ConversationRoute
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.chatlist.ConversationRow
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * MSGR-11.44-ANDROID: a Generated preview that is never sent does not leave its encrypted thumbnail upload behind.
 * The route's PreviewController is remembered per conversation; leaving the conversation — the route leaving the
 * composition, or the same route switching to another conversation — must hand an unsent Loaded thumbnail to
 * LinkPreviewRuntime.discard, which deletes its file from EncryptedAttachmentStore's outbox directory.
 *
 * The signal is the file on disk, not the controller's state: "Generate preview" runs the PRODUCTION path (the real
 * fetch policy through the LinkPreviewRuntime test seam to a local TLS site, the real re-encode, encrypt and upload
 * through the relay stand-in), the outbox file is seen to appear, and after leaving it must be gone.
 */
@RunWith(AndroidJUnit4::class)
class ConversationPreviewDisposeTest {
    private val conversationId = "chat-${UUID.randomUUID()}"
    private val otherId = "chat-${UUID.randomUUID()}"
    private val relay = MailboxServer(::relayRoute)
    private val site = LinkPreviewSite()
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

    /** The relay's object store: blob id to the ciphertext PUT there. */
    private val blobs = ConcurrentHashMap<String, ByteArray>()

    /** Whether the route is composed, and which conversation it shows. */
    private val mounted = mutableStateOf(true)
    private val shown = mutableStateOf(conversationId)

    @Before
    fun setUp() {
        LiveDelivery.resetForTest()
        LinkPreviewRuntime.testSeams = LinkPreviewRuntime.TestSeams(site.transport(), PublicPreviewResolver)
        runBlocking {
            conversationDao().upsert(ConversationRow(id = conversationId, peerAci = PEER_ACI, title = "Peer"))
            conversationDao().upsert(ConversationRow(id = otherId, peerAci = OTHER_ACI, title = "Other"))
        }
    }

    @After
    fun tearDown() {
        LinkPreviewRuntime.testSeams = null
        LiveDelivery.resetForTest()
    }

    @Test
    fun leavingTheConversationDeletesAnUnsentPreviewThumbnail() {
        generateUnsentPreview()

        compose.runOnIdle { mounted.value = false }

        assertOutboxEmptied("after the route left the composition")
    }

    @Test
    fun switchingToAnotherConversationDeletesTheUnsentPreviewThumbnail() {
        generateUnsentPreview()

        compose.runOnIdle { shown.value = otherId }
        compose.awaitNode(hasTestTag(ConversationTags.COMPOSER_FIELD))

        assertOutboxEmptied("after the route switched conversation")
    }

    /** Composes the route, types a linked draft and taps Generate; waits for the Loaded card and its outbox file. */
    private fun generateUnsentPreview() {
        compose.setContent {
            MsgrTheme {
                if (mounted.value) {
                    ConversationRoute(
                        conversationId = shown.value,
                        lifecycle = ProcessLifecycleOwner.get().lifecycle,
                        onBack = {},
                    )
                }
            }
        }
        compose.awaitNode(hasTestTag(ConversationTags.COMPOSER_FIELD))
        val url = site.url("/agenda-${UUID.randomUUID()}")
        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).performTextInput("Agenda: $url")
        compose.awaitNode(hasTestTag(ConversationTags.PREVIEW_GENERATE))
        compose.onNodeWithTag(ConversationTags.PREVIEW_GENERATE).performClick()
        compose.waitUntil(GENERATE_TIMEOUT_MS) {
            loaded() && blobs.isNotEmpty() && outboxFiles().isNotEmpty()
        }
        assertEquals("outbox files of one Generate: ${outboxFiles()}", 1, outboxFiles().size)
    }

    private fun loaded(): Boolean = compose
        .onAllNodes(hasText(LinkPreviewSite.TITLE), useUnmergedTree = true)
        .fetchSemanticsNodes()
        .isNotEmpty()

    /** Waits (bounded) on the outbox directory itself; the failure names what is still there. */
    private fun assertOutboxEmptied(label: String) {
        // A timeout is reported by the assertion below, which names the files left behind.
        runCatching { compose.waitUntil(ASYNC_TIMEOUT_MS) { outboxFiles().isEmpty() } }
        assertEquals("outbox files $label", emptyList<String>(), outboxFiles())
    }

    /** Files under filesDir/attachments/outbox: the encrypted uploads waiting for a send. */
    private fun outboxFiles(): List<String> = attachmentFiles().filter { it.startsWith("outbox/") }

    /** The attachment store only: upload-url minting a presigned url on this TLS server, and the blob PUT. */
    private fun relayRoute(request: RecordedRequest): MockResponse? {
        val path = request.path.orEmpty()
        return when {
            request.method == "POST" && path == "/v1/attachments/upload-url" -> {
                val id = UUID.randomUUID().toString()
                val length = JSONObject(request.body.clone().readUtf8()).getLong("contentLength")
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(
                        """{"attachmentId":"$id","uploadUrl":"${relay.url("$BLOBS$id")}",""" +
                            """"uploadHeaders":{"content-length":"$length"}}""",
                    )
            }
            request.method == "PUT" && path.startsWith(BLOBS) -> {
                blobs[path.removePrefix(BLOBS)] = request.body.clone().readByteArray()
                MockResponse().setResponseCode(200)
            }
            else -> null
        }
    }

    private companion object {
        const val PEER_ACI = "00000000-0000-4000-8000-0000000000c1"
        const val OTHER_ACI = "00000000-0000-4000-8000-0000000000c2"
        const val BLOBS = "/blobs/"

        /** Generate's own bound is 10 s (LinkPreviewFetcher.DEADLINE_MS), plus the re-encode and the upload. */
        const val GENERATE_TIMEOUT_MS = 20_000L
    }
}
