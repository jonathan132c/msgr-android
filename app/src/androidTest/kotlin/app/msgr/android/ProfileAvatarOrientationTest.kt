// Pixel sizes, EXIF orientation values and the colour tolerance are literal test data, not design values.
@file:Suppress("MagicNumber")

package app.msgr.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.attachments.ImageSanitizer
import app.msgr.android.profile.AvatarImage
import app.msgr.core.profile.ProfileCipher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.abs

/**
 * MSGR-2.16-ANDROID: a profile picture picked from a portrait camera photo is uploaded upright. A camera stores
 * unrotated landscape pixels plus an EXIF Orientation tag, and the avatar re-encode writes pixels only, so before the
 * fix the tag was dropped and the picture lay on its side. The fixture is [CameraSendFixtures.quadrantJpeg] (1024x512
 * stored, quadrants red/green/blue/yellow as TL/TR/BL/BR, GPS and device tags planted); [AvatarImage.prepare] is the
 * production entry point and its output is decoded at full size, so the avatar's own dimensions and corners are read.
 */
@RunWith(AndroidJUnit4::class)
class ProfileAvatarOrientationTest {
    private lateinit var scratch: File

    private val red = CameraSendFixtures.QUADRANTS[0]
    private val green = CameraSendFixtures.QUADRANTS[1]
    private val blue = CameraSendFixtures.QUADRANTS[2]
    private val yellow = CameraSendFixtures.QUADRANTS[3]

    @Before
    fun scratch() {
        scratch = File(targetContext().cacheDir, "msgr-2-16").also { it.deleteRecursively() }
        scratch.mkdirs()
    }

    @After
    fun cleanup() {
        scratch.deleteRecursively()
    }

    @Test
    fun orientation6_isPortraitWithUprightCorners() {
        val avatar = prepared(ExifInterface.ORIENTATION_ROTATE_90)
        assertCorners(6, avatar, 256, 512, blue, red, yellow, green)
    }

    @Test
    fun orientation3_isUpsideDownCorrected() {
        val avatar = prepared(ExifInterface.ORIENTATION_ROTATE_180)
        assertCorners(3, avatar, 512, 256, yellow, blue, green, red)
    }

    @Test
    fun orientation8_isPortraitWithUprightCorners() {
        val avatar = prepared(ExifInterface.ORIENTATION_ROTATE_270)
        assertCorners(8, avatar, 256, 512, green, yellow, red, blue)
    }

    @Test
    fun orientation1_keepsDimensionsAndOrientation() {
        val avatar = prepared(ExifInterface.ORIENTATION_NORMAL)
        assertCorners(1, avatar, 512, 256, red, green, blue, yellow)
    }

