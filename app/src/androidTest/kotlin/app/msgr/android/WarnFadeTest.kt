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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.backups.BackupsActions
import app.msgr.android.ui.backups.BackupsScreen
import app.msgr.android.ui.backups.BackupsStep
import app.msgr.android.ui.backups.BackupsTags
import app.msgr.android.ui.backups.BackupsUiState
import app.msgr.android.ui.call.CallActions
import app.msgr.android.ui.call.CallPhase
import app.msgr.android.ui.call.CallScreen
import app.msgr.android.ui.call.CallUiState
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.chatlist.DeleteFolderSheet
import app.msgr.android.ui.chatlist.FolderChipMenu
import app.msgr.android.ui.chatlist.FolderMenuAnchor
import app.msgr.android.ui.theme.LocalPressProbe
import app.msgr.android.ui.theme.MsgrPalette
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.PressGrowth
import app.msgr.android.ui.theme.accentFillOffsets
import app.msgr.android.ui.theme.paletteFor
import app.msgr.android.ui.theme.warnFillStops
import app.msgr.core.backup.BackupTier
import app.msgr.core.backup.RecoveryKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

/**
 * MSGR-27.9-ANDROID: the shared warn fade on the real components, in both themes. AC1 — the call screen's Leave pill
 * (and its Decline twin) and the Delete folder confirmation each read warn1 (#DE2D35) at their top-start side and
 * warn2 (#B01820) at their bottom-end side, every sample equal to the fade computed from the tokens, the corner colours
 * extrapolated from the pixels equal to warn1 / warn2, white text, mirrored under RTL; task 4 — a held Leave pill grows
 * 1dp through the shared press surface. AC3 — the folder menu's Delete folder item is ink in the theme's flat warn,
 * with no pixel of either fade stop. MSGR-11.217-ANDROID — the backups acknowledgement's checked box is the fade up to
 * its edge (its border strokes the same fade, no flat-warn ring), mirrored under RTL, while the unchecked box keeps its
 * flat-warn border. PNGs via [saveScreenshot]. Stateless composables, no DB or network.
 */
@RunWith(AndroidJUnit4::class)
class WarnFadeTest {
    @get:Rule
    val compose = createComposeRule()

    private val recorder = PressRecorder()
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

    private val noCallActions =
        object : CallActions {
            override fun onMinimize() = Unit

            override fun onToggleMute() = Unit

            override fun onToggleCamera() = Unit

            override fun onLeave() = Unit
        }

    private val connected =
        CallUiState(peerName = "Mara Okafor", phase = CallPhase.Connected, relayed = false, durationMs = 65_000)

    private val recoveryKey = RecoveryKey.fromBytes(ByteArray(RecoveryKey.KEY_BYTES) { it.toByte() })

    private val noBackupsActions =
        object : BackupsActions {
            override fun onBack() = Unit

            override fun onTier(tier: BackupTier) = Unit

            override fun onContinue() = Unit

            override fun onCopy() = Unit

            override fun onPasswordManager() = Unit

            override fun onPrint() = Unit

            override fun onAcknowledge(checked: Boolean) = Unit

            override fun onTurnOn() = Unit

            override fun onTurnOff() = Unit

            override fun onRetry() = Unit
        }

    private fun theme(dark: Boolean) = if (dark) "dark" else "light"

    private fun capture(node: SemanticsNodeInteraction): Bitmap = node.captureToImage().asAndroidBitmap()

    // AC1: the call screen's Leave and Decline pills.

    @Test
    fun theLeaveAndDeclinePillsAreTheWarnFadeWithWhiteTextInBothThemes() {
        listOf(true, false).forEach { dark ->
            val name = theme(dark)
            show(dark) { CallScreen(connected, noCallActions) }
            assertWarnButton("$name Leave", compose.onNodeWithText(LEAVE), dark, "ac1-leave-$name")

            show(dark) { CallScreen(connected.copy(phase = CallPhase.Incoming), noCallActions) }
            assertWarnButton("$name Decline", compose.onNodeWithText(DECLINE), dark, "ac1-decline-$name")
        }
    }

    @Test
    fun underRightToLeftTheLeavePillsFadeIsMirroredSoWarn1StaysAtTheTopStart() {
        listOf(true, false).forEach { dark ->
            val name = theme(dark)
            show(dark, rtl = true) { CallScreen(connected, noCallActions) }
            assertWarnButton("$name RTL Leave", compose.onNodeWithText(LEAVE), dark, "ac1-rtl-leave-$name", rtl = true)
        }
    }

    // AC1: the Delete folder confirmation.

