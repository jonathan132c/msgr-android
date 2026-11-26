package app.msgr.android.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor

/**
 * The fill/stroke of every hand-built ImageVector path (the *Icons objects). It is a mask, not a colour: `Icon(tint =
 * …)` replaces it with the active theme's colour, so nothing is ever drawn in it (MSGR-25.3-ANDROID keeps the literal
 * here, beside the palettes, so no screen holds a colour literal of its own).
 */
val IconMask: Brush = SolidColor(Color.Black)
