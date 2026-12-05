package app.msgr.android

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.backups.BackupsTags
import app.msgr.android.ui.chatlist.ChatListActions
import app.msgr.android.ui.chatlist.ChatListScreen
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.chatlist.ChatListUi
import app.msgr.android.ui.chatlist.ChatRowActions
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.conversation.MessageItem
import app.msgr.android.ui.nav.MsgrTabBar
import app.msgr.android.ui.nav.ShellTags
import app.msgr.android.ui.nav.TopLevelTab
import app.msgr.android.ui.registration.RegistrationButton
import app.msgr.android.ui.restore.RestoreScreen
import app.msgr.android.ui.restore.RestoreUiState
import app.msgr.android.ui.theme.MinTouchTarget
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
import kotlin.math.roundToInt

/**
 * MSGR-27.11-ANDROID: the shared accent fade on real components, in both themes. AC1 — the primary button (the
 * shared Backups/Restore PrimaryButton, standing in for the unbuilt story composer's Post button), a sent bubble and an
 * unread badge each read accent1 at their top-start side and accent2 at their bottom-end side, every sample equal to
 * the fade computed from the tokens, and the corner colours extrapolated from the pixels equal accent1 (top-start) and
 * accent2 (bottom-end); AC5 — onAccent label and onAccentMuted timestamp ink, the mirrored fade under RTL,
 * and button sizes measured equal to their pre-change constants; AC6 — a link, the active tab and the key field's
 * focus outline stay the flat accent. PNGs via [saveScreenshot]. Stateless composables, no DB or network.
 */
@RunWith(AndroidJUnit4::class)
class AccentFadeTest {
    @get:Rule
    val compose = createComposeRule()

