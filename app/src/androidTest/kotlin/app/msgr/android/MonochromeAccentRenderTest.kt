package app.msgr.android

import android.graphics.Bitmap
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.backups.BackupsTags
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.conversation.MessageItem
import app.msgr.android.ui.restore.RestoreScreen
import app.msgr.android.ui.restore.RestoreUiState
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.VerifiedBadge
import app.msgr.android.ui.theme.paletteFor
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneOffset
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * MSGR-27.14-ANDROID on real components, in the dark AND the light theme, by measured pixels (captureToImage, as
 * AccentFadeTest does; no screenshot baseline). AC1 — the shared primary button and a sent bubble: the fade's
 * top-start and bottom-end colours, extrapolated from two rendered samples, are the ticket's accent1/accent2 hexes for
 * BOTH surfaces (one token pair), with onAccent label pixels. AC2 — a received bubble's corners are recv1/recv2 and its
 * timestamp's glyph pixels recvMuted. AC5 — the verified seal: accent fade, onAccent check, a background ring drawn over
 * a contrasting backdrop. Each theme's tokens are first pinned to the ticket's hexes, so a pixel that matches its token
 * matches the ticket. PNGs via [saveScreenshot]. Stateless composables, no DB or network.
 */
@RunWith(AndroidJUnit4::class)
class MonochromeAccentRenderTest {
    @get:Rule
    val compose = createComposeRule()

    private val format = ConversationFormat(ZoneOffset.UTC)
    private var sceneDark by mutableStateOf(true)
    private var scene by mutableStateOf<@Composable () -> Unit>({})
    private var started = false

    /** One setContent per test (the rule allows no second); later scenes swap the state it reads. */
    private fun show(
        dark: Boolean,
        content: @Composable () -> Unit,
    ) {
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
        compose.waitForIdle()
    }

    private fun density(): Float = compose.density.density

    private fun theme(dark: Boolean) = if (dark) "dark" else "light"

    /** The ticket's values for [dark], after asserting the palette's tokens equal them byte for byte. */
    private fun spec(dark: Boolean): Spec {
        val spec = if (dark) DARK else LIGHT
        val palette = paletteFor(dark)
        mapOf(
            "accent1" to (palette.accent1 to spec.accent1),
            "accent2" to (palette.accent2 to spec.accent2),
            "onAccent" to (palette.onAccent to spec.onAccent),
            "recv1" to (palette.recv1 to spec.recv1),
            "recv2" to (palette.recv2 to spec.recv2),
            "recvMuted" to (palette.recvMuted to spec.recvMuted),
        ).forEach { (token, pair) ->
            assertEquals("${theme(dark)} $token is ${hex(pair.first.toArgb())}", pair.second, pair.first.toArgb())
        }
        return spec
    }

    /** The rendered root's pixels inside [bounds] (whole pixels only), so a graphics layer's alpha is included. */
    private fun crop(bounds: Rect): Bitmap {
        val root = compose.onRoot().captureToImage().asAndroidBitmap()
        val left = ceil(bounds.left).toInt()
        val top = ceil(bounds.top).toInt()
        val right = floor(bounds.right).toInt().coerceAtMost(root.width)
        val bottom = floor(bounds.bottom).toInt().coerceAtMost(root.height)
        return Bitmap.createBitmap(root, left, top, right - left, bottom - top)
    }

    private fun bounds(node: SemanticsNodeInteraction): Rect = node.fetchSemanticsNode().boundsInRoot

    /**
     * The fill's corner colours from its rendered pixels alone: a 135deg fade is linear in (x + y) from the top-start
     * corner, so two samples [insetX] / [insetY] px in from the top-start and bottom-end edges fix that line per channel;
     * extrapolated to 0 and (w + h) it gives the top-start and bottom-end colours (the rounded corners are clipped).
     */
    private fun corners(
        image: Bitmap,
        insetX: Int,
        insetY: Int,
    ): Pair<Int, Int> {
        val a = insetX to insetY
        val b = image.width - 1 - insetX to image.height - 1 - insetY
        fun axis(p: Pair<Int, Int>): Float = p.first + HALF_PX + p.second + HALF_PX
        val (sa, sb) = axis(a) to axis(b)
        val (ca, cb) = image.getPixel(a.first, a.second) to image.getPixel(b.first, b.second)
        fun at(s: Float): Int = listOf(16, 8, 0).fold(OPAQUE) { argb, shift ->
            val va = ca shr shift and BYTE_MASK
            val vb = cb shr shift and BYTE_MASK
            argb or ((va + (vb - va) * (s - sa) / (sb - sa)).roundToInt().coerceIn(0, BYTE_MASK) shl shift)
        }
        return at(0f) to at((image.width + image.height).toFloat())
    }

