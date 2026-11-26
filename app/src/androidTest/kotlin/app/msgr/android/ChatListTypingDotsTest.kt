package app.msgr.android

import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.chatlist.ChatListActions
import app.msgr.android.ui.chatlist.ChatListScreen
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.chatlist.ChatListUi
import app.msgr.android.ui.chatlist.ChatRowActions
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatTimeFormatter
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.chatlist.TypingLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * The chat-list typing dots (MSGR-22.1-ANDROID AC4, AC6) on the stateless chat list, the composition clock held
 * (autoAdvance off — the test environment cancels infinite animations while it auto-advances) and stepped by exact
 * amounts, measuring the dots' laid-out bounds: dot 1, 2 and 3 crest at 0, 150 and 300 ms and the cycle repeats at
 * 1200 ms; a row scrolled out of the list leaves no animation asking for frames; with a REAL animator duration scale
 * of 0 the dots never move and sit at 90 % opacity, and the preview <-> typing swap runs no animation.
 */
@RunWith(AndroidJUnit4::class)
class ChatListTypingDotsTest {
    private val compose = createComposeRule()
    private val animatorScale = AnimatorScaleRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(animatorScale).around(compose)

    private val mara = ConversationRow(id = "mara", title = "Mara Okafor", previewKind = "text", previewText = PREVIEW)
    private val others =
        (1..30).map { ConversationRow(id = "row$it", title = "Contact $it", previewKind = "text", previewText = "hi $it") }
    private var typing by mutableStateOf<Map<String, TypingLabel>>(mapOf("mara" to TypingLabel.Direct))

    private val noRowActions =
        object : ChatRowActions {
            override fun open(row: ConversationRow) = Unit

            override fun setPinned(
                row: ConversationRow,
                pinned: Boolean,
            ) = Unit

            override fun setMuted(
                row: ConversationRow,
                muted: Boolean,
            ) = Unit

            override fun markRead(row: ConversationRow) = Unit

            override fun moveToFolder(
                row: ConversationRow,
                folder: String?,
            ) = Unit

            override fun delete(row: ConversationRow) = Unit
        }

    private val noActions =
        object : ChatListActions {
            override val row: ChatRowActions = noRowActions

            override fun onQueryChange(query: String) = Unit

            override fun onFilterSelect(filter: ChatFilter) = Unit

            override fun onOpenRequests() = Unit

            override fun onCamera() = Unit

            override fun onMoreOptions() = Unit

            override fun onEditFolders() = Unit
        }

