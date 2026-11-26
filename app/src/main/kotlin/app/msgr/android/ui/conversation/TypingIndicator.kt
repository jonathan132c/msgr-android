package app.msgr.android.ui.conversation

import android.content.ContentResolver
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.EaseInOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrPalette
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.conversation.ConversationFormat
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * "<Name> is typing" (MSGR-3.6-ANDROID), restyled per the Conversation artboard (MSGR-3.16-ANDROID): the text
 * shimmers and three dots bounce in sequence, both driven by ONE infinite transition that lives only while this row
 * is composed — so hiding the row (the peer stopped, or the typing window ran out) stops every animation with it.
 * With the system's "Remove animations" ([motionEnabled] false) it is static: muted text and dots at 80 %.
 *
 * TalkBack hears the row once, as a polite live region ("Mara is typing"); the dots are hidden from it.
 */
@Composable
internal fun TypingRow(
    peerTitle: String,
    motionEnabled: Boolean = rememberMotionEnabled(),
) {
    val label = stringResource(R.string.conversation_typing, ConversationFormat.firstName(peerTitle))
    // Null while motion is off: no infinite transition exists at all, not one that merely holds still.
    val clock: State<Float>? = if (motionEnabled) rememberTypingClock() else null
    Box(
        modifier =
        Modifier
            .heightIn(min = MsgrDimens.typingRowHeight)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                liveRegion = LiveRegionMode.Polite
            }.testTag(ConversationTags.TYPING_ROW),
        contentAlignment = Alignment.BottomStart,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(MsgrDimens.typingGap)) {
            Text(
                text = label,
                style = MsgrTypography.caption,
                color = MsgrColors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier =
                Modifier
                    .alignBy(LastBaseline)
                    .weight(1f, fill = false)
                    .then(if (clock == null) Modifier else Modifier.shimmer(clock, MsgrColors.current)),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(MsgrDimens.typingDotGap),
                // The dots sit on the text's baseline, as the artboard's bottom-aligned 4px-inset dots do.
                modifier = Modifier.alignBy { it.measuredHeight }.padding(start = MsgrDimens.typingDotsStartPadding),
            ) {
                repeat(TypingMotion.DOTS) { index -> TypingDot(index, clock) }
            }
        }
    }
}

/** One dot: lifted and faded from [clock] in the draw/placement phases, so a frame never recomposes the row. */
@Composable
private fun TypingDot(
    index: Int,
    clock: State<Float>?,
) {
    Box(
        modifier =
        Modifier
            .offset {
                val lift = clock?.let { TypingMotion.dotLift(it.elapsedMs(), index) } ?: 0f
                IntOffset(0, -(MsgrDimens.typingBounce.toPx() * lift).roundToInt())
            }.size(MsgrDimens.typingDotSize)
            .graphicsLayer {
                alpha = clock?.let { TypingMotion.dotAlpha(TypingMotion.dotLift(it.elapsedMs(), index)) }
                    ?: MsgrDimens.TYPING_STATIC_DOT_ALPHA
            }.background(MsgrColors.muted, CircleShape)
            .clearAndSetSemantics { testTag = ConversationTags.typingDot(index) },
    )
}

/**
 * Paints the text's glyphs with the sweeping muted -> text -> muted gradient at the clock's shimmer offset. The
 * brush is built once per layout size (the band's width depends only on the text's width) and each frame only
 * translates it to the clock's offset, so a frame allocates no new gradient or shader.
 */
private fun Modifier.shimmer(
    clock: State<Float>,
    palette: MsgrPalette,
): Modifier {
    val offscreen = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    return offscreen.drawWithCache {
        // Band-local: x 0 is the span's start. Both end stops are the base color, and the default clamp tiling
        // extends that base over the text outside the band, exactly as a gradient placed at the span would.
        val brush =
            Brush.horizontalGradient(
                0f to palette.typingShimmerBase,
                MsgrDimens.TYPING_SHIMMER_BAND_START to palette.typingShimmerBase,
                MsgrDimens.TYPING_SHIMMER_BAND_MID to palette.typingShimmerHighlight,
                MsgrDimens.TYPING_SHIMMER_BAND_END to palette.typingShimmerBase,
                1f to palette.typingShimmerBase,
                startX = 0f,
                endX = MsgrDimens.TYPING_SHIMMER_SIZE * size.width,
            )
        onDrawWithContent {
            drawContent()
            // Read in the draw phase only, so a frame redraws this layer without recomposing or relaying out.
            val span = TypingMotion.shimmerSpan(TypingMotion.shimmerFraction(clock.elapsedMs()), size.width)
            translate(left = span.startX) {
                drawRect(
                    brush = brush,
                    topLeft = Offset(-span.startX, 0f),
                    size = size,
                    // Only where the text already drew: the gradient replaces the glyphs' muted color.
                    blendMode = BlendMode.SrcIn,
                )
            }
        }
    }
}

