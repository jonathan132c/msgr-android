package app.msgr.android.ui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// The screenshot warning dot (MSGR-33.6-ANDROID): a filled warn circle, 25 % of the avatar's diameter and never below
// 8dp, behind a 2dp ring in the background colour, anchored at the avatar's top-left corner. Split out of MsgrDimens.kt
// for the file-size cap (VerifiedBadgeDimens.kt's pattern): extension properties of the same MsgrDimens object, so this
// file is the only place the dot's values live.

/** The dot's diameter as a fraction of the avatar's (25 %). */
val MsgrDimens.screenshotDotFraction: Float get() = FRACTION

/** The smallest dot, so a small tile (the 24dp stories row, a picker chip) still carries a visible one. */
val MsgrDimens.screenshotDotMin: Dp get() = MIN

/** The ring painted in the background colour around the dot, so it reads against any tile or photo. */
val MsgrDimens.screenshotDotRing: Dp get() = RING

private const val FRACTION = 0.25f
private val MIN = 8.dp
private val RING = 2.dp