    private fun assertCorners(
        what: String,
        corners: Pair<Int, Int>,
        start: Int,
        end: Int,
    ) {
        assertTrue(
            "$what top-start corner ${hex(corners.first)} is not ${hex(start)}",
            nearColor(corners.first, start, CORNER_TOLERANCE),
        )
        assertTrue(
            "$what bottom-end corner ${hex(corners.second)} is not ${hex(end)}",
            nearColor(corners.second, end, CORNER_TOLERANCE),
        )
    }

    /** Some pixel of [image] is [argb] within the renderer's rounding: a glyph's solid core, not just its edge. */
    private fun anyPixel(
        image: Bitmap,
        argb: Int,
    ): Boolean {
        val pixels = IntArray(image.width * image.height)
        image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
        return pixels.any { sameColor(it, argb) }
    }

    private fun row(
        sender: String,
        body: String,
    ) = MessageRow(
        id = BUBBLE,
        conversationId = "mara",
        senderAci = sender,
        sentAt = ConversationFixture.at(14, 10),
        body = body,
        status = MessageStatus.Read,
    )

    private fun showBubble(
        dark: Boolean,
        row: MessageRow,
    ) = show(dark) {
        MessageItem(row, ConversationUiState(title = "Mara", selfAci = SELF, messages = listOf(row)), format, NoConversationActions)
    }

    // AC1: the primary button and a sent bubble resolve one monochrome fade with onAccent labels.

    @Test
    fun thePrimaryButtonAndASentBubbleAreTheSameMonochromeFadeWithOnAccentLabelsInBothThemes() {
        listOf(true, false).forEach { dark ->
            val spec = spec(dark)
            show(dark) { RestoreScreen(RestoreUiState(), onStart = {}, onInput = {}, onSubmit = {}, onSkip = {}) }
            val button = compose.onNodeWithTag(BackupsTags.RESTORE_START, useUnmergedTree = true)
            val buttonImage = crop(bounds(button))
            saveScreenshot("monochrome-ac1-primary-${theme(dark)}", buttonImage.asImageBitmap())
            // Half the height in from the side, a fifth from the top/bottom: clear of the corners and the label.
            val buttonCorners = corners(buttonImage, buttonImage.height / 2, buttonImage.height / EDGE_DIVISOR)
            assertCorners("${theme(dark)} primary button", buttonCorners, spec.accent1, spec.accent2)
            val label = crop(bounds(button.onChildren().onFirst()))
            assertTrue("${theme(dark)} primary label: no ${hex(spec.onAccent)} pixel", anyPixel(label, spec.onAccent))

            showBubble(dark, row(SELF, SENT_BODY))
            val bubble = crop(bounds(compose.onNodeWithTag(ConversationTags.bubble(BUBBLE), useUnmergedTree = true)))
            saveScreenshot("monochrome-ac1-sent-${theme(dark)}", bubble.asImageBitmap())
            val bubbleCorners = corners(bubble, (CORNER_DP * density()).toInt(), (EDGE_DP * density()).toInt())
            assertCorners("${theme(dark)} sent bubble", bubbleCorners, spec.accent1, spec.accent2)
            val body = crop(bounds(compose.onNodeWithText(SENT_BODY, useUnmergedTree = true)))
            assertTrue("${theme(dark)} sent body: no ${hex(spec.onAccent)} pixel", anyPixel(body, spec.onAccent))

            // One token pair: the two surfaces' measured corners agree with each other, not only each with the ticket.
            assertTrue(
                "${theme(dark)} button ${hex(buttonCorners.first)}/${hex(buttonCorners.second)} vs bubble " +
                    "${hex(bubbleCorners.first)}/${hex(bubbleCorners.second)}",
                nearColor(buttonCorners.first, bubbleCorners.first, 2 * CORNER_TOLERANCE) &&
                    nearColor(buttonCorners.second, bubbleCorners.second, 2 * CORNER_TOLERANCE),
            )
        }
    }

    // AC2: the received bubble is the recv fade with a recvMuted timestamp.

    @Test
    fun aReceivedBubbleIsTheRecvFadeWithARecvMutedTimestampInBothThemes() {
        listOf(true, false).forEach { dark ->
            val spec = spec(dark)
            val received = row(ConversationFixture.MARA_ACI, RECEIVED_BODY)
            showBubble(dark, received)
            val bubble = crop(bounds(compose.onNodeWithTag(ConversationTags.bubble(BUBBLE), useUnmergedTree = true)))
            saveScreenshot("monochrome-ac2-received-${theme(dark)}", bubble.asImageBitmap())
            val measured = corners(bubble, (CORNER_DP * density()).toInt(), (EDGE_DP * density()).toInt())
            assertCorners("${theme(dark)} received bubble", measured, spec.recv1, spec.recv2)
            val meta = crop(bounds(compose.onNodeWithText(format.incomingMeta(received), useUnmergedTree = true)))
            saveScreenshot("monochrome-ac2-timestamp-${theme(dark)}", meta.asImageBitmap())
            // Glyph cores are the ink itself; the plain muted ink blended with the fade can never reach recvMuted.
            assertTrue("${theme(dark)} timestamp: no ${hex(spec.recvMuted)} pixel", anyPixel(meta, spec.recvMuted))
        }
    }

