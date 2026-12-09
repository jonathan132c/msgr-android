package app.msgr.android.ui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// The screenshot warning dot (MSGR-33.6-ANDROID), as the ticket specifies it: a filled circle in the theme's warn
// colour, 25 % of the avatar's diameter and at least 8 dp, with a 2 dp ring in the background colour behind it,
// anchored at the avatar's top-left corner. MsgrDimens.kt sits at the 800-line cap, so the values live beside it as
// extension properties of the same MsgrDimens object (MessageMotionDimens.kt's pattern); this file is the only place
// they are written.

/** The fill's share of the avatar's diameter. */
val MsgrDimens.screenshotDotRatio: Float get() = DOT_RATIO

/** The smallest fill, however small the avatar. */
val MsgrDimens.screenshotDotMin: Dp get() = DOT_MIN

/** The ring painted under the fill in the background colour; it overhangs the fill by this much on every side. */
val MsgrDimens.screenshotDotRing: Dp get() = DOT_RING

/** The fill's diameter on an avatar [avatar] across: 25 % of it, never under [screenshotDotMin]. */
fun MsgrDimens.screenshotDotSizeOn(avatar: Dp): Dp = maxOf(DOT_MIN, avatar * DOT_RATIO)

private const val DOT_RATIO = 0.25f
private val DOT_MIN = 8.dp
private val DOT_RING = 2.dp
