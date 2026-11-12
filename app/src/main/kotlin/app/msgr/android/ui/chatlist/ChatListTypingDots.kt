package app.msgr.android.ui.chatlist

import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import app.msgr.android.R
import app.msgr.android.ui.theme.CHAT_LIST_TYPING_CREST
import app.msgr.android.ui.theme.CHAT_LIST_TYPING_CREST_ALPHA
import app.msgr.android.ui.theme.CHAT_LIST_TYPING_CYCLE_MS
import app.msgr.android.ui.theme.CHAT_LIST_TYPING_REST
import app.msgr.android.ui.theme.CHAT_LIST_TYPING_REST_ALPHA
import app.msgr.android.ui.theme.CHAT_LIST_TYPING_STAGGER_MS
import app.msgr.android.ui.theme.CHAT_LIST_TYPING_STATIC_ALPHA
import app.msgr.android.ui.theme.CHAT_LIST_TYPING_SWAP_MS
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.chatListTyping
import app.msgr.android.ui.theme.chatListTypingDotSize
import app.msgr.android.ui.theme.chatListTypingDotsBottomInset
import app.msgr.android.ui.theme.chatListTypingEasing
import app.msgr.android.ui.theme.chatListTypingGap
import app.msgr.android.ui.theme.chatListTypingRise
import app.msgr.android.ui.theme.chatListTypingSwapEasing
import app.msgr.android.ui.theme.chatListTypingSwapFrom
import app.msgr.core.chatlist.TypingLabel
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * The typing preview of a chat-list row (MSGR-22.1-ANDROID, per the ChatListTyping artboard): the accent typing text
 * followed by three accent dots that rise and brighten in turn. ONE infinite transition per composed row drives the
 * dots — LazyColumn composes only visible rows, so only they animate, and the transition ends with the row's
 * composition. With the system's animations removed ([motionEnabled] false) no transition exists at all and the dots
 * sit still at 90 %. The dots are hidden from TalkBack; the row's own description carries the text.
 */
@Composable
internal fun RowScope.TypingPreview(
    label: TypingLabel,
    motionEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    // Null while motion is off: no infinite transition is created, not one that merely holds still.
    val clock: State<Float>? = if (motionEnabled) rememberChatListTypingClock() else null
    Row(
        modifier = modifier.weight(1f).testTag(ChatListTags.TYPING),
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.chatListTypingGap),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(
            text = typingText(label),
            style = MsgrTypography.chatListTyping,
            color = MsgrColors.chatListTyping,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false).testTag(ChatListTags.TYPING_TEXT),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(MsgrDimens.chatListTypingGap),
            modifier = Modifier.padding(bottom = MsgrDimens.chatListTypingDotsBottomInset),
        ) {
            repeat(ChatListTypingMotion.DOTS) { index -> TypingDot(index, clock) }
        }
    }
}

/** The typing sentence for [label]: "typing", "<First> is typing", "<A> and <B> are typing", "N people are typing". */
@Composable
internal fun typingText(label: TypingLabel): String = when (label) {
    TypingLabel.Direct -> stringResource(R.string.chat_list_typing)
    is TypingLabel.One -> stringResource(R.string.chat_list_typing_one, label.first)
    is TypingLabel.Two -> stringResource(R.string.chat_list_typing_two, label.first, label.second)
    is TypingLabel.Many -> pluralStringResource(R.plurals.chat_list_typing_many, label.count, label.count)
}

/** One dot: lifted and faded from [clock] in the placement and draw phases, so a frame never recomposes the row. */
@Composable
private fun TypingDot(
    index: Int,
    clock: State<Float>?,
) {
    Box(
        modifier =
        Modifier
            .offset {
                val lift = clock?.let { ChatListTypingMotion.lift(it.value.roundToLong(), index) } ?: 0f
                IntOffset(0, -(MsgrDimens.chatListTypingRise.toPx() * lift).roundToInt())
            }.size(MsgrDimens.chatListTypingDotSize)
            .graphicsLayer {
                val lift = clock?.let { ChatListTypingMotion.lift(it.value.roundToLong(), index) }
                alpha = lift?.let(ChatListTypingMotion::alpha) ?: CHAT_LIST_TYPING_STATIC_ALPHA
            }.background(MsgrColors.chatListTyping, CircleShape)
            .clearAndSetSemantics { testTag = ChatListTags.typingDot(index) },
    )
}

