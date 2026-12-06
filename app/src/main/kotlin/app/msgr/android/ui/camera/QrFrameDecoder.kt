package app.msgr.android.ui.camera

import androidx.camera.core.ImageProxy
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/**
 * The app's one camera-frame QR decoder (ZXing's QR reader, pure Java), shared by the link-a-device scanner (MSGR-7.2)
 * and the chat-list camera (MSGR-31.13-ANDROID). It reads one frame's luminance (Y) plane and returns the code's text,
 * or null for a frame without a readable code — the usual case, which logs nothing. The frame is only read: nothing is
 * kept or sent. Not thread-safe; each analysis thread owns one.
 */
class QrFrameDecoder {
    private val reader = QRCodeReader()
    private val hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))

    /** The text of the QR code in [frame]'s Y plane, or null. The caller closes [frame]. */
    fun decode(frame: ImageProxy): String? {
        val plane = frame.planes.firstOrNull() ?: return null
        val rowStride = plane.rowStride
        val buffer = plane.buffer.duplicate().apply { rewind() }
        val luminance = ByteArray(rowStride * frame.height)
        buffer.get(luminance, 0, minOf(buffer.remaining(), luminance.size))
        return decode(luminance, rowStride, frame.width, frame.height)
    }

    /** The text of the QR code in [luminance] (one byte per pixel, rows [rowStride] apart), or null. */
    fun decode(
        luminance: ByteArray,
        rowStride: Int,
        width: Int,
        height: Int,
    ): String? {
        val source = PlanarYUVLuminanceSource(luminance, rowStride, height, 0, 0, width, height, false)
        return try {
            reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text
        } catch (_: ReaderException) {
            // NotFoundException (no code in this frame, the usual case), ChecksumException or FormatException.
            null
        } finally {
            reader.reset()
        }
    }
}