    @Test
    fun theDeleteFolderConfirmationIsTheWarnFadeWithWhiteTextInBothThemes() {
        listOf(true, false).forEach { dark ->
            show(dark) { DeleteFolderSheet(name = "Work", onConfirm = {}, onCancel = {}) }
            val node = compose.onNodeWithText(DELETE_FOLDER)
            val name = theme(dark)
            assertWarnButton("$name Delete folder confirmation", node, dark, "ac1-delete-folder-$name")
        }
    }

    // Task 4: a filled destructive button uses the shared press indication.

    @Test
    fun aHeldLeavePillGrowsOneDpThroughTheSharedPressSurface() {
        listOf(true, false).forEach { dark ->
            compose.mainClock.autoAdvance = false
            show(dark) { CallScreen(connected, noCallActions) }
            compose.mainClock.advanceTimeBy(PRESS_FRAME_MS)
            compose.awaitDraw()
            recorder.clear()
            val pill = compose.onNodeWithText(LEAVE)
            val rest = pill.boundsPx()
            pill.pressAndHold()
            compose.settlePress()
            val frame = recorder.last(rest, raised = false)
            assertEquals("${theme(dark)} Leave: settled progress", 1f, frame.progress)
            val px = PressGrowth.GROWTH_DP * compose.density.density
            assertGrownBy("${theme(dark)} Leave: drawn shape", ownBox(frame.boundsInRoot), frame.drawn, px)
            pill.releasePress()
            compose.settlePress()
            compose.mainClock.autoAdvance = true
        }
    }

    // AC3: the folder menu's Delete folder item stays the flat warn.

    @Test
    fun theFolderMenusDeleteFolderItemIsTheFlatWarnInBothThemes() {
        listOf(true, false).forEach { dark ->
            val anchor =
                FolderMenuAnchor(
                    name = "Work",
                    chats = 6,
                    chip = Rect(0f, 0f, CHIP_W, CHIP_H),
                    row = Rect(0f, 0f, ROW_W, CHIP_H),
                )
            show(dark) { FolderChipMenu(anchor = anchor, onDismiss = {}, onEdit = {}, onReorder = {}, onDelete = {}) }
            val node = compose.onNodeWithTag(ChatListTags.FOLDER_MENU_DELETE, useUnmergedTree = true)
            val image = capture(node)
            saveScreenshot("ac3-folder-menu-delete-${theme(dark)}", node.captureToImage())
            val palette = paletteFor(dark)
            val what = "${theme(dark)} folder menu Delete folder"
            val warn = palette.warn.toArgb()
            val ink = countPixels(image) { sameColor(it, warn) }
            assertTrue("$what: $ink pixels of the flat warn ${hex(warn)}, expected at least $MIN_INK", ink >= MIN_INK)
            val warn1 = palette.warn1.toArgb()
            val warn2 = palette.warn2.toArgb()
            assertEquals("$what: warn1 ${hex(warn1)} pixels (a fade)", 0, countPixels(image) { nearColor(it, warn1) })
            assertEquals("$what: warn2 ${hex(warn2)} pixels (a fade)", 0, countPixels(image) { nearColor(it, warn2) })
        }
    }

    // MSGR-11.217-ANDROID: the backups acknowledgement's checked box is the fade to its edge, with no flat-warn ring.

    @Test
    fun theCheckedAcknowledgementBoxIsTheWarnFadeToItsEdgeWithNoFlatWarnRing() {
        listOf(true, false).forEach { rtl ->
            listOf(true, false).forEach { dark ->
                showAcknowledgement(dark, rtl, checked = true)
                val node = compose.onNodeWithTag(BackupsTags.ACKNOWLEDGE_BOX, useUnmergedTree = true)
                val image = capture(node)
                val direction = if (rtl) "-rtl" else ""
                saveScreenshot("ack-box-checked$direction-${theme(dark)}", node.captureToImage())
                assertCheckedBox("${theme(dark)}$direction checked acknowledgement box", image, dark, rtl)
            }
        }
    }

    @Test
    fun theUncheckedAcknowledgementBoxKeepsItsFlatWarnBorderAndNoFade() {
        listOf(true, false).forEach { dark ->
            showAcknowledgement(dark, rtl = false, checked = false)
            val node = compose.onNodeWithTag(BackupsTags.ACKNOWLEDGE_BOX, useUnmergedTree = true)
            val image = capture(node)
            saveScreenshot("ack-box-unchecked-${theme(dark)}", node.captureToImage())
            val palette = paletteFor(dark)
            val what = "${theme(dark)} unchecked acknowledgement box"
            val warn = palette.warn.toArgb()
            borderSamples(image).forEach { (edge, x, y) ->
                val pixel = image.getPixel(x, y)
                assertTrue(
                    "$what $edge border ($x,$y) ${hex(pixel)} is not the flat warn ${hex(warn)}",
                    nearColor(pixel, warn),
                )
            }
            val warn1 = palette.warn1.toArgb()
            val warn2 = palette.warn2.toArgb()
            assertEquals("$what: warn1 ${hex(warn1)} pixels (a fade)", 0, countPixels(image) { nearColor(it, warn1) })
            assertEquals("$what: warn2 ${hex(warn2)} pixels (a fade)", 0, countPixels(image) { nearColor(it, warn2) })
        }
    }

