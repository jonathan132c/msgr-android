// ISO-BMFF box fields are literal format constants, not application design values.
@file:Suppress("MagicNumber")

package app.msgr.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import app.msgr.core.camera.NormRect
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer

/**
 * MSGR-31.19-ANDROID: captures that really carry the metadata a send must strip, built on the device (nothing
 * committed) and shared by CameraSendMetadataTest (the strip alone) and CameraSendFlowTest (strip → upload → the
 * relay's payload decrypted).
 */
internal object CameraSendFixtures {
    /** The EXIF tags [taggedJpeg] carries, each of which must be gone after the strip. */
    val JPEG_TAGS =
        listOf(
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_OFFSET_TIME,
            ExifInterface.TAG_MAKER_NOTE,
            ExifInterface.TAG_BODY_SERIAL_NUMBER,
        )

    /** The year [taggedMp4] plants as its creation time. */
    const val PLANTED_YEAR = "2001"

    /** The MP4 boxes that carry metadata; none may survive a strip. */
    val METADATA_BOXES = listOf("udta", "meta", "©xyz", "loci", "XMP_")

    private const val HEADER = 8
    private const val FIXTURE_QUALITY = 90
    private const val FILL_RED = 200
    private const val FILL_GREEN = 120
    private const val FILL_BLUE = 60
    private const val LAT = 51.5
    private const val LON = -0.12

    /** 2001-02-03T00:00:00Z in seconds since 1904-01-01 (the MP4 epoch), as the 32-bit field's bits. */
    private const val PLANTED_TIME = 3_064_003_200L.toInt()
    private const val LANGUAGE: Short = 0x15C7

    /** assets/gps-tagged.jpg plus the device and timestamp tags a phone writes, written through [scratch]. */
    fun taggedJpeg(scratch: File): ByteArray {
        val file = File(scratch, "tagged.jpg").also { it.writeBytes(testAsset(GPS_TAGGED_ASSET)) }
        return plantTags(file)
    }

