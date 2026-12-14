package app.msgr.android.ui.conversation

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.messageRowGrowEasing
import app.msgr.core.messaging.MessageRow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlin.math.roundToInt

/**
 * One running entrance (MSGR-21.1-ANDROID): its [kind] (null = the typing row's fade-out), the delay before it starts
 * and how long it then runs, advanced once per frame by [MessageEntrances.run]. [elapsedMs] is snapshot state read only
 * in the layout and draw phases (and by the sent bubble's fill), so a frame never recomposes the list.
 */
@Stable
internal class EntranceClock(
    val kind: EntranceKind?,
    private val delayMs: Long,
    private val durationMs: Long,
    /** True when the animator duration scale was 0 as it started: a fade only. */
    val reduced: Boolean,
) {
    private var registeredAt = -1L
    private var startedAt = -1L
    private var reachedEnd = false
    private val elapsed = mutableLongStateOf(-delayMs)

    /**
     * Set by the row's layer the first time it draws. The clock starts on the frame after, so a row the list must
     * first scroll to (a send from far up) still plays its whole entrance once it is on screen.
     */
    @Volatile
    var drawn = false

    /** Ms since this entrance's own start; negative while its delay runs, which holds it at its first frame. */
    val elapsedMs: Long get() = elapsed.longValue

    /** True once it has reached its last frame (or never drew within [MAX_UNDRAWN_MS]). */
    var done by mutableStateOf(false)
        private set

    /** The entrance at [elapsedMs]. */
    fun frame(): MotionFrame = when {
        reduced -> MessageMotion.reduced(elapsedMs)
        kind == EntranceKind.Send -> MessageMotion.send(elapsedMs)
        else -> MessageMotion.receive(elapsedMs)
    }

    /** One frame at [frameTimeMs]; the first frame after the row first drew is its start. */
    fun tick(frameTimeMs: Long) {
        if (registeredAt < 0) registeredAt = frameTimeMs
        if (!drawn) {
            // A row that never reaches the screen (scrolled away at once) stops asking for frames, and anything still
            // holding this clock (a row composed ahead of the viewport) draws it at rest, never at its first frame.
            if (frameTimeMs - registeredAt > MAX_UNDRAWN_MS) {
                elapsed.longValue = durationMs
                done = true
            }
            return
        }
        if (startedAt < 0) startedAt = frameTimeMs
        val now = frameTimeMs - startedAt - delayMs
        elapsed.longValue = now
        // Done one frame after the last one is reached, so that last frame (the typing row at opacity 0, a bubble at
        // rest) is drawn before anything that ends with the clock is removed.
        if (now >= durationMs) {
            if (reachedEnd) done = true
            reachedEnd = true
        }
    }

    private companion object {
        /** How long an entrance waits for its row to be drawn before it gives up (the scroll to it took longer). */
        const val MAX_UNDRAWN_MS = 2_000L
    }
}

/**
 * The entrances of one message list, held beside the list rather than in its items, so each one plays once: a row
 * recycled, scrolled out and back, or recomposed finds its running clock (or, once finished, none) instead of
 * starting again. Nothing here runs while nothing is entering, so an idle list asks for no frames.
 */
@Stable
internal class MessageEntrances {
    private val running = LinkedHashMap<String, EntranceClock>()

    /** The typing row's fade-out before a peer's bubble, while one runs. */
    var typingOut: EntranceClock? = null
        private set

    /**
     * True from a typing fade-out until the peer is seen not typing: the row stays gone after its fade even if the
     * screen's "typing" flag is cleared a little later than the message lands.
     */
    private var typingHeld = false

    /**
     * True from the composition that starts a non-reduced entrance until the last one ends: a new row's height is then
     * growing (or about to), which moves the rows before it every frame, so [rowPlacement] holds `animateItem()`'s
     * placement off. Snapshot state, so the list recomposes once when it ends, never per frame.
     */
    var growing by mutableStateOf(false)
        private set

    /** Whether the typing row was shown in the last composition: an arrival from the peer then fades it out first. */
    var typingWasShown = false
        private set

    /**
     * Whether this composition shows the typing row, and its fade-out clock while it fades: the row shows while
     * [peerTyping] (unless held gone after a fade-out) or while its fade-out runs. Read once per composition.
     */
    fun typingRow(peerTyping: Boolean): Pair<Boolean, EntranceClock?> {
        if (!peerTyping) typingHeld = false
        val fading = typingOut?.takeUnless { it.done }
        val shown = (peerTyping && !typingHeld) || fading != null
        typingWasShown = shown
        return shown to fading
    }

