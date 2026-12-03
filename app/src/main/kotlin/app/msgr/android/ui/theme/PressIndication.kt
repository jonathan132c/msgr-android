package app.msgr.android.ui.theme

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.TraversableNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.node.traverseAncestors
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/*
 * The ONE press indication (MSGR-27.2-ANDROID), replacing the default ripple. Two kinds of node draw the same growth
 * (PressGrowth: 1dp per side, corners +1dp, one spring, no animation at an animator duration scale of 0) BEHIND the
 * content and unclipped, so it shows outside the component's bounds while layout never moves:
 *  - a press SURFACE ([pressFill], which [accentFill] is): a filled shape that grows itself — driven by its own pointer
 *    presses (a Material button's internal clickable keeps its interaction source private) or, for a decoration that is
 *    not itself pressed (unread badge, switch, checkbox, radio dot), by the enclosing element's interaction source;
 *  - [MsgrPressIndication], the theme's LocalIndication: every foundation clickable with no press surface of its own
 *    shows the raised colour in its grown shape while held (icon and ghost buttons).
 * Material components never read LocalIndication (they build ripple() themselves), so MsgrTheme also provides
 * LocalRippleConfiguration = null; an unfilled Material button (TextButton, OutlinedButton) takes [pressRaised].
 */

/** The traversal key press surfaces and indication nodes share, so an indication finds the surface it sits on. */
private const val PRESS_TRAVERSE_KEY = "app.msgr.android.press"

/** What a press node drew in one frame, reported to [LocalPressProbe] (tests only). */
data class PressFrame(
    /** True for the raised fill of an unfilled control, false for a press surface's own fill. */
    val raised: Boolean,
    /** The press progress: 0 at rest, 1 held, above 1 while the spring overshoots. */
    val progress: Float,
    /** The node's bounds in the root, px. */
    val boundsInRoot: Rect,
    /** The shape drawn this frame, in the node's own px coordinates (the rest shape at progress 0). */
    val drawn: Rect,
    /** The drawn shape's top-start corner radius, px (0 for a rectangle). */
    val corner: Float,
)

/**
 * Test-only seam (MSGR-27.2-ANDROID, the LocalMessageMotionProbe pattern): told of every frame a press node draws,
 * because pixels drawn outside a node's bounds are not in that node's captureToImage. Null in production.
 */
fun interface PressProbe {
    fun drew(frame: PressFrame)
}

/** Provides the [PressProbe] press nodes report to; null (nothing reported) in production. */
val LocalPressProbe = staticCompositionLocalOf<PressProbe?> { null }

/**
 * The shared press growth's animation and drawing: one spring-driven progress, snapped instead of animated when the
 * system animator duration scale is 0 (Settings > Accessibility > Remove animations), read at each press.
 */
