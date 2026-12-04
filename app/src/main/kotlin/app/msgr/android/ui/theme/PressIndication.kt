package app.msgr.android.ui.theme

import android.provider.Settings
import android.view.ViewConfiguration
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * The ONE press indication (MSGR-27.2-ANDROID), replacing the default ripple. Two kinds of node draw the same growth
 * (PressGrowth: 1dp per side, corners +1dp, one spring, no animation at an animator duration scale of 0) BEHIND the
 * content and unclipped, so it shows outside the component's bounds while layout never moves:
 *  - a press SURFACE ([pressFill], which [accentFill] is): a filled shape that grows itself — driven by its own pointer
 *    presses (a Material button's internal clickable keeps its interaction source private) or, for a decoration that is
 *    not itself pressed (unread badge, switch, checkbox, radio dot), by the enclosing element's interaction source;
 *  - [MsgrPressIndication], the theme's LocalIndication: every foundation clickable with no press surface of its own
 *    shows the raised colour in its grown shape while held (icon and ghost buttons), the raised fill while hovered
 *    and a focus ring while focused (the ripple's focus/hover layers).
 * Material components never read LocalIndication (they build ripple() themselves), so MsgrTheme also provides
 * LocalRippleConfiguration = null; an unfilled Material control (TextButton, OutlinedButton, DropdownMenuItem, a tab)
 * takes [pressRaised]. A press surface draws the focus ring of the focusable control inside it.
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
 * How long a pointer-driven press surface waits after the down before it grows: the platform tap timeout, the same
 * delay foundation's clickable holds its press back by in a scrolling container, so a fling never swells it.
 */
private fun tapDelayMillis(): Long = ViewConfiguration.getTapTimeout().toLong()

/** A non-square unfilled control's raised press shape, built once rather than on every draw. */
private val GhostShape = RoundedCornerShape(PressGrowth.GHOST_CORNER_DP.dp)

/**
 * The shared press growth's animation and drawing: one spring-driven progress, snapped instead of animated when the
 * system animator duration scale is 0 (Settings > Accessibility > Remove animations), read once at each press-down
 * and reused by its release. The rest outline and the raised brush are cached until size, shape or palette change.
 * A focused control ([focused]) draws a focus ring just outside its rest shape (what the ripple's focus layer gave).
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

    /** Whether keyboard, D-pad or switch-access focus is on this control; the subclass says where it learns that. */
    protected var focused = false
        set(value) {
            if (field == value) return
            field = value
            if (isAttached) invalidateDraw()
        }

    private var animatorScale = 1f
    private var restShape: Shape? = null
    private var restSize = Size.Unspecified
    private var restDirection: LayoutDirection? = null
    private var restDensity = 0f
    private var restOutline: Outline? = null
    private var raisedColor = Color.Unspecified
    private var raisedBrush: Brush? = null

    protected fun setPressed(value: Boolean) {
        if (value == pressed || !isAttached) return
        pressed = value
        val target = PressGrowth.target(value)
        // Read on press-down only, so a release never reaches Settings and a held press keeps one answer.
        if (value) {
            animatorScale = Settings.Global.getFloat(
                currentValueOf(LocalContext).contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }
        val scale = animatorScale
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

    /** [shape]'s outline at this node's size, rebuilt only when the shape, size, direction or density changed. */
    protected fun ContentDrawScope.restOutline(shape: Shape): Outline {
        val cached = restOutline
        val sameLayout = size == restSize && layoutDirection == restDirection && density == restDensity
        if (cached != null && shape == restShape && sameLayout) return cached
        return shape.createOutline(size, layoutDirection, this).also {
            restOutline = it
            restShape = shape
            restSize = size
            restDirection = layoutDirection
            restDensity = density
        }
    }

    /** The active palette's raised colour as a brush, rebuilt only when the colour changed (a theme switch). */
    protected fun raised(): Brush {
        val color = currentValueOf(LocalMsgrColors).raised
        val cached = raisedBrush
        if (cached != null && color == raisedColor) return cached
        return SolidColor(color).also {
            raisedBrush = it
            raisedColor = color
        }
    }

    /**
     * Draws [brush] in [shape] grown by the progress (only while pressed unless [atRest]), then the content, then the
     * focus ring while [focused].
     */
    protected fun ContentDrawScope.drawGrown(
        brush: Brush?,
        shape: Shape,
        atRest: Boolean,
        raised: Boolean,
    ) {
        val p = progress.value
        if (brush != null && (atRest || p > 0f)) {
            val rest = restOutline(shape)
            val growth = PressGrowth.GROWTH_DP.dp.toPx()
            val outline = PressGrowth.grow(rest, p, growth, PressGrowth.CORNER_GROWTH_DP.dp.toPx())
            // An unfilled control's raised fill fades in with the press (the design's opacity transition).
            drawOutline(outline, brush, alpha = if (atRest || !raised) 1f else p.coerceIn(0f, 1f))
            currentValueOf(LocalPressProbe)?.drew(
                PressFrame(raised, p, requireLayoutCoordinates().boundsInRoot(), outline.bounds, outline.corner()),
            )
        }
        drawContent()
        if (focused) drawFocusRing(shape)
    }

    /** A [PressGrowth.FOCUS_RING_DP] flat-accent ring just outside the rest shape: the design's focus outline. */
    protected fun ContentDrawScope.drawFocusRing(shape: Shape) {
        val ring = PressGrowth.FOCUS_RING_DP.dp.toPx()
        val outline = PressGrowth.grow(restOutline(shape), 1f, ring / 2, ring / 2)
        drawOutline(outline, currentValueOf(LocalMsgrColors).accent, style = Stroke(width = ring))
    }

    private fun Outline.corner(): Float = when (this) {
        is Outline.Rounded -> roundRect.topLeftCornerRadius.x
        else -> 0f
    }
}

/**
 * The fill of a pressable shape ([pressFill]): drawn at rest, grown while pressed. With no [interactions] it watches
 * its own pointer and press-key presses without consuming them, so the clickable inside still gets every tap; a move a
 * scroll consumed, a pointer leaving the bounds, an up or a cancel releases it. Focus on the control inside it (a
 * Material button's own focusable) draws the focus ring.
 */
private class PressFillNode(
    var brush: Brush?,
    var shape: Shape,
    var enabled: Boolean,
    var atRest: Boolean,
    var interactions: InteractionSource?,
    var hover: Boolean,
) : PressGrowthNode(),
    FocusEventModifierNode {
    private var collecting: Job? = null

    /** A mouse over the control while [hover]: the raised fill at rest, as MsgrPressIndication draws it. */
    private var hovered = false

    // Enter, D-pad centre and Space press it like a pointer (PressKeys.kt, MSGR-11.214-ANDROID), also never consumed.
    private val keys = delegate(PressKeyNode { if (!it || (interactions == null && enabled)) setPressed(it) })

    /**
     * Whether this node owns the press of a clickable below it: an enabled surface drawn at rest, or one fed by its
     * source. A disabled surface never grows (a received bubble), so a clickable inside it draws its own raised press.
     */
    val ownsPress: Boolean get() = enabled && (atRest || interactions != null)

    override fun onFocusEvent(focusState: FocusState) {
        focused = focusState.isFocused
        if (!focused) keys.release()
    }

    init {
        // The MessageLongPress pattern: seen on the Initial pass, never consumed, so the clickable inside is untouched.
        delegate(SuspendingPointerInputModifierNode { awaitEachGesture { trackPress() } })
    }

    override fun onAttach() = collect()

    fun collect() {
        collecting?.cancel()
        hovered = false
        val source = interactions ?: return
        collecting =
            coroutineScope.launch {
                val held = mutableListOf<PressInteraction.Press>()
                val hovers = mutableListOf<HoverInteraction.Enter>()
                source.interactions.collect { interaction ->
                    when (interaction) {
                        is PressInteraction.Press -> held += interaction
                        is PressInteraction.Release -> held -= interaction.press
                        is PressInteraction.Cancel -> held -= interaction.press
                        is HoverInteraction.Enter -> hovers += interaction
                        is HoverInteraction.Exit -> hovers -= interaction.enter
                    }
                    // Redraw only when the hover fill flips; setPressed redraws a press change itself.
                    val now = hover && enabled && hovers.isNotEmpty()
                    if (now != hovered) {
                        hovered = now
                        invalidateDraw()
                    }
                    setPressed(enabled && held.isNotEmpty())
                }
            }
    }

    /**
     * One gesture with no interaction source: pressed from [tapDelayMillis] after the first down until every
     * pointer is up, one leaves the bounds, a scroll consumes a move, or the gesture is cancelled (the finally). The
     * delay is foundation's clickable's in a scrolling container: a fling that starts here ends inside it and never
     * grows the fill; a tap released inside it still shows one short press.
     */
    private suspend fun AwaitPointerEventScope.trackPress() {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (interactions != null || !enabled) return
        val early =
            withTimeoutOrNull(tapDelayMillis()) {
                var event: PointerEvent
                do {
                    event = awaitPointerEvent(PointerEventPass.Final)
                } while (!ends(event, size))
                event
            }
        if (early != null) {
            if (early.changes.none { it.pressed } && early.type == PointerEventType.Release) tapPress()
            return
        }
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

    /** A tap released inside the delay: pressed for one more delay, then released, so it still shows. */
    private fun tapPress() {
        coroutineScope.launch {
            setPressed(true)
            delay(tapDelayMillis())
            setPressed(false)
        }
    }

    override fun ContentDrawScope.draw() {
        if (hovered) drawOutline(restOutline(shape), raised())
        drawGrown(brush ?: raised(), shape, atRest, raised = brush == null)
    }
}

private data class PressFillElement(
    val brush: Brush?,
    val shape: Shape,
    val enabled: Boolean,
    val atRest: Boolean,
    val interactions: InteractionSource?,
    val hover: Boolean = false,
) : ModifierNodeElement<PressFillNode>() {
    override fun create() = PressFillNode(brush, shape, enabled, atRest, interactions, hover)

    override fun update(node: PressFillNode) {
        val sourceChanged = node.interactions != interactions
        node.brush = brush
        node.shape = shape
        node.enabled = enabled
        node.atRest = atRest
        node.interactions = interactions
        node.hover = hover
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
 * ([enabled] false) still draws at rest and never grows. Put it before any clip, which would hide the growth. With
 * [drawAtRest] false only the pressed, grown fill is drawn — for a surface whose rest fill sits inside a component's
 * clip (the FAB's Surface), so the growth around it still shows.
 */
fun Modifier.pressFill(
    brush: Brush,
    shape: Shape = RectangleShape,
    interactions: InteractionSource? = null,
    enabled: Boolean = true,
    drawAtRest: Boolean = true,
): Modifier = this then PressFillElement(brush, shape, enabled, atRest = drawAtRest, interactions = interactions)

/**
 * An unfilled control's press (TextButton, OutlinedButton, DropdownMenuItem, a tab — Material builds its own ripple,
 * never the theme's indication): the raised colour in [shape] grown 1dp, shown only while pressed — while a pointer
 * is held on it, or, given [interactions], while the control that owns that source is pressed. The default is a
 * TextButton's own full pill (ButtonDefaults.textShape); an OutlinedButton with its own shape passes that. With
 * [hover] and [interactions], a mouse over the control draws the raised fill at rest in [shape]: the theme
 * indication's hover layer, which defers to this surface (headerButtonPress, MSGR-11.214-ANDROID).
 */
fun Modifier.pressRaised(
    shape: Shape = CircleShape,
    enabled: Boolean = true,
    interactions: InteractionSource? = null,
    hover: Boolean = false,
): Modifier = this then PressFillElement(null, shape, enabled, atRest = false, interactions, hover)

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
    /**
     * Whether a press surface owns this press, and so its focus ring too: the first press node above this one, re-read
     * at every press and every focus or hover.
     */
    private var onSurface = false

    /** A mouse pointer over the control: the raised fill at its rest shape (the ripple's hover layer). */
    private var hovered = false

    private fun findSurface() {
        onSurface = false
        traverseAncestors(PRESS_TRAVERSE_KEY) { node ->
            onSurface = node is PressFillNode && node.ownsPress
            false
        }
    }

    override fun onAttach() {
        coroutineScope.launch {
            val held = mutableListOf<PressInteraction.Press>()
            val focuses = mutableListOf<FocusInteraction.Focus>()
            val hovers = mutableListOf<HoverInteraction.Enter>()
            source.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> held += interaction
                    is PressInteraction.Release -> held -= interaction.press
                    is PressInteraction.Cancel -> held -= interaction.press
                    is FocusInteraction.Focus -> focuses += interaction
                    is FocusInteraction.Unfocus -> focuses -= interaction.focus
                    is HoverInteraction.Enter -> hovers += interaction
                    is HoverInteraction.Exit -> hovers -= interaction.enter
                }
                val pressStarts = held.isNotEmpty() && !pressed
                val highlighted = focuses.isNotEmpty() || hovers.isNotEmpty()
                val highlightStarts = highlighted && !focused && !hovered
                if (pressStarts || highlightStarts) findSurface()
                hovered = hovers.isNotEmpty()
                focused = focuses.isNotEmpty()
                setPressed(held.isNotEmpty())
                invalidateDraw()
            }
        }
    }

    override fun ContentDrawScope.draw() {
        if (onSurface) {
            drawContent()
            return
        }
        val shape = if (size.width == size.height) CircleShape else GhostShape
        if (hovered) drawOutline(restOutline(shape), raised())
        drawGrown(raised(), shape, atRest = false, raised = true)
    }
}

/**
 * A tab's [pressRaised] shape: Material's 64x32dp navigation indicator pill, centred on the icon it is drawn behind,
 * so the press reads as the whole tab's while the icon's own layout never changes.
 */
object TabPressShape : Shape {
    private val width = 64.dp
    private val height = 32.dp

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val w = with(density) { width.toPx() }
        val h = with(density) { height.toPx() }
        val left = (size.width - w) / 2
        val top = (size.height - h) / 2
        return Outline.Rounded(RoundRect(left, top, left + w, top + h, CornerRadius(h / 2)))
    }
}
