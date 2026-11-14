package app.msgr.android

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.StoryExpiryRunner
import app.msgr.android.ui.stories.StoryMedia
import app.msgr.android.ui.stories.StoryMediaLoader
import app.msgr.android.ui.stories.StoryViewerRoute
import app.msgr.android.ui.stories.StoryViewerTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.content.AttachmentPointer
import app.msgr.core.stories.StoredStory
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * MSGR-23.11-ANDROID AC1, AC4, AC7 and the route half of AC9: the production StoryViewerRoute over msgr.db (Mara's three
 * text stories seeded through StoryDao, the first viewed) on a pinned route clock and a HELD compose clock — every
 * advance is explicit, so "5000 ms" is 5000 ms of frame time. Measured, never pixel-diffed: the current bar's fill is
 * its fill node's width over its track's.
 */
@RunWith(AndroidJUnit4::class)
class StoryViewerScreenTest {
    private val compose = createComposeRule()
    private val scale = AnimatorScaleRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(scale)
            .around(compose)

    private val now = System.currentTimeMillis()
    private var closes = 0
    private val opened = mutableListOf<String>()

    @Before
    fun pinExpiryClock() {
        StoryExpiryRunner.clock = { now }
    }

    @After
    fun restoreExpiryClock() {
        StoryExpiryRunner.clock = System::currentTimeMillis
    }