    private fun showAcknowledgement(
        dark: Boolean,
        rtl: Boolean,
        checked: Boolean,
    ) {
        val state = BackupsUiState(BackupsStep.Key, recoveryKey.groups, acknowledged = checked)
        show(dark, rtl) { BackupsScreen(state = state, actions = noBackupsActions) }
        compose.onNodeWithTag(BackupsTags.ACKNOWLEDGE).performScrollTo()
        compose.waitForIdle()
    }

    /**
     * The checked box: in the dark theme no pixel of the flat warn (#FF6B6B is far from both stops; the light
     * theme's #C81E28 lies inside its own fade, so there the edge samples carry the proof); the middle of each edge's
     * stroke equal to the fade at that pixel; and the fill's top-start / bottom-end samples (2dp past the stroke,
     * clear of the tick) extrapolating to warn1 / warn2, mirrored under [rtl].
     */
    private fun assertCheckedBox(
        what: String,
        image: Bitmap,
        dark: Boolean,
        rtl: Boolean,
    ) {
        val palette = paletteFor(dark)
        val warn = palette.warn.toArgb()
        if (dark) {
            val ring = countPixels(image) { nearColor(it, warn) }
            assertEquals("$what: pixels of the flat warn ${hex(warn)} (a ring)", 0, ring)
        }
        val (w, h) = image.width to image.height
        borderSamples(image).forEach { (edge, x, y) ->
            val pixel = image.getPixel(x, y)
            val fade = warnFadeArgb(palette, w, h, x, y, rtl)
            assertTrue(
                "$what $edge border ($x,$y) ${hex(pixel)} is not the fade's ${hex(fade)}",
                nearColor(pixel, fade, CORNER_TOLERANCE),
            )
        }
        val inset = (BOX_FILL_INSET_DP * compose.density.density).roundToInt()
        val startX = if (rtl) w - 1 - inset else inset
        val endX = if (rtl) inset else w - 1 - inset
        listOf(startX to inset, endX to h - 1 - inset).forEach { (x, y) ->
            val pixel = image.getPixel(x, y)
            val fade = warnFadeArgb(palette, w, h, x, y, rtl)
            assertTrue("$what fill ($x,$y) ${hex(pixel)} is not the fade's ${hex(fade)}", nearColor(pixel, fade))
        }
        assertCorners(what, image, palette, startX to inset, endX to h - 1 - inset, rtl)
    }

    /** The middle of each edge, half the 2dp stroke in: the border's own colour, clear of the rounded corners. */
    private fun borderSamples(image: Bitmap): List<Triple<String, Int, Int>> {
        val (w, h) = image.width to image.height
        val half = (BOX_BORDER_DP * compose.density.density / 2).toInt()
        return listOf(
            Triple("top", w / 2, half),
            Triple("bottom", w / 2, h - 1 - half),
            Triple("left", half, h / 2),
            Triple("right", w - 1 - half, h / 2),
        )
    }

    /**
     * The top-start and bottom-end samples of a captured warn button (half its height in from the start / end edge, a
     * fifth of its height in from the top / bottom: clear of the 18dp corners and the centred label), each equal to the
     * fade at that pixel and nearer its own stop; the corners extrapolated from them; and white label ink.
     */
    // detekt LongParameterList: what, node, theme, screenshot name and direction — one sampling recipe.
    @Suppress("LongParameterList")
    private fun assertWarnButton(
        what: String,
        node: SemanticsNodeInteraction,
        dark: Boolean,
        png: String,
        rtl: Boolean = false,
    ) {
        val palette = paletteFor(dark)
        val image = capture(node)
        saveScreenshot(png, node.captureToImage())
        val (w, h) = image.width to image.height
        val insetX = h / 2
        val insetY = h / EDGE_DIVISOR
        val startX = if (rtl) w - 1 - insetX else insetX
        val endX = if (rtl) insetX else w - 1 - insetX
        val warn1 = palette.warn1.toArgb()
        val warn2 = palette.warn2.toArgb()
        val samples = listOf(Triple("top-start", startX, insetY), Triple("bottom-end", endX, h - 1 - insetY))
        samples.forEach { (side, x, y) ->
            val pixel = image.getPixel(x, y)
            val fade = warnFadeArgb(palette, w, h, x, y, rtl)
            assertTrue("$what $side ($x,$y) ${hex(pixel)} is not the warn fade's ${hex(fade)}", nearColor(pixel, fade))
            val nearer = if (side == "top-start") warn1 else warn2
            val farther = if (side == "top-start") warn2 else warn1
            assertTrue(
                "$what $side ${hex(pixel)} is not nearer ${hex(nearer)} than ${hex(farther)}",
                colorDistance(pixel, nearer) < colorDistance(pixel, farther),
            )
        }
        assertCorners(what, image, palette, startX to insetY, endX to h - 1 - insetY, rtl)
        val white = Color.White.toArgb()
        val onWarn = palette.onWarn.toArgb()
        assertTrue("$what: onWarn is ${hex(onWarn)}, not white", sameColor(onWarn, white))
        assertTrue("$what: no label pixel is white", countPixels(image) { sameColor(it, white) } > 0)
    }

