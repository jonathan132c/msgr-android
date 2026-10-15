package app.msgr.android.ui.backups

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import app.msgr.android.ui.theme.MsgrDimens

/** The Backups artboard's glyphs (24-unit viewport, 1.8 stroke), tinted by the Icon's color like PrivacyIcons. */
internal object BackupsIcons {
    private const val UNITS = 24f
    private const val STROKE = 1.8f

    /** The key card's copy button: two overlapping rounded squares, as drawn. */
    val copy: ImageVector =
        stroke(
            "copy",
            "M10 8h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-8a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2z",
            "M16 8V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h2",
        )

    /** The acknowledgement checkbox's tick. */
    val check: ImageVector = stroke("check", "M5 12l5 5 9-10")

    private fun stroke(
        name: String,
        vararg paths: String,
    ): ImageVector {
        val size = MsgrDimens.keyCopyGlyphSize
        val builder = ImageVector.Builder(name, size, size, UNITS, UNITS)
        paths.forEach { path ->
            builder.addPath(
                pathData = addPathNodes(path),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = STROKE,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        return builder.build()
    }
}
