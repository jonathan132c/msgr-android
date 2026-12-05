package app.msgr.android.ui.username

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrPalette
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.pressFill
import app.msgr.android.ui.theme.pressRaised
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlin.math.floor
import kotlin.math.min

/**
 * The accent "QR code" card of the Username artboard (MSGR-3.9-ANDROID): the QR code of [link] drawn in onAccent on
 * a light tile, the same link as text beneath it, and the "Share link" / "Copy" buttons. Pure and FLAG_SECURE-free so
 * a test can capture and decode the tile; the screen hosting it ([UsernameRoute]) holds the window secure.
 */
@Composable
fun UsernameQrCard(
    link: String,
    onShare: () -> Unit,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .background(accentFillBrush(), RoundedCornerShape(MsgrDimens.qrCardCorner))
            .padding(MsgrDimens.qrCardPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MsgrDimens.qrCardGap),
    ) {
        val share = qrShareColors(MsgrColors.current)
        QrTile(link)
        Text(
            text = link,
            style = MsgrTypography.mono,
            color = MsgrColors.onAccent,
            modifier = Modifier.testTag(UsernameTags.URL),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MsgrDimens.qrButtonGap),
        ) {
            Button(
                onClick = onShare,
                shape = RoundedCornerShape(MsgrDimens.qrButtonCorner),
                colors =
                ButtonDefaults.buttonColors(
                    containerColor = share.container,
                    contentColor = share.label,
                ),
                modifier =
                Modifier
                    .weight(1f)
                    .height(MsgrDimens.qrButtonHeight)
                    // MSGR-27.2-ANDROID: the container's colour as a press surface, so its 1dp growth shows.
                    .pressFill(SolidColor(share.container), RoundedCornerShape(MsgrDimens.qrButtonCorner))
                    .testTag(UsernameTags.SHARE),
            ) {
                Text(text = stringResource(R.string.username_share), style = MsgrTypography.bodyStrong)
            }
            OutlinedButton(
                onClick = onCopy,
                shape = RoundedCornerShape(MsgrDimens.qrButtonCorner),
                border = BorderStroke(MsgrDimens.qrButtonBorder, MsgrColors.onAccent),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MsgrColors.onAccent),
                modifier =
                Modifier
                    .weight(1f)
                    .height(MsgrDimens.qrButtonHeight)
                    .pressRaised(RoundedCornerShape(MsgrDimens.qrButtonCorner))
                    .testTag(UsernameTags.COPY),
            ) {
                Text(text = stringResource(R.string.username_copy), style = MsgrTypography.bodyStrong)
            }
        }
    }
}

/**
 * The "Share link" button's fill and label per theme, so the contrast matrix checks the pair that is drawn. The label
 * is the fade's top-start stop, which contrasts with the onAccent pill in both themes (MSGR-27.11/27.14-ANDROID).
 */
internal class QrShareColors(
    val container: Color,
    val label: Color,
)

internal fun qrShareColors(palette: MsgrPalette): QrShareColors = QrShareColors(
    container = palette.onAccent,
    label = palette.accent1,
)

/** The 168dp light tile; its padding plus the code's one-module margin is the quiet zone a scanner needs. */
@Composable
private fun QrTile(link: String) {
    val matrix = remember(link) { encodeQr(link) }
    val description = stringResource(R.string.username_qr)
    Box(
        modifier =
        Modifier
            .size(MsgrDimens.qrTileSize)
            .clip(RoundedCornerShape(MsgrDimens.qrTileCorner))
            .background(MsgrColors.qrTile)
            .semantics {
                contentDescription = description
                role = Role.Image
            }.testTag(UsernameTags.QR)
            .padding(MsgrDimens.qrTilePadding),
    ) {
        val module = MsgrColors.qrModule
        Canvas(modifier = Modifier.fillMaxSize()) { drawModules(matrix, module) }
    }
}

/**
 * QR_CODE at error-correction M with a one-module margin, at its natural size (one bit per module). Shared with the
 * safety-number QR card (MSGR-2.6-ANDROID).
 */
internal fun encodeQr(link: String): BitMatrix = QRCodeWriter().encode(
    link,
    BarcodeFormat.QR_CODE,
    0,
    0,
    mapOf(
        EncodeHintType.MARGIN to 1,
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
    ),
)

/**
 * Draws each dark module as a square of a WHOLE number of pixels, centered, so edges stay crisp (no anti-aliased
 * fractional modules) and the code decodes reliably. Runs of dark modules in a row are drawn as one rectangle.
 */
internal fun DrawScope.drawModules(
    matrix: BitMatrix,
    color: Color,
) {
    val modules = matrix.width
    val cell = floor(min(size.width, size.height) / modules)
    if (cell <= 0f) return
    val origin = Offset(floor((size.width - cell * modules) / 2), floor((size.height - cell * modules) / 2))
    for (y in 0 until modules) {
        var x = 0
        while (x < modules) {
            if (!matrix.get(x, y)) {
                x++
                continue
            }
            val start = x
            while (x < modules && matrix.get(x, y)) x++
            drawRect(
                color = color,
                topLeft = Offset(origin.x + start * cell, origin.y + y * cell),
                size = Size((x - start) * cell, cell),
            )
        }
    }
}
