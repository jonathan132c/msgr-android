// Fixture colours, rectangles and the sampled row's geometry are literal test numbers.
@file:Suppress("MagicNumber")

package app.msgr.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.FaceFinder
import app.msgr.android.attachments.LocalFaceFinder
import app.msgr.android.attachments.MlKitFaceFinder
import app.msgr.android.ui.camera.CameraReviewRoute
import app.msgr.android.ui.camera.CameraTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.camera.NormRect
import app.msgr.core.log.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * MSGR-31.9-ANDROID AC3 (a) and (b), through the production review route over a flat dark photo and a fake
 * [FaceFinder] that answers two fixed areas. (a) each detected area is drawn with a DASHED outline: along the measured
 * row just outside an area the captured pixels alternate between outline and gap (a solid line would be one run).
 * (b) with Blur faces on and no other tool, a drag adds a `detected = false` area whose measured bounds are the dragged
 * rectangle; a tap on a detected area removes exactly that one; the downward drag asked nothing ("Discard photo?" never
 * shows); the "Remove blur" accessibility action removes an area too. The last cases pin the three outcomes of a
 * detection apart: an explicit stop (switched off before the detector answers), a failure (`face_detect_failed`) and a
 * timeout (`face_detect_timeout`), each its own assertion, the logs holding the event names only.
 */
@RunWith(AndroidJUnit4::class)
class CameraBlurOverlayTest {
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

    private val faces = listOf(NormRect(0.15f, 0.2f, 0.4f, 0.45f), NormRect(0.6f, 0.2f, 0.85f, 0.45f))
    private val density get() = targetContext().resources.displayMetrics.density

    private fun open(finder: FaceFinder) {
        val id = seedPhotoCapture(jpeg = darkJpeg())
        compose.setContent {
            MsgrTheme {
                CompositionLocalProvider(LocalFaceFinder provides finder) {
                    CameraReviewRoute(id, onRetake = {}, onDiscarded = {}, onSent = {})
                }
            }
        }
        compose.awaitNode(hasTestTag(CameraTags.REVIEW_IMAGE))
    }

    private fun tapBlur() {
        compose.onNode(described("Blur faces") and hasTestTag(CameraTags.EDIT_BLUR)).performClick()
    }

    private fun areaNodes() = compose.onAllNodesWithTag(CameraTags.EDIT_BLUR_AREA)

    private fun areaBounds(): List<Rect> = areaNodes().fetchSemanticsNodes().map { it.boundsInRoot }

    private fun awaitAreas(count: Int) = compose.waitUntil(ASYNC_TIMEOUT_MS) { areaBounds().size == count }

    private fun darkJpeg(): ByteArray {
        val bitmap = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawColor(Color.rgb(32, 32, 32))
        return ByteArrayOutputStream().also { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }.toByteArray()
    }

    @Test
    fun detectedAreasHaveDashedOutlines() {
        open { faces }
        tapBlur()
        awaitAreas(2)
        val shot = compose.onRoot().captureToImage().asAndroidBitmap()

        areaBounds().forEachIndexed { i, bounds ->
            // The outline's centre line: the offset clear of the area plus half the 1.5dp line.
            val y = (bounds.top - (4f + 0.75f) * density).roundToInt()
            val row = (bounds.left.roundToInt() until bounds.right.roundToInt()).map { x -> luma(shot.getPixel(x, y)) > 100 }
            val (ink, gaps) = runs(row)
            assertTrue("area #$i: outline runs along its top edge: $ink", ink >= MIN_DASHES)
            assertTrue("area #$i: gaps between the dashes (a solid line has none): $gaps", gaps >= MIN_DASHES - 1)
        }
    }

