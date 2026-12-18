package app.msgr.android.ui.camera

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import app.msgr.android.R
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.core.camera.BlurRules
import app.msgr.core.camera.NormPoint
import app.msgr.core.camera.NormRect
import app.msgr.core.camera.PxPoint
import kotlin.math.roundToInt

/**
 * Blur faces' touch, drawing and accessibility layer over a preview (MSGR-31.9-ANDROID): every blur area's DASHED
 * outline (the artboard's `outline:1.5px dashed rgba(255,255,255,.7); outline-offset:4px`, L42) on a layer of its own,
 * one semantics node per area at its measured bounds ("Blurred area", whose "Remove blur" action removes it), and, only
 * while Blur faces is on, no other tool is, and a send is not under way, the gestures: a tap on an area removes it, a
 * drag draws a new one. The blur itself is NOT drawn here: [app.msgr.android.attachments.PhotoEditPainter] paints it
 * into the photo, the same code the send flattens with. [placement] is the geometry the text layer uses.
 *
 * MSGR-11.278-ANDROID: an area's node offers "Remove blur" only while the gestures are installed ([interactive]: Blur
 * faces on, no tool on, no send under way), so TalkBack never offers a removal the touch layer would refuse while Crop,
 * Draw or Text is on. The caller composes this layer BEFORE the text layer, so a text item's node is a later sibling,
 * above, and wins explore-by-touch where it overlaps an area's.
 */
@Composable
internal fun BlurLayer(
    state: CameraEditState,
    enabled: Boolean,
    placement: TextPlacement,
    modifier: Modifier = Modifier,
) {
    val areas = state.edits.blurs.mapNotNull { blur -> blurBounds(blur.rect, placement)?.let { blur.id to it } }
    val current by rememberUpdatedState(placement)
    // What a tap must hit: each area grown to the 44dp minimum, as its accessibility node (review round 1).
    val minTarget = with(LocalDensity.current) { CameraSendDimens.blurAreaMinTarget.toPx() }
    val targets by rememberUpdatedState(areas.map { (id, bounds) -> id to minTargetBounds(bounds, minTarget) })
    val live = remember { mutableStateOf<Pair<Offset, Offset>?>(null) }
    val interactive = enabled && state.blurOn && state.tool == EditTool.None
    val gestures = if (interactive) Modifier.blurGestures(state, live, { targets }) { current } else Modifier
    Box(modifier.then(gestures)) {
        OutlineLayer(areas.map { it.second }, live.value)
        areas.forEach { (id, bounds) -> BlurAreaNode(id, bounds, if (interactive) state else null) }
    }
}

/** The area's pixels on screen: [rect] through [placement]'s plan, kept inside the output; null when none is left. */
internal fun blurBounds(
    rect: NormRect,
    placement: TextPlacement,
): Rect? {
    val plan = placement.plan
    val a = plan.toOutput(NormPoint(rect.left, rect.top))
    val b = plan.toOutput(NormPoint(rect.right, rect.bottom))
    val left = minOf(a.x, b.x).coerceIn(0f, plan.outputW.toFloat())
    val right = maxOf(a.x, b.x).coerceIn(0f, plan.outputW.toFloat())
    val top = minOf(a.y, b.y).coerceIn(0f, plan.outputH.toFloat())
    val bottom = maxOf(a.y, b.y).coerceIn(0f, plan.outputH.toFloat())
    if (left >= right || top >= bottom) return null
    return Rect(
        placement.left + left * placement.fit,
        placement.top + top * placement.fit,
        placement.left + right * placement.fit,
        placement.top + bottom * placement.fit,
    )
}

/** The outlines of [areas] and, while a drag is down, the one it is drawing, on one layer of their own. */
@Composable
private fun OutlineLayer(
    areas: List<Rect>,
    live: Pair<Offset, Offset>?,
) {
    Canvas(Modifier.fillMaxSize().graphicsLayer().testTag(CameraTags.EDIT_BLUR_OUTLINE)) {
        areas.forEach { dashedOutline(it, CameraSendDimens.blurOutlineColour) }
        live?.let { (from, to) -> dashedOutline(dragRect(from, to), CameraSendDimens.blurLiveColour) }
    }
}

/**
 * The rectangle a drag from [from] to [to] spans, whichever way it went (review round 1): `Rect(from, to)` keeps the
 * corners as given, so an up or left drag is inverted and its outline, inflated, would shrink inside the area.
 */
internal fun dragRect(
    from: Offset,
    to: Offset,
): Rect = Rect(minOf(from.x, to.x), minOf(from.y, to.y), maxOf(from.x, to.x), maxOf(from.y, to.y))