    /** Starts [plan]'s entrances, as fades only unless [motionEnabled]. */
    fun start(
        plan: EntrancePlan,
        motionEnabled: Boolean,
    ) {
        plan.entrances.forEach { entrance ->
            val duration =
                when {
                    !motionEnabled -> MessageMotion.reducedFadeMs
                    entrance.kind == EntranceKind.Send -> MessageMotion.sendMs
                    else -> MessageMotion.receiveMs
                }
            running[entrance.id] = EntranceClock(entrance.kind, entrance.delayMs, duration, reduced = !motionEnabled)
        }
        growing = running.values.any { !it.reduced }
        if (plan.typingOut && motionEnabled) {
            typingOut = EntranceClock(null, 0L, MessageMotion.typingOutMs, reduced = false)
            typingHeld = true
        }
    }

    /** The running entrance of row [id], or null when it is not entering. */
    fun of(id: String): EntranceClock? = running[id]

    /** Advances every running entrance once per frame until none is left. */
    suspend fun run() {
        while (running.isNotEmpty() || typingOut != null) {
            withFrameMillis { now ->
                running.values.forEach { it.tick(now) }
                typingOut?.tick(now)
                running.values.removeAll { it.done }
                if (typingOut?.done == true) typingOut = null
                if (growing && running.values.none { !it.reduced }) growing = false
            }
        }
    }
}

/**
 * How `Modifier.animateItem()` places the list's rows when a row before them appears, goes or changes size (the
 * typing row shown or removed, a deleted or expired message, a row's content resizing): over row-grow's 280 ms on its
 * curve, so the older rows glide instead of jumping. Null — placed at once — while a new row's own height grows
 * ([growing]): that growth is what moves the older rows then, every frame, and a placement animation re-targeted on
 * each of those frames would trail it a frame behind. Null too with motion off ([motionEnabled] false), where nothing
 * but opacity moves.
 */
internal fun rowPlacement(
    motionEnabled: Boolean,
    growing: Boolean,
): FiniteAnimationSpec<IntOffset>? {
    if (!motionEnabled || growing) return null
    return tween(durationMillis = MessageMotion.rowGrowMs.toInt(), easing = MsgrDimens.messageRowGrowEasing)
}

/**
 * A new row's height opening from 0 to its measured height, the content placed at the row's top, so the row rises in
 * from the list's bottom edge (which clips it), as the artboard's list does. Nothing moves, scales or fades here: the
 * row's day-and-time label and its gap above are revealed by this growth alone, and only the bubble inside takes
 * [messageEntranceLayer] (MSGR-11.262-ANDROID: the label used to slide, scale and fade with the bubble, which the
 * artboard's separator does not). Skipped with no entrance or with motion off. Sampled in the layout phase.
 */
internal fun Modifier.messageEntranceHeight(clock: EntranceClock?): Modifier {
    if (clock == null || clock.reduced) return this
    return layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val height = (placeable.height * clock.frame().height).roundToInt()
        layout(placeable.width, height) { placeable.place(0, 0) }
    }
}

/**
 * A new row's bubble entrance: its offset, scaled about its bottom-trailing (sent) or bottom-leading (received) corner
 * and faded. With motion off, opacity only. It wraps the bubble alone (full row width, so the pivot is the row's edge)
 * and not the row's label or gap (MSGR-11.262-ANDROID). Every value is sampled in the draw phase.
 */
internal fun Modifier.messageEntranceLayer(
    id: String,
    clock: EntranceClock?,
    probe: MessageMotionProbe?,
    layoutDirection: LayoutDirection,
): Modifier {
    if (clock == null) return this
    val rtl = layoutDirection == LayoutDirection.Rtl
    val trailing = clock.kind == EntranceKind.Send
    // Layer pivots and translations are physical; resolve the logical leading/trailing corners here.
    val origin = TransformOrigin(if (trailing != rtl) 1f else 0f, 1f)
    return graphicsLayer {
        val frame = clock.frame()
        translationX = frame.offsetXDp.dp.toPx() * if (rtl) -1f else 1f
        translationY = frame.offsetYDp.dp.toPx()
        scaleX = frame.scaleX
        scaleY = frame.scaleY
        alpha = frame.alpha
        transformOrigin = origin
        clock.drawn = true
        probe?.onFrame(id, frame)
    }
}

/** The typing row's fade-out before a peer's bubble: opacity to 0 and 6dp up, in the draw phase. */
internal fun Modifier.typingOut(
    clock: EntranceClock?,
    probe: MessageMotionProbe?,
): Modifier {
    if (clock == null) return this
    return graphicsLayer {
        val alphaNow = MessageMotion.typingOutAlpha(clock.elapsedMs)
        val offset = MessageMotion.typingOutOffsetDp(clock.elapsedMs)
        alpha = alphaNow
        translationY = offset.dp.toPx()
        clock.drawn = true
        probe?.onFrame(TYPING_PROBE_ID, MotionFrame.REST.copy(alpha = alphaNow, offsetYDp = offset))
    }
}

