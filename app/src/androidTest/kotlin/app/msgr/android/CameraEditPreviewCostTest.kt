// The fixture's colours and the drag's steps are literal test geometry.
@file:Suppress("MagicNumber")

package app.msgr.android

import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.core.camera.PenColour
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * MSGR-11.259-ANDROID nit 1: a held Draw drag repaints the stroke in progress, not every stroke already committed.
 * The route's preview reports each preview layer's draw (the debug-only CameraEditProbe's PreviewPaint: the committed
 * strokes that draw replayed and the live points it painted). After three committed strokes a finger is held down and
 * moved in twelve separate steps, a frame drawn after each: no draw while it is down may replay a committed stroke
 * (the single-canvas preview reported (3, k) every frame), at least one draw painted the live stroke (so the test
 * cannot pass for want of a frame), and lifting repaints the committed layer once with all four strokes. The pixels
 * the user sees mid-drag are pinned as well: the live path is in the pen's colour and the committed strokes stay.
 * Every wait is on the probe's own signal, bounded.
 */
@RunWith(AndroidJUnit4::class)
class CameraEditPreviewCostTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private val probe = EditProbeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshSettingsRule())
            .around(probe)
            .around(compose)

    @After
    fun clean() {
        captureDir().deleteRecursively()
    }

    @Test
    fun aHeldDragRepaintsOnlyTheStrokeInProgressNeverTheCommittedOnes() {
        drawThreeStrokes()
        compose.onNode(described("Red") and hasTestTag(CameraTags.penColour(PenColour.Warn1.name))).performClick()
        compose.waitForIdle()
        probe.paints.clear()

        compose.onNodeWithTag(CameraTags.EDIT_CANVAS).performTouchInput { down(Offset(width * 0.3f, height * 0.3f)) }
        repeat(12) {
            compose.onNodeWithTag(CameraTags.EDIT_CANVAS).performTouchInput { moveBy(Offset(24f, 12f)) }
            compose.waitForIdle()
        }

        val held = probe.paints.toList()
        assertTrue("no draw while the finger is down replays a committed stroke: $held", held.none { it.committedStrokes > 0 })
        assertTrue("a draw painted the stroke in progress (two points or more): $held", held.any { it.livePoints >= 2 })
        assertEquals("the last draw is the live stroke alone: $held", 0, held.last().committedStrokes)

        // What the user sees mid-drag: the live path in the pen's colour over the committed white strokes.
        val shot = compose.onNodeWithTag(CameraTags.EDIT_CANVAS).captureToImage().asAndroidBitmap()
        val live = countNear(shot, CameraSendDimens.pen(PenColour.Warn1).toArgb())
        val white = countNear(shot, CameraSendDimens.penWhite.toArgb())
        assertTrue("the live path shows in Warn1 ($live pixels)", live >= MIN_PIXELS)
        assertTrue("the committed white strokes are still drawn ($white pixels)", white >= MIN_PIXELS)

        probe.paints.clear()
        compose.onNodeWithTag(CameraTags.EDIT_CANVAS).performTouchInput { up() }
        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.strokes.size == 4 }
        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.paints.any { it.committedStrokes == 4 } }
        val after = compose.onNodeWithTag(CameraTags.EDIT_CANVAS).captureToImage().asAndroidBitmap()
        assertTrue("the stroke is kept, now committed", countNear(after, CameraSendDimens.pen(PenColour.Warn1).toArgb()) >= MIN_PIXELS)
    }

    private fun drawThreeStrokes() {
        compose.reviewPhotoViaRoute(fixtureJpeg(PHOTO, width = 64, height = 48))
        compose.onNode(described("Draw") and hasTestTag(CameraTags.EDIT_DRAW)).performClick()
        compose.awaitNode(hasTestTag(CameraTags.EDIT_CANVAS))
        repeat(3) { n ->
            compose.dragAStroke()
            compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.strokes.size == n + 1 }
        }
        compose.waitForIdle()
    }

    /** How many pixels of [bitmap] are within [TOLERANCE] of [colour] on every channel. */
    private fun countNear(
        bitmap: Bitmap,
        colour: Int,
    ): Int {
        var count = 0
        for (y in 0 until bitmap.height) {
            for (x in 0 until bitmap.width) {
                val p = bitmap.getPixel(x, y)
                if (abs(Color.red(p) - Color.red(colour)) <= TOLERANCE &&
                    abs(Color.green(p) - Color.green(colour)) <= TOLERANCE &&
                    abs(Color.blue(p) - Color.blue(colour)) <= TOLERANCE
                ) {
                    count++
                }
            }
        }
        return count
    }

    private companion object {
        /** A dark blue photo: neither the white pen nor Warn1 can be mistaken for it. */
        val PHOTO = Color.rgb(20, 40, 90)
        const val TOLERANCE = 12
        const val MIN_PIXELS = 30
    }
}
