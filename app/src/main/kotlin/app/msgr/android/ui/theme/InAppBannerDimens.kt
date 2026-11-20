package app.msgr.android.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// In-app banner (MSGR-19.1-ANDROID, InAppNotification artboard's phone pane). MsgrDimens.kt sits at the file-size
// cap, so this block lives beside it as extension properties of the same MsgrDimens object (MessageMotionDimens.kt's
// pattern): callers read MsgrDimens.<name>, and this file is the only place the values live.

/**
 * 10dp inside each safe side; 54dp from the frame's top edge (below the artboard's status band), a taller safe top
 * only raising that minimum; 22dp corners, 1dp border, 16dp shadow.
 */
val MsgrDimens.bannerSideMargin: Dp get() = SIDE_MARGIN
val MsgrDimens.bannerTop: Dp get() = TOP
val MsgrDimens.bannerCorner: Dp get() = CORNER
val MsgrDimens.bannerBorder: Dp get() = BORDER
val MsgrDimens.bannerElevation: Dp get() = ELEVATION

/** Inside: 12dp top/start, 14dp bottom, 44dp end (clear of Dismiss); 12dp tile-to-text, 8dp name-to-"now". */
val MsgrDimens.bannerPaddingTop: Dp get() = PADDING_TOP
val MsgrDimens.bannerPaddingStart: Dp get() = PADDING_START
val MsgrDimens.bannerPaddingBottom: Dp get() = PADDING_BOTTOM
val MsgrDimens.bannerPaddingEnd: Dp get() = PADDING_END
val MsgrDimens.bannerGap: Dp get() = GAP
val MsgrDimens.bannerTitleGap: Dp get() = TITLE_GAP
val MsgrDimens.bannerLineGap: Dp get() = LINE_GAP

/** The 40dp initials tile with 13dp corners; every target at least 48dp. */
val MsgrDimens.bannerTile: Dp get() = TILE
val MsgrDimens.bannerTileCorner: Dp get() = TILE_CORNER
val MsgrDimens.bannerMinTarget: Dp get() = MIN_TARGET

/** Dismiss: a 36dp button (12dp corners, 14dp glyph) 6dp from the top end, inside its 48dp touch target. */
val MsgrDimens.bannerDismissSize: Dp get() = DISMISS_SIZE
val MsgrDimens.bannerDismissCorner: Dp get() = DISMISS_CORNER
val MsgrDimens.bannerDismissGlyph: Dp get() = DISMISS_GLYPH

/** The 36 x 4dp grab handle 5dp above the bottom, and the 2dp accent timer line along it. */
val MsgrDimens.bannerHandleWidth: Dp get() = HANDLE_WIDTH
val MsgrDimens.bannerHandleHeight: Dp get() = HANDLE_HEIGHT
val MsgrDimens.bannerHandleBottom: Dp get() = HANDLE_BOTTOM
val MsgrDimens.bannerTimerHeight: Dp get() = TIMER_HEIGHT

/**
 * Slides in from above (from -120 % of its height, fading in) over 320ms on the artboard's
 * cubic-bezier(.2,.9,.3,1.2); the body clamps to two lines.
 */
val MsgrDimens.bannerSlideMs: Int get() = SLIDE_MS
val MsgrDimens.bannerSlideFrom: Float get() = SLIDE_FROM
val MsgrDimens.bannerSlideEasing: Easing get() = SLIDE_EASING
val MsgrDimens.bannerBodyLines: Int get() = BODY_LINES

/** A swipe up this far dismisses it. */
val MsgrDimens.bannerSwipeDismiss: Dp get() = SWIPE_DISMISS

private val SIDE_MARGIN = 10.dp
private val TOP = 54.dp
private val CORNER = 22.dp
private val BORDER = 1.dp
private val ELEVATION = 16.dp
private val PADDING_TOP = 12.dp
private val PADDING_START = 12.dp
private val PADDING_BOTTOM = 14.dp
private val PADDING_END = 44.dp
private val GAP = 12.dp
private val TITLE_GAP = 8.dp
private val LINE_GAP = 2.dp
private val TILE = 40.dp
private val TILE_CORNER = 13.dp
private val MIN_TARGET = 48.dp
private val DISMISS_SIZE = 36.dp
private val DISMISS_CORNER = 12.dp
private val DISMISS_GLYPH = 14.dp
private val HANDLE_WIDTH = 36.dp
private val HANDLE_HEIGHT = 4.dp
private val HANDLE_BOTTOM = 5.dp
private val TIMER_HEIGHT = 2.dp
private const val SLIDE_MS = 320
private const val SLIDE_FROM = -1.2f
private val SLIDE_EASING = CubicBezierEasing(0.2f, 0.9f, 0.3f, 1.2f)
private const val BODY_LINES = 2
private val SWIPE_DISMISS = 24.dp
