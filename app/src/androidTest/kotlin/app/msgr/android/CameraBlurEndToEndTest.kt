// Gesture geometry, the fixture's numbers and the thresholds are literal test values.
@file:Suppress("MagicNumber")

package app.msgr.android

import android.graphics.Rect
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.CaptureEditFlattener
import app.msgr.android.attachments.EditTextFace
import app.msgr.android.attachments.ImageSanitizer
import app.msgr.android.attachments.PhotoEditPainter
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.camera.CameraTags
import app.msgr.core.attachments.CaptureQuality
import app.msgr.core.camera.CropRatio
import app.msgr.core.camera.EditEntry
import app.msgr.core.camera.FlattenPlan
import app.msgr.core.camera.NormPoint
import app.msgr.core.camera.PhotoEdits
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * MSGR-31.9-ANDROID AC6, through the production camera-to-send flow (MainActivity over the fake camera, whose photo is
 * the two-faces fixture stored with EXIF orientation 6 and GPS/device tags, and [ShareRelay]): take the photo, crop it
 * Square, draw a stroke, add the text "MM", turn Blur faces on and wait for the REAL detector's two areas, pick Mara in
 * the Send to sheet and send. The edit list the review reports holds all four kinds. What the peer receives is read in
 * three named steps (DOWNLOAD, DIGEST, DECRYPT) and EQUALS the one image the same flatten makes of the fixture and that
 * list (within JPEG's re-encode); then each edit is judged by its own signal — the crop's square shape, and for the
 * stroke, the text and the blur the pixels of its own footprint against the same flatten with that kind of edit left
 * out. Exactly one attachment message, no EXIF or location, an empty capture directory (all checked by the shared read).
 */
@RunWith(AndroidJUnit4::class)
class CameraBlurEndToEndTest {
    private val scratch = File(targetContext().cacheDir, "camera-blur-e2e").also { it.mkdirs() }
    private val tagged = CameraSendFixtures.taggedTwoFacesJpeg(scratch)
    private val camera = FakeCameraRule(FakeCameraSession(photo = tagged))
    private val mara = Peer()
    private val relay = ShareRelay(mara)
    private val probe = EditProbeRule()
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(relay.mailbox)
            .around(FreshSettingsRule())
            .around(FreshAttachmentsRule())
            .around(camera)
            .around(probe)
            .around(compose)

    @After
    fun clean() {
        scratch.deleteRecursively()
        captureDir().deleteRecursively()
        recordTempDir().deleteRecursively()
    }

    private fun face() = EditTextFace.display(targetContext())

    @Test
    fun croppedDrawnCaptionedAndBlurredArrivesAsOneFlattenedImageWithAllFourEdits() {
        val chat = ConversationFixture.conversation().copy(peerAci = mara.aci)
        runBlocking { MsgrDb.get(targetContext()).conversations.upsert(chat) }
        compose.reviewPhoto()

        compose.onNode(described("Crop and rotate") and hasTestTag(CameraTags.EDIT_CROP)).performClick()
        compose.onNode(described("Square") and hasTestTag(CameraTags.cropRatio(CropRatio.Square.name))).performClick()
        compose.onNode(described("Crop and rotate") and hasTestTag(CameraTags.EDIT_CROP)).performClick()
        compose.onNode(described("Draw") and hasTestTag(CameraTags.EDIT_DRAW)).performClick()
        compose.dragAStroke()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.strokes.size == 1 }
        compose.onNode(described("Add text") and hasTestTag(CameraTags.EDIT_TEXT)).performClick()
        compose.awaitNode(hasTestTag(CameraTags.EDIT_TEXT_FIELD))
        compose.onNodeWithTag(CameraTags.EDIT_TEXT_FIELD).performTextInput("MM")
        compose.waitUntil(ASYNC_TIMEOUT_MS) { probe.latest.texts.size == 1 }
        compose.onNodeWithTag(CameraTags.EDIT_TEXT_FIELD).performImeAction()
        compose.awaitNoNode(hasTestTag(CameraTags.EDIT_TEXT_FIELD))
        compose.onNode(described("Blur faces") and hasTestTag(CameraTags.EDIT_BLUR)).performClick()
        compose.waitUntil(DETECT_TIMEOUT_MS) { probe.latest.blurs.size == 2 }

        val edits = probe.latest
        assertTrue("a crop in the list: ${edits.entries}", edits.crop?.ratio == CropRatio.Square)
        assertEquals("one stroke", 1, edits.strokes.size)
        assertEquals("one text item", 1, edits.texts.size)
        assertEquals("two blur areas", 2, edits.blurs.size)

        val row = hasTestTag(CameraTags.sendRow("chat:${chat.id}"))
        compose.awaitNode(row)
        compose.onNodeWithTag(CameraTags.SEND_LIST).performScrollToNode(row)
        compose.onNode(row).performClick()
        compose.onNodeWithTag(CameraTags.SEND_BUTTON).performClick()
        compose.awaitNoNode(hasTestTag(CameraTags.REVIEW_IMAGE))

        val delivered = relay.readDelivered()

        assertTrue("the delivered attachment is not a JPEG", delivered.isJpeg())
        val photo = decodePhoto(delivered)
        val expected = decodePhoto(CaptureEditFlattener.flatten(tagged, edits, CaptureQuality.Standard, face()))
        assertEquals("the delivered size is the flattened size", expected.width to expected.height, photo.width to photo.height)
        val mean = BlurPixels.meanDifference(expected, photo)
        assertTrue("the delivered image differs from the one flattened image by $mean per channel", mean < BlurPixels.MEAN_TOLERANCE)

        val upright = BlurPixels.upright(tagged)
        val plan = FlattenPlan.of(upright.width, upright.height, edits)
        assertTrue("crop: square (${photo.width} x ${photo.height})", abs(photo.width - photo.height) <= 1)
        assertEquals("the crop's own output size", plan.outputW to plan.outputH, photo.width to photo.height)
        val strokeBox = strokeFootprint(edits, plan)
        assertTrue("stroke: its own pixels differ from a flatten without it", differsWithout(photo, edits, strokeBox) { it is EditEntry.Stroke })
        val textBox = textFootprint(edits, plan, upright)
        assertTrue("text: its own pixels differ from a flatten without it", differsWithout(photo, edits, textBox) { it is EditEntry.Text })
        edits.blurs.forEach { blur ->
            val footprint = faceFootprint(blur, plan)
            assertTrue("blur ${blur.id}: its area lies inside the square crop", !footprint.isEmpty)
            assertTrue("blur ${blur.id}: its own pixels differ from a flatten without it", differsWithout(photo, edits, footprint) { it === blur })
        }

        val exif = ExifInterface(ByteArrayInputStream(delivered))
        ImageSanitizer.METADATA_TAGS.forEach { assertNull("$it reached the peer", exif.getAttribute(it)) }
        assertNull("a location reached the peer", exif.latLong)
    }

    /** True when [footprint] of [photo] differs from the same flatten with every entry matching [drop] left out. */
    private fun differsWithout(
        photo: android.graphics.Bitmap,
        edits: PhotoEdits,
        footprint: Rect,
        drop: (EditEntry) -> Boolean,
    ): Boolean {
        val without = PhotoEdits(edits.entries.filterNot(drop))
        check(!without.isEmpty) { "the other edits remain, so the reference is a real flatten" }
        val reference = decodePhoto(CaptureEditFlattener.flatten(tagged, without, CaptureQuality.Standard, face()))
        return BlurPixels.meanDifference(reference, photo, footprint.clampedTo(photo.width, photo.height)) > FOOTPRINT_MIN_MEAN
    }

    /** The 3x3 pixels round every stroke point, in output pixels. */
    private fun strokeFootprint(
        edits: PhotoEdits,
        plan: FlattenPlan,
    ): Rect {
        val points = edits.strokes.flatMap { it.points }.map { plan.toOutput(it) }
        return Rect(
            points.minOf { it.x }.roundToInt() - 2,
            points.minOf { it.y }.roundToInt() - 2,
            points.maxOf { it.x }.roundToInt() + 3,
            points.maxOf { it.y }.roundToInt() + 3,
        )
    }

    /** The text item's measured box in output pixels. */
    private fun textFootprint(
        edits: PhotoEdits,
        plan: FlattenPlan,
        upright: android.graphics.Bitmap,
    ): Rect {
        val box = PhotoEditPainter.textBounds(edits.texts.single(), plan, minOf(upright.width, upright.height).toFloat(), face())
        return Rect(box.left.roundToInt(), box.top.roundToInt(), box.right.roundToInt(), box.bottom.roundToInt())
    }

    /** The blur area's pixels in the CROPPED output, shrunk by a pixel; empty when the crop leaves none of it. */
    private fun faceFootprint(
        blur: EditEntry.Blur,
        plan: FlattenPlan,
    ): Rect {
        val a = plan.toOutput(NormPoint(blur.rect.left, blur.rect.top))
        val b = plan.toOutput(NormPoint(blur.rect.right, blur.rect.bottom))
        return Rect(
            minOf(a.x, b.x).roundToInt() + 1,
            minOf(a.y, b.y).roundToInt() + 1,
            maxOf(a.x, b.x).roundToInt() - 1,
            maxOf(a.y, b.y).roundToInt() - 1,
        ).clampedTo(plan.outputW, plan.outputH)
    }

    private fun Rect.clampedTo(
        width: Int,
        height: Int,
    ): Rect = Rect(left.coerceIn(0, width), top.coerceIn(0, height), right.coerceIn(0, width), bottom.coerceIn(0, height))

    private companion object {
        /** The first ML Kit run loads its model; every wait on the detector is bounded by this. */
        const val DETECT_TIMEOUT_MS = 60_000L

        /** A footprint must differ from the render without its edit by at least this per channel. */
        const val FOOTPRINT_MIN_MEAN = 4.0
    }
}
