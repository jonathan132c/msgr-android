package app.msgr.android

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.content.LinkPreview
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.MessageRow
import app.msgr.core.previews.PreviewDraft
import app.msgr.core.previews.PreviewFailure
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset

/**
 * MSGR-5.12-ANDROID: the composer's preview chip on the REAL ConversationScreen. "Remove preview" is always there once
 * a preview is in play; nothing is shown for no link or a removed preview; and Send stays enabled in every state — a
 * draft never waits for its preview. The chip's controls keep the 44dp floor. MSGR-5.19-ANDROID: an offered preview
 * has NO generate control (the route generates it by itself); "Try again" exists only after a failure and is then
 * the only control that asks for a fetch.
 */
@RunWith(AndroidJUnit4::class)
class LinkPreviewComposerTest {
    @get:Rule
    val compose = createComposeRule()

    private val events = mutableListOf<String>()

    private val actions =
        object : ConversationActions {
            override fun onBack() = Unit

            override fun onComposerChange(text: String) = Unit

            override fun onSend() {
                events += "send"
            }

            override fun onReply(message: MessageRow) = Unit

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) = Unit

            override fun onGeneratePreview() {
                events += "generate"
            }

            override fun onRemovePreview() {
                events += "remove"
            }
        }

    private fun show(draft: PreviewDraft) {
        val state = ConversationUiState(title = "Mara Okafor", selfAci = SELF)
        compose.setContent {
            MsgrTheme {
                ConversationScreen(
                    state,
                    ComposerState(text = "see $URL", linkPreview = draft),
                    actions,
                    ConversationFormat(ZoneOffset.UTC),
                )
            }
        }
    }

    @Test
    fun anOfferedPreviewHasNoGenerateActionAndCanBeRemoved() {
        show(PreviewDraft.Available(URL))

        compose.onNodeWithTag(ConversationTags.PREVIEW_CHIP).assertIsDisplayed()
        compose.onNodeWithText("example.org").assertIsDisplayed()
        compose.onNodeWithTag(ConversationTags.PREVIEW_GENERATE).assertDoesNotExist()
        compose.onNodeWithText("Generate preview").assertDoesNotExist()
        compose.onNodeWithTag(ConversationTags.PREVIEW_REMOVE).assertHeightIsAtLeast(44.dp).performClick()

        assertEquals("events", listOf("remove"), events)
    }

    @Test
    fun aFailedPreviewOffersTryAgainAsTheOnlyManualGenerate() {
        show(PreviewDraft.Failed(URL, PreviewFailure.Timeout))

        compose.onNodeWithText("Try again").assertIsDisplayed()
        assertEquals("events before any tap", emptyList<String>(), events)
        compose.onNodeWithTag(ConversationTags.PREVIEW_GENERATE).assertHeightIsAtLeast(44.dp).performClick()

        assertEquals("events", listOf("generate"), events)
    }

    @Test
    fun aLoadedPreviewShowsItsTitleAndDescriptionAboveTheComposer() {
        show(PreviewDraft.Loaded(URL, LinkPreview(URL, "Agenda", "Items for Thursday")))

        compose.onNodeWithText("Agenda").assertIsDisplayed()
        compose.onNodeWithText("Items for Thursday").assertIsDisplayed()
        compose.onNodeWithTag(ConversationTags.PREVIEW_GENERATE).assertDoesNotExist()
        compose.onNodeWithTag(ConversationTags.PREVIEW_REMOVE).assertIsDisplayed()
    }

    @Test
    fun sendStaysEnabledWhileLoading() = assertSendGoesThrough(PreviewDraft.Loading(URL))

    @Test
    fun sendStaysEnabledAfterAFailure() = assertSendGoesThrough(PreviewDraft.Failed(URL, PreviewFailure.Timeout))

    @Test
    fun noLinkShowsNoChip() {
        show(PreviewDraft.NoUrl)

        compose.onNodeWithTag(ConversationTags.PREVIEW_CHIP).assertDoesNotExist()
    }

    @Test
    fun aRemovedPreviewShowsNoChip() {
        show(PreviewDraft.Removed(URL))

        compose.onNodeWithTag(ConversationTags.PREVIEW_CHIP).assertDoesNotExist()
    }

    private fun assertSendGoesThrough(draft: PreviewDraft) {
        show(draft)

        compose.onNodeWithTag(ConversationTags.PREVIEW_CHIP).assertIsDisplayed()
        compose.onNodeWithContentDescription("Send").assertIsEnabled().performClick()

        assertEquals("events for $draft", listOf("send"), events)
    }

    private companion object {
        const val SELF = "00000000-0000-4000-8000-0000000000a1"
        const val URL = "https://example.org/agenda"
    }
}