    @Test
    fun noExif_keepsDimensionsAndOrientation() {
        val fixture = untaggedQuadrantJpeg()
        // ExifInterface reports a JPEG with no Orientation tag as "0" (undefined), never as 1 (normal) or a turn.
        assertEquals(
            "the fixture must carry no orientation tag",
            ExifInterface.ORIENTATION_UNDEFINED,
            ExifInterface(ByteArrayInputStream(fixture))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED),
        )
        val avatar = AvatarImage.prepare { ByteArrayInputStream(fixture) }
        assertCorners(0, avatar, 512, 256, red, green, blue, yellow)
    }

    @Test
    fun everyOrientation_carriesNoLocationAndFitsTheCap() {
        val fixtures =
            listOf(
                ExifInterface.ORIENTATION_NORMAL,
                ExifInterface.ORIENTATION_ROTATE_180,
                ExifInterface.ORIENTATION_ROTATE_90,
                ExifInterface.ORIENTATION_ROTATE_270,
            ).map { it.toString() to CameraSendFixtures.quadrantJpeg(scratch, 1024, 512, it, tagged = true) } +
                ("no exif" to untaggedQuadrantJpeg())
        for ((label, input) in fixtures) {
            if (label != "no exif") {
                assertNotNull(
                    "orientation $label: the input must carry a location, or the check below is vacuous",
                    ExifInterface(ByteArrayInputStream(input)).latLong,
                )
            }
            val out = AvatarImage.prepare { ByteArrayInputStream(input) }
            ImageSanitizer.requireNoLocation(out)
            val exif = ExifInterface(ByteArrayInputStream(out))
            assertNull("orientation $label: latLong survived", exif.latLong)
            for (tag in ImageSanitizer.LOCATION_TAGS) {
                assertNull("orientation $label: $tag survived", exif.getAttribute(tag))
            }
            assertEquals("orientation $label: an orientation tag would turn it twice", 0, exif.rotationDegrees)
            assertTrue(
                "orientation $label: ${out.size} bytes over the ${ProfileCipher.AVATAR_MAX_PLAINTEXT_BYTES} cap",
                out.size <= ProfileCipher.AVATAR_MAX_PLAINTEXT_BYTES,
            )
            val bounds = decode(out)
            assertTrue(
                "orientation $label: ${bounds.width}x${bounds.height} past ${AvatarImage.MAX_EDGE}",
                maxOf(bounds.width, bounds.height) <= AvatarImage.MAX_EDGE,
            )
        }
    }

    @Test
    fun notAnImage_isStillRefused() {
        val garbage = ByteArray(2048) { (it * 31).toByte() }
        try {
            AvatarImage.prepare { ByteArrayInputStream(garbage) }
            fail("garbage bytes must not become an avatar")
        } catch (e: IOException) {
            assertEquals("not a usable avatar", e.message)
        }
    }

    private fun prepared(orientation: Int): ByteArray = AvatarImage.prepare {
        ByteArrayInputStream(CameraSendFixtures.quadrantJpeg(scratch, 1024, 512, orientation, tagged = true))
    }

    /** The quadrant bitmap compressed straight to JPEG: no ExifInterface ever touches it, so no orientation tag. */
    private fun untaggedQuadrantJpeg(): ByteArray {
        val bitmap = Bitmap.createBitmap(1024, 512, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val paint = Paint()
            val colours = listOf(red, green, blue, yellow)
            listOf(
                RectF(0f, 0f, 512f, 256f),
                RectF(512f, 0f, 1024f, 256f),
                RectF(0f, 256f, 512f, 512f),
                RectF(512f, 256f, 1024f, 512f),
            ).forEachIndexed { i, rect ->
                paint.color = colours[i]
                canvas.drawRect(rect, paint)
            }
            return ByteArrayOutputStream().use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out))
                out.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun decode(avatar: ByteArray): Bitmap {
        val bitmap = BitmapFactory.decodeByteArray(avatar, 0, avatar.size)
        assertNotNull("the avatar must decode", bitmap)
        return bitmap
    }

    private fun assertCorners(
        orientation: Int,
        avatar: ByteArray,
        width: Int,
        height: Int,
        topLeft: Int,
        topRight: Int,
        bottomLeft: Int,
        bottomRight: Int,
    ) {
        val bitmap = decode(avatar)
        try {
            assertEquals(
                "orientation $orientation: ${bitmap.width}x${bitmap.height}, expected ${width}x$height",
                width to height,
                bitmap.width to bitmap.height,
            )
            val w = bitmap.width
            val h = bitmap.height
            assertNear(orientation, "top-left", bitmap.getPixel(w / 4, h / 4), topLeft)
            assertNear(orientation, "top-right", bitmap.getPixel(w * 3 / 4, h / 4), topRight)
            assertNear(orientation, "bottom-left", bitmap.getPixel(w / 4, h * 3 / 4), bottomLeft)
            assertNear(orientation, "bottom-right", bitmap.getPixel(w * 3 / 4, h * 3 / 4), bottomRight)
        } finally {
            bitmap.recycle()
        }
    }

    private fun assertNear(
        orientation: Int,
        corner: String,
        actual: Int,
        expected: Int,
    ) {
        val near =
            abs(Color.red(actual) - Color.red(expected)) <= TOLERANCE &&
                abs(Color.green(actual) - Color.green(expected)) <= TOLERANCE &&
                abs(Color.blue(actual) - Color.blue(expected)) <= TOLERANCE
        assertTrue(
            "orientation $orientation: $corner is ${argb(actual)}, expected ${argb(expected)} (${named(expected)})",
            near,
        )
    }

    private fun named(colour: Int): String = when (colour) {
        red -> "red"
        green -> "green"
        blue -> "blue"
        else -> "yellow"
    }

    private fun argb(colour: Int): String = "argb(${Color.alpha(colour)}, ${Color.red(colour)}, " +
        "${Color.green(colour)}, ${Color.blue(colour)})"

    private companion object {
        /** Per-channel slack for JPEG quality 85 and the sampled decode. */
        const val TOLERANCE = 40
    }
}