    private fun show(
        motion: String = "1",
        media: StoryMediaLoader? = null,
    ) {
        scale.set(motion)
        seedViewerConversations()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MsgrTheme {
                if (media == null) {
                    StoryViewerRoute(VIEWER_MARA, { closes++ }, { opened += it }, clock = { now })
                } else {
                    StoryViewerRoute(VIEWER_MARA, { closes++ }, { opened += it }, clock = { now }, media = media)
                }
            }
        }
    }

    private fun showMara(motion: String = "1") {
        seedMaraStories(now)
        show(motion)
        compose.awaitHeld(viewerSubtitle("2 h ago · 2 of 3"))
    }

    @Test
    fun openedAtTheSecondStoryItShowsTheHeaderTextAndThreeBarsAndAdvancesAfterFiveSeconds() {
        showMara()

        compose.onNode(hasTestTag(StoryViewerTags.NAME) and hasText("Mara Okafor")).assertExists()
        compose.onNode(hasTestTag(StoryViewerTags.TEXT) and hasText(MARA_SECOND)).assertExists()
        compose.onNode(hasTestTag(StoryViewerTags.CAPTION) and hasText("Community garden, plot 14")).assertExists()
        val bars = (0..3).map { compose.onAllNodes(hasTestTag(StoryViewerTags.bar(it))).fetchSemanticsNodes().size }
        assertEquals("bar nodes 0..3", listOf(1, 1, 1, 0), bars)
        // The mark is the route's write on msgr.db's writer: wait for it, bounded.
        compose.waitUntil(ASYNC_TIMEOUT_MS) { storedViewed(VIEWER_MARA) == listOf(true, true, false) }

        compose.mainClock.advanceTimeBy(4_900)
        assertEquals("at 4,900 ms", "2 h ago · 2 of 3", compose.subtitleText())
        // The frame that starts the timer counts from itself, so one more frame past 5,000 ms.
        compose.mainClock.advanceTimeBy(100 + FRAME_MS)
        compose.awaitHeld(viewerSubtitle("0 min ago · 3 of 3"))
    }

    @Test
    fun aTapOnTheLeftThirdGoesBackAndOnTheRightGoesOn() {
        showMara()

        compose.onNode(hasTestTag(StoryViewerTags.STAGE)).performTouchInput { click(Offset(width / 6f, centerY)) }
        compose.awaitHeld(viewerSubtitle("4 h ago · 1 of 3"))

        compose.onNode(hasTestTag(StoryViewerTags.STAGE)).performTouchInput { click(Offset(width * 0.8f, centerY)) }
        compose.awaitHeld(viewerSubtitle("2 h ago · 2 of 3"))
    }

    @Test
    fun aPressHeldForThreeSecondsStopsTheProgressAndReleasingResumesIt() {
        showMara()
        compose.mainClock.advanceTimeBy(1_000)
        val before = compose.currentFill(1)

        compose.onNode(hasTestTag(StoryViewerTags.STAGE)).performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(3_000)
        assertEquals("fill while held", before, compose.currentFill(1), 0f)
        assertEquals("subtitle while held", "2 h ago · 2 of 3", compose.subtitleText())

        compose.onNode(hasTestTag(StoryViewerTags.STAGE)).performTouchInput { up() }
        compose.mainClock.advanceTimeBy(1_000)
        assertTrue("fill after release: ${compose.currentFill(1)} vs $before", compose.currentFill(1) > before)
    }

    @Test
    fun withTheAnimatorScaleAtZeroTheBarIsHalfFullAndNothingAdvancesOverTenSeconds() {
        showMara(motion = "0")
        val fill = compose.currentFill(1)
        assertTrue("reduced-motion fill $fill", abs(fill - 0.5f) < 0.02f)

        compose.mainClock.advanceTimeBy(10_000)

        assertEquals("subtitle after 10 s", "2 h ago · 2 of 3", compose.subtitleText())
        assertEquals("fill after 10 s", fill, compose.currentFill(1), 0f)
    }

    @Test
    fun theStageReadsTheStoryTextHasPreviousAndNextActionsAndTheBarsAreHiddenFromTalkBack() {
        showMara()
        val stage = compose.onNode(hasTestTag(StoryViewerTags.STAGE))
        stage.assertContentDescriptionEquals(MARA_SECOND)

        val actions = stage.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals("custom actions", listOf("Previous story", "Next story"), actions.map { it.label })
        compose.runOnUiThread { actions.single { it.label == "Next story" }.action() }
        compose.awaitHeld(viewerSubtitle("0 min ago · 3 of 3"))
        val again = compose.onNode(hasTestTag(StoryViewerTags.STAGE)).fetchSemanticsNode().config
        compose.runOnUiThread { again[SemanticsActions.CustomActions].single { it.label == "Previous story" }.action() }
        compose.awaitHeld(viewerSubtitle("2 h ago · 2 of 3"))

        (0..2).forEach { bar ->
            val node = compose.onNode(hasTestTag(StoryViewerTags.bar(bar))).fetchSemanticsNode()
            assertTrue("bar $bar is exposed to TalkBack", node.config.contains(SemanticsProperties.HideFromAccessibility))
        }
        val progress = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
        assertEquals("progress semantics", 0, progress.fetchSemanticsNodes().size)
        compose.onNode(hasTestTag(StoryViewerTags.TEXT)).fetchSemanticsNode().let {
            assertTrue("the text is read twice", it.config.contains(SemanticsProperties.HideFromAccessibility))
        }
    }

    @Test
    fun aPhotoStoryReadsPhotoAndItsCaption() {
        val photo =
            StoredStory(
                authorAci = VIEWER_MARA,
                timestamp = now - HOUR_MS,
                attachment = AttachmentPointer("p1", ByteArray(32), ByteArray(12), ByteArray(32), 10, "image/jpeg"),
                caption = "Plot 14",
                receivedAt = now - HOUR_MS,
            )
        runBlocking { withContext(MsgrDb.dispatcher) { MsgrDb.get(targetContext()).stories.insert(photo) } }
        show(media = { _, _ -> StoryMedia.Photo(ImageBitmap(8, 8)) })

        compose.awaitHeld(hasTestTag(StoryViewerTags.PHOTO))
        compose.onNode(hasTestTag(StoryViewerTags.STAGE)).assertContentDescriptionEquals("Photo, Plot 14")
    }

    @Test
    fun pauseStopsTheProgressAndShowsPlayAndTheHeaderButtonsAre44dp() {
        showMara()
        listOf("Pause", "More options", "Close").forEach {
            compose.onNode(hasContentDescription(it)).assertWidthIsAtLeast(44.dp).assertHeightIsAtLeast(44.dp)
        }
        compose.mainClock.advanceTimeBy(1_000)

        compose.onNode(hasTestTag(StoryViewerTags.PAUSE)).performClick()
        compose.awaitHeld(hasTestTag(StoryViewerTags.PAUSE) and hasContentDescription("Play"))
        val paused = compose.currentFill(1)
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals("fill while paused", paused, compose.currentFill(1), 0f)
        assertEquals("subtitle while paused", "2 h ago · 2 of 3", compose.subtitleText())
    }

    @Test
    fun goToChatOpensMarasConversationAndCloseAndSwipeDownClose() {
        showMara()
        compose.onNode(hasTestTag(StoryViewerTags.MORE)).performClick()
        compose.awaitHeld(hasTestTag(StoryViewerTags.GO_TO_CHAT))
        compose.onNode(hasTestTag(StoryViewerTags.GO_TO_CHAT)).performClick()
        compose.mainClock.advanceTimeByFrame()
        assertEquals("conversation opened", listOf("c-mara"), opened)

        compose.onNode(hasTestTag(StoryViewerTags.STAGE)).performTouchInput { swipeDown() }
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.mainClock.advanceTimeByFrame()
            closes == 1
        }
    }

    @Test
    fun closeClosesTheViewer() {
        showMara()
        compose.onNode(hasTestTag(StoryViewerTags.CLOSE)).performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.mainClock.advanceTimeByFrame()
            closes == 1
        }
        compose.mainClock.advanceTimeByFrame()
        val subtitles = compose.onAllNodes(hasTestTag(StoryViewerTags.SUBTITLE)).fetchSemanticsNodes()
        assertTrue("a closed viewer still draws a story: ${subtitles.size}", subtitles.isEmpty())
    }

    private companion object {
        const val FRAME_MS = 16L
    }
}