    /**
     * A [width] x [height] JPEG built on the device (a flat RGB_565 bitmap, so a 4352x2448 fixture needs about 21 MB
     * rather than 43 MB) carrying the same GPS, device and timestamp tags as [taggedJpeg]: MSGR-31.7-ANDROID's photo
     * larger than the standard 4096 px edge, so HD on and off arrive at different sizes.
     */
    fun taggedLargeJpeg(
        scratch: File,
        width: Int,
        height: Int,
    ): ByteArray {
        val file = File(scratch, "tagged-large.jpg")
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        try {
            Canvas(bitmap).drawColor(Color.rgb(FILL_RED, FILL_GREEN, FILL_BLUE))
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, FIXTURE_QUALITY, it)) }
        } finally {
            bitmap.recycle()
        }
        return plantTags(file)
    }

    /**
     * MSGR-31.22-ANDROID: a [width] x [height] JPEG whose four quadrants are the solid [QUADRANTS] (top-left, top-right,
     * bottom-left, bottom-right, as STORED) and, with [tagged], the same GPS, device and timestamp tags as [taggedJpeg]
     * plus [orientation] (EXIF 6 = shown turned 90 degrees clockwise). Solid quadrants survive JPEG within a small
     * tolerance, so a flattened copy's quadrant centres say how the pixels moved.
     */
    fun quadrantJpeg(
        scratch: File,
        width: Int,
        height: Int,
        orientation: Int = ExifInterface.ORIENTATION_NORMAL,
        tagged: Boolean = true,
    ): ByteArray {
        val file = File(scratch, "quadrants-$width-$height-$orientation.jpg")
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val paint = android.graphics.Paint()
            val halfW = width / 2f
            val halfH = height / 2f
            listOf(
                android.graphics.RectF(0f, 0f, halfW, halfH),
                android.graphics.RectF(halfW, 0f, width.toFloat(), halfH),
                android.graphics.RectF(0f, halfH, halfW, height.toFloat()),
                android.graphics.RectF(halfW, halfH, width.toFloat(), height.toFloat()),
            ).forEachIndexed { i, rect ->
                paint.color = QUADRANTS[i]
                canvas.drawRect(rect, paint)
            }
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, QUADRANT_QUALITY, it)) }
        } finally {
            bitmap.recycle()
        }
        if (tagged) plantTags(file)
        val exif = ExifInterface(file.path)
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
        exif.saveAttributes()
        return file.readBytes()
    }

    /** MSGR-31.9-ANDROID: a real photo of two people (origin, licence and sha256 in docs/third-party.md), EXIF stripped. */
    const val TWO_FACES_ASSET = "two-faces.jpg"

    /**
     * [TWO_FACES_ASSET] with the crouching boy's head in the background ([BACKGROUND_FACE]) painted over, re-encoded:
     * upright, no orientation tag, no metadata. The bundled detector finds his face too (three on the raw asset at its
     * defaults, observed on mediumPhoneApi35), so only the painted copy is "a photo with two faces".
     */
    fun twoFacesJpeg(): ByteArray = twoFacesBytes.copyOf()

    private val twoFacesBytes: ByteArray by lazy {
        val raw = testAsset(TWO_FACES_ASSET)
        val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size)
        val photo = decoded.copy(Bitmap.Config.ARGB_8888, true)
        decoded.recycle()
        try {
            Canvas(photo).apply {
                clipRect(BACKGROUND_FACE)
                drawColor(Color.rgb(128, 112, 88))
            }
            ByteArrayOutputStream().use { out ->
                check(photo.compress(Bitmap.CompressFormat.JPEG, QUADRANT_QUALITY, out))
                out.toByteArray()
            }
        } finally {
            photo.recycle()
        }
    }

    /** The background boy's head in the 1280 x 960 asset, in pixels, clear of both subjects and the lace top. */
    private val BACKGROUND_FACE = Rect(190, 440, 278, 530)

    /**
     * The two faces of [TWO_FACES_ASSET], hand-annotated, normalized in the upright photo (left, top, right, bottom),
     * left face first. The detector's areas are judged against these (overlap), so "two areas" means these faces.
     */
    val twoFacesTruth =
        listOf(
            // The woman (left) and the man (right) of the 1280 x 960 photo: hairline to chin, ear to ear, read off it.
            NormRect(0.29f, 0.29f, 0.41f, 0.47f),
            NormRect(0.57f, 0.22f, 0.69f, 0.41f),
        )

    /**
     * [twoFacesJpeg] stored turned a quarter counter-clockwise and tagged EXIF orientation 6 (so it still shows upright)
     * with the GPS, device and timestamp tags of [taggedJpeg]: what a phone's camera hands over, with faces to find.
     */
    fun taggedTwoFacesJpeg(scratch: File): ByteArray {
        val upright = BitmapFactory.decodeByteArray(twoFacesJpeg(), 0, twoFacesJpeg().size)
        val file = File(scratch, "two-faces-tagged.jpg")
        val turned =
            Bitmap.createBitmap(upright, 0, 0, upright.width, upright.height, Matrix().apply { postRotate(-90f) }, true)
        try {
            file.outputStream().use { check(turned.compress(Bitmap.CompressFormat.JPEG, QUADRANT_QUALITY, it)) }
        } finally {
            upright.recycle()
            turned.recycle()
        }
        plantTags(file)
        val exif = ExifInterface(file.path)
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
        exif.saveAttributes()
        return file.readBytes()
    }

    /** Top-left, top-right, bottom-left, bottom-right as stored: red, green, blue, yellow. */
    val QUADRANTS = intArrayOf(Color.rgb(220, 30, 30), Color.rgb(30, 200, 60), Color.rgb(30, 60, 220), Color.rgb(230, 210, 30))
    private const val QUADRANT_QUALITY = 95

    private fun plantTags(file: File): ByteArray {
        val exif = ExifInterface(file.path)
        mapOf(
            ExifInterface.TAG_MAKE to "Acme",
            ExifInterface.TAG_MODEL to "Phone 9",
            ExifInterface.TAG_SOFTWARE to "acme-camera 1.2",
            ExifInterface.TAG_DATETIME to "2001:02:03 04:05:06",
            ExifInterface.TAG_DATETIME_ORIGINAL to "2001:02:03 04:05:06",
            ExifInterface.TAG_DATETIME_DIGITIZED to "2001:02:03 04:05:06",
            ExifInterface.TAG_OFFSET_TIME to "+01:00",
            ExifInterface.TAG_MAKER_NOTE to "maker-note-4417",
            ExifInterface.TAG_BODY_SERIAL_NUMBER to "SN-4417",
        ).forEach { (tag, value) -> exif.setAttribute(tag, value) }
        exif.setLatLong(LAT, LON)
        exif.saveAttributes()
        return file.readBytes()
    }

    /**
     * [StoryVideoFixture]'s [width] x [height] MP4 with a `udta/©xyz` location in its moov and a creation time in mvhd,
     * tkhd and mdhd.
     */
    fun taggedMp4(
        width: Int = 64,
        height: Int = 64,
    ): ByteArray {
        val bytes = StoryVideoFixture.mp4(width, height)
        var at = 0
        var moovAt = -1
        while (at + HEADER <= bytes.size) {
            val size = ByteBuffer.wrap(bytes, at, 4).int
            if (String(bytes, at + 4, 4, Charsets.ISO_8859_1) == "moov") moovAt = at
            at += size
        }
        check(moovAt >= 0) { "the fixture has no moov" }
        val location = "+51.5000-000.1200/".toByteArray()
        // QuickTime's ©xyz data: a 16-bit string length, a 16-bit language code, then the ISO 6709 text.
        val data = ByteBuffer.allocate(4 + location.size).putShort(location.size.toShort()).putShort(LANGUAGE).put(location)
        val xyz = box(byteArrayOf(0xA9.toByte(), 'x'.code.toByte(), 'y'.code.toByte(), 'z'.code.toByte()), data.array())
        val udta = box("udta".toByteArray(), xyz)
        val moov = bytes.copyOfRange(moovAt, bytes.size) + udta
        ByteBuffer.wrap(moov).putInt(0, moov.size)
        val out = bytes.copyOfRange(0, moovAt) + moov
        listOf("mvhd", "tkhd", "mdhd").forEach { type ->
            val tag = out.indexOfSequence(type.toByteArray())
            check(tag >= 0) { "no $type in the fixture" }
            // payload: version+flags (4), then the creation time (4): 2001-02-03 in seconds since 1904.
            ByteBuffer.wrap(out).putInt(tag + 4 + 4, PLANTED_TIME)
        }
        return out
    }

    /** One MediaMetadataRetriever read of [file]. */
    fun <T> retrieve(
        file: File,
        read: MediaMetadataRetriever.() -> T,
    ): T = MediaMetadataRetriever().let { retriever ->
        try {
            retriever.setDataSource(file.path)
            retriever.read()
        } finally {
            retriever.release()
        }
    }

    private fun box(
        type: ByteArray,
        payload: ByteArray,
    ): ByteArray = ByteBuffer.allocate(HEADER + payload.size).putInt(HEADER + payload.size).put(type).put(payload).array()

    private fun ByteArray.indexOfSequence(needle: ByteArray): Int = (0..size - needle.size).firstOrNull { start ->
        needle.indices.all { this[start + it] == needle[it] }
    } ?: -1
}
