package app.msgr.android

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.username.UsernameQrCard
import app.msgr.android.ui.username.UsernameTags
import app.msgr.core.username.UsernameRules
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-3.9-ANDROID: the QR code drawn by the Username screen's card decodes (zxing QRCodeReader) to exactly
 * <MSGR_PUBLIC_BASE_URL>/u/rowan.42. The card is rendered on its own, outside the always-secure UsernameRoute, because
 * a FLAG_SECURE window cannot be captured.
 */
@RunWith(AndroidJUnit4::class)
class UsernameQrTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theRenderedQrBitmapDecodesToTheUsernameLink() {
        val link = UsernameRules.link(BuildConfig.MSGR_PUBLIC_BASE_URL, "rowan.42")
        compose.setContent { MsgrTheme { UsernameQrCard(link = link, onShare = {}, onCopy = {}) } }

        val bitmap = compose.onNode(hasTestTag(UsernameTags.QR)).captureToImage().asAndroidBitmap()
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val image = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(bitmap.width, bitmap.height, pixels)))
        val decoded = QRCodeReader().decode(image, mapOf(DecodeHintType.TRY_HARDER to true))

        assertEquals("decoded QR text", "${BuildConfig.MSGR_PUBLIC_BASE_URL}/u/rowan.42", decoded.text)
    }
}