    private val self = "00000000-0000-4000-8000-0000000000a1"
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
        compose.runOnIdle {
            sceneDark = dark
            sceneRtl = rtl
            scene = content
        }
        if (!started) {
            started = true
            compose.setContent {
                val direction = if (sceneRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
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

    /**
     * The top-start-side and bottom-end-side samples of a captured fill: [insetX] / [insetY] px in from the start and
     * end edges (mirrored under [rtl]), each asserted equal to the fade at that pixel and nearer its own stop.
     */
    // detekt LongParameterList: what, image, palette, the two insets and the direction — one sampling recipe.
    @Suppress("LongParameterList")
    private fun assertFade(
        what: String,
        image: Bitmap,
        palette: MsgrPalette,
        insetX: Int,
        insetY: Int,
        rtl: Boolean = false,
    ) {
        val (w, h) = image.width to image.height
        val startX = if (rtl) w - 1 - insetX else insetX
        val endX = if (rtl) insetX else w - 1 - insetX
        val accent1 = palette.accent1.toArgb()
        val accent2 = palette.accent2.toArgb()
        listOf(Triple("top-start", startX, insetY), Triple("bottom-end", endX, h - 1 - insetY)).forEach { (side, x, y) ->
            val pixel = image.getPixel(x, y)
            val fade = fadeArgb(palette, w, h, x, y, rtl)
            assertTrue("$what $side ($x,$y) ${hex(pixel)} is not the fade's ${hex(fade)}", nearColor(pixel, fade))
            val nearer = if (side == "top-start") accent1 else accent2
            val farther = if (side == "top-start") accent2 else accent1
            assertTrue(
                "$what $side ${hex(pixel)} is not nearer ${hex(nearer)} than ${hex(farther)}",
                colorDistance(pixel, nearer) < colorDistance(pixel, farther),
            )
        }
        assertCorners(what, image, palette, startX to insetY, endX to h - 1 - insetY, rtl)
    }

    /**
     * AC1's corner colours, from the rendered pixels alone: a 135deg fade's colour is linear in the distance along its
     * axis, (x + y) from the top-start corner (mirrored under [rtl]). Two fill samples [a] and [b] fix that line per
     * channel; extrapolated to the top-start corner (0) it must be accent1, to the bottom-end corner (w + h) accent2.
     * The rounded corners themselves are clipped, so they cannot be read directly.
     */
    // detekt LongParameterList: what, image, palette, the two samples and the direction — one corner recipe.
    @Suppress("LongParameterList")
    private fun assertCorners(
        what: String,
        image: Bitmap,
        palette: MsgrPalette,
        a: Pair<Int, Int>,
        b: Pair<Int, Int>,
        rtl: Boolean,
    ) {
        val w = image.width
        fun axis(p: Pair<Int, Int>): Float = (if (rtl) w - (p.first + HALF_PX) else p.first + HALF_PX) + p.second + HALF_PX
        val (sa, sb) = axis(a) to axis(b)
        val (ca, cb) = image.getPixel(a.first, a.second) to image.getPixel(b.first, b.second)
        fun at(s: Float): Int = listOf(16, 8, 0).fold(OPAQUE) { argb, shift ->
            val va = ca shr shift and BYTE_MASK
            val vb = cb shr shift and BYTE_MASK
            argb or ((va + (vb - va) * (s - sa) / (sb - sa)).roundToInt().coerceIn(0, BYTE_MASK) shl shift)
        }
        val topStart = at(0f)
        val bottomEnd = at((w + image.height).toFloat())
        val accent1 = palette.accent1.toArgb()
        val accent2 = palette.accent2.toArgb()
        assertTrue(
            "$what top-start corner ${hex(topStart)} is not accent1 ${hex(accent1)}",
            nearColor(topStart, accent1, CORNER_TOLERANCE),
        )
        assertTrue(
            "$what bottom-end corner ${hex(bottomEnd)} is not accent2 ${hex(accent2)}",
            nearColor(bottomEnd, accent2, CORNER_TOLERANCE),
        )
    }

    private fun capture(node: SemanticsNodeInteraction): Bitmap = node.captureToImage().asAndroidBitmap()

    private fun anyPixel(
        image: Bitmap,
        argb: Int,
    ): Boolean {
        val pixels = IntArray(image.width * image.height)
        image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
        return pixels.any { sameColor(it, argb) }
    }

    /** How many pixels near [argb] sit at the centre of a 3x3 patch all near [argb]: painted area, not an edge. */
    private fun countNearPatches(
        image: Bitmap,
        argb: Int,
    ): Int {
        val w = image.width
        val pixels = IntArray(w * image.height)
        image.getPixels(pixels, 0, w, 0, 0, w, image.height)
        val near = BooleanArray(pixels.size) { nearColor(pixels[it], argb) }
        var count = 0
        for (y in 1 until image.height - 1) {
            for (x in 1 until w - 1) {
                if ((-1..1).all { dy -> (-1..1).all { dx -> near[(y + dy) * w + x + dx] } }) count++
            }
        }
        return count
    }

    private fun theme(dark: Boolean) = if (dark) "dark" else "light"

    // AC1 + AC5: the primary button.

    private fun showPrimary(
        dark: Boolean,
        rtl: Boolean = false,
    ) = show(dark, rtl) { RestoreScreen(RestoreUiState(), onStart = {}, onInput = {}, onSubmit = {}, onSkip = {}) }

    @Test
    fun thePrimaryButtonIsTheFadeWithOnAccentLabelInBothThemes() {
        listOf(true, false).forEach { dark ->
            showPrimary(dark)
            val palette = paletteFor(dark)
            val node = compose.onNodeWithTag(BackupsTags.RESTORE_START)
            val image = capture(node)
            saveScreenshot("ac1-primary-button-${theme(dark)}", node.captureToImage())
            // Half the height in from the side, clear of the 18dp corners and the centred label.
            assertFade("${theme(dark)} primary button", image, palette, image.height / 2, image.height / CORNER_DIVISOR)
            assertTrue(
                "${theme(dark)} primary button: no label pixel is onAccent ${hex(palette.onAccent.toArgb())}",
                anyPixel(image, palette.onAccent.toArgb()),
            )
        }
    }

    @Test
    fun underRightToLeftTheFadeIsMirroredSoAccent1StaysAtTheTopStart() {
        listOf(true, false).forEach { dark ->
            showPrimary(dark, rtl = true)
            val node = compose.onNodeWithTag(BackupsTags.RESTORE_START)
            val image = capture(node)
            saveScreenshot("ac5-rtl-primary-button-${theme(dark)}", node.captureToImage())
            assertFade(
                "${theme(dark)} RTL primary button",
                image,
                paletteFor(dark),
                image.height / 2,
                image.height / CORNER_DIVISOR,
                rtl = true,
            )
            val onAccent = paletteFor(dark).onAccent.toArgb()
            assertTrue("${theme(dark)} RTL primary button: no label pixel is onAccent ${hex(onAccent)}", anyPixel(image, onAccent))
        }
    }

    @Test
    fun convertedButtonsKeepTheirMeasuredSizeAndTouchTarget() {
        listOf(true, false).forEach { dark ->
            showPrimary(dark)
            val shared = compose.onNodeWithTag(BackupsTags.RESTORE_START).fetchSemanticsNode().boundsInRoot
            assertEquals(
                "${theme(dark)} shared primary height",
                MsgrDimens.primaryButtonHeight.value * density(),
                shared.height,
                1f,
            )
            // A converted Material button: same full width and MinTouchTarget height as before the fade.
            show(dark) { Box(Modifier.fillMaxWidth().testTag(MATERIAL)) { RegistrationButton(text = "Continue", enabled = true) {} } }
            val box = compose.onNodeWithTag(MATERIAL).fetchSemanticsNode().boundsInRoot
            val button = compose.onNodeWithText("Continue").fetchSemanticsNode().boundsInRoot
            val target = MinTouchTarget.value * density()
            assertEquals("${theme(dark)} Material button height", target, button.height, 1f)
            assertEquals("${theme(dark)} Material button width", box.width, button.width, 1f)
            val (fill, fade) = compose.onNodeWithText("Continue").fadeFillPixel(paletteFor(dark))
            assertTrue("${theme(dark)} Material button fill ${hex(fill)} is not the fade ${hex(fade)}", nearColor(fill, fade))
            assertButtonPadding(dark)
        }
    }

    /**
     * Padding is unchanged by the fade (drawn beneath, never a padded container): a Material label long enough to wrap
     * fills the content box, so its measured bounds sit exactly ButtonDefaults.ContentPadding in from each edge; the
     * shared primary button, which has no padding, keeps its label centred.
     */
    private fun assertButtonPadding(dark: Boolean) {
        show(dark) { Box(Modifier.fillMaxWidth()) { RegistrationButton(text = LONG_LABEL, enabled = true) {} } }
        val button = compose.onNodeWithText(LONG_LABEL).fetchSemanticsNode().boundsInRoot
        val label = compose.onNodeWithText(LONG_LABEL, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val padding = ButtonDefaults.ContentPadding
        val d = density()
        val what = "${theme(dark)} Material button"
        assertEquals("$what start padding", padding.calculateLeftPadding(LayoutDirection.Ltr).value * d, label.left - button.left, 1f)
        assertEquals("$what end padding", padding.calculateRightPadding(LayoutDirection.Ltr).value * d, button.right - label.right, 1f)
        assertEquals("$what top padding", padding.calculateTopPadding().value * d, label.top - button.top, 1f)
        assertEquals("$what bottom padding", padding.calculateBottomPadding().value * d, button.bottom - label.bottom, 1f)

        showPrimary(dark)
        val primary = compose.onNodeWithTag(BackupsTags.RESTORE_START, useUnmergedTree = true)
        val shared = primary.fetchSemanticsNode().boundsInRoot
        val text = primary.onChildren().onFirst().fetchSemanticsNode().boundsInRoot
        assertEquals("${theme(dark)} primary label start/end inset", text.left - shared.left, shared.right - text.right, 1f)
        assertEquals("${theme(dark)} primary label top/bottom inset", text.top - shared.top, shared.bottom - text.bottom, 1f)
    }

    // AC1 + AC5: the sent bubble.

    private fun sent(): MessageRow = MessageRow(
        id = BUBBLE,
        conversationId = "mara",
        senderAci = self,
        sentAt = ConversationFixture.at(14, 10),
        body = "On my way, see you at the station",
        status = MessageStatus.Read,
    )

    private val noConversationActions =
        object : ConversationActions {
            override fun onBack() = Unit

            override fun onComposerChange(text: String) = Unit

            override fun onSend() = Unit

            override fun onReply(message: MessageRow) = Unit

            override fun onCancelReply() = Unit

            override fun onRetry(message: MessageRow) = Unit
        }

    @Test
    fun aSentBubbleIsTheFadeWithOnAccentMutedTimestampInBothThemesAndDirections() {
        listOf(false, true).flatMap { rtl -> listOf(true, false).map { dark -> dark to rtl } }.forEach { (dark, rtl) ->
            val row = sent()
            val what = "${theme(dark)}${if (rtl) " RTL" else ""} sent bubble"
            show(dark, rtl) {
                MessageItem(row, ConversationUiState(title = "Mara", selfAci = self, messages = listOf(row)), format, noConversationActions)
            }
            val palette = paletteFor(dark)
            val node = compose.onNodeWithTag(ConversationTags.bubble(BUBBLE), useUnmergedTree = true)
            val image = capture(node)
            saveScreenshot("${if (rtl) "ac5-rtl" else "ac1"}-sent-bubble-${theme(dark)}", node.captureToImage())
            // 18dp in (clear of the rounded corners), 3dp from the top/bottom edge (inside the bubble's padding).
            assertFade(what, image, palette, (CORNER_DP * density()).toInt(), (EDGE_DP * density()).toInt(), rtl)
            assertTrue(
                "$what: no timestamp pixel is onAccentMuted ${hex(palette.onAccentMuted.toArgb())}",
                anyPixel(image, palette.onAccentMuted.toArgb()),
            )
            assertTrue(
                "$what: no body pixel is onAccent ${hex(palette.onAccent.toArgb())}",
                anyPixel(image, palette.onAccent.toArgb()),
            )
        }
    }

    // AC1: the unread badge.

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

    private val noListActions =
        object : ChatListActions {
            override val row: ChatRowActions = noRowActions

            override fun onQueryChange(query: String) = Unit

            override fun onFilterSelect(filter: ChatFilter) = Unit

            override fun onOpenRequests() = Unit

            override fun onCamera() = Unit

            override fun onMoreOptions() = Unit

            override fun onEditFolders() = Unit
        }

    @Test
    fun anUnreadBadgeIsTheFadeInBothThemes() {
        listOf(true, false).forEach { dark ->
            val ui =
                ChatListUi(
                    rows = listOf(ConversationFixture.conversation().copy(unreadCount = UNREAD)),
                    folders = emptyList(),
                    filter = ChatFilter.All,
                    query = "",
                )
            show(dark) { ChatListScreen(ui = ui, actions = noListActions, formatter = ChatTimeFormatter()) }
            val node = compose.onNodeWithTag(ChatListTags.unreadBadge("mara"), useUnmergedTree = true)
            val image = capture(node)
            saveScreenshot("ac1-unread-badge-${theme(dark)}", node.captureToImage())
            // On the round badge: mid-width at a fifth from the top / bottom, inside the circle and clear of the digit.
            assertFade("${theme(dark)} unread badge", image, paletteFor(dark), image.width / 2, image.height / BADGE_DIVISOR)
        }
    }

    // AC6: flat accent where the ticket keeps it.

    @Test
    fun aLinkTheActiveTabAndTheKeyFieldOutlineStayTheFlatAccent() {
        listOf(true, false).forEach { dark ->
            val palette = paletteFor(dark)
            val accent = palette.accent.toArgb()
            val incoming = sent().copy(senderAci = ConversationFixture.MARA_ACI, body = "Map: https://example.test/station")
            show(dark) {
                MessageItem(
                    incoming,
                    ConversationUiState(title = "Mara", selfAci = self, messages = listOf(incoming)),
                    format,
                    noConversationActions,
                )
            }
            val link = capture(compose.onNodeWithTag(ConversationTags.bubble(BUBBLE), useUnmergedTree = true))
            saveScreenshot("ac6-link-${theme(dark)}", compose.onNodeWithTag(ConversationTags.bubble(BUBBLE)).captureToImage())
            assertFlat("${theme(dark)} link", link, palette)

            show(dark) {
                MsgrTabBar(
                    currentDestination = NavDestination("test").apply { route = TopLevelTab.Chats.route },
                    onSelect = {},
                )
            }
            val tab = capture(compose.onNodeWithTag(ShellTags.TAB_BAR))
            saveScreenshot("ac6-active-tab-${theme(dark)}", compose.onNodeWithTag(ShellTags.TAB_BAR).captureToImage())
            assertFlat("${theme(dark)} active tab", tab, palette)

            show(dark) { RestoreScreen(RestoreUiState(entering = true), onStart = {}, onInput = {}, onSubmit = {}, onSkip = {}) }
            // The tag sits inside the field's padding, so the outline is sampled on the whole screen: the padding's
            // width out from the tagged bounds, half the 1dp border in.
            val screen = compose.onRoot()
            val bounds = compose.onNodeWithTag(BackupsTags.RESTORE_FIELD).fetchSemanticsNode().boundsInRoot
            val image = capture(screen)
            saveScreenshot("ac6-focus-outline-${theme(dark)}", screen.captureToImage())
            val outlineX = bounds.left - (MsgrDimens.usernameFieldPadding.value - BORDER_SAMPLE_DP) * density()
            val border = image.getPixel(outlineX.toInt(), bounds.center.y.toInt())
            assertTrue("${theme(dark)} key field outline ${hex(border)} is not the flat accent ${hex(accent)}", sameColor(border, accent))
        }
    }

    /**
     * Some pixel is exactly the flat accent and neither fade stop paints an area: the element is not drawn with the fade.
     * Both stops are checked in both themes. Since the monochrome palette (MSGR-27.14-ANDROID) one stop lies between the
     * backdrop and the flat accent (dark accent2, light accent1), so the accent's own anti-aliased glyph edges pass
     * through it one pixel wide; a stop pixel therefore counts only inside a solid 3x3 patch of that stop, which an
     * edge never forms and a fade, sweeping slowly through each stop, always does.
     */
    private fun assertFlat(
        what: String,
        image: Bitmap,
        palette: MsgrPalette,
    ) {
        assertTrue("$what: no flat accent ${hex(palette.accent.toArgb())} pixel", anyPixel(image, palette.accent.toArgb()))
        listOf("accent1" to palette.accent1, "accent2" to palette.accent2).forEach { (name, stop) ->
            assertEquals("$what: $name patch pixels", 0, countNearPatches(image, stop.toArgb()))
        }
    }

    private companion object {
        const val INSET = 16
        const val BUBBLE = "fade"
        const val MATERIAL = "fade.material"
        const val UNREAD = 3
        const val CORNER_DIVISOR = 5
        const val BADGE_DIVISOR = 5
        const val CORNER_DP = 18f
        const val EDGE_DP = 3f
        const val BORDER_SAMPLE_DP = 0.5f
        const val HALF_PX = 0.5f
        const val BYTE_MASK = 0xFF
        const val OPAQUE = -0x1000000

        // Two samples' rounding and gradient dither, amplified by the extrapolation (at most ~1.2x on the round badge).
        const val CORNER_TOLERANCE = 8
        const val LONG_LABEL = "Continue with this phone number and send me the six digit verification code right now"
    }
}
