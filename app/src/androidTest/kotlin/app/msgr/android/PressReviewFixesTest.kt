package app.msgr.android

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.chatlist.FolderChip
import app.msgr.android.ui.chatlist.NewMessageFab
import app.msgr.android.ui.nav.MsgrTabBar
import app.msgr.android.ui.nav.TopLevelTab
import app.msgr.android.ui.theme.LocalPressProbe
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.PressGrowth
import app.msgr.android.ui.theme.paletteFor
import app.msgr.android.ui.theme.pressRaised
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.ceil
import kotlin.math.floor

/**
 * MSGR-27.2-ANDROID review round 1, in both themes on a paused test clock: the presses the review found invisible.
 * The new-message FAB and an unselected folder chip each turn the scene pixel just outside their left edge while held
 * (red before the fix: the FAB's Surface and the chip's own clip cut the 1dp growth off, so the pixel stayed as at
 * rest); a focused control — under the theme's indication, and inside a press surface — draws its flat-accent focus
 * ring just outside its edge (red before: nothing was drawn for focus); a held tab draws the raised press in its
 * indicator pill grown 1dp (red before: no press node at all, the ripple being off).
 */
@RunWith(AndroidJUnit4::class)
class PressReviewFixesTest {
    @get:Rule
    val compose = createComposeRule()

    private val recorder = PressRecorder()
    private var sceneDark by mutableStateOf(true)
    private var scene by mutableStateOf<@Composable () -> Unit>({})
    private var started = false

    /** One setContent per test (the rule allows no second); later scenes swap the state it reads. */
    private fun show(
        dark: Boolean,
        content: @Composable () -> Unit,
    ) {
        compose.mainClock.autoAdvance = false
        recorder.clear()
        compose.runOnIdle {
            sceneDark = dark
            scene = content
        }
        if (!started) {
            started = true
            compose.setContent {
                CompositionLocalProvider(LocalPressProbe provides recorder) {
                    MsgrTheme(dark = sceneDark) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(paletteFor(sceneDark).background)
                                // Tagged before the inset, so the captured scene holds the pixels around a control.
                                .testTag(SCENE)
                                .padding(SCENE_INSET.dp),
                        ) { scene() }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(PRESS_FRAME_MS)
        compose.awaitDraw()
    }

    /**
     * The scene pixel 1px outside [tag]'s left edge (or its right edge when [right]), mid-height: inside both the 1dp
     * growth and the 2dp ring.
     */
    private fun outsidePixel(
        tag: String,
        right: Boolean = false,
    ): Int {
        val node = compose.onNodeWithTag(tag, useUnmergedTree = true).boundsPx()
        val sceneBounds = compose.onNodeWithTag(SCENE).boundsPx()
        val image = compose.onNodeWithTag(SCENE).captureToImage().asAndroidBitmap()
        val x =
            if (right) ceil(node.right - sceneBounds.left).toInt() else floor(node.left - sceneBounds.left).toInt() - 1
        val y = (node.center.y - sceneBounds.top).toInt()
        return image.getPixel(x, y)
    }

    @Test
    fun theFabAndAnUnselectedChipShowTheirGrowthOutsideTheirEdge() {
        val cases: List<Pair<String, @Composable () -> Unit>> =
            listOf(
                FAB to { Box(Modifier.testTag(FAB)) { NewMessageFab {} } },
                CHIP to { FolderChip("Work", selected = false, onClick = {}, tag = CHIP) },
            )
        listOf(true, false).forEach { dark ->
            cases.forEach { (tag, content) ->
                val what = "${if (dark) "dark" else "light"} $tag"
                show(dark, content)
                val node = compose.onNodeWithTag(tag, useUnmergedTree = true)
                // MSGR-27.18-ANDROID: the unselected chip's growth is its neutral fade, whose start (neutral1) is close
                // to the light background, so the chip is read at its end side, where the fade is told apart.
                val right = tag == CHIP
                val rest = outsidePixel(tag, right)
                node.pressAndHold()
                compose.settlePress()
                val held = outsidePixel(tag, right)
                assertFalse(
                    "$what: the pixel just outside while held ${hex(held)} is unchanged from rest ${hex(rest)}",
                    nearColor(held, rest),
                )
                node.releasePress()
                compose.settlePress()
            }
        }
    }

    @Test
    fun aFocusedControlDrawsItsFocusRingOutsideItsEdge() {
        listOf(true, false).forEach { dark ->
            val accent = paletteFor(dark).accent.toArgb()
            val background = paletteFor(dark).background.toArgb()
            listOf("theme indication", "press surface").forEach { kind ->
                val what = "${if (dark) "dark" else "light"} $kind"
                val requester = FocusRequester()
                show(dark) { FocusScene(kind, requester) }
                val rest = outsidePixel(FOCUS)
                assertTrue(
                    "$what: unfocused pixel ${hex(rest)} is not the background",
                    sameColor(rest, background),
                )
                compose.runOnIdle { requester.requestFocus() }
                compose.mainClock.advanceTimeBy(PRESS_FRAME_MS)
                compose.awaitDraw()
                val focused = outsidePixel(FOCUS)
                assertTrue(
                    "$what: focused pixel ${hex(focused)} is not the accent ${hex(accent)}",
                    nearColor(focused, accent),
                )
            }
        }
    }

    @Composable
    private fun FocusScene(
        kind: String,
        requester: FocusRequester,
    ) {
        val box = Modifier.size(CONTROL_DP.dp).testTag(FOCUS)
        if (kind == "theme indication") {
            val source = remember { MutableInteractionSource() }
            Box(
                box
                    .focusRequester(requester)
                    .indication(source, LocalIndication.current)
                    .focusable(interactionSource = source),
            )
        } else {
            Box(box.pressRaised().focusRequester(requester).focusable())
        }
    }

    @Test
    fun aHeldTabDrawsTheRaisedPressInItsIndicatorPill() {
        listOf(true, false).forEach { dark ->
            val what = if (dark) "dark" else "light"
            show(dark) { MsgrTabBar(currentDestination = null, onSelect = {}, tabs = TopLevelTab.entries) }
            val tab = compose.onNodeWithText(TopLevelTab.Calls.label)
            val bounds = tab.boundsPx()
            tab.pressAndHold()
            compose.settlePress()
            val frame = recorder.last(bounds, raised = true)
            val density = compose.density.density
            val px = PressGrowth.GROWTH_DP * density
            assertEquals("$what: settled progress", 1f, frame.progress)
            assertEquals("$what: pill width", PILL_WIDTH_DP * density + 2 * px, frame.drawn.width, PRESS_EPS)
            assertEquals("$what: pill height", PILL_HEIGHT_DP * density + 2 * px, frame.drawn.height, PRESS_EPS)
            tab.releasePress()
            compose.settlePress()
        }
    }

    private companion object {
        const val SCENE = "press.review.scene"
        const val FAB = "press.review.fab"
        const val CHIP = "press.review.chip"
        const val FOCUS = "press.review.focus"
        const val SCENE_INSET = 24
        const val CONTROL_DP = 44
        const val PILL_WIDTH_DP = 64f
        const val PILL_HEIGHT_DP = 32f
    }
}
