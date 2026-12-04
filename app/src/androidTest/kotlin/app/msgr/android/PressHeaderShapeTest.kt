package app.msgr.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.ui.calls.CallsActions
import app.msgr.android.ui.calls.CallsScreen
import app.msgr.android.ui.calls.CallsTags
import app.msgr.android.ui.chatlist.ChatListScreen
import app.msgr.android.ui.chatlist.ChatListUi
import app.msgr.android.ui.conversation.ConversationIcons
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.HeaderButton
import app.msgr.android.ui.conversation.ImageLoad
import app.msgr.android.ui.conversation.ImageOpen
import app.msgr.android.ui.conversation.ImageViewer
import app.msgr.android.ui.conversation.ViewOnceViewer
import app.msgr.android.ui.theme.LocalPressProbe
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.PressGrowth
import app.msgr.android.ui.theme.paletteFor
import app.msgr.core.calls.CallHistoryItem
import app.msgr.core.calls.CallOutcome
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatTimeFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-11.214-ANDROID (MSGR-27.2 review nit 1): the four unfilled 44dp header buttons — the conversation header's, the
 * Calls tab's callback, and the image and view-once viewers' Close — press in the same 14dp+1 rounded square as the
 * chat list's header button, not in a circle. Read from the press probe's drawn geometry while held, in both themes:
 * the settled frame is the button's bounds grown 1dp per side with a top-start corner of headerButtonCorner + 1dp, and
 * no frame inside the button is a circle (so no second, indication-drawn press sits under it). Red before the fix: the
 * theme's indication drew a 22dp+1 circle for these square, fill-less clickables.
 */
@RunWith(AndroidJUnit4::class)
class PressHeaderShapeTest {
    @get:Rule
    val compose = createComposeRule()

    private val recorder = PressRecorder()
    private var sceneDark by mutableStateOf(true)
    private var scene by mutableStateOf<@Composable () -> Unit>({})
    private var started = false