    @Test
    fun aDragAddsAnAreaAndATapOnADetectedAreaRemovesIt() {
        open { faces }
        tapBlur()
        awaitAreas(2)
        val (first, second) = areaBounds()
        val canvas = compose.onNodeWithTag(CameraTags.EDIT_CANVAS).fetchSemanticsNode().boundsInRoot
        val gap = 8f * density
        val from = Offset(first.right + gap, first.top + gap)
        val to = Offset(second.left - gap, first.bottom - gap)

        compose.onNodeWithTag(CameraTags.EDIT_CANVAS).performTouchInput { swipe(from - canvas.topLeft, to - canvas.topLeft, DRAG_MS) }

        awaitAreas(3)
        val dragged = probe.latest.blurs.last()
        assertFalse("a dragged area is not a detected one: $dragged", dragged.detected)
        assertEquals("one dragged area on top of the two detections", listOf(true, true, false), probe.latest.blurs.map { it.detected })
        val node = areaBounds().last()
        val slack = 2f * density
        assertTrue("dragged area bounds $node vs from $from to $to", abs(node.left - from.x) <= slack && abs(node.top - from.y) <= slack)
        assertTrue("dragged area bounds $node vs from $from to $to", abs(node.right - to.x) <= slack && abs(node.bottom - to.y) <= slack)
        compose.onAllNodesWithText("Discard photo?").assertCountEquals(0)

        areaNodes()[0].performClick()

        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.blurs.map { it.id } == listOf(2L, 3L) }
        awaitAreas(2)
    }

    @Test
    fun theRemoveBlurActionRemovesAnArea() {
        open { faces }
        tapBlur()
        awaitAreas(2)
        val action = areaNodes()[0].fetchSemanticsNode().config[SemanticsActions.OnClick]
        assertEquals("the action's name", "Remove blur", action.label)

        areaNodes()[0].performSemanticsAction(SemanticsActions.OnClick)

        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.blurs.map { it.id } == listOf(2L) }
        awaitAreas(1)
    }

    @Test
    fun anExplicitStopBeforeTheDetectorAnswersLeavesNoAreas() {
        val answer = CompletableDeferred<Unit>()
        val stopped = AtomicBoolean(false)
        open {
            try {
                answer.await()
                faces
            } catch (e: CancellationException) {
                stopped.set(true)
                throw e
            }
        }

        tapBlur()
        tapBlur()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { stopped.get() }
        answer.complete(Unit)

        assertTrue("no blur on the list after the stop: ${probe.latest.blurs}", probe.latest.blurs.isEmpty())
        areaNodes().assertCountEquals(0)
        compose.onAllNodesWithTag(CameraTags.EDIT_BLUR_FAILED).assertCountEquals(0)
        compose.onAllNodesWithTag(CameraTags.EDIT_BLUR_NONE).assertCountEquals(0)
        // The same fake answers once the switch is on again, so the empty list above was the stop, not a dead fake.
        tapBlur()
        awaitAreas(2)
    }

    @Test
    fun aFailingDetectionIsTheFailedEventAndNotACleanZeroAreaPass() {
        val failed = RecordingLogger()
        val clean = RecordingLogger()
        val photo = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)

        val areas = runBlocking { MlKitFaceFinder(failed, DETECT_BOUND_MS) { throw IOException("detector failed") }.find(photo) }
        val none = runBlocking { MlKitFaceFinder(clean, DETECT_BOUND_MS) { emptyList() }.find(photo) }

        assertEquals("a failure answers null, not an empty list", null, areas)
        assertEquals("a clean pass answers an empty list", emptyList<NormRect>(), none)
        assertEquals("a failure says so by its event name only", listOf("face_detect_failed"), failed.events)
        assertEquals("a clean empty answer says nothing", emptyList<String>(), clean.events)
    }

    @Test
    fun aDetectionThatNeverAnswersIsTheTimeoutEventWithinItsBound() {
        val log = RecordingLogger()
        val photo = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)

        val areas = runBlocking { MlKitFaceFinder(log, TIMEOUT_MS) { awaitCancellation() }.find(photo) }

        assertEquals("a timeout answers null", null, areas)
        assertEquals("a timeout says so by its event name only", listOf("face_detect_timeout"), log.events)
    }

    /** Review round 2: the failed line sits below the top row's chips and inside the screen's side margins. */
    @Test
    fun theFailedLineSitsBelowTheTopRowAndInsideTheSideMargins() {
        open { null }
        tapBlur()
        compose.awaitNode(hasTestTag(CameraTags.EDIT_BLUR_FAILED))

        val line = compose.onNodeWithTag(CameraTags.EDIT_BLUR_FAILED).fetchSemanticsNode().boundsInRoot
        val chip = compose.onNode(described("Blur faces") and hasTestTag(CameraTags.EDIT_BLUR)).fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val margin = 12f * density - 1f
        assertTrue("the line's top ${line.top} is below the top row's chip bottom ${chip.bottom}", line.top >= chip.bottom)
        assertTrue("left edge ${line.left} keeps the side margin in $root", line.left - root.left >= margin)
        assertTrue("right edge ${line.right} keeps the side margin in $root", root.right - line.right >= margin)
        compose.onAllNodesWithTag(CameraTags.EDIT_BLUR_NONE).assertCountEquals(0)
    }

    /**
     * MSGR-11.278-ANDROID nit 3: a detection that SUCCEEDED and found no face says so, politely, placed like the failed
     * line; turning the switch off clears it. The text is matched literally, so this compiled and failed before the fix.
     */
    @Test
    fun aDetectionWithNoFacesSaysSo() {
        open { emptyList() }
        tapBlur()
        compose.awaitNode(hasText("No faces found. Drag over a face to blur it."))

        val none = compose.onNodeWithTag(CameraTags.EDIT_BLUR_NONE)
        assertEquals("polite live region", LiveRegionMode.Polite, none.fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
        compose.onAllNodesWithTag(CameraTags.EDIT_BLUR_FAILED).assertCountEquals(0)
        val line = none.fetchSemanticsNode().boundsInRoot
        val chip = compose.onNode(described("Blur faces") and hasTestTag(CameraTags.EDIT_BLUR)).fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val margin = 12f * density - 1f
        assertTrue("the line's top ${line.top} is below the chip's bottom ${chip.bottom}", line.top >= chip.bottom)
        assertTrue("left edge ${line.left} keeps the side margin in $root", line.left - root.left >= margin)
        assertTrue("right edge ${line.right} keeps the side margin in $root", root.right - line.right >= margin)

        tapBlur()
        compose.awaitNoNode(hasTestTag(CameraTags.EDIT_BLUR_NONE))
    }

    /** A TIMEOUT answers null: it is the failed line, never "No faces found". */
    @Test
    fun aTimedOutDetectionIsTheFailedLineNotNoFaces() {
        open(MlKitFaceFinder(RecordingLogger(), TIMEOUT_MS) { awaitCancellation() })
        tapBlur()
        compose.awaitNode(hasTestTag(CameraTags.EDIT_BLUR_FAILED))

        compose.onAllNodesWithTag(CameraTags.EDIT_BLUR_NONE).assertCountEquals(0)
    }

    private fun luma(pixel: Int): Int = (Color.red(pixel) + Color.green(pixel) + Color.blue(pixel)) / 3

    /** The number of ink runs and of gap runs BETWEEN ink runs in [row]. */
    private fun runs(row: List<Boolean>): Pair<Int, Int> {
        var ink = 0
        var gaps = 0
        row.forEachIndexed { i, on ->
            val before = row.getOrNull(i - 1)
            if (on && before != true) {
                ink++
                if (ink > 1) gaps++
            }
        }
        return ink to gaps
    }

    private class RecordingLogger : Logger {
        val events = CopyOnWriteArrayList<String>()

        override fun info(tag: String, event: String) {
            events += event
        }

        override fun warn(tag: String, event: String) {
            events += event
        }

        override fun error(tag: String, event: String, throwable: Throwable) {
            events += event
        }
    }

    private companion object {
        const val MIN_DASHES = 4
        const val DRAG_MS = 300L
        const val DETECT_BOUND_MS = 5_000L
        const val TIMEOUT_MS = 200L
    }
}