    /** The list at animator duration [scale], Mara first, typing as [typing] says, on a clock only the test moves. */
    private fun show(scale: String) {
        animatorScale.set(scale)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MsgrTheme {
                ChatListScreen(
                    ui = ChatListUi(listOf(mara) + others, emptyList(), ChatFilter.All, "", typing = typing),
                    actions = noActions,
                    formatter = ChatTimeFormatter(clock = { T0 }),
                )
            }
        }
        compose.mainClock.advanceTimeByFrame()
    }

    private fun dot(index: Int): DpRect = compose
        .onNodeWithTag(ChatListTags.typingDot(index), useUnmergedTree = true)
        .getUnclippedBoundsInRoot()

    private fun tops(): List<Dp> = List(3) { dot(it).top }

    /** Moves the held clock by exactly [ms], not rounded up to whole frames. */
    private fun advance(ms: Long) = compose.mainClock.advanceTimeBy(ms, ignoreFrameDuration = true)

    /** Whether any recomposer still has frame work queued: an infinite transition always awaits its next frame. */
    private fun framesPending(): Boolean {
        compose.waitForIdle()
        return Recomposer.runningRecomposers.value.any { it.hasPendingWork }
    }

    @Test
    fun dotOneTwoAndThreeCrestAtZeroOneFiftyAndThreeHundredMsAndTheCycleRepeatsAt1200() {
        show(scale = "1")

        val at0 = tops()
        advance(STAGGER_MS)
        val at150 = tops()
        advance(STAGGER_MS)
        val at300 = tops()
        advance(REST_SAMPLE_MS - 2 * STAGGER_MS)
        val at600 = tops()
        advance(CYCLE_MS - REST_SAMPLE_MS)
        val at1200 = tops()
        advance(STAGGER_MS)
        val at1350 = tops()
        advance(STAGGER_MS)
        val at1500 = tops()

        // At each moment the named dot is the highest (smallest top) of the three, and at its full 3 dp rise.
        listOf(at0, at150, at300).forEachIndexed { crest, sample ->
            val highest = sample.indices.minBy { sample[it] }
            assertEquals("highest dot at ${crest * STAGGER_MS} ms: $sample", crest, highest)
        }
        // Dot 1 rests at 600 ms (its keyframe's 0 %..60 % stretch ends 360 ms after the crest).
        val rise = at600[0] - at0[0]
        assertTrue("dot 1 rose $rise", abs(rise.value - RISE_DP) <= RISE_SLACK_DP)
        // The next cycle, same places.
        listOf(at0 to at1200, at150 to at1350, at300 to at1500).forEach { (first, next) ->
            first.indices.forEach { i ->
                val drift = abs((next[i] - first[i]).value)
                assertTrue("dot $i drifted $drift dp a cycle later ($first vs $next)", drift <= PIXEL_DP)
            }
        }
    }

    @Test
    fun aTypingRowScrolledOutOfTheListLeavesNoInfiniteTransitionRunning() {
        show(scale = "1")
        advance(SETTLE_MS)
        assertTrue("the dots are not animating while Mara's row shows", framesPending())

        compose.onNode(hasTestTag(ChatListTags.LIST)).performScrollToIndex(others.size)
        advance(SETTLE_MS)

        compose.onNodeWithTag(ChatListTags.TYPING, useUnmergedTree = true).assertDoesNotExist()
        assertFalse("an infinite transition outlived its row's composition", framesPending())
    }

    @Test
    fun withAnimatorDurationScaleZeroTheDotsStayStillAtNinetyPercentAndTheSwapDoesNotAnimate() {
        typing = emptyMap()
        show(scale = "0")
        advance(SETTLE_MS)
        assertFalse("frames pending before anyone types", framesPending())

        compose.runOnUiThread { typing = mapOf("mara" to TypingLabel.Direct) }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag(ChatListTags.TYPING, useUnmergedTree = true).assertExists()
        assertFalse("the swap (or the dots) animated with animations removed", framesPending())

        val first = List(3) { dot(it) }
        repeat(4) { step ->
            advance(STILL_STEP_MS)
            assertEquals("dot bounds after ${(step + 1) * STILL_STEP_MS} ms", first, List(3) { dot(it) })
        }
        // Measured opacity: the dot's centre pixel is the accent blended at 90 % over the row's own background.
        val density = compose.density.density
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        val centre = first[1]
        val cx = ((centre.left + centre.right) / 2).value * density
        val cy = ((centre.top + centre.bottom) / 2).value * density
        // Past the third dot the typing preview draws nothing: that pixel is the row's background.
        val bgx = (first[2].right + 6.dp).value * density
        val dotPixel = image.getPixel(cx.toInt(), cy.toInt())
        val background = image.getPixel(bgx.toInt(), cy.toInt())
        listOf(16, 8, 0).forEach { shift ->
            val accent = (ACCENT shr shift) and 0xFF
            val bg = (background shr shift) and 0xFF
            val expected = bg + STATIC_ALPHA * (accent - bg)
            val actual = (dotPixel shr shift) and 0xFF
            assertTrue("channel $shift: $actual, expected ~$expected (bg $bg)", abs(actual - expected) <= CHANNEL_SLACK)
        }
    }

    private companion object {
        const val T0 = 1_700_000_000_000L
        const val PREVIEW = "Call me when you're free"
        const val STAGGER_MS = 150L
        const val CYCLE_MS = 1_200L
        const val REST_SAMPLE_MS = 600L
        const val RISE_DP = 3f
        const val RISE_SLACK_DP = 0.5f

        /** One device pixel at the medium phone's density (2.625), in dp. */
        const val PIXEL_DP = 0.4f
        const val STILL_STEP_MS = 500L
        const val SETTLE_MS = 1_000L
        const val STATIC_ALPHA = 0.9f
        const val CHANNEL_SLACK = 4f
        val ACCENT: Int get() = devicePalette().accent.toArgb()
    }
}