private abstract class PressGrowthNode :
    DelegatingNode(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode,
    TraversableNode {
    override val traverseKey: Any = PRESS_TRAVERSE_KEY
    private val progress = Animatable(0f)
    protected var pressed = false
        private set

    protected fun setPressed(value: Boolean) {
        if (value == pressed || !isAttached) return
        pressed = value
        val target = PressGrowth.target(value)
        val scale = Settings.Global.getFloat(
            currentValueOf(LocalContext).contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        )
        // Each frame invalidates this node's drawing itself, so the growth never waits on a read observed elsewhere.
        coroutineScope.launch {
            if (PressGrowth.animates(scale)) {
                progress.animateTo(target, PressGrowth.animationSpec()) { invalidateDraw() }
            } else {
                progress.snapTo(target)
            }
            invalidateDraw()
        }
    }

    override fun onReset() {
        pressed = false
        if (isAttached) {
            coroutineScope.launch {
                progress.snapTo(0f)
                invalidateDraw()
            }
        }
    }

    /** Draws [brush] in [shape] grown by the progress (only while pressed unless [atRest]), then the content. */
    protected fun ContentDrawScope.drawGrown(
        brush: Brush?,
        shape: Shape,
        atRest: Boolean,
        raised: Boolean,
    ) {
        val p = progress.value
        if (brush != null && (atRest || p > 0f)) {
            val rest = shape.createOutline(size, layoutDirection, this)
            val growth = PressGrowth.GROWTH_DP.dp.toPx()
            val outline = PressGrowth.grow(rest, p, growth, PressGrowth.CORNER_GROWTH_DP.dp.toPx())
            // An unfilled control's raised fill fades in with the press (the design's opacity transition).
            drawOutline(outline, brush, alpha = if (atRest) 1f else p.coerceIn(0f, 1f))
            currentValueOf(LocalPressProbe)?.drew(
                PressFrame(raised, p, requireLayoutCoordinates().boundsInRoot(), outline.bounds, outline.corner()),
            )
        }
        drawContent()
    }

    private fun Outline.corner(): Float = when (this) {
        is Outline.Rounded -> roundRect.topLeftCornerRadius.x
        else -> 0f
    }
}

/**
 * The fill of a pressable shape ([pressFill]): drawn at rest, grown while pressed. With no [interactions] it watches
 * its own presses on the Initial pass without consuming them, so the clickable inside still gets every tap; a move a
 * scroll consumed, a pointer leaving the bounds, an up or a cancel releases it.
 */
private class PressFillNode(
    var brush: Brush?,
    var shape: Shape,
    var enabled: Boolean,
    var atRest: Boolean,
    var interactions: InteractionSource?,
) : PressGrowthNode() {
    private var collecting: Job? = null

    init {
        // The MessageLongPress pattern: seen on the Initial pass, never consumed, so the clickable inside is untouched.
        delegate(SuspendingPointerInputModifierNode { awaitEachGesture { trackPress() } })
    }

    override fun onAttach() = collect()

    fun collect() {
        collecting?.cancel()
        val source = interactions ?: return
        collecting =
            coroutineScope.launch {
                val held = mutableListOf<PressInteraction.Press>()
                source.interactions.collect { interaction ->
                    when (interaction) {
                        is PressInteraction.Press -> held += interaction
                        is PressInteraction.Release -> held -= interaction.press
                        is PressInteraction.Cancel -> held -= interaction.press
                    }
                    setPressed(enabled && held.isNotEmpty())
                }
            }
    }

    /**
     * One gesture with no interaction source: pressed from the first down until every pointer is up, one leaves the
     * bounds, a scroll consumes a move, or the gesture is cancelled (the finally).
     */
    private suspend fun AwaitPointerEventScope.trackPress() {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (interactions != null || !enabled) return
        setPressed(true)
        try {
            do {
                val event = awaitPointerEvent(PointerEventPass.Final)
            } while (!ends(event, size))
        } finally {
            setPressed(false)
        }
    }

    /** A held press ends when every pointer is up, one leaves the bounds, or a scroll consumed a move. */
    private fun ends(
        event: PointerEvent,
        bounds: IntSize,
    ): Boolean {
        val changes = event.changes
        val up = changes.none { it.pressed }
        val outside = changes.any {
            it.position.x !in 0f..bounds.width.toFloat() || it.position.y !in 0f..bounds.height.toFloat()
        }
        val scrolled = event.type == PointerEventType.Move && changes.any { it.isConsumed }
        return up || outside || scrolled
    }

    override fun ContentDrawScope.draw() = drawGrown(brush ?: raisedBrush(), shape, atRest, raised = brush == null)

    fun raisedBrush(): Brush = SolidColor(currentValueOf(LocalMsgrColors).raised)
}

private data class PressFillElement(
    val brush: Brush?,
    val shape: Shape,
    val enabled: Boolean,
    val atRest: Boolean,
    val interactions: InteractionSource?,
) : ModifierNodeElement<PressFillNode>() {
    override fun create() = PressFillNode(brush, shape, enabled, atRest, interactions)

    override fun update(node: PressFillNode) {
        val sourceChanged = node.interactions != interactions
        node.brush = brush
        node.shape = shape
        node.enabled = enabled
        node.atRest = atRest
        node.interactions = interactions
        if (sourceChanged && node.isAttached) node.collect()
        node.invalidateDraw()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "pressFill"
        properties["shape"] = shape
        properties["enabled"] = enabled
    }
}

/**
 * Draws [brush] in [shape] behind the content and grows it 1dp per side (corners +1dp) while pressed — outside the
 * bounds, so nothing around it moves. Pressed means a pointer held on this element, or, when [interactions] is given,
 * a press on the enclosing element that owns it (a row's badge, checkbox, switch or radio dot). A disabled fill
 * ([enabled] false) still draws at rest and never grows. Put it before any clip, which would hide the growth.
 */
fun Modifier.pressFill(
    brush: Brush,
    shape: Shape = RectangleShape,
    interactions: InteractionSource? = null,
    enabled: Boolean = true,
): Modifier = this then PressFillElement(brush, shape, enabled, atRest = true, interactions = interactions)

/**
 * An unfilled Material button's press (TextButton, OutlinedButton — Material builds its own ripple, never the theme's
 * indication): the raised colour in [shape] grown 1dp, shown only while a pointer is held on it. The default is a
 * TextButton's own full pill (ButtonDefaults.textShape); an OutlinedButton with its own shape passes that.
 */
fun Modifier.pressRaised(
    shape: Shape = CircleShape,
    enabled: Boolean = true,
): Modifier = this then PressFillElement(brush = null, shape, enabled, atRest = false, interactions = null)

/**
 * The theme's LocalIndication (MsgrTheme): a clickable that sits on a press surface ([pressFill] / [accentFill]) leaves
 * the press to that surface; any other shows the raised colour while held, grown 1dp, in a circle when it is square
 * (an icon button) or else a [PressGrowth.GHOST_CORNER_DP] rounded rectangle.
 */
object MsgrPressIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressIndicationNode(interactionSource)

    override fun equals(other: Any?): Boolean = other === this

    override fun hashCode(): Int = javaClass.hashCode()
}

private class PressIndicationNode(
    private val source: InteractionSource,
) : PressGrowthNode() {
    /** Whether a press surface owns this press: the first press node above this one, re-read at every press. */
    private var onSurface = false

    private fun findSurface() {
        onSurface = false
        traverseAncestors(PRESS_TRAVERSE_KEY) { node ->
            onSurface = node is PressFillNode && node.atRest
            false
        }
    }

    override fun onAttach() {
        coroutineScope.launch {
            val held = mutableListOf<PressInteraction.Press>()
            source.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> held += interaction
                    is PressInteraction.Release -> held -= interaction.press
                    is PressInteraction.Cancel -> held -= interaction.press
                }
                if (held.isNotEmpty() && !pressed) findSurface()
                setPressed(held.isNotEmpty())
            }
        }
    }

    override fun ContentDrawScope.draw() {
        if (onSurface) {
            drawContent()
            return
        }
        val shape = if (size.width == size.height) CircleShape else RoundedCornerShape(PressGrowth.GHOST_CORNER_DP.dp)
        drawGrown(SolidColor(currentValueOf(LocalMsgrColors).raised), shape, atRest = false, raised = true)
    }
}
