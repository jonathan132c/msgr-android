package app.msgr.android

import android.graphics.Bitmap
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.msgr.android.ui.backups.SecondaryButton
import app.msgr.android.ui.chatlist.ChatListScreen
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.chatlist.ChatListUi
import app.msgr.android.ui.contact.ContactProfileActions
import app.msgr.android.ui.contact.ContactProfileScreen
import app.msgr.android.ui.contact.ContactProfileStatus
import app.msgr.android.ui.contact.ContactProfileTags
import app.msgr.android.ui.contact.ContactProfileUiState
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.conversation.MessageItem
import app.msgr.android.ui.conversation.PinnedBanner
import app.msgr.android.ui.theme.DISABLED_CONTENT_ALPHA
import app.msgr.android.ui.theme.LocalPressProbe
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrPalette
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.paletteFor
import app.msgr.core.chatlist.ChatFilter
import app.msgr.core.chatlist.ChatTimeFormatter
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * MSGR-27.18-ANDROID: the shared neutral fade on real components, in both themes. AC1 — the chat list header's Camera
 * button and an unselected folder chip each read neutral1 at the top-start corner and neutral2 at the bottom-end corner
 * (extrapolated from the rendered pixels; a flat fill reads the same at both and fails); a received bubble reads the
 * same geometry over its own recv1/recv2 stops (MSGR-27.14-ANDROID). AC3 — a disabled secondary button is one flat
 * dimmed colour, draws no press frame while held and leaves the pixel past its edge the background. AC4 — a received
 * bubble under RTL reads recv1 at the top-RIGHT and recv2 at the bottom-LEFT. AC5 — the outlined chip keeps its border pixel and 36dp height, the secondary button, a call shortcut
 * (the contact profile's Voice card) and the pinned-message bar are the fade; a chat-list row, a settings row and the
 * selected chip keep their fills. MSGR-11.219-ANDROID: the chat list's message-request banner and the contact
 * profile's Retry card (its failed-load state) are the fade too. Pixels are cut from the rendered root (alpha layers included); PNGs via
 * [saveScreenshot]. Stateless composables, no DB or network.
 */
@RunWith(AndroidJUnit4::class)
class NeutralFadeTest {
    @get:Rule
    val compose = createComposeRule()

    private val recorder = PressRecorder()
    private val format = ConversationFormat(ZoneOffset.UTC)
    private var sceneDark by mutableStateOf(true)
    private var sceneRtl by mutableStateOf(false)
    private var scene by mutableStateOf<@Composable () -> Unit>({})
    private var started = false

    /** One setContent per test (the rule allows no second); later scenes swap the state it reads. */
    private fun show(
        dark: Boolean,
        rtl: Boolean = false,
        content: @Composable () -> Unit,
    ) {
        recorder.clear()
        compose.runOnIdle {
            sceneDark = dark
            sceneRtl = rtl
            scene = content
        }
        if (!started) {
            started = true
            compose.setContent {
                val direction = if (sceneRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                CompositionLocalProvider(LocalLayoutDirection provides direction, LocalPressProbe provides recorder) {
                    MsgrTheme(dark = sceneDark) {
                        Box(Modifier.fillMaxSize().background(paletteFor(sceneDark).background).padding(INSET.dp)) {
                            scene()
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun density(): Float = compose.density.density

    private fun theme(dark: Boolean) = if (dark) "dark" else "light"

    /** The rendered root's pixels inside [bounds] (whole pixels only), so a graphics layer's alpha is included. */
    private fun crop(bounds: Rect): Bitmap {
        val root = compose.onRoot().captureToImage().asAndroidBitmap()
        val left = ceil(bounds.left).toInt()
        val top = ceil(bounds.top).toInt()
        val right = floor(bounds.right).toInt().coerceAtMost(root.width)
        val bottom = floor(bounds.bottom).toInt().coerceAtMost(root.height)
        return Bitmap.createBitmap(root, left, top, right - left, bottom - top)
    }

    private fun boundsOf(node: SemanticsNodeInteraction): Rect = node.fetchSemanticsNode().boundsInRoot

    private fun tag(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)

    /**
     * The fill of [image] is the 135deg [fade] from its first stop (top-start) to its second (bottom-end): a
     * top-start-side and a bottom-end-side sample, [insetDp] in from the start/end and [edgeDp] from the top/bottom
     * (mirrored under [rtl]), each equal to the fade at that pixel, and the corner colours extrapolated from them equal
     * to the stops.
     */
    // detekt LongParameterList: what, image, the fade, the two insets and the direction — one sampling recipe.
    @Suppress("LongParameterList")
    private fun assertFade(
        what: String,
        image: Bitmap,
        fade: Fade,
        insetDp: Float,
        edgeDp: Float,
        rtl: Boolean = false,
    ) {
        val stops = fade.stops
        val (w, h) = image.width to image.height
        val insetX = (insetDp * density()).toInt()
        val insetY = (edgeDp * density()).toInt()
        val startX = if (rtl) w - 1 - insetX else insetX
        val endX = if (rtl) insetX else w - 1 - insetX
        val a = startX to insetY
        val b = endX to h - 1 - insetY
        listOf("top-start" to a, "bottom-end" to b).forEach { (side, p) ->
            val pixel = image.getPixel(p.first, p.second)
            val expected = fade.at(w, h, p.first, p.second, rtl)
            assertTrue("$what $side $p ${hex(pixel)} is not the fade's ${hex(expected)}", nearColor(pixel, expected))
        }
        // The fade's colour is linear in (x + y) from the top-start corner (mirrored under RTL): extrapolate the two
        // samples to the corners (0 and w + h); the rounded corners themselves are clipped, so they cannot be read.
        fun axis(p: Pair<Int, Int>): Float = (if (rtl) w - (p.first + HALF_PX) else p.first + HALF_PX) + p.second + HALF_PX
        val (sa, sb) = axis(a) to axis(b)
        val (ca, cb) = image.getPixel(a.first, a.second) to image.getPixel(b.first, b.second)
        fun at(s: Float): Int = listOf(16, 8, 0).fold(OPAQUE) { argb, shift ->
            val va = ca shr shift and BYTE_MASK
            val vb = cb shr shift and BYTE_MASK
            argb or ((va + (vb - va) * (s - sa) / (sb - sa)).roundToInt().coerceIn(0, BYTE_MASK) shl shift)
        }
        val (topStart, bottomEnd) = at(0f) to at((w + h).toFloat())
        val corner = if (rtl) "top-right" else "top-left"
        val farCorner = if (rtl) "bottom-left" else "bottom-right"
        assertTrue(
            "$what $corner corner ${hex(topStart)} is not the start stop ${hex(stops.first)}",
            nearColor(topStart, stops.first, CORNER_TOLERANCE),
        )
        assertTrue(
            "$what $farCorner corner ${hex(bottomEnd)} is not the end stop ${hex(stops.second)}",
            nearColor(bottomEnd, stops.second, CORNER_TOLERANCE),
        )
    }

    /** One fade: its two stops (top-start, bottom-end) and its colour at a pixel of a w x h fill. */
    private class Fade(
        val stops: Pair<Int, Int>,
        val at: (w: Int, h: Int, x: Int, y: Int, rtl: Boolean) -> Int,
    )

    private fun neutral(palette: MsgrPalette) = Fade(palette.neutral1.toArgb() to palette.neutral2.toArgb()) { w, h, x, y, rtl ->
        neutralFadeArgb(palette, w, h, x, y, rtl)
    }

    /** MSGR-27.14-ANDROID: received bubbles left the neutral fade for their own recv fade. */
    private fun recv(palette: MsgrPalette) = Fade(palette.recv1.toArgb() to palette.recv2.toArgb()) { w, h, x, y, rtl ->
        recvFadeArgb(palette, w, h, x, y, rtl)
    }

    /** Captures a received bubble's [bounds], saves it as [name] and asserts the recv fade (not the neutral) on it. */
    private fun assertReceived(
        name: String,
        bounds: Rect,
        dark: Boolean,
        rtl: Boolean = false,
    ) {
        val image = crop(bounds)
        saveScreenshot(name, image.asImageBitmap())
        assertFade(name, image, recv(paletteFor(dark)), BUBBLE_INSET_DP, BUBBLE_EDGE_DP, rtl)
    }

    private fun accent(palette: MsgrPalette) = Fade(palette.accent1.toArgb() to palette.accent2.toArgb()) { w, h, x, y, rtl ->
        fadeArgb(palette, w, h, x, y, rtl)
    }

    /** Captures [bounds] from the rendered root, saves it as [name] and asserts the neutral fade on it. */
    private fun assertNeutral(
        name: String,
        bounds: Rect,
        dark: Boolean,
        insetDp: Float = CARD_INSET_DP,
        edgeDp: Float = CARD_EDGE_DP,
        rtl: Boolean = false,
    ) {
        val image = crop(bounds)
        saveScreenshot(name, image.asImageBitmap())
        assertFade(name, image, neutral(paletteFor(dark)), insetDp, edgeDp, rtl)
    }

    private val camera: String
        get() = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.chat_list_camera)

    private fun chatList(dark: Boolean) = show(dark) {
        val ui =
            ChatListUi(
                rows = listOf(ConversationFixture.conversation(CHAT)),
                folders = emptyList(),
                filter = ChatFilter.All,
                query = "",
            )
        ChatListScreen(ui = ui, actions = NoChatListActions, formatter = ChatTimeFormatter())
    }

    private fun received(): MessageRow = MessageRow(
        id = BUBBLE,
        conversationId = CHAT,
        senderAci = ConversationFixture.MARA_ACI,
        sentAt = ConversationFixture.at(13, 58),
        body = "Did the draft agreement come through?",
        status = MessageStatus.Read,
    )

    private fun showReceived(
        dark: Boolean,
        rtl: Boolean,
    ) {
        val row = received()
        show(dark, rtl) {
            MessageItem(row, ConversationUiState(title = "Mara", selfAci = SELF, messages = listOf(row)), format, NoConversationActions)
        }
    }

    // AC1: header icon button, unselected folder chip; a received bubble is the recv fade since MSGR-27.14-ANDROID.

    @Test
    fun theHeaderButtonAndAnUnselectedChipAreTheNeutralFadeAndAReceivedBubbleTheRecvFadeInBothThemes() {
        listOf(true, false).forEach { dark ->
            chatList(dark)
            val header = boundsOf(compose.onNodeWithContentDescription(camera))
            assertNeutral("ac1-${theme(dark)}-header", header, dark)
            val chip = boundsOf(tag(ChatListTags.chip(ChatFilter.Unread.key)))
            assertNeutral("ac1-${theme(dark)}-chip", chip, dark)

            showReceived(dark, rtl = false)
            assertReceived("ac1-${theme(dark)}-received", boundsOf(tag(ConversationTags.bubble(BUBBLE))), dark)
        }
    }

    // AC4: the received bubble's fade mirrored under RTL.

    @Test
    fun underRightToLeftAReceivedBubblesFadeIsMirrored() {
        listOf(true, false).forEach { dark ->
            showReceived(dark, rtl = true)
            val bubble = boundsOf(tag(ConversationTags.bubble(BUBBLE)))
            assertReceived("ac4-rtl-received-${theme(dark)}", bubble, dark, rtl = true)
        }
    }

    // AC3: a disabled button is flat and does not react to a press.

    @Test
    fun aDisabledSecondaryButtonIsFlatAndDoesNotReactToAPress() {
        listOf(true, false).forEach { dark ->
            val clicks = AtomicInteger()
            show(dark) {
                SecondaryButton(
                    "Print or write down",
                    onClick = { clicks.incrementAndGet() },
                    modifier = Modifier.testTag(SECONDARY),
                    enabled = false,
                )
            }
            val what = "${theme(dark)} disabled secondary button"
            val palette = paletteFor(dark)
            val node = tag(SECONDARY)
            val bounds = boundsOf(node)
            val image = crop(bounds)
            saveScreenshot("ac3-disabled-${theme(dark)}", image.asImageBitmap())
            // (a) No fade: the start-side and end-side samples are the same flat, dimmed surface2.
            val dimmed = palette.surface2.copy(alpha = DISABLED_CONTENT_ALPHA).compositeOver(palette.background).toArgb()
            val insetX = (CARD_INSET_DP * density()).toInt()
            val insetY = (CARD_EDGE_DP * density()).toInt()
            listOf(insetX to insetY, image.width - 1 - insetX to image.height - 1 - insetY).forEach { (x, y) ->
                val pixel = image.getPixel(x, y)
                assertTrue("$what ($x,$y) ${hex(pixel)} is not the flat dimmed ${hex(dimmed)}", sameColor(pixel, dimmed))
            }
            // (b) No press reaction: no press frame grows and the pixel past its edge stays the background.
            compose.mainClock.autoAdvance = false
            node.pressAndHold()
            compose.settlePress()
            val grown = recorder.inside(bounds).filter { it.progress > 0f }
            assertTrue("$what drew a press frame while held: $grown", grown.isEmpty())
            val root = compose.onRoot().captureToImage().asAndroidBitmap()
            val past = root.getPixel(floor(bounds.left).toInt() - 1, bounds.center.y.toInt())
            val background = palette.background.toArgb()
            assertTrue("$what: the pixel past its edge while held is ${hex(past)}", sameColor(past, background))
            node.releasePress()
            compose.settlePress()
            compose.mainClock.autoAdvance = true
            node.performClick()
            compose.waitForIdle()
            assertEquals("$what: clicks", 0, clicks.get())
        }
    }

    // AC5: outlined chip + secondary button (border kept), call shortcut, pinned bar; rows and the selected chip kept.

    @Test
    fun theOutlinedChipKeepsItsBorderAndTheSecondaryButtonShortcutAndPinnedBarAreTheFade() {
        listOf(true, false).forEach { dark ->
            val palette = paletteFor(dark)
            chatList(dark)
            val chipNode = tag(ChatListTags.chip(ChatFilter.Unread.key))
            val chip = boundsOf(chipNode)
            assertNeutral("ac5-${theme(dark)}-chip", chip, dark)
            // The border, unchanged: the pill's own measured height, and its top edge's middle pixel the border token.
            assertEquals("${theme(dark)} chip height", MsgrDimens.chipHeight.value * density(), chip.height, 1f)
            val chipImage = crop(chip)
            val edge = chipImage.getPixel(chipImage.width / 2, 0)
            val border = palette.border.toArgb()
            assertTrue("${theme(dark)} chip top edge ${hex(edge)} is not the border ${hex(border)}", nearColor(edge, border))

            show(dark) { SecondaryButton("Password manager", onClick = {}, modifier = Modifier.testTag(SECONDARY)) }
            assertNeutral("ac5-${theme(dark)}-secondary", boundsOf(tag(SECONDARY)), dark)

            show(dark) { ContactProfileScreen(ContactProfileUiState(title = "Mara Okafor"), object : ContactProfileActions {}) }
            assertNeutral("ac5-${theme(dark)}-shortcut", boundsOf(tag(ContactProfileTags.VOICE)), dark)

            show(dark) {
                val pin = PinnedBanner("Meet at the east entrance, 6 pm", position = 1, count = 3)
                val state = ConversationUiState(title = "Mara", selfAci = SELF, pinned = pin)
                ConversationScreen(state, ComposerState(), NoConversationActions, format)
            }
            assertNeutral("ac5-${theme(dark)}-pinned", boundsOf(tag(ConversationTags.PINNED_BANNER)), dark)
        }
    }

    // MSGR-11.219-ANDROID: the two surfaces MSGR-27.18 moved to the fade without a pin.

    @Test
    fun theMessageRequestBannerAndTheRetryCardAreTheNeutralFadeInBothThemes() {
        listOf(true, false).forEach { dark ->
            show(dark) {
                val stranger = ConversationRow(id = "stranger", title = "Unknown", request = true, lastMessageAt = 0L)
                val ui = ChatListUi(rows = listOf(stranger), folders = emptyList(), filter = ChatFilter.All, query = "")
                ChatListScreen(ui = ui, actions = NoChatListActions, formatter = ChatTimeFormatter())
            }
            assertNeutral("nit-${theme(dark)}-request-banner", boundsOf(tag(ChatListTags.REQUEST_BANNER)), dark)

            show(dark) { ContactProfileStatus(failed = true, onBack = {}, onRetry = {}) }
            assertNeutral("nit-${theme(dark)}-retry", boundsOf(tag(ContactProfileTags.RETRY)), dark)
        }
    }

    @Test
    fun aChatRowASettingsRowAndTheSelectedChipKeepTheirFills() {
        listOf(true, false).forEach { dark ->
            val palette = paletteFor(dark)
            val what = theme(dark)
            chatList(dark)
            val row = crop(boundsOf(tag(ChatListTags.row(CHAT))))
            saveScreenshot("ac5-$what-negatives-row", row.asImageBitmap())
            val rowPixel = row.getPixel(1, 1)
            val background = palette.background.toArgb()
            assertTrue("$what chat row rest pixel ${hex(rowPixel)} is not the background", sameColor(rowPixel, background))
            // The selected chip (All) keeps the accent fade.
            val selected = crop(boundsOf(tag(ChatListTags.chip(ChatFilter.All.key))))
            saveScreenshot("ac5-$what-negatives-selected-chip", selected.asImageBitmap())
            assertFade("$what selected chip", selected, accent(palette), CARD_INSET_DP, CARD_EDGE_DP)

            show(dark) { ContactProfileScreen(ContactProfileUiState(title = "Mara Okafor"), object : ContactProfileActions {}) }
            val settings = crop(boundsOf(tag(ContactProfileTags.TIMER)))
            saveScreenshot("ac5-$what-negatives-settings-row", settings.asImageBitmap())
            val settingsPixel = settings.getPixel(settings.width / 2, 1)
            val surface = palette.surface.toArgb()
            assertTrue("$what settings row pixel ${hex(settingsPixel)} is not the surface", sameColor(settingsPixel, surface))
        }
    }

    private companion object {
        const val INSET = 16
        const val CHAT = "mara"
        const val BUBBLE = "neutral"
        const val SECONDARY = "neutral.secondary"
        const val SELF = "00000000-0000-4000-8000-0000000000a1"

        // Clear of each control's rounded corner and its centred icon or label (header 14dp, cards 16dp, pill 18dp).
        const val CARD_INSET_DP = 12f
        const val CARD_EDGE_DP = 5f

        // AccentFadeTest's bubble samples: clear of the rounded corners, inside the bubble's padding.
        const val BUBBLE_INSET_DP = 18f
        const val BUBBLE_EDGE_DP = 3f
        const val HALF_PX = 0.5f
        const val BYTE_MASK = 0xFF
        const val OPAQUE = -0x1000000

        // Two samples' rounding, amplified by the extrapolation (as AccentFadeTest).
        const val CORNER_TOLERANCE = 8
    }
}
