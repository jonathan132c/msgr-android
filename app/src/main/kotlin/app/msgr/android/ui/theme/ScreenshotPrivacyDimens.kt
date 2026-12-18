package app.msgr.android.ui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// MSGR-33.9-ANDROID: the screenshot-privacy surfaces' values (the lock card, the peer-locked banner, the switch rows,
// the chat-list locked preview). MsgrDimens.kt is at its size cap, so they live here as extension properties, the
// MessageMotionDimens / ContactProfileDimens pattern. The ticket gives no artboard; the card reuses the house tokens.

/** The lock card's maximum width, centred on the screen under the header. */
val MsgrDimens.screenshotLockCardMaxWidth: Dp get() = 360.dp

/** Padding inside the lock card, and the gap between its title, explanation and button. */
val MsgrDimens.screenshotLockCardPadding: Dp get() = 24.dp
val MsgrDimens.screenshotLockCardGap: Dp get() = 12.dp

/** The lock card's corner radius. */
val MsgrDimens.screenshotLockCardCorner: Dp get() = 16.dp

/** The "Turn on Block screenshots" button's minimum height (at least the 44dp touch target). */
val MsgrDimens.screenshotLockButtonMinHeight: Dp get() = MinTouchTarget

/** The banner above the composer while the peer reports locked: horizontal and vertical padding. */
val MsgrDimens.screenshotBannerHorizontalPadding: Dp get() = 16.dp
val MsgrDimens.screenshotBannerVerticalPadding: Dp get() = 8.dp

/** The padding around a screenshot row's caption (under the 1:1 switch). */
val MsgrDimens.screenshotRowCaptionGap: Dp get() = 4.dp
