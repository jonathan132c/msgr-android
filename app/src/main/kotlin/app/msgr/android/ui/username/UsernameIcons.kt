package app.msgr.android.ui.username

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import app.msgr.android.ui.theme.MsgrDimens

/** The Username artboard's glyphs (24-unit viewport, 1.8 stroke), tinted by the Icon's color like PrivacyIcons. */
internal object UsernameIcons {
    private const val UNITS = 24f
    private const val STROKE = 1.8f

    /** The warning card's triangle with its exclamation mark. */
    val warning: ImageVector =
        ImageVector
            .Builder("username_warning", MsgrDimens.warnIconSize, MsgrDimens.warnIconSize, UNITS, UNITS)
            .addPath(
                pathData = addPathNodes("M12 4l9 16H3L12 4zM12 10v4M12 17v.5"),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = STROKE,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ).build()
}
