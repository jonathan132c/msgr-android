package app.msgr.android

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.stories.StoryReplySends
import app.msgr.android.ui.stories.StoryViewerProbe
import app.msgr.android.ui.stories.StoryViewerTags
import app.msgr.core.stories.StoryIdentity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/**
 * MSGR-23.5-ANDROID AC6 on the production route over msgr.db with a held main clock: a focused reply field holds the
 * story (progress unchanged across 10 s — twice the 5 s advance — while an unfocused viewer advances), the placeholder
 * reads "Reply to Mara…", a sent reply clears the field, and React ❤️ hands the story to the reaction send.
 */
@RunWith(AndroidJUnit4::class)
class StoryViewerReplyTest : StoryViewerDeviceTest() {
    private val sends = RecordingSends()
    private val stageCompositions = AtomicInteger()

    @Before
    fun countStageCompositions() {
        StoryViewerProbe.onStageComposed = { stageCompositions.incrementAndGet() }
    }

    @After
    fun stopCountingStageCompositions() {
        StoryViewerProbe.onStageComposed = null
    }

    /** The story the viewer opens on: the row's first unviewed one (index 1, the tomatoes story). */
    private val opened get() = viewerStories(now)[1].let { StoryIdentity(it.authorAci, it.timestamp) }

    @Test
    fun aFocusedReplyFieldHoldsProgressOverTenSecondsAndThePlaceholderNamesMara() {
        show(sends = sends)
        compose.onNode(hasTestTag(StoryViewerTags.REPLY_PLACEHOLDER), useUnmergedTree = true)
            .assertTextEquals("Reply to Mara…")
        step(1000)
        field().performClick()
        step(32)
        val focused = checkNotNull(frame.get())

        step(10_000)

        assertEquals("focused selection", focused.identity, frame.get()?.identity)
        assertEquals("focused progress", focused.progress, frame.get()?.progress)
        assertEquals("focus is not the manual pause", false, frame.get()?.paused)
        assertEquals("focus is not a hold", false, frame.get()?.held)
    }

    /** The red-path guard for the test above: with nothing focused, the same 10 s advances past the story. */
    @Test
    fun anUnfocusedViewerAdvancesOverTheSameTenSeconds() {
        show(sends = sends)
        step(32)
        val unfocused = checkNotNull(frame.get())

        step(10_000)

        assertNotEquals("unfocused selection after 10 s", unfocused.identity, frame.get()?.identity)
    }

    @Test
    fun sendingAReplyClearsTheFieldAndHandsTheOpenStoryToTheSend() {
        show(sends = sends)
        field().performTextInput("Count me in")
        step(32)

        field().performImeAction()
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.mainClock.advanceTimeByFrame()
            sends.replies.isNotEmpty()
        }
        step(32)

        assertEquals("replies sent", listOf(opened to "Count me in"), sends.replies.toList())
        field().assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        compose.onNode(hasTestTag(StoryViewerTags.REPLY_PLACEHOLDER), useUnmergedTree = true).assertExists()
    }

    @Test
    fun reactHeartSendsOneReactionToTheOpenStory() {
        show(sends = sends)

        compose.onNode(hasContentDescription("React ❤️")).performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.mainClock.advanceTimeByFrame()
            sends.reactions.isNotEmpty()
        }

        assertEquals("reactions sent", listOf(opened to "❤️"), sends.reactions.toList())
        assertEquals("replies sent", emptyList<Any>(), sends.replies.toList())
    }

    /** Review round 2: a draft typed on one story is gone once the viewer moves on, and Send then sends nothing. */
    @Test
    fun aDraftTypedOnOneStoryIsEmptyOnTheNextAndSendsNothing() {
        show(sends = sends)
        field().performTextInput("For the tomatoes story")
        step(32)
        val first = checkNotNull(frame.get()).identity

        val custom = stage().fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val next = custom.single { it.label == "Next story" }
        compose.runOnUiThread { next.action() }
        step(32)

        assertNotEquals("selection after Next story", first, frame.get()?.identity)
        field().assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        field().performImeAction()
        step(32)
        assertEquals("replies sent", emptyList<Any>(), sends.replies.toList())
    }

    /**
     * MSGR-11.187-ANDROID nit 3: typing in the focused reply field recomposes the field only — the stage (story,
     * gestures, header, bars) composes no more times while each typed character still reaches the field.
     */
    @Test
    fun typingInTheReplyFieldDoesNotRecomposeTheStage() {
        show(sends = sends)
        field().performClick()
        step(32)
        val before = stageCompositions.get()

        "Count me in".forEach { character ->
            field().performTextInput(character.toString())
            step(16)
        }

        field().assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("Count me in")))
        assertEquals("stage compositions while typing 11 characters", before, stageCompositions.get())
    }

    private fun field() = compose.onNode(hasTestTag(StoryViewerTags.REPLY_FIELD))

    /** Records what the reply bar sent; every send succeeds. */
    private class RecordingSends : StoryReplySends {
        val replies: MutableList<Pair<StoryIdentity, String>> = Collections.synchronizedList(mutableListOf())
        val reactions: MutableList<Pair<StoryIdentity, String>> = Collections.synchronizedList(mutableListOf())

        override suspend fun reply(
            context: Context,
            story: StoryIdentity,
            body: String,
        ): Boolean = replies.add(story to body)

        override suspend fun react(
            context: Context,
            story: StoryIdentity,
            emoji: String,
        ): Boolean = reactions.add(story to emoji)
    }
}
