package app.msgr.android.ui.theme

import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.Easing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Typing in the chat list (MSGR-22.1-ANDROID — design/msgr/ChatListTyping.dc.html, the "Typing in the chat list"
// artboard). MsgrDimens.kt sits at the 800-line cap, so this block lives beside it as extension properties of the same
// MsgrDimens / MsgrColors / MsgrTypography objects (MessageMotionDimens.kt's pattern): callers read
// MsgrDimens.<name>, and this file is the only place the values live, ready to be swapped for design-system tokens.
//
// The artboard's CSS, verbatim:
//   .row-typing { color: var(--accent); font-weight: 500; display: inline-flex; align-items: flex-end; gap: 3px }
//   (inherits the list's font-size: 15px)
//   dots wrapper: display: inline-flex; align-items: flex-end; gap: 3px; padding-bottom: 4px; aria-hidden="true"
//   .typing-dot { width: 4px; height: 4px; border-radius: 2px; background: var(--accent);
//                 animation: typing-bounce 1.2s ease-in-out infinite }
//   .typing-dot:nth-child(2) { animation-delay: .15s }  .typing-dot:nth-child(3) { animation-delay: .3s }
//   @keyframes typing-bounce { 0%,60%,100% { transform: translateY(0); opacity: .5 }
//                              30% { transform: translateY(-3px); opacity: 1 } }
//   .swap-in { animation: swap-in 180ms ease-out both }
//   @keyframes swap-in { from { opacity: 0; transform: translateY(3px) } to { opacity: 1; transform: none } }
//   @media (prefers-reduced-motion: reduce) { .typing-dot { animation: none; opacity: .9 }
//                                              .swap-in { animation: none } }
//
// One deliberate time-origin choice (not a value change): the ticket pins dot 1's crest at t = 0, dot 2's at 150 ms and
// dot 3's at 300 ms of the row's clock, so ChatListTypingMotion starts each dot's keyframe at its 30 % crest instead of
// at 0 %; in a running loop the motion is the CSS keyframe exactly, 150 ms apart, every 1.2 s.

/** The typing text's colour: the active palette's accent (#C8F169 in the dark variant), as the artboard's --accent. */
val MsgrColors.chatListTyping: Color
    @Composable @ReadOnlyComposable
    get() = accent

/** The typing text: the list's 15 sp at weight 500, one line. */
val MsgrTypography.chatListTyping: TextStyle get() = body.copy(fontWeight = FontWeight.Medium)

/** Each dot: a 4 dp circle (radius 2 dp). */
val MsgrDimens.chatListTypingDotSize: Dp get() = DOT_SIZE

/** The gap between the text and the dots, and between the dots: 3 dp. */
val MsgrDimens.chatListTypingGap: Dp get() = GAP

/** The dots' wrapper sits 4 dp above the text's bottom edge, so they rest on the text's baseline. */
val MsgrDimens.chatListTypingDotsBottomInset: Dp get() = DOTS_BOTTOM_INSET

/** How far a dot rises at its crest. */
val MsgrDimens.chatListTypingRise: Dp get() = RISE

/** The bounce loop, one dot's cycle, and its easing. */
const val CHAT_LIST_TYPING_CYCLE_MS = 1_200
val MsgrDimens.chatListTypingEasing: Easing get() = EaseInOut

/** Where in its cycle a dot crests (30 %) and comes back to rest (60 %). */
const val CHAT_LIST_TYPING_CREST = 0.3f
const val CHAT_LIST_TYPING_REST = 0.6f

/** How far each later dot runs behind the one before. */
const val CHAT_LIST_TYPING_STAGGER_MS = 150

/** A dot's opacity at rest and at its crest. */
const val CHAT_LIST_TYPING_REST_ALPHA = 0.5f
const val CHAT_LIST_TYPING_CREST_ALPHA = 1f

/** With animations removed (animator duration scale 0): static dots at 90 %. */
const val CHAT_LIST_TYPING_STATIC_ALPHA = 0.9f

/** The preview <-> typing swap: a fade in over 180 ms, ease-out, rising from 3 dp below. */
const val CHAT_LIST_TYPING_SWAP_MS = 180
val MsgrDimens.chatListTypingSwapEasing: Easing get() = EaseOut
val MsgrDimens.chatListTypingSwapFrom: Dp get() = SWAP_FROM

private val DOT_SIZE = 4.dp
private val GAP = 3.dp
private val DOTS_BOTTOM_INSET = 4.dp
private val RISE = 3.dp
private val SWAP_FROM = 3.dp
