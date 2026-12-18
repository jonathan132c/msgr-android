// The fixture's rectangles and the pixel thresholds are literal test geometry.
@file:Suppress("MagicNumber")

package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.CaptureEditFlattener
import app.msgr.android.attachments.EditTextFace
import app.msgr.android.ui.camera.CameraEditState
import app.msgr.android.ui.camera.CameraTags
import app.msgr.core.camera.NormRect
import app.msgr.core.camera.PhotoEdits
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-31.9-ANDROID AC1 and AC3(c), over the edit pipeline with a REAL photo of two people (assets/two-faces.jpg). The
 * production route runs the real on-device detector: tapping Blur faces must leave exactly two detected areas, each one
 * of the two annotated faces (overlap, so they are the faces and not arbitrary boxes). The flattened bitmap — read BEFORE
 * the JPEG, so block artefacts cannot bleed over an area's edge — differs from the unedited flatten inside each area
 * (the region is altered: mean difference and the share of changed pixels) and is EXACTLY equal (every ARGB value) outside
 * them. The second case runs the same flatten over the state's list after a drag and a tap: the removed face is untouched,
 * the kept face and the dragged area are blurred, nothing else changed.
 */
@RunWith(AndroidJUnit4::class)
class CameraBlurFlattenTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private val probe = EditProbeRule()
    private val fixture = CameraSendFixtures.twoFacesJpeg()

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

    private val face get() = EditTextFace.display(targetContext())

    @Test
    fun twoFacesGiveTwoAreasBlurredOnlyInside() {
        compose.reviewPhotoViaRoute(fixture)
        compose.onNode(described("Blur faces") and hasTestTag(CameraTags.EDIT_BLUR)).performClick()

        // Step 1, detection alone: two areas on the edit list, before anything is rendered.
        compose.waitUntil(DETECT_TIMEOUT_MS) { probe.latest.blurs.size == 2 }
        val areas = probe.latest.blurs
        assertTrue("both areas are detected ones: $areas", areas.all { it.detected })
        CameraSendFixtures.twoFacesTruth.forEachIndexed { i, truth ->
            val overlapping = areas.count { BlurPixels.iou(it.rect, truth) > MIN_IOU }
            assertEquals("areas overlapping annotated face #$i (IoU > $MIN_IOU)", 1, overlapping)
        }

        // Step 2, the flatten.
        val upright = BlurPixels.upright(fixture)
        val plain = CaptureEditFlattener.renderBitmap(fixture, PhotoEdits.None, BlurPixels.edge, face)
        val blurred = CaptureEditFlattener.renderBitmap(fixture, probe.latest, BlurPixels.edge, face)
        assertEquals("same output size", plain.width to plain.height, blurred.width to blurred.height)
        val inner = areas.map { BlurPixels.area(upright, it.rect, inset = 1) }
        inner.forEachIndexed { i, region ->
            val mean = BlurPixels.meanDifference(plain, blurred, region)
            val changed = BlurPixels.changedFraction(plain, blurred, region)
            assertTrue("area #$i is altered: mean difference $mean per channel", mean > BlurPixels.BLUR_MIN_MEAN)
            assertTrue("area #$i is altered: only ${changed * 100}% of its pixels changed", changed >= BlurPixels.BLUR_MIN_CHANGED)
        }
        val outside = BlurPixels.unequalOutside(plain, blurred, areas.map { BlurPixels.area(upright, it.rect) })
        assertEquals("pixels outside the areas that are not EXACTLY equal", 0, outside)
    }

    @Test
    fun removedAreaIsNotBlurredAndDraggedAreaIs() {
        val state = CameraEditState()
        state.toggleBlur()
        state.detected(state.blurGeneration, CameraSendFixtures.twoFacesTruth)
        state.addBlur(DRAGGED)
        val removed = state.edits.blurs.first()
        state.removeBlur(removed.id)
        val kept = state.edits.blurs
        assertEquals("the kept face, then the dragged area", listOf(true, false), kept.map { it.detected })

        val upright = BlurPixels.upright(fixture)
        val plain = CaptureEditFlattener.renderBitmap(fixture, PhotoEdits.None, BlurPixels.edge, face)
        val blurred = CaptureEditFlattener.renderBitmap(fixture, state.edits, BlurPixels.edge, face)

        val removedRegion = BlurPixels.area(upright, removed.rect)
        assertEquals("the removed face is exactly as it was", 0.0, BlurPixels.changedFraction(plain, blurred, removedRegion), 0.0)
        kept.forEach { area ->
            val region = BlurPixels.area(upright, area.rect, inset = 1)
            val mean = BlurPixels.meanDifference(plain, blurred, region)
            assertTrue("area ${area.id} (detected=${area.detected}) is altered: mean $mean", mean > BlurPixels.BLUR_MIN_MEAN)
        }
        val outside = BlurPixels.unequalOutside(plain, blurred, kept.map { BlurPixels.area(upright, it.rect) })
        assertEquals("pixels outside the remaining areas that are not EXACTLY equal", 0, outside)
    }

    private companion object {
        /** The first ML Kit run loads its model; every wait on the detector is bounded by this. */
        const val DETECT_TIMEOUT_MS = 60_000L
        const val MIN_IOU = 0.3f

        /** The woman's lace top in two-faces.jpg: textured, and clear of both faces' boxes. */
        val DRAGGED = NormRect(0.22f, 0.52f, 0.48f, 0.78f)
    }
}