/** [bounds] outlined as the artboard's dashed line, [CameraSendDimens.blurOutlineOffset] clear of the area. */
private fun DrawScope.dashedOutline(
    bounds: Rect,
    colour: Color,
) {
    val width = CameraSendDimens.blurOutline.toPx()
    val outline = bounds.inflate(CameraSendDimens.blurOutlineOffset.toPx() + width / 2f)
    val dash = floatArrayOf(CameraSendDimens.blurDash.toPx(), CameraSendDimens.blurGap.toPx())
    drawRect(
        colour,
        outline.topLeft,
        outline.size,
        style = Stroke(width = width, pathEffect = PathEffect.dashPathEffect(dash)),
    )
}

/**
 * One area's accessibility node: its measured [bounds] grown to at least [CameraSendDimens.blurAreaMinTarget] per axis
 * about their centre (review round 1, as a text item's node, MSGR-11.264), "Blurred area", and "Remove blur" when
 * [state] is given (MSGR-11.278: only while the layer is interactive, the same condition as its touch gestures).
 */
@Composable
private fun BlurAreaNode(
    id: Long,
    bounds: Rect,
    state: CameraEditState?,
) {
    val density = LocalDensity.current
    val description = stringResource(R.string.camera_edit_blur_area)
    val removeLabel = stringResource(R.string.camera_edit_blur_remove)
    val target = minTargetBounds(bounds, with(density) { CameraSendDimens.blurAreaMinTarget.toPx() })
    Box(
        Modifier
            .offset { IntOffset(target.left.roundToInt(), target.top.roundToInt()) }
            .size(with(density) { target.width.toDp() }, with(density) { target.height.toDp() })
            .semantics {
                contentDescription = description
                if (state != null) {
                    onClick(label = removeLabel) {
                        state.removeBlur(id)
                        true
                    }
                }
            }.testTag(CameraTags.EDIT_BLUR_AREA),
    )
}

/** [bounds] grown to at least [min] pixels on each axis, about the same centre; a larger axis is kept as it is. */
internal fun minTargetBounds(
    bounds: Rect,
    min: Float,
): Rect {
    val width = maxOf(bounds.width, min)
    val height = maxOf(bounds.height, min)
    val centre = bounds.center
    return Rect(centre.x - width / 2f, centre.y - height / 2f, centre.x + width / 2f, centre.y + height / 2f)
}

/**
 * The line over the photo while Blur faces' detection failed or timed out (review round 1,
 * [CameraTags.EDIT_BLUR_FAILED]) or succeeded and found no face (MSGR-11.278-ANDROID, [CameraTags.EDIT_BLUR_NONE]): the
 * switch stays on and says nothing by itself, so this says it, politely, once, as a live region. [text] and [tag] tell
 * the two apart.
 */
@Composable
internal fun BlurNoticeLine(
    @StringRes text: Int,
    tag: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = stringResource(text),
        style = CameraSendDimens.blurFailedStyle,
        color = CameraSendDimens.toggleOffInk,
        modifier =
        modifier
            .background(CameraSendDimens.toggleOff, RoundedCornerShape(CameraSendDimens.toolRadius))
            .padding(CameraSendDimens.blurFailedPadding)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(tag),
    )
}

/**
 * A tap inside an area's [targets] bounds (the area, at least 44dp a side) removes it (the last-added one when they
 * overlap); a drag draws a new area, shown with its dashed outline while the finger is down and added on lift. Every
 * move is consumed, so the review's swipe-down-to-discard never sees a drag made here.
 */
private fun Modifier.blurGestures(
    state: CameraEditState,
    live: MutableState<Pair<Offset, Offset>?>,
    targets: () -> List<Pair<Long, Rect>>,
    placement: () -> TextPlacement,
): Modifier = pointerInput(state) {
    detectTapGestures { offset ->
        targets().lastOrNull { (_, bounds) -> bounds.contains(offset) }?.let { (id, _) -> state.removeBlur(id) }
    }
}.pointerInput(state) {
    // The area starts where the finger LANDED (not where it crossed the touch slop) and ends where it lifts.
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val slop = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } ?: return@awaitEachGesture
        live.value = down.position to slop.position
        val lifted = drag(slop.id) { change ->
            change.consume()
            live.value = down.position to change.position
        }
        val end = live.value
        live.value = null
        if (lifted && end != null) {
            val area = BlurRules.fromDrag(source(placement(), end.first), source(placement(), end.second))
            if (area != null) state.addBlur(area)
        }
    }
}

/** A touch at [at] (preview pixels) as a source-normalized point, held inside the shown image. */
private fun source(
    p: TextPlacement,
    at: Offset,
): NormPoint {
    val x = ((at.x - p.left) / p.fit).coerceIn(0f, p.plan.outputW.toFloat())
    val y = ((at.y - p.top) / p.fit).coerceIn(0f, p.plan.outputH.toFloat())
    return p.plan.toSource(PxPoint(x, y))
}