/** What a new newest message did to [MessageList]: the "New messages" pill's count and the list's entrances. */
internal class Arrivals(
    val unread: MutableIntState,
    val entrances: MessageEntrances,
)

/** One arrival, as the composition that received it saw it. Identity-compared, so each one runs its effects once. */
private class Landed(
    val id: String,
    val arrived: List<MessageRow>,
    val atBottom: Boolean,
)

/**
 * The newest-arrival effects of [MessageList], returning the "New messages" pill's count (0 = no pill) and the rows'
 * entrances.
 *
 * MSGR-3.10-ANDROID: a message SENT in this conversation scrolls the list to the bottom, even from far up, so the
 * newest bubble is fully visible (item 0 of the reversed list is the bottom-most: the typing row when shown, with the
 * newest message directly above it). Only a newest message that was NOT in the previous emission counts
 * (NewestArrival): an older page arriving, a status/receipt change, the newest row expiring, or the list re-entering
 * composition (back from the timer screen, a rotation — the restored position must survive) does not move the user.
 * The scroll is keyed on the arrived ID, so a later re-emission (a status change on the message just sent) does not
 * cancel the animation in flight.
 *
 * MSGR-21.4-ANDROID: a RECEIVED message scrolls only when the list is already at the bottom; scrolled away, the list
 * stays put (stable keys keep the first visible row anchored) and the count grows. Reaching the bottom by scrolling
 * resets it; so does a scroll to the newest row, and the pill's own tap (the caller sets it to 0). The count is not
 * saved, so re-entering composition never shows a pill.
 *
 * MSGR-21.1-ANDROID: the arrival is found during the composition that receives the rows (not in an effect a frame
 * later), so a row that enters is drawn at its first frame from its very first frame; [NewMessages.entrances] says
 * which rows enter.
 */
@Composable
internal fun rememberArrivals(
    state: ConversationUiState,
    listState: LazyListState,
    motionEnabled: Boolean,
): Arrivals {
    val arrival = remember { NewestArrival() }
    val entrances = remember { MessageEntrances() }
    var arrivedId by remember { mutableStateOf<String?>(null) }
    val unread = remember { mutableIntStateOf(0) }
    // Read in composition, so it is the layout from BEFORE these messages were placed (once laid out, the list
    // re-anchors by key); without read observation, so scrolling does not recompose here.
    val atBottom =
        Snapshot.withoutReadObservation {
            NewMessages.isAtBottom(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
        }
    val landed =
        remember(state.messages) {
            val id = arrival.observe(state.messages.map { it.id }) ?: return@remember null
            val arrived = NewMessages.arrivedRows(state.messages, arrival.previousNewest)
            // With motion off the typing row is simply removed, as today, so a peer's bubble waits for nothing.
            val typing = motionEnabled && entrances.typingWasShown
            val plan = NewMessages.entrances(arrived, state.selfAci, atBottom, typing)
            entrances.start(plan, motionEnabled)
            Landed(id, arrived, atBottom)
        }
    LaunchedEffect(landed) {
        val now = landed ?: return@LaunchedEffect
        when (val outcome = NewMessages.outcome(now.arrived, state.selfAci, now.atBottom, unread.intValue)) {
            ArrivalOutcome.ScrollToNewest -> {
                unread.intValue = 0
                arrivedId = now.id
            }
            is ArrivalOutcome.ShowPill -> unread.intValue = outcome.count
        }
    }
    // Restarted by each arrival; returns at once when nothing is entering.
    LaunchedEffect(landed) { entrances.run() }
    LaunchedEffect(arrivedId) {
        if (arrivedId != null) listState.animateScrollToItem(0)
    }
    // Reaching the bottom by scrolling hides the pill (MSGR-21.4-ANDROID).
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 }
            .distinctUntilChanged()
            .filter { it }
            .collect { unread.intValue = 0 }
    }
    return Arrivals(unread, entrances)
}

/** Receives every sampled entrance frame of row [id] (or [TYPING_PROBE_ID]) as its layer applies it. */
internal fun interface MessageMotionProbe {
    fun onFrame(
        id: String,
        frame: MotionFrame,
    )
}

/** The id the typing row's fade-out reports to a [MessageMotionProbe]. */
internal const val TYPING_PROBE_ID = "typing"

/**
 * Test-only seam: null (the default) in production. ConversationMessageMotionTest records the opacity each entrance's
 * layer is given (bounds alone cannot show opacity), next to the measured positions and sizes it asserts on.
 */
internal val LocalMessageMotionProbe = staticCompositionLocalOf<MessageMotionProbe?> { null }
