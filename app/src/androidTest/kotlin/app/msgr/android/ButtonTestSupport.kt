package app.msgr.android

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import kotlin.math.abs

/**
 * A pixel of a captured button's fill (MSGR-11.30-ANDROID): an eighth in from the left edge, mid-height — clear of the
 * rounded corners and the centred label, so it reads the background the button draws, dimmed or not.
 */
fun SemanticsNodeInteraction.fillPixel(): Int = captureToImage().asAndroidBitmap().fillPixel()

private fun Bitmap.fillPixel(): Int = getPixel(width / FILL_SAMPLE_DIVISOR, height / 2)

/** ARGB colours equal within [COLOR_TOLERANCE] per channel, so a renderer's rounding does not fail a comparison. */
fun sameColor(
    a: Int,
    b: Int,
): Boolean = CHANNEL_SHIFTS.all { shift -> abs((a shr shift and BYTE) - (b shr shift and BYTE)) <= COLOR_TOLERANCE }

/** #AARRGGBB, for assertion messages. */
fun hex(color: Int): String = "#%08X".format(color)

private const val FILL_SAMPLE_DIVISOR = 8
private const val COLOR_TOLERANCE = 2
private const val BYTE = 0xFF
private val CHANNEL_SHIFTS = listOf(24, 16, 8, 0)