    private fun show(
        dark: Boolean,
        content: @Composable () -> Unit,
    ) {
        compose.mainClock.autoAdvance = false
        compose.runOnIdle {
            sceneDark = dark
            scene = content
        }
        if (!started) {
            started = true
            compose.setContent {
                CompositionLocalProvider(LocalPressProbe provides recorder) {
                    MsgrTheme(dark = sceneDark) {
                        Box(Modifier.fillMaxSize().background(paletteFor(sceneDark).background).padding(INSET.dp)) {
                            scene()
                        }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(PRESS_FRAME_MS)
        compose.awaitDraw()
        recorder.clear()
    }

    private class Case(
        val name: String,
        val node: () -> SemanticsNodeInteraction,
        val raised: Boolean,
        val content: @Composable () -> Unit,
    )

    private fun string(id: Int): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private fun cases(): List<Case> = listOf(
        Case("conversation header button", { byDescription(VOICE) }, raised = true) {
            HeaderButton(ConversationIcons.phone, VOICE, enabled = true, onClick = {})
        },
        Case("Calls callback", { byTag(CallsTags.video(CALL)) }, raised = true) {
            CallsScreen(items = listOf(call()), formatter = ChatTimeFormatter(), actions = NoCallsActions)
        },
        Case("image viewer Close", { byTag(ConversationTags.IMAGE_VIEWER_CLOSE) }, raised = true) {
            ImageViewer(ImageOpen(PHOTO, 0, ImageLoad.DownloadFailed), NoConversationActions)
        },
        Case("view-once Close", { byDescription(string(R.string.conversation_close_view_once)) }, raised = true) {
            ViewOnceViewer(PHOTO, { _, _ -> null }, NoConversationActions)
        },
        // The reference the nit names: the chat list's header button, a filled 14dp+1 rounded square.
        Case("chat list Camera", { byDescription(string(R.string.chat_list_camera)) }, raised = false) {
            val rows = listOf(ConversationFixture.conversation())
            val ui = ChatListUi(rows = rows, folders = emptyList(), filter = ChatFilter.All, query = "")
            ChatListScreen(ui = ui, actions = NoChatListActions, formatter = ChatTimeFormatter())
        },
    )

    private fun byTag(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)

    private fun byDescription(text: String) = compose.onNodeWithContentDescription(text, useUnmergedTree = true)

    @Test
    fun theHeaderButtonsPressInTheHeaderCornerSquareNotACircle() {
        listOf(true, false).forEach { dark ->
            cases().forEach { case -> check(case, dark) }
        }
    }

    private fun check(
        case: Case,
        dark: Boolean,
    ) {
        val what = "${if (dark) "dark" else "light"} ${case.name}"
        show(dark, case.content)
        val bounds = clickableBounds(case.node())
        val density = compose.density.density
        val px = PressGrowth.GROWTH_DP * density
        val expectedCorner = (MsgrDimens.headerButtonCorner.value + PressGrowth.CORNER_GROWTH_DP) * density

        case.node().pressAndHold()
        compose.settlePress()
        val held = recorder.last(bounds)
        assertEquals("$what: settled progress", 1f, held.progress)
        assertEquals("$what: raised (unfilled) press", case.raised, held.raised)
        assertGrownBy("$what: drawn shape", ownBox(bounds), held.drawn, px)
        val circle = bounds.width / 2 + px
        assertEquals("$what: held corner px (a circle's is $circle)", expectedCorner, held.corner, CORNER_EPS)
        val circles = recorder.inside(bounds).filter { it.corner > expectedCorner + px }
        assertTrue("$what: a circle press was drawn as well: $circles", circles.isEmpty())

        case.node().releasePress()
        compose.settlePress()
    }

    /**
     * The surface owns these four buttons' press, so the theme indication's mouse-hover layer defers to it: the surface
     * draws it instead. A mouse over each button paints a rendered pixel inside its rounded square raised; leaving it
     * paints it back. Red without the surface's hover: the deferred indication drew nothing while hovered.
     */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun aMouseOverTheHeaderButtonsDrawsTheRaisedHoverFill() {
        val raised = paletteFor(true).raised.toArgb()
        cases().filter { it.raised }.forEach { case ->
            show(dark = true, case.content)
            val bounds = clickableBounds(case.node())
            case.node().performMouseInput { moveTo(center) }
            compose.settlePress()
            val hovered = interiorPixel(bounds)
            assertTrue("${case.name}: hovered pixel ${hex(hovered)}, expected ${hex(raised)}", sameColor(hovered, raised))
            case.node().performMouseInput { exit() }
            compose.settlePress()
            val left = interiorPixel(bounds)
            assertFalse("${case.name}: pixel after the mouse left ${hex(left)} is still raised", sameColor(left, raised))
        }
    }

    /** The rendered pixel [INTERIOR_DP] inside [bounds]' left edge, mid-height: inside the square, clear of the icon. */
    private fun interiorPixel(bounds: Rect): Int {
        val bitmap = compose.onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap()
        val x = (bounds.left + INTERIOR_DP * compose.density.density).toInt()
        return bitmap.getPixel(x, bounds.center.y.toInt())
    }

    /** The node's bounds, or its clickable parent's when the node is the icon inside the button. */
    private fun clickableBounds(node: SemanticsNodeInteraction): Rect {
        val found = node.fetchSemanticsNode()
        val clickable = generateSequence(found) { it.parent }.firstOrNull { SemanticsActions.OnClick in it.config }
            ?: found
        return clickable.boundsInRoot
    }

    private fun call() = CallHistoryItem(
        id = CALL,
        conversationId = "c1",
        peerAci = "00000000-0000-4000-8000-0000000000b2",
        title = "Mara",
        outgoing = true,
        video = false,
        outcome = CallOutcome.Ended,
        at = ConversationFixture.at(14, 10),
        durationMs = 60_000L,
        canCall = true,
    )

    private object NoCallsActions : CallsActions {
        override fun onOpen(item: CallHistoryItem) = Unit

        override fun onCall(
            item: CallHistoryItem,
            video: Boolean,
        ) = Unit
    }

    private companion object {
        const val INSET = 24
        const val VOICE = "Voice call"
        const val CALL = "call-1"
        const val PHOTO = "photo-1"
        const val INTERIOR_DP = 4f

        /** One px: the corner is rounded to the shape's own px arithmetic, the circle's is ~8dp away. */
        const val CORNER_EPS = 1f
    }
}
