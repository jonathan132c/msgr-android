package app.msgr.android

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.unit.LayoutDirection
import app.msgr.android.ui.theme.MsgrPalette
import app.msgr.android.ui.theme.accentFillOffsets
import app.msgr.android.ui.theme.accentFillStops
import app.msgr.android.ui.theme.neutralFillStops
import app.msgr.android.ui.theme.recvFillStops
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A pixel of a captured button's fill (MSGR-11.30-ANDROID): an eighth in from the left edge, mid-height — clear of the
 * rounded corners and the centred label, so it reads the background the button draws, dimmed or not.
 */
fun SemanticsNodeInteraction.fillPixel(): Int = captureToImage().asAndroidBitmap().fillPixel()

private fun Bitmap.fillPixel(): Int = getPixel(width / FILL_SAMPLE_DIVISOR, height / 2)

/**
 * The accent fade's colour (MSGR-27.11-ANDROID) at pixel ([x], [y]) of a [width] x [height] fill, as AccentFill.kt
 * draws it: the pixel centre projected onto the 135deg line, the two stops mixed per sRGB channel as the platform's
 * linear gradient does.
 */
// detekt LongParameterList: a palette, the fill's size, the pixel and the direction — each needed for the geometry.
@Suppress("LongParameterList")
fun fadeArgb(
    palette: MsgrPalette,
    width: Int,
    height: Int,
    x: Int,
    y: Int,
    rtl: Boolean = false,
    progress: Float = 1f,
): Int = fadeBetween(accentFillStops(palette, progress).map { it.toArgb() }, width, height, x, y, rtl)

/**
 * The neutral fade's colour (MSGR-27.18-ANDROID) at pixel ([x], [y]) of a [width] x [height] fill: the same 135deg
 * geometry as [fadeArgb], between neutral1 and neutral2.
 */
// detekt LongParameterList: a palette, the fill's size, the pixel and the direction — each needed for the geometry.
@Suppress("LongParameterList")
fun neutralFadeArgb(
    palette: MsgrPalette,
    width: Int,
    height: Int,
    x: Int,
    y: Int,
    rtl: Boolean = false,
): Int = fadeBetween(neutralFillStops(palette).map { it.toArgb() }, width, height, x, y, rtl)

/**
 * The received-bubble fade's colour (MSGR-27.14-ANDROID) at pixel ([x], [y]) of a [width] x [height] fill: the same
 * 135deg geometry as [fadeArgb], between recv1 and recv2.
 */
// detekt LongParameterList: a palette, the fill's size, the pixel and the direction — each needed for the geometry.
@Suppress("LongParameterList")
fun recvFadeArgb(
    palette: MsgrPalette,
    width: Int,
    height: Int,
    x: Int,
    y: Int,
    rtl: Boolean = false,
): Int = fadeBetween(recvFillStops(palette).map { it.toArgb() }, width, height, x, y, rtl)

/** The fill pixel of a captured neutral-fade button, and the neutral fade colour expected at that very pixel. */
fun SemanticsNodeInteraction.neutralFadeFillPixel(palette: MsgrPalette): Pair<Int, Int> {
    val bitmap = captureToImage().asAndroidBitmap()
    val x = bitmap.width / FILL_SAMPLE_DIVISOR
    val y = bitmap.height / 2
    return bitmap.getPixel(x, y) to neutralFadeArgb(palette, bitmap.width, bitmap.height, x, y)
}

// detekt LongParameterList: the two stops, the fill's size, the pixel and the direction — one geometry.
@Suppress("LongParameterList")
private fun fadeBetween(
    stops: List<Int>,
    width: Int,
    height: Int,
    x: Int,
    y: Int,
    rtl: Boolean,
): Int {
    val size = Size(width.toFloat(), height.toFloat())
    val (start, end) = accentFillOffsets(size, if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr)
    val line = end - start
    val rel = Offset(x + HALF, y + HALF) - start
    val t = ((rel.x * line.x + rel.y * line.y) / (line.x * line.x + line.y * line.y)).coerceIn(0f, 1f)
    val (from, to) = stops
    return CHANNEL_SHIFTS.fold(0) { argb, shift ->
        val a = from shr shift and BYTE
        val b = to shr shift and BYTE
        argb or ((a + (b - a) * t).roundToInt() shl shift)
    }
}

/** The fill pixel of a captured fade-filled button, and the fade colour expected at that very pixel. */
fun SemanticsNodeInteraction.fadeFillPixel(palette: MsgrPalette): Pair<Int, Int> {
    val bitmap = captureToImage().asAndroidBitmap()
    val x = bitmap.width / FILL_SAMPLE_DIVISOR
    val y = bitmap.height / 2
    return bitmap.getPixel(x, y) to fadeArgb(palette, bitmap.width, bitmap.height, x, y)
}

/** ARGB colours equal within [COLOR_TOLERANCE] per channel, so a renderer's rounding does not fail a comparison. */
fun sameColor(
    a: Int,
    b: Int,
): Boolean = CHANNEL_SHIFTS.all { shift -> abs((a shr shift and BYTE) - (b shr shift and BYTE)) <= COLOR_TOLERANCE }

/** ARGB colours within [tolerance] per channel: a gradient pixel also carries the shader's own rounding. */
fun nearColor(
    a: Int,
    b: Int,
    tolerance: Int = FADE_TOLERANCE,
): Boolean = CHANNEL_SHIFTS.all { shift -> abs((a shr shift and BYTE) - (b shr shift and BYTE)) <= tolerance }

/** The sum of per-channel differences: which of two colours a pixel is closer to. */
fun colorDistance(
    a: Int,
    b: Int,
): Int = CHANNEL_SHIFTS.sumOf { shift -> abs((a shr shift and BYTE) - (b shr shift and BYTE)) }

/** #AARRGGBB, for assertion messages. */
fun hex(color: Int): String = "#%08X".format(color)

private const val FILL_SAMPLE_DIVISOR = 8
private const val COLOR_TOLERANCE = 2
private const val FADE_TOLERANCE = 6
private const val HALF = 0.5f
private const val BYTE = 0xFF
private val CHANNEL_SHIFTS = listOf(24, 16, 8, 0)
