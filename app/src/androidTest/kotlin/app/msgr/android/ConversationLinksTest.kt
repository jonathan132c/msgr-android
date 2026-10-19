package app.msgr.android

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.conversation.MessageMenuState
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset

/**
 * MSGR-5.10-ANDROID: web links in text messages, on the REAL ConversationScreen. The composition's LocalUriHandler —
 * in the app, AndroidUriHandler's ACTION_VIEW to the system browser — is replaced by a recorder, so every test sees
 * exactly what the production link handler hands to the browser, and that nothing reaches it without a tap on a link.
 * Taps land on the link's own characters, located from the text's layout each run, never on fixed pixel offsets.
 */
@RunWith(AndroidJUnit4::class)
class ConversationLinksTest {
    @get:Rule
    val compose = createComposeRule()

    private val self = "00000000-0000-4000-8000-0000000000a1"
    private val opened = mutableListOf<String>()
    private val menus = mutableListOf<String>()
    private val replies = mutableListOf<String>()
    private val retries = mutableListOf<String>()
    private val copied = mutableListOf<String?>()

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

            override fun onReply(message: MessageRow) {
                replies += message.id
            }

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) {
                retries += message.id
            }

            override fun onMessageMenu(message: MessageRow) {
                menus += message.id
            }

            override fun onCopy(message: MessageRow) {
                copied += message.body
            }
        }

    private fun row(
        id: String,
        body: String,
        outgoing: Boolean,
        status: MessageStatus = MessageStatus.Read,
    ) = MessageRow(
        id = id,
        conversationId = "mara",
        senderAci = if (outgoing) self else ConversationFixture.MARA_ACI,
        sentAt = ConversationFixture.at(14, 10 + id.length),
        body = body,
        status = status,
    )

    private fun show(
        messages: List<MessageRow>,
        menu: MessageMenuState? = null,
    ) {
        val state = ConversationUiState(title = "Mara Okafor", selfAci = self, messages = messages, menu = menu)
        compose.setContent {
            MsgrTheme {
                CompositionLocalProvider(LocalUriHandler provides recorder) {
                    ConversationScreen(state, ComposerState(), actions, ConversationFormat(ZoneOffset.UTC))
                }
            }
        }
        compose.waitForIdle()
    }

    /** The body's Text node inside message [id] (unmerged: the bubble merges its children). */
    private fun bodyNode(
        id: String,
        body: String,
    ): SemanticsNodeInteraction = compose.onNode(
        hasText(body) and hasAnyAncestor(hasTestTag(ConversationTags.message(id))),
        useUnmergedTree = true,
    )

    /** The centre of [text]'s middle character inside message [id]'s body, in the body node's own coordinates. */
    private fun centreOf(
        id: String,
        body: String,
        text: String,
    ): Offset {
        val start = body.indexOf(text)
        assertTrue("'$text' in '$body'", start >= 0)
        val layouts = mutableListOf<TextLayoutResult>()
        val node = bodyNode(id, body).fetchSemanticsNode()
        compose.runOnIdle { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) }
        assertTrue("a text layout for message $id", layouts.isNotEmpty())
        return layouts.first().getBoundingBox(start + text.length / 2).center
    }

    private fun tap(
        id: String,
        body: String,
        text: String,
    ) {
        val at = centreOf(id, body, text)
        bodyNode(id, body).performTouchInput { click(at) }
        compose.waitForIdle()
    }

    /** The links accessibility services see inside message [id]: enabled nodes with a click action. */
    private fun linkNodes(id: String) = compose.onAllNodes(
        hasClickAction() and isEnabled() and hasAnyAncestor(hasTestTag(ConversationTags.message(id))),
        useUnmergedTree = true,
    )

    private fun hasCustomAction(label: String) = SemanticsMatcher("has custom action '$label'") { node ->
        node.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label == label }
    }

    @Test
    fun tappingEachLinkInAReceivedAndAnOutgoingMessageOpensExactlyThatUrl() {
        val inUrls = listOf("https://a.example/one?x=1&y=two#top", "http://b.example/two?q=%20z#end")
        val outUrls = listOf("https://c.example/three?id=3#frag", "HTTPS://über.example/vier?k=v#f")
        val inBody = "Docs ${inUrls[0]}\nand ${inUrls[1]}"
        val outBody = "Mine ${outUrls[0]}\nalso ${outUrls[1]}"
        show(listOf(row("in", inBody, outgoing = false), row("out", outBody, outgoing = true)))
        assertEquals("nothing opened by rendering", emptyList<String>(), opened)

        // The browser gets the scheme lowercased (Android matches intent schemes case-sensitively); nothing else changes.
        val expected = mapOf("HTTPS://über.example/vier?k=v#f" to "https://über.example/vier?k=v#f")
        (inUrls.map { "in" to it } + outUrls.map { "out" to it }).forEach { (id, url) ->
            opened.clear()
            tap(id, if (id == "in") inBody else outBody, url)
            assertEquals("opened after tapping $url in $id", listOf(expected[url] ?: url), opened)
        }
        assertEquals("no menu from link taps", emptyList<String>(), menus)
    }

    @Test
    fun trailingPunctuationStaysOutsideTheOpenedUrl() {
        val body = "see https://ex.ample/a?q=1#f."
        show(listOf(row("dot", body, outgoing = false)))

        tap("dot", body, "https://ex.ample/a?q=1#f")

        assertEquals("opened url", listOf("https://ex.ample/a?q=1#f"), opened)
    }

    @Test
    fun longPressReplyAndAccessibilityActionsStillWorkOnALinkedBubble() {
        val body = "Plan at https://ex.ample/plan?v=2#s today"
        show(listOf(row("linked", body, outgoing = false)))

        // A long press ON the link opens the menu, and its release does not open the link.
        val at = centreOf("linked", body, "https://ex.ample/plan?v=2#s")
        bodyNode("linked", body).performTouchInput { longClick(at) }
        compose.waitForIdle()
        assertEquals("menus after a long press on the link", listOf("linked"), menus)
        assertEquals("nothing opened by a long press", emptyList<String>(), opened)

        // And on the plain text beside it.
        val plain = centreOf("linked", body, "today")
        bodyNode("linked", body).performTouchInput { longClick(plain) }
        compose.waitForIdle()
        assertEquals("menus after a long press on plain text", listOf("linked", "linked"), menus)

        compose.onNode(hasTestTag(ConversationTags.message("linked"))).performTouchInput { swipeRight() }
        compose.waitForIdle()
        assertEquals("reply targets", listOf("linked"), replies)
        assertEquals("nothing opened by a swipe", emptyList<String>(), opened)

        val inMessage = hasAnyAncestor(hasTestTag(ConversationTags.message("linked")))
        compose
            .onNode(hasTestTag(ConversationTags.message("linked")) and hasCustomAction("Message options"), useUnmergedTree = true)
            .assertExists()
        compose.onNode(inMessage and hasCustomAction("Reply"), useUnmergedTree = true).assertExists()
    }

    @Test
    fun eachLinkIsItsOwnAccessibleActionOpeningTheSameUrl() {
        val urls = listOf("https://a.example/1?x=1#a", "https://b.example/2?y=2#b")
        val body = "One ${urls[0]}\nTwo ${urls[1]}"
        show(listOf(row("a11y", body, outgoing = false)))

        val links = linkNodes("a11y")
        links.assertCountEquals(2)
        links[0].performSemanticsAction(SemanticsActions.OnClick)
        links[1].performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()

        assertEquals("opened through the accessibility actions", urls.toSet(), opened.toSet())
        assertEquals("one open per action", 2, opened.size)
    }

    @Test
    fun disallowedSchemesAndMalformedLinksStayInertText() {
        val body = "javascript:alert(1) data:text/html,x file:///etc intent://x www.example.com http:// //ex.ample"
        show(listOf(row("inert", body, outgoing = false)))

        linkNodes("inert").assertCountEquals(0)
        listOf("javascript", "data:", "file:", "intent", "www.example.com", "http://", "//ex.ample").forEach {
            tap("inert", body, it)
        }

        assertEquals("nothing opened", emptyList<String>(), opened)
    }

    @Test
    fun aFailedMessageOpensItsLinkOnTheLinkAndRetriesElsewhere() {
        val body = "Retry me https://ex.ample/r?a=1#z"
        show(listOf(row("failed", body, outgoing = true, status = MessageStatus.Failed)))
        assertEquals("nothing opened by rendering", emptyList<String>(), opened)

        tap("failed", body, "https://ex.ample/r?a=1#z")
        assertEquals("opened on the link", listOf("https://ex.ample/r?a=1#z"), opened)
        assertEquals("no retry from the link tap", emptyList<String>(), retries)

        tap("failed", body, "Retry")
        assertEquals("retried off the link", listOf("failed"), retries)
        assertEquals("still only the one open", 1, opened.size)
    }

    @Test
    fun copyFromTheMenuHandsOverTheRawBody() {
        val body = "Notes: https://ex.ample/n?x=1#y."
        val message = row("copy", body, outgoing = false)
        show(listOf(message), MessageMenuState(message, canEdit = false, pinned = false))

        compose.onNodeWithText("Copy").performClick()
        compose.waitForIdle()

        assertEquals("copied bodies", listOf<String?>(body), copied)
        assertEquals("nothing opened", emptyList<String>(), opened)
    }
}
