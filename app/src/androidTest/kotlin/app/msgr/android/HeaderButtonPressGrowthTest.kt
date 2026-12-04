package app.msgr.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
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
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrPalette
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.PressGrowth
import app.msgr.android.ui.theme.paletteFor
import app.msgr.core.calls.CallHistoryItem
import app.msgr.core.calls.CallOutcome
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatTimeFormatter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

/**
 * MSGR-27.2-ANDROID AC2 on the REAL header-style icon buttons (review thread "header icon buttons clip before their
 * clickable"): the conversation header's button, the chat list's Camera, the Calls tab's callback, and the image and
 * view-once viewers' Close and "Try again". Pressed and held, each shows its 1dp growth OUTSIDE its bounds: a pixel
 * half a dp past the button's left edge, mid-height, turns the press colour (the raised fill, or for the chat list's
 * filled button its own neutral fade, MSGR-27.18), where at rest it is not. Read from the rendered root, not the
 * probe: the probe reports the full grown shape even when a clip earlier in the chain cuts it back to the button's
 * bounds, which is how these sites failed (`.clip(RoundedCornerShape(headerButtonCorner))` before `.clickable`). Red
 * on that chain.
 */
@RunWith(AndroidJUnit4::class)
class HeaderButtonPressGrowthTest {
    @get:Rule
    val compose = createComposeRule()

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
                MsgrTheme(dark = sceneDark) {
                    Box(Modifier.fillMaxSize().background(paletteFor(sceneDark).background).padding(INSET.dp)) {
                        scene()
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(PRESS_FRAME_MS)
        compose.awaitDraw()
    }

    private class Case(
        val name: String,
        val node: () -> SemanticsNodeInteraction,
        val pressColor: (MsgrPalette) -> Color,
        /** Read past the end (right) edge instead of the start (left) one. */
        val right: Boolean = false,
        val content: @Composable () -> Unit,
    )

    private fun string(id: Int): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private fun cases(): List<Case> = listOf(
        Case("conversation header button", { byDescription(VOICE) }, { it.raised }) {
            HeaderButton(ConversationIcons.phone, VOICE, enabled = true, onClick = {})
        },
        Case("chat list Camera", { byDescription(string(R.string.chat_list_camera)) }, ::cameraPressColor, right = true) {
            val rows = listOf(ConversationFixture.conversation())
            val ui = ChatListUi(rows = rows, folders = emptyList(), filter = ChatFilter.All, query = "")
            ChatListScreen(ui = ui, actions = NoChatListActions, formatter = ChatTimeFormatter())
        },
        Case("Calls callback", { byTag(CallsTags.video(CALL)) }, { it.raised }) {
            CallsScreen(items = listOf(call()), formatter = ChatTimeFormatter(), actions = NoCallsActions)
        },
        Case("image viewer Close", { byTag(ConversationTags.IMAGE_VIEWER_CLOSE) }, { it.raised }) {
            ImageViewer(ImageOpen(PHOTO, 0, ImageLoad.DownloadFailed), NoConversationActions)
        },
        Case("image viewer Try again", { byTag(ConversationTags.IMAGE_VIEWER_RETRY) }, { it.raised }) {
            ImageViewer(ImageOpen(PHOTO, 0, ImageLoad.DownloadFailed), NoConversationActions)
        },
        Case("view-once Close", { byDescription(string(R.string.conversation_close_view_once)) }, { it.raised }) {
            ViewOnceViewer(PHOTO, { _, _ -> null }, NoConversationActions)
        },
    )

    /**
     * MSGR-27.18-ANDROID: the chat list's header button is the neutral fade, so its grown fill at the sampled pixel
     * (half a dp past the rest END edge = half a dp inside the 1dp-grown square, mid-height) is the fade at that point.
     * Read at the end: light neutral1, at the start, is within tolerance of the light background.
     */
    private fun cameraPressColor(palette: MsgrPalette): Color {
        val density = compose.density.density
        val grown = ((MsgrDimens.headerButtonSize.value + 2 * PressGrowth.GROWTH_DP) * density).roundToInt()
        val x = grown - 1 - ((PressGrowth.GROWTH_DP - HALF_DP) * density).toInt()
        return Color(neutralFadeArgb(palette, grown, grown, x, grown / 2))
    }

    private fun byTag(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)

    private fun byDescription(text: String) = compose.onNodeWithContentDescription(text, useUnmergedTree = true)

    @Test
    fun theHeaderButtonsShowTheirGrowthOutsideTheirBounds() {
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
        val expected = case.pressColor(paletteFor(dark)).toArgb()
        val button = clickableBounds(case.node())
        val rest = outsidePixel(button, case.right)
        assertFalse("$what: at rest the pixel past the edge is ${hex(rest)}", sameColor(rest, expected))

        case.node().pressAndHold()
        compose.settlePress()
        val held = outsidePixel(button, case.right)
        assertTrue(
            "$what: held, the pixel half a dp past the edge is ${hex(held)}, not the press colour ${hex(expected)} " +
                "(the growth is clipped)",
            sameColor(held, expected),
        )
        case.node().releasePress()
        compose.settlePress()
    }

    /** The node's bounds, or its clickable parent's when the node is the icon inside the button. */
    private fun clickableBounds(node: SemanticsNodeInteraction): Rect {
        val found = node.fetchSemanticsNode()
        val clickable = generateSequence(found) { it.parent }.firstOrNull { SemanticsActions.OnClick in it.config }
            ?: found
        return clickable.boundsInRoot
    }

    /** The rendered root's pixel half a dp left (or, when [right], right) of [bounds], at its vertical centre. */
    private fun outsidePixel(
        bounds: Rect,
        right: Boolean = false,
    ): Int {
        val bitmap = compose.onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap()
        val half = HALF_DP * compose.density.density
        val x = if (right) (bounds.right + half).toInt() else (bounds.left - half).toInt()
        return bitmap.getPixel(x, bounds.center.y.toInt())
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
        const val HALF_DP = 0.5f
        const val VOICE = "Voice call"
        const val CALL = "call-1"
        const val PHOTO = "photo-1"
    }
}