/** The one infinite transition: elapsed ms over a loop both the 1.8 s shimmer and the 1.2 s bounce divide. */
@Composable
private fun rememberTypingClock(): State<Float> {
    val transition = rememberInfiniteTransition(label = "typing")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = TypingMotion.LOOP_MS.toFloat(),
        animationSpec =
        infiniteRepeatable(
            animation = tween(durationMillis = TypingMotion.LOOP_MS, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "typingClock",
    )
}

/** The clock in whole ms, rounded so a float just under a cycle boundary does not read as the cycle before. */
private fun State<Float>.elapsedMs(): Long = value.roundToLong()

/**
 * Whether the system lets apps animate: false when Settings > Accessibility "Remove animations" (or developer
 * options) set the animator duration scale to 0. Re-read when that setting changes while the row is shown.
 *
 * Each call registers one ContentObserver for as long as it is composed, so a list reads it ONCE and passes the value
 * down (the chat list does, MSGR-11.150-ANDROID) rather than once per row.
 */
@Composable
internal fun rememberMotionEnabled(): Boolean {
    val resolver = LocalContext.current.contentResolver
    val probe = LocalMotionObserverProbe.current
    var enabled by remember(resolver) { mutableStateOf(motionEnabled(resolver)) }
    DisposableEffect(resolver) {
        val observer =
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    enabled = motionEnabled(resolver)
                }
            }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer,
        )
        probe?.registered()
        onDispose {
            resolver.unregisterContentObserver(observer)
            probe?.unregistered()
        }
    }
    return enabled
}

/**
 * Test-only seam (MSGR-11.150-ANDROID): told of every animator-scale observer [rememberMotionEnabled] registers and
 * unregisters, so a test can count them (ContentResolver.registerContentObserver is final, so a counting resolver
 * cannot). Null in production: nothing is reported.
 */
internal interface MotionObserverProbe {
    fun registered()

    fun unregistered()
}

/** Provides the [MotionObserverProbe] [rememberMotionEnabled] reports to; null (no probe) in production. */
internal val LocalMotionObserverProbe = staticCompositionLocalOf<MotionObserverProbe?> { null }

private fun motionEnabled(resolver: ContentResolver): Boolean {
    val scale = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    return scale != 0f
}

/**
 * The typing row's motion as pure functions of elapsed time, read from the artboard's CSS keyframes (values in
 * [MsgrDimens]). Pure JVM so the shimmer offset and the dot timing test without an emulator.
 */
internal object TypingMotion {
    /** How many dots follow the text. */
    const val DOTS = 3

    /** The transition's loop: a whole number of shimmer (2) and bounce (3) cycles, so neither jumps at the wrap. */
    const val LOOP_MS = 3_600

    /** Where the shimmer is in its 1.8 s cycle, 0 (start) until just below 1. */
    fun shimmerFraction(timeMs: Long): Float {
        val cycle = MsgrDimens.TYPING_SHIMMER_MS
        return timeMs.mod(cycle.toLong()).toFloat() / cycle
    }

    /**
     * The gradient's start and end x for a text [width] at shimmer [fraction]: the CSS background is 250 % of the
     * text wide and its position runs 100 % -> -50 %, which places its start at position x (100 % - 250 %) x width.
     */
    fun shimmerSpan(
        fraction: Float,
        width: Float,
    ): ShimmerSpan {
        val position =
            MsgrDimens.TYPING_SHIMMER_FROM + (MsgrDimens.TYPING_SHIMMER_TO - MsgrDimens.TYPING_SHIMMER_FROM) * fraction
        val start = position * (1f - MsgrDimens.TYPING_SHIMMER_SIZE) * width
        return ShimmerSpan(startX = start, endX = start + MsgrDimens.TYPING_SHIMMER_SIZE * width)
    }

    /**
     * How far dot [index] (0 first) is lifted, 0 (rest) to 1 (the full 4dp): eased up to 30 % of its 1.2 s cycle,
     * eased down by 60 %, resting until the cycle ends. Each later dot runs 150 ms behind the one before; before
     * its first start it is in its resting stretch, exactly as a CSS animation-delay holds it at rest.
     */
    fun dotLift(
        timeMs: Long,
        index: Int,
    ): Float {
        val cycle = MsgrDimens.TYPING_BOUNCE_MS
        val phase = (timeMs - index.toLong() * MsgrDimens.TYPING_DOT_STAGGER_MS).mod(cycle.toLong()).toFloat() / cycle
        val peak = MsgrDimens.TYPING_BOUNCE_PEAK
        val rest = MsgrDimens.TYPING_BOUNCE_REST
        return when {
            phase < peak -> EaseInOut.transform(phase / peak)
            phase < rest -> 1f - EaseInOut.transform((phase - peak) / (rest - peak))
            else -> 0f
        }
    }

    /** A dot's opacity at [lift]: 50 % at rest, 100 % at the peak. */
    fun dotAlpha(lift: Float): Float = MsgrDimens.TYPING_DOT_MIN_ALPHA + (1f - MsgrDimens.TYPING_DOT_MIN_ALPHA) * lift
}

/** The shimmer gradient's horizontal extent, in px from the text's start. */
internal data class ShimmerSpan(
    val startX: Float,
    val endX: Float,
)