    // AC5: the verified seal.

    @Test
    fun theVerifiedSealIsTheAccentFadeWithAnOnAccentCheckAndABackgroundRingInBothThemes() {
        listOf(true, false).forEach { dark ->
            val spec = spec(dark)
            val palette = paletteFor(dark)
            show(dark) {
                // A text-coloured backdrop, so the background ring is told apart from what lies behind the badge.
                Box(Modifier.background(MsgrColors.text).padding(BACKDROP_PADDING.dp)) {
                    VerifiedBadge(BADGE_SIZE.dp, contentDescription = null, modifier = Modifier.testTag(BADGE))
                }
            }
            val image = crop(bounds(compose.onNodeWithTag(BADGE, useUnmergedTree = true)))
            saveScreenshot("monochrome-ac5-verified-${theme(dark)}", image.asImageBitmap())
            fun unit(p: Pair<Float, Float>) = (p.first / UNITS * image.width).toInt() to (p.second / UNITS * image.height).toInt()
            listOf(Triple("top-start", SEAL_TOP_START, spec.accent1), Triple("bottom-end", SEAL_BOTTOM_END, spec.accent2))
                .forEach { (side, point, nearer) ->
                    val (x, y) = unit(point)
                    val pixel = image.getPixel(x, y)
                    val fade = fadeArgb(palette, image.width, image.height, x, y)
                    assertTrue("${theme(dark)} seal $side ${hex(pixel)} is not the fade ${hex(fade)}", nearColor(pixel, fade))
                    val farther = if (nearer == spec.accent1) spec.accent2 else spec.accent1
                    assertTrue(
                        "${theme(dark)} seal $side ${hex(pixel)} is not nearer ${hex(nearer)} than ${hex(farther)}",
                        colorDistance(pixel, nearer) < colorDistance(pixel, farther),
                    )
                }
            val (cx, cy) = unit(CHECK)
            assertTrue(
                "${theme(dark)} check ${hex(image.getPixel(cx, cy))} is not onAccent ${hex(spec.onAccent)}",
                nearColor(image.getPixel(cx, cy), spec.onAccent),
            )
            val (rx, ry) = unit(RING)
            val background = palette.background.toArgb()
            assertTrue(
                "${theme(dark)} ring ${hex(image.getPixel(rx, ry))} is not the background ${hex(background)}",
                nearColor(image.getPixel(rx, ry), background),
            )
            assertTrue("${theme(dark)} backdrop equals the background", !nearColor(palette.text.toArgb(), background))
        }
    }

    /** One theme's ticket values, as opaque ARGB. */
    private class Spec(
        val accent1: Int,
        val accent2: Int,
        val onAccent: Int,
        val recv1: Int,
        val recv2: Int,
        val recvMuted: Int,
    )

    private companion object {
        const val INSET = 16
        const val BUBBLE = "monochrome"
        const val BADGE = "monochrome.badge"
        const val SELF = "00000000-0000-4000-8000-0000000000a1"
        const val SENT_BODY = "On my way, see you at the station"
        const val RECEIVED_BODY = "Did the draft agreement come through?"
        const val EDGE_DIVISOR = 5
        const val CORNER_DP = 18f
        const val EDGE_DP = 3f
        const val BADGE_SIZE = 48
        const val BACKDROP_PADDING = 8
        const val UNITS = 24f
        const val HALF_PX = 0.5f
        const val BYTE_MASK = 0xFF
        const val OPAQUE = -0x1000000

        // Two samples' rounding and gradient dither, amplified by the extrapolation.
        const val CORNER_TOLERANCE = 8

        /** Artboard units of the badge's 24-unit viewBox (VerifiedBadgeTest's points). */
        val SEAL_TOP_START = 6f to 6.5f
        val SEAL_BOTTOM_END = 18f to 18f
        val CHECK = 9.1f to 13.8f
        val RING = 12f to 0.5f

        /** The ticket's dark values. */
        val DARK =
            Spec(
                accent1 = Color(0xFFFFFFFF).toArgb(),
                accent2 = Color(0xFFCDD3CF).toArgb(),
                onAccent = Color(0xFF0F1315).toArgb(),
                recv1 = Color(0xFF4A5358).toArgb(),
                recv2 = Color(0xFF3E464B).toArgb(),
                recvMuted = Color(0xFFC3CCCB).toArgb(),
            )

        /** The ticket's light values. */
        val LIGHT =
            Spec(
                accent1 = Color(0xFF2E3539).toArgb(),
                accent2 = Color(0xFF0B0F11).toArgb(),
                onAccent = Color(0xFFFFFFFF).toArgb(),
                recv1 = Color(0xFFE4E8E1).toArgb(),
                recv2 = Color(0xFFD5DAD3).toArgb(),
                recvMuted = Color(0xFF4A5451).toArgb(),
            )
    }
}