    /**
     * AC1's corner colours from the rendered pixels alone (AccentFadeTest's recipe): a 135deg fade is linear in (x + y)
     * from the top-start corner (mirrored under [rtl]); two samples [a] and [b] fix that line per channel, extrapolated
     * to the top-start corner it must be warn1, to the bottom-end corner warn2. The rounded corners are clipped, so
     * they cannot be read directly.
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
        fun axis(p: Pair<Int, Int>): Float {
            val along = if (rtl) w - (p.first + HALF_PX) else p.first + HALF_PX
            return along + p.second + HALF_PX
        }
        val (sa, sb) = axis(a) to axis(b)
        val (ca, cb) = image.getPixel(a.first, a.second) to image.getPixel(b.first, b.second)
        fun at(s: Float): Int = listOf(16, 8, 0).fold(OPAQUE) { argb, shift ->
            val va = ca shr shift and BYTE_MASK
            val vb = cb shr shift and BYTE_MASK
            argb or ((va + (vb - va) * (s - sa) / (sb - sa)).roundToInt().coerceIn(0, BYTE_MASK) shl shift)
        }
        val topStart = at(0f)
        val bottomEnd = at((w + image.height).toFloat())
        val warn1 = palette.warn1.toArgb()
        val warn2 = palette.warn2.toArgb()
        assertTrue(
            "$what top-start corner ${hex(topStart)} is not warn1 ${hex(warn1)}",
            nearColor(topStart, warn1, CORNER_TOLERANCE),
        )
        assertTrue(
            "$what bottom-end corner ${hex(bottomEnd)} is not warn2 ${hex(warn2)}",
            nearColor(bottomEnd, warn2, CORNER_TOLERANCE),
        )
    }

    /** The warn fade's colour at pixel ([x], [y]) of a [width] x [height] fill, as WarnFill.kt draws it. */
    // detekt LongParameterList: a palette, the fill's size, the pixel and the direction — each needed for the geometry.
    @Suppress("LongParameterList")
    private fun warnFadeArgb(
        palette: MsgrPalette,
        width: Int,
        height: Int,
        x: Int,
        y: Int,
        rtl: Boolean,
    ): Int {
        val direction = if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
        val (start, end) = accentFillOffsets(Size(width.toFloat(), height.toFloat()), direction)
        val line = end - start
        val rel = Offset(x + HALF_PX, y + HALF_PX) - start
        val t = ((rel.x * line.x + rel.y * line.y) / (line.x * line.x + line.y * line.y)).coerceIn(0f, 1f)
        val (from, to) = warnFillStops(palette).map { it.toArgb() }
        return listOf(24, 16, 8, 0).fold(0) { argb, shift ->
            val va = from shr shift and BYTE_MASK
            val vb = to shr shift and BYTE_MASK
            argb or ((va + (vb - va) * t).roundToInt() shl shift)
        }
    }

    private fun countPixels(
        image: Bitmap,
        match: (Int) -> Boolean,
    ): Int {
        val pixels = IntArray(image.width * image.height)
        image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
        return pixels.count(match)
    }

    private companion object {
        const val INSET = 16
        const val LEAVE = "Leave"
        const val DECLINE = "Decline"
        const val DELETE_FOLDER = "Delete folder"
        const val EDGE_DIVISOR = 5
        const val HALF_PX = 0.5f
        const val BYTE_MASK = 0xFF
        const val OPAQUE = -0x1000000

        // Two samples' rounding and gradient dither, amplified by the extrapolation (AccentFadeTest's bound).
        const val CORNER_TOLERANCE = 8

        // Solid glyph pixels of a 15sp label and its 20dp trash glyph: far more than this on any density.
        const val MIN_INK = 40
        const val CHIP_W = 200f
        const val CHIP_H = 120f
        const val ROW_W = 1000f

        // MsgrDimens.checkboxBorder; the fill samples sit 2dp past it, inside the 6dp corners' inner arc.
        const val BOX_BORDER_DP = 2f
        const val BOX_FILL_INSET_DP = 4f
    }
}
