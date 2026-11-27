package app.msgr.android.ui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Large emoji-only messages (MSGR-11.197-ANDROID, a MSGR-5.21 review nit). MsgrDimens.kt is past the 500-line
// warning, so this block lives beside it as extension properties of the same MsgrDimens object (the
// MessageMotionDimens.kt pattern): callers read MsgrDimens.<name>, and this file is the only place the values live.

/** The bubble-less meta line's own pill: its corner radius, so the time/status never sits bare on a chat background. */
val MsgrDimens.emojiMetaCorner: Dp get() = EMOJI_META_CORNER

/** The pill's padding around the meta text. */
val MsgrDimens.emojiMetaHorizontal: Dp get() = EMOJI_META_HORIZONTAL
val MsgrDimens.emojiMetaVertical: Dp get() = EMOJI_META_VERTICAL

private val EMOJI_META_CORNER = 9.dp
private val EMOJI_META_HORIZONTAL = 8.dp
private val EMOJI_META_VERTICAL = 2.dp
