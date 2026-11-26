package app.msgr.android.ui.safety

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.username.drawModules
import app.msgr.android.ui.username.encodeQr

/**
 * This device's scannable fingerprint as a QR code (MSGR-2.6-ANDROID): [payload] is the Base64 text of
 * docs/safety-number.md, encoded and drawn exactly like the username QR (ZXing, crisp whole-pixel modules on a light
 * tile) so the other phone's camera reads it. Pure and FLAG_SECURE-free; the route holds the window secure.
 */
@Composable
fun SafetyNumberQrCard(
    payload: String,
    modifier: Modifier = Modifier,
) {
    val matrix = remember(payload) { encodeQr(payload) }
    val description = stringResource(R.string.safety_number_qr)
    Box(
        modifier =
        modifier
            .size(MsgrDimens.qrTileSize)
            .clip(RoundedCornerShape(MsgrDimens.qrTileCorner))
            .background(MsgrColors.qrTile)
            .semantics {
                contentDescription = description
                role = Role.Image
            }.testTag(SafetyNumberTags.QR)
            .padding(MsgrDimens.qrTilePadding),
    ) {
        val module = MsgrColors.qrModule
        Canvas(modifier = Modifier.fillMaxSize()) { drawModules(matrix, module) }
    }
}
