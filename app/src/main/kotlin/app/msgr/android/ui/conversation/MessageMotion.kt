package app.msgr.android.ui.conversation

import androidx.compose.animation.core.Easing
import androidx.compose.ui.util.lerp
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.messageReceiveEasing
import app.msgr.android.ui.theme.messageReceiveFromAlpha
import app.msgr.android.ui.theme.messageReceiveFromScale
import app.msgr.android.ui.theme.messageReceiveFromY
import app.msgr.android.ui.theme.messageReceiveMs
import app.msgr.android.ui.theme.messageReceiveOpaqueAt
import app.msgr.android.ui.theme.messageReducedFadeMs
import app.msgr.android.ui.theme.messageRowGrowEasing
import app.msgr.android.ui.theme.messageRowGrowMs
import app.msgr.android.ui.theme.messageSendEasing
import app.msgr.android.ui.theme.messageSendFillAt
import app.msgr.android.ui.theme.messageSendFromAlpha
import app.msgr.android.ui.theme.messageSendFromScaleX
import app.msgr.android.ui.theme.messageSendFromScaleY
import app.msgr.android.ui.theme.messageSendFromX
import app.msgr.android.ui.theme.messageSendFromY
import app.msgr.android.ui.theme.messageSendMs
import app.msgr.android.ui.theme.messageStaggerMs
import app.msgr.android.ui.theme.messageTypingOutEasing
import app.msgr.android.ui.theme.messageTypingOutLift
import app.msgr.android.ui.theme.messageTypingOutMs

/**
 * A new message's entrance (MSGR-21.1-ANDROID) as pure functions of elapsed time, read from the MessageMotion
 * artboard's CSS keyframes (values in [MsgrDimens]). Pure JVM so the timing tests run without an emulator; the
 * composables only sample it.
 *
 * Each property follows its own keyframes, as CSS animates them: a property named only at 0 % and 100 % eases over
 * the whole duration; send-in's fill and ink are named at 0 % and 55 %, so they ease over that first stretch (the
 * curve applied to the stretch's own progress) and then hold; recv-in's opacity the same over its first 35 %.
 */
internal object MessageMotion {
    /** How long a send entrance runs. */
    val sendMs: Long get() = MsgrDimens.messageSendMs.toLong()

    /** How long a receive entrance runs. */
    val receiveMs: Long get() = MsgrDimens.messageReceiveMs.toLong()

    /** How long a new row takes to open to its measured height. */
    val rowGrowMs: Long get() = MsgrDimens.messageRowGrowMs.toLong()

    /** How long the typing row takes to fade out before a peer's bubble comes in. */
    val typingOutMs: Long get() = MsgrDimens.messageTypingOutMs.toLong()

    /** How long the reduced-motion fade runs. */
    val reducedFadeMs: Long get() = MsgrDimens.messageReducedFadeMs.toLong()

    /** The sent bubble at [timeMs] since its entrance started (negative = not started yet, held at the start). */
    fun send(timeMs: Long): MotionFrame {
        val progress = eased(MsgrDimens.messageSendEasing, timeMs, sendMs)
        return MotionFrame(
            offsetXDp = MsgrDimens.messageSendFromX.value * (1f - progress),
            offsetYDp = MsgrDimens.messageSendFromY.value * (1f - progress),
            scaleX = lerp(MsgrDimens.messageSendFromScaleX, 1f, progress),
            scaleY = lerp(MsgrDimens.messageSendFromScaleY, 1f, progress),
            alpha = lerp(MsgrDimens.messageSendFromAlpha, 1f, progress).coerceIn(0f, 1f),
            fill = stretch(MsgrDimens.messageSendEasing, timeMs, sendMs, MsgrDimens.messageSendFillAt),
            shape = progress.coerceIn(0f, 1f),
            height = rowHeight(timeMs),
        )
    }

    /** The received bubble at [timeMs] since its entrance started. Its fill is its own throughout. */
    fun receive(timeMs: Long): MotionFrame {
        val progress = eased(MsgrDimens.messageReceiveEasing, timeMs, receiveMs)
        val opacity = stretch(MsgrDimens.messageReceiveEasing, timeMs, receiveMs, MsgrDimens.messageReceiveOpaqueAt)
        return MotionFrame(
            offsetXDp = 0f,
            offsetYDp = MsgrDimens.messageReceiveFromY.value * (1f - progress),
            scaleX = lerp(MsgrDimens.messageReceiveFromScale, 1f, progress),
            scaleY = lerp(MsgrDimens.messageReceiveFromScale, 1f, progress),
            alpha = lerp(MsgrDimens.messageReceiveFromAlpha, 1f, opacity),
            fill = 1f,
            shape = 1f,
            height = rowHeight(timeMs),
        )
    }

    /** Either entrance with the animator duration scale at 0: a linear opacity fade, everything else at rest. */
    fun reduced(timeMs: Long): MotionFrame = MotionFrame.REST.copy(alpha = fraction(timeMs, reducedFadeMs))

    /** A new row's height as a fraction of its measured height. */
    fun rowHeight(timeMs: Long): Float = eased(MsgrDimens.messageRowGrowEasing, timeMs, rowGrowMs).coerceIn(0f, 1f)

    /** The typing row's opacity while it fades out before a peer's bubble. */
    fun typingOutAlpha(timeMs: Long): Float = 1f - eased(MsgrDimens.messageTypingOutEasing, timeMs, typingOutMs)

    /** The typing row's vertical offset in dp (negative = up) while it fades out. */
    fun typingOutOffsetDp(timeMs: Long): Float {
        val progress = eased(MsgrDimens.messageTypingOutEasing, timeMs, typingOutMs)
        return -MsgrDimens.messageTypingOutLift.value * progress
    }

    /** When the [index]-th (0 first) of several rows arriving together starts, after the first. */
    fun staggerDelay(index: Int): Long = index.toLong() * MsgrDimens.messageStaggerMs

    /** [easing] at the progress [timeMs] makes through [durationMs]. */
    private fun eased(
        easing: Easing,
        timeMs: Long,
        durationMs: Long,
    ): Float = easing.transform(fraction(timeMs, durationMs))

    /** A property eased over only the first [end] of the duration (its own keyframe stretch), then held, 0..1. */
    private fun stretch(
        easing: Easing,
        timeMs: Long,
        durationMs: Long,
        end: Float,
    ): Float {
        val local = (fraction(timeMs, durationMs) / end).coerceAtMost(1f)
        return easing.transform(local).coerceIn(0f, 1f)
    }

    private fun fraction(
        timeMs: Long,
        durationMs: Long,
    ): Float = timeMs.coerceIn(0L, durationMs).toFloat() / durationMs
}

/**
 * One sampled frame of an entrance: offset in dp from the resting place, scale about the entrance's corner, opacity,
 * how far the sent bubble's field look has become the accent bubble's ([fill]) and its corners the bubble's
 * ([shape]), and the row's height as a fraction of its measured height.
 */
internal data class MotionFrame(
    val offsetXDp: Float,
    val offsetYDp: Float,
    val scaleX: Float,
    val scaleY: Float,
    val alpha: Float,
    val fill: Float,
    val shape: Float,
    val height: Float,
) {
    companion object {
        /** A row in its resting place. */
        val REST = MotionFrame(0f, 0f, 1f, 1f, 1f, 1f, 1f, 1f)
    }
}
