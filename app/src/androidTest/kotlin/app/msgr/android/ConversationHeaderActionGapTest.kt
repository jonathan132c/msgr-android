package app.msgr.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.MessageRow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset
import kotlin.math.abs

/**
 * MSGR-27.20-ANDROID over the production [ConversationScreen]: the three top-right header actions (video, voice call,
 * overflow) sit 3 dp apart — one third of the 8 dp the header's gaps were, rounded to a whole dp — while the 44 dp tap
 * targets, the 22 dp glyphs, the 8 dp inset and the 8 dp gaps to the title and the avatar stay exactly as they were.
 *
 * Every figure is measured from laid-out bounds, never from a node merely being present, and every expectation is a
 * literal dp (no MsgrDimens token), so this class compiles and runs against the pre-change header: there the two action
 * gaps measure 8 dp and the gap assertions are red.
 */
@RunWith(AndroidJUnit4::class)
class ConversationHeaderActionGapTest {
    @get:Rule
    val compose = createComposeRule()

    private val self = "00000000-0000-4000-8000-0000000000a1"
    private val format = ConversationFormat(ZoneOffset.UTC)
    private val actions =
        object : ConversationActions {
            override fun onBack() = Unit

            override fun onComposerChange(text: String) = Unit

            override fun onSend() = Unit

            override fun onReply(message: MessageRow) = Unit

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) = Unit
        }

    /** The seeded fixture state; [widthDp] null lays the screen out at the device width. */
    private fun show(widthDp: Int? = null) {
        compose.setContent {
            MsgrTheme {
                val state = ConversationUiState(title = "Mara Okafor", selfAci = self, messages = emptyList())
                if (widthDp == null) {
                    ConversationScreen(state, ComposerState(), actions, format)
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) {
                        Box(Modifier.width(widthDp.dp)) { ConversationScreen(state, ComposerState(), actions, format) }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun dp(px: Float): Float = px / compose.density.density

    private fun SemanticsNodeInteraction.bounds(): Rect = fetchSemanticsNode().boundsInRoot

    private fun merged(description: String): Rect = compose.onNodeWithContentDescription(description).bounds()

    private fun glyph(desc: String): Rect = compose.onNodeWithContentDescription(desc, useUnmergedTree = true).bounds()

    private fun tagged(tag: String): Rect = compose.onNodeWithTag(tag, useUnmergedTree = true).bounds()

    private fun near(
        what: String,
        expectedDp: Float,
        actualPx: Float,
    ) {
        val actual = dp(actualPx)
        assertTrue("$what: expected $expectedDp dp, measured $actual dp", abs(actual - expectedDp) <= TOLERANCE_DP)
    }

    private fun assertActionGaps() {
        val video = merged("Video call")
        val voice = merged("Voice call")
        val more = tagged(ConversationTags.OVERFLOW_BUTTON)
        val videoToVoice = dp(voice.left - video.right)
        val voiceToMore = dp(more.left - voice.right)
        near("video -> voice gap (voice.left - video.right)", 3f, voice.left - video.right)
        near("voice -> overflow gap (more.left - voice.right)", 3f, more.left - voice.right)
        // The pre-change layout measured 8 dp; nothing near it may pass.
        assertTrue("video -> voice gap $videoToVoice dp is not below 7.5 dp", videoToVoice < 7.5f)
        assertTrue("voice -> overflow gap $voiceToMore dp is not below 7.5 dp", voiceToMore < 7.5f)
    }

    private fun assertSizesAndInsets() {
        val root = tagged(ConversationTags.ROOT)
        val back = merged("Back to chats")
        val video = merged("Video call")
        val voice = merged("Voice call")
        val more = tagged(ConversationTags.OVERFLOW_BUTTON)
        val profile = tagged(ConversationTags.OPEN_PROFILE)
        // Tap targets: 44 x 44 dp.
        mapOf("back" to back, "video" to video, "voice" to voice, "overflow" to more).forEach { (name, rect) ->
            near("$name target width", 44f, rect.width)
            near("$name target height", 44f, rect.height)
        }
        // Glyphs: 22 x 22 dp.
        listOf("Back to chats", "Video call", "Voice call", "More options").forEach { description ->
            val rect = glyph(description)
            near("$description glyph width", 22f, rect.width)
            near("$description glyph height", 22f, rect.height)
        }
        // The spacing around the action group is unchanged: 8 dp inset, 8 dp gaps either side of the title block.
        near("back.left - root.left (inset)", 8f, back.left - root.left)
        near("profile.left - back.right (back to title block)", 8f, profile.left - back.right)
        near("video.left - profile.right (title block to first action)", 8f, video.left - profile.right)
        near("root.right - overflow.right (inset)", 8f, root.right - more.right)
        // 40 dp avatar tile + 8 dp gap puts the title 48 dp into the block.
        val title =
            compose
                .onAllNodesWithText("Mara Okafor", useUnmergedTree = true)
                .filter(hasAnyAncestor(hasTestTag(ConversationTags.OPEN_PROFILE)) and isHeading)
                .onFirst()
                .fetchSemanticsNode()
                .boundsInRoot
        near("title.left - profile.left (tile + gap)", 48f, title.left - profile.left)
        // Centred in a 56 dp header: (56 - 44) / 2 = 6 dp above the buttons.
        near("back.top - root.top (56 dp header)", 6f, back.top - root.top)
    }

    @Test
    fun videoVoiceAndOverflowSitThreeDpApartAtTheDeviceWidth() {
        show()
        assertActionGaps()
    }

    @Test
    fun theActionGapsHoldOnA320DpWideScreen() {
        show(widthDp = 320)
        assertActionGaps()
        val video = merged("Video call")
        val voice = merged("Voice call")
        val more = tagged(ConversationTags.OVERFLOW_BUTTON)
        assertTrue("video $video and voice $voice overlap", video.right <= voice.left)
        assertTrue("voice $voice and overflow $more overlap", voice.right <= more.left)
    }

    @Test
    fun tapTargetsGlyphsAndNonIconSpacingAreUnchanged() {
        show()
        assertSizesAndInsets()
    }

    @Test
    fun tapTargetsGlyphsAndNonIconSpacingAreUnchangedOnA320DpWideScreen() {
        show(widthDp = 320)
        assertSizesAndInsets()
    }

    private companion object {
        /** Arrangement.spacedBy rounds to whole pixels, so 3 dp lands within half a dp at any density. */
        const val TOLERANCE_DP = 0.5f

        val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
    }
}
