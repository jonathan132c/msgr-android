package app.msgr.android

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.stories.StoryComposeActions
import app.msgr.android.ui.stories.StoryComposeScreen
import app.msgr.android.ui.stories.StoryComposeState
import app.msgr.android.ui.stories.StoryComposeTags
import app.msgr.android.ui.stories.storyComposeUi
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.StoryComposeDimens
import app.msgr.core.content.StoryFont
import app.msgr.core.stories.Audience
import app.msgr.core.stories.StoryAudience
import app.msgr.core.stories.StoryComposeTab
import app.msgr.core.stories.StoryLinkError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-23.8-ANDROID AC7 (the screen's semantics and its measured Post), AC6's UI half (Post disabled until there is text)
 * and AC2's font clause over the stateless screen: Font style walks Body, Mono, Display and the text field's measured
 * layout uses each face. The route, the relay and the posted document are StoryComposeFlowTest's.
 */
@RunWith(AndroidJUnit4::class)
class StoryComposeScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val state = StoryComposeState()
    private val rows = StoryAudience.rows(emptyList(), emptyList(), emptyList(), "me")

    private fun show() {
        compose.setContent {
            MsgrTheme {
                StoryComposeScreen(
                    ui = storyComposeUi(state, photo = null, rows = rows),
                    actions =
                    object : StoryComposeActions {
                        override fun onCancel() = Unit

                        override fun onDiscard() = Unit

                        override fun onKeepEditing() = Unit

                        override fun onTab(tab: StoryComposeTab) = state.selectTab(tab)

                        override fun onText(text: String) = state.editText(text)

                        override fun onFont() = state.cycleFont()

                        override fun onSetLink(input: String): StoryLinkError? = state.setLink(input)

                        override fun onRemoveLink() = state.clearLink()

                        override fun onSwatch(hex: String) = state.selectSwatch(hex)

                        override fun onCaption(caption: String) = state.editCaption(caption)

                        override fun onPickMedia() = Unit

                        override fun onAudience(audience: Audience) = state.selectAudience(audience)

                        override fun onNewList() = Unit

                        override fun onPost() {
                            state.beginPost()
                        }
                    },
                )
            }
        }
    }

    private fun role(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    @Test
    fun theScreenCarriesTheArtboardsTabsButtonsSwatchesAndAudience() {
        show()

        compose.onAllNodes(role(Role.Tab)).assertCountEquals(3)
        listOf("Text", "Photo", "Video").forEach { compose.onNode(hasText(it) and role(Role.Tab)).assertExists() }
        compose.onNodeWithContentDescription("Font style").assertExists()
        compose.onNodeWithContentDescription("Add link").assertExists()
        compose.onNodeWithContentDescription("Cancel").assertExists()
        compose.onNodeWithContentDescription("Background colour").assertExists()
        val swatches = role(Role.RadioButton) and hasAnyAncestor(hasContentDescription("Background colour"))
        compose.onAllNodes(swatches).assertCountEquals(SWATCH_COUNT)
        compose.onNodeWithText("My story").assertExists()
        compose.onNodeWithText("Everyone you have a chat with").assertExists()
        compose.onNodeWithText("Visible for 24 hours. Viewers can reply privately.").assertExists()
        compose.onNodeWithText("Type something").assertExists()
        compose.onAllNodesWithText("New custom list").assertCountEquals(1)
    }

    @Test
    fun postIsMeasuredAtTheArtboardsHeight() {
        show()

        // The footer sits below the fold; bounds in root are clipped to the viewport, so scroll Post into view first.
        val bounds = compose.onNodeWithTag(StoryComposeTags.POST).performScrollTo().getBoundsInRoot()
        val height = bounds.bottom - bounds.top

        assertTrue("Post is $height tall, under the 44dp minimum", height >= MIN_TARGET)
        val delta = kotlin.math.abs((height - StoryComposeDimens.postHeight).value)
        assertTrue("Post is $height tall, the artboard's is ${StoryComposeDimens.postHeight}", delta <= HALF_DP)
    }

    @Test
    fun postIsDisabledOnABlankStoryAndEnabledOnceThereIsText() {
        show()
        compose.onNodeWithTag(StoryComposeTags.POST).assertIsNotEnabled()

        compose.onNodeWithTag(StoryComposeTags.TEXT_FIELD).performTextInput("   ")
        compose.onNodeWithTag(StoryComposeTags.POST).assertIsNotEnabled()
        compose.onNodeWithTag(StoryComposeTags.TEXT_FIELD).performTextInput("Moving day")
        compose.onNodeWithTag(StoryComposeTags.POST).assertIsEnabled()
    }

    @Test
    fun fontStyleWalksBodyMonoDisplayAndTheFieldDrawsEachFace() {
        show()
        compose.onNodeWithTag(StoryComposeTags.TEXT_FIELD).performTextInput("Aa")
        val seen = mutableListOf<Pair<String?, Any?>>()

        repeat(3) {
            compose.onNodeWithTag(StoryComposeTags.FONT_BUTTON).performClick()
            compose.waitForIdle()
            val button = compose.onNodeWithTag(StoryComposeTags.FONT_BUTTON).fetchSemanticsNode()
            val described = button.config.getOrNull(SemanticsProperties.StateDescription)
            val results = mutableListOf<TextLayoutResult>()
            val field = compose.onNodeWithTag(StoryComposeTags.TEXT_FIELD).fetchSemanticsNode()
            field.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            seen += described to results.single().layoutInput.style.fontFamily
        }

        assertEquals("the button's state after each tap", listOf("Body", "Mono", "Display"), seen.map { it.first })
        val expected = listOf(StoryFont.Body, StoryFont.Mono, StoryFont.Display).map {
            StoryComposeDimens.canvasStyle(it).fontFamily
        }
        assertEquals("the faces the field was measured with", expected, seen.map { it.second })
        assertNotEquals("Body and Mono share a face", expected[0], expected[1])
        assertNotEquals("Mono and Display share a face", expected[1], expected[2])
    }

    @Test
    fun addLinkRefusesAnHttpLinkAndShowsAnHttpsOneAsAChip() {
        show()
        compose.onNodeWithContentDescription("Add link").performClick()

        compose.onNodeWithTag(StoryComposeTags.LINK_FIELD).performTextReplacement("http://example.com")
        compose.onNodeWithText("Add").performClick()
        compose.onNodeWithText("Use an https link").assertExists()
        compose.onNodeWithTag(StoryComposeTags.LINK_CHIP).assertDoesNotExist()
        compose.onNodeWithTag(StoryComposeTags.LINK_FIELD).performTextReplacement("https://example.com/moving")
        compose.onNodeWithText("Add").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(StoryComposeTags.LINK_CHIP).assertExists()
        compose.onNodeWithText("Use an https link").assertDoesNotExist()
        assertEquals("the stored link", "https://example.com/moving", state.link)
    }

    private companion object {
        const val HALF_DP = 0.5f
        val MIN_TARGET = 44.dp
        const val SWATCH_COUNT = 6
    }
}