/** The row's one infinite transition: elapsed ms over one 1.2 s bounce cycle, linear, restarting. */
@Composable
private fun rememberChatListTypingClock(): State<Float> {
    val transition = rememberInfiniteTransition(label = "chatListTyping")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = CHAT_LIST_TYPING_CYCLE_MS.toFloat(),
        animationSpec =
        infiniteRepeatable(
            animation = tween(durationMillis = CHAT_LIST_TYPING_CYCLE_MS, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "chatListTypingClock",
    )
}

/**
 * The preview line's swap-in (the artboard's .swap-in): when [key] changes after the row first composed — the
 * preview became typing, or typing became the preview again — the new line fades in over 180 ms ease-out from 3 dp
 * below. Never on the row's first composition (scrolling a row into view is not a swap), and never with motion off.
 */
@Composable
internal fun Modifier.swapIn(
    key: Any?,
    motionEnabled: Boolean,
): Modifier {
    val history = remember { SwapHistory() }
    val animate = history.changedTo(key) && motionEnabled
    val progress = remember(key) { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(key) {
        if (progress.value < 1f) {
            progress.animateTo(
                1f,
                tween(durationMillis = CHAT_LIST_TYPING_SWAP_MS, easing = MsgrDimens.chatListTypingSwapEasing),
            )
        }
    }
    return graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * MsgrDimens.chatListTypingSwapFrom.toPx()
    }
}

/** The last key [swapIn] saw: a change counts only once a first key was recorded. */
private class SwapHistory {
    private var recorded = false
    private var last: Any? = null

    fun changedTo(key: Any?): Boolean {
        val changed = recorded && key != last
        recorded = true
        last = key
        return changed
    }
}

/**
 * The dots' motion as pure functions of the row clock's elapsed ms, from the artboard's typing-bounce keyframe (values
 * in ChatListTypingDimens.kt). Each dot's loop is timed so its crest is at its own start — dot 1 at 0 ms, dot 2 at
 * 150 ms, dot 3 at 300 ms — then every 1.2 s. Pure JVM so the timing tests without an emulator.
 */
internal object ChatListTypingMotion {
    /** How many dots follow the text. */
    const val DOTS = 3

    /** Where in the 1.2 s keyframe t = 0 starts: the 30 % crest, in ms. */
    private val crestMs = (CHAT_LIST_TYPING_CREST * CHAT_LIST_TYPING_CYCLE_MS).roundToLong()

    /**
     * How far dot [index] (0 first) is lifted at [timeMs], 0 (rest) to 1 (the full 3 dp): eased up to 30 % of the
     * keyframe, eased down by 60 %, resting until the cycle ends.
     */
    fun lift(
        timeMs: Long,
        index: Int,
    ): Float {
        val cycle = CHAT_LIST_TYPING_CYCLE_MS.toLong()
        val phase = (timeMs - index * CHAT_LIST_TYPING_STAGGER_MS + crestMs).mod(cycle).toFloat() / cycle
        val easing = MsgrDimens.chatListTypingEasing
        val crest = CHAT_LIST_TYPING_CREST
        val rest = CHAT_LIST_TYPING_REST
        return when {
            phase < crest -> easing.transform(phase / crest)
            phase < rest -> 1f - easing.transform((phase - crest) / (rest - crest))
            else -> 0f
        }
    }

    /** A dot's opacity at [lift]: 50 % at rest, 100 % at the crest. */
    fun alpha(lift: Float): Float {
        val span = CHAT_LIST_TYPING_CREST_ALPHA - CHAT_LIST_TYPING_REST_ALPHA
        return CHAT_LIST_TYPING_REST_ALPHA + span * lift
    }
}
