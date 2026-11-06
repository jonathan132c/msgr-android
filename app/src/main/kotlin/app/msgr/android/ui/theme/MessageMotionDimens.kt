package app.msgr.android.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.EaseIn
import androidx.compose.animation.core.Easing
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Message motion (MSGR-21.1-ANDROID — design/msgr/MessageMotion.dc.html, the "Message send and receive motion"
// artboard). MsgrDimens.kt sits at the 800-line cap, so this block lives beside it as extension properties of the same
// MsgrDimens object: callers read MsgrDimens.<name>, and this file is the only place the values live.
//
// The artboard's CSS, verbatim:
//   .send-in  cubic-bezier(.2,.9,.25,1.12), transform-origin 100% 100%, 380ms
//   @keyframes send-in { 0% { transform: translate(-56px,74px) scale(.9,.82); background: var(--surface);
//                             color: var(--text); border-radius: 15px; opacity: .9 }
//                        55% { background: var(--accent); color: var(--on-accent) }
//                        100% { transform: none; opacity: 1 } }
//   .recv-in  cubic-bezier(.2,.9,.25,1.1), transform-origin 0% 100%, 340ms
//   @keyframes recv-in { 0% { transform: translateY(96px) scale(.94); opacity: 0 } 35% { opacity: 1 }
//                        100% { transform: none; opacity: 1 } }
//   .row-grow cubic-bezier(.2,.8,.2,1), 280ms; @keyframes row-grow { from { max-height: 0 } to { max-height: 240px } }
//   .typing-out { animation: typing-out 140ms ease-in both } @keyframes typing-out { to { opacity: 0;
//                 transform: translateY(-6px) } }
//   bursts: 70ms apart; prefers-reduced-motion: send-in/recv-in become
//                 fade-only { from { opacity: 0 } to { opacity: 1 } }
//
// Divergences on purpose: the artboard's fade-only keyframe inherits the entrance's own duration, but the ticket binds
// reduced motion to a 150ms fade, which governs (a design re-export showing 380/340ms there is not drift). row-grow's
// 240px max-height cap is the prototype's stand-in for "the row's measured height", which the ticket names instead.

/** send-in starts this far from the bubble's resting place: 56dp toward the start, 74dp down (toward the composer). */
val MsgrDimens.messageSendFromX: Dp get() = SEND_FROM_X
val MsgrDimens.messageSendFromY: Dp get() = SEND_FROM_Y

/** send-in's start scale about the bottom-trailing corner, and its start opacity. */
val MsgrDimens.messageSendFromScaleX: Float get() = SEND_FROM_SCALE_X
val MsgrDimens.messageSendFromScaleY: Float get() = SEND_FROM_SCALE_Y
val MsgrDimens.messageSendFromAlpha: Float get() = SEND_FROM_ALPHA

/** The fraction of send-in by which the field's surface fill and text ink have become the accent bubble's. */
val MsgrDimens.messageSendFillAt: Float get() = SEND_FILL_AT

/** The composer field's corner radius the sent bubble starts with (the field's own 15dp token). */
val MsgrDimens.messageSendFromCorner: Dp get() = composerControlCorner

/** send-in: 380ms, a slight overshoot. */
val MsgrDimens.messageSendMs: Int get() = SEND_MS
val MsgrDimens.messageSendEasing: Easing get() = SEND_EASING

/** recv-in starts 96dp below its resting place at scale 0.94 about the bottom-leading corner, transparent. */
val MsgrDimens.messageReceiveFromY: Dp get() = RECEIVE_FROM_Y
val MsgrDimens.messageReceiveFromScale: Float get() = RECEIVE_FROM_SCALE
val MsgrDimens.messageReceiveFromAlpha: Float get() = RECEIVE_FROM_ALPHA

/** The fraction of recv-in by which it is fully opaque. */
val MsgrDimens.messageReceiveOpaqueAt: Float get() = RECEIVE_OPAQUE_AT

/** recv-in: 340ms, a small spring. */
val MsgrDimens.messageReceiveMs: Int get() = RECEIVE_MS
val MsgrDimens.messageReceiveEasing: Easing get() = RECEIVE_EASING

/** row-grow: a new row's height from 0 to its measured height over 280ms. */
val MsgrDimens.messageRowGrowMs: Int get() = ROW_GROW_MS
val MsgrDimens.messageRowGrowEasing: Easing get() = ROW_GROW_EASING

/** typing-out: the typing row fades to 0 and lifts 6dp over 140ms ease-in before a peer's bubble comes in. */
val MsgrDimens.messageTypingOutMs: Int get() = TYPING_OUT_MS
val MsgrDimens.messageTypingOutLift: Dp get() = TYPING_OUT_LIFT
val MsgrDimens.messageTypingOutEasing: Easing get() = EaseIn

/** Several rows arriving together start this far apart, in order. */
val MsgrDimens.messageStaggerMs: Int get() = STAGGER_MS

/** With the animator duration scale at 0 every entrance is this long an opacity fade, and nothing else. */
val MsgrDimens.messageReducedFadeMs: Int get() = REDUCED_FADE_MS

private val SEND_FROM_X = (-56).dp
private val SEND_FROM_Y = 74.dp
private const val SEND_FROM_SCALE_X = 0.9f
private const val SEND_FROM_SCALE_Y = 0.82f
private const val SEND_FROM_ALPHA = 0.9f
private const val SEND_FILL_AT = 0.55f
private const val SEND_MS = 380
private val SEND_EASING = CubicBezierEasing(0.2f, 0.9f, 0.25f, 1.12f)

private val RECEIVE_FROM_Y = 96.dp
private const val RECEIVE_FROM_SCALE = 0.94f
private const val RECEIVE_FROM_ALPHA = 0f
private const val RECEIVE_OPAQUE_AT = 0.35f
private const val RECEIVE_MS = 340
private val RECEIVE_EASING = CubicBezierEasing(0.2f, 0.9f, 0.25f, 1.1f)

private const val ROW_GROW_MS = 280
private val ROW_GROW_EASING = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

private const val TYPING_OUT_MS = 140
private val TYPING_OUT_LIFT = 6.dp
private const val STAGGER_MS = 70
private const val REDUCED_FADE_MS = 150
