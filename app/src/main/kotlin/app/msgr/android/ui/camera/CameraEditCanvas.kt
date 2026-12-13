package app.msgr.android.ui.camera

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.graphics.withTranslation
import app.msgr.android.R
import app.msgr.android.attachments.EditTextFace
import app.msgr.android.attachments.PhotoEditPainter
import app.msgr.android.ui.theme.CameraDimens
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.core.camera.CropRatio
import app.msgr.core.camera.EditEntry
import app.msgr.core.camera.FlattenPlan
import app.msgr.core.camera.NormPoint
import app.msgr.core.camera.NormRect
import app.msgr.core.camera.PhotoEdits
import app.msgr.core.camera.PxPoint
import kotlin.math.roundToInt

/**
 * The edit tools over a shown photo (MSGR-31.22-ANDROID): the edited preview and the panel of the tool that is on. The
 * preview is drawn by the SAME [PhotoEditPainter] the send's flatten uses, so it equals the sent pixels. Nothing is
 * drawn (the review's plain image shows) until an edit exists or a tool is on. The panel sits at the capture area's
 * bottom, above the options row; the preview leaves room for it while a tool is on.
 */
@Composable
internal fun BoxScope.CameraEditOverlay(
    image: ImageBitmap,
    state: CameraEditState,
    enabled: Boolean,
    style: CameraStyle,
) {
    val active = state.tool != EditTool.None || !state.edits.isEmpty
    if (!active) return
    val bitmap = remember(image) { image.asAndroidBitmap() }
    val oneRow = CameraSendDimens.editPanelBottom + CameraSendDimens.editPanelSize
    val reserved =
        when (state.tool) {
            EditTool.None -> 0.dp
            EditTool.Crop, EditTool.Text -> oneRow
            EditTool.Draw -> oneRow + CameraSendDimens.editPanelSize + CameraSendDimens.editPanelRowGap
        }
    // The opaque backdrop spans the whole overlay BEFORE the padding, so the strip the panels reserve never shows the
    // unedited original drawn underneath.
    EditPreview(
        bitmap,
        state,
        enabled,
        Modifier.fillMaxSize().drawBehind { drawRect(CameraDimens.background) }.padding(bottom = reserved),
    )
    CameraEditPanel(
        state = state,
        enabled = enabled,
        style = style,
        freeSeed = { FlattenPlan.of(bitmap.width, bitmap.height, state.edits).cropRect },
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = CameraSendDimens.editPanelBottom),
    )
    if (state.tool == EditTool.Text && state.fieldOpen) {
        val above = Modifier.align(Alignment.BottomCenter).padding(bottom = CameraSendDimens.editPanelBottom)
        TextEntryField(state, enabled, above)
    }
}

/** Where the shown image sits in the preview area, in pixels: the scale [fit] and the top-left corner. */
private class Placement(
    val fit: Float,
    val left: Float,
    val top: Float,
    val plan: FlattenPlan,
)

/**
 * The preview: the photo under the edit list, fitted into the area (the caller paints the opaque black behind it and
 * the panels' strip). In Crop mode it is the WHOLE rotated image with the crop frame over it; in Draw mode (and idle)
 * it is the cropped result and a drag draws a stroke through [FlattenPlan.toSource].
 */
@Composable
private fun EditPreview(
    bitmap: android.graphics.Bitmap,
    state: CameraEditState,
    enabled: Boolean,
    modifier: Modifier,
) {
    val cropping = state.tool == EditTool.Crop
    val drawing = state.tool == EditTool.Draw
    val live = remember(state.tool) { mutableStateListOf<NormPoint>() }
    val description = stringResource(R.string.camera_edit_canvas)
    val appContext = LocalContext.current.applicationContext
    val face = remember(appContext) { EditTextFace.display(appContext) }
    BoxWithConstraints(
        modifier =
        modifier
            .semantics { contentDescription = description }
            .testTag(CameraTags.EDIT_CANVAS),
    ) {
        val areaW = constraints.maxWidth.toFloat()
        val areaH = constraints.maxHeight.toFloat()
        val fullPlan = FlattenPlan.of(bitmap.width, bitmap.height, state.edits)
        val shownEdits = if (cropping) state.edits.withoutCrop() else state.edits
        val shown = if (cropping) FlattenPlan.of(bitmap.width, bitmap.height, shownEdits) else fullPlan
        val fit = minOf(areaW / shown.outputW, areaH / shown.outputH)
        val placement =
            Placement(
                fit,
                (areaW - shown.outputW * fit) / 2f,
                (areaH - shown.outputH * fit) / 2f,
                shown,
            )
        val currentPlacement by rememberUpdatedState(placement)
        val base = Modifier.fillMaxSize()
        val drawLayer =
            if (drawing && enabled) base.strokeGestures(state, live) { currentPlacement } else base
        Canvas(drawLayer) {
            val edits = liveEdits(shownEdits, live, state)
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.withTranslation(placement.left, placement.top) {
                    scale(fit, fit)
                    PhotoEditPainter.paint(this, bitmap, edits, shown.outputW, shown.outputH, face)
                }
            }
            if (cropping) dimOutside(placement, fullPlan)
        }
        val shortEdge = minOf(bitmap.width, bitmap.height).toFloat()
        val textPlacement = TextPlacement(placement.left, placement.top, fit, shown, shortEdge)
        TextLayer(state, enabled, face, textPlacement, Modifier.fillMaxSize())
        if (cropping) CropFrame(state, enabled, placement, fullPlan) { currentPlacement }
    }
}

/** [edits] with the stroke being drawn (its points so far, in the pen in use) on the end. */
private fun liveEdits(
    edits: PhotoEdits,
    live: List<NormPoint>,
    state: CameraEditState,
): PhotoEdits = if (live.isEmpty()) {
    edits
} else {
    edits.withStroke(EditEntry.Stroke(live.toList(), state.penWidth, state.penColour))
}

/** Draw mode's drag: each move adds a point (as a source-normalized one); lifting commits the stroke. */
private fun Modifier.strokeGestures(
    state: CameraEditState,
    live: MutableList<NormPoint>,
    placement: () -> Placement,
): Modifier = pointerInput(state) {
    fun at(offset: Offset): NormPoint {
        val p = placement()
        val x = ((offset.x - p.left) / p.fit).coerceIn(0f, p.plan.outputW.toFloat())
        val y = ((offset.y - p.top) / p.fit).coerceIn(0f, p.plan.outputH.toFloat())
        return p.plan.toSource(PxPoint(x, y))
    }
    val minStep = CameraSendDimens.strokeMinStep.toPx()
    var last = Offset.Zero
    detectDragGestures(
        onDragStart = { offset ->
            live.clear()
            last = offset
            live.add(at(offset))
        },
        onDrag = { change, _ ->
            // Consumed, so the capture area's swipe-down-to-discard never sees a downward stroke.
            change.consume()
            // Thinned: a move shorter than [minStep] from the last kept point adds nothing, so a long drag stays cheap
            // to repaint every frame.
            if ((change.position - last).getDistance() >= minStep) {
                last = change.position
                live.add(at(change.position))
            }
        },
        onDragEnd = {
            state.addStroke(live.toList())
            live.clear()
        },
        onDragCancel = { live.clear() },
    )
}

/** The part of the image outside the crop frame, dimmed. */
private fun DrawScope.dimOutside(
    placement: Placement,
    full: FlattenPlan,
) {
    val imageLeft = placement.left
    val imageTop = placement.top
    val imageRight = imageLeft + placement.plan.outputW * placement.fit
    val imageBottom = imageTop + placement.plan.outputH * placement.fit
    val frame = frameBounds(placement, full)
    val scrim = CameraSendDimens.cropScrim
    drawRect(scrim, Offset(imageLeft, imageTop), Size(imageRight - imageLeft, frame.top - imageTop))
    drawRect(scrim, Offset(imageLeft, frame.bottom), Size(imageRight - imageLeft, imageBottom - frame.bottom))
    drawRect(scrim, Offset(imageLeft, frame.top), Size(frame.left - imageLeft, frame.bottom - frame.top))
    drawRect(scrim, Offset(frame.right, frame.top), Size(imageRight - frame.right, frame.bottom - frame.top))
}

/** The crop frame in the preview's pixels. */
private class FrameBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

private fun frameBounds(
    placement: Placement,
    full: FlattenPlan,
): FrameBounds {
    val crop = full.crop
    return FrameBounds(
        placement.left + crop.left * placement.fit,
        placement.top + crop.top * placement.fit,
        placement.left + crop.right * placement.fit,
        placement.top + crop.bottom * placement.fit,
    )
}

/**
 * The crop frame (tagged for its measured bounds): a 2dp white line around the crop. With Free chosen it has four
 * corner handles to drag; a preset's frame is the largest centred rectangle of that shape and is fixed.
 */
@Composable
private fun CropFrame(
    state: CameraEditState,
    enabled: Boolean,
    placement: Placement,
    full: FlattenPlan,
    current: () -> Placement,
) {
    val bounds = frameBounds(placement, full)
    val density = LocalDensity.current
    val free = state.ratio == CropRatio.Free
    val handle = CameraSendDimens.cropHandle
    val handleColour = CameraSendDimens.cropLineColour
    val frameModifier =
        Modifier
            .offset { IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt()) }
            .size(
                with(density) { (bounds.right - bounds.left).roundToInt().toDp() },
                with(density) { (bounds.bottom - bounds.top).roundToInt().toDp() },
            ).border(CameraSendDimens.cropLine, CameraSendDimens.cropLineColour)
            .drawBehind {
                if (free) {
                    val side = handle.toPx()
                    listOf(
                        Offset(0f, 0f),
                        Offset(size.width - side, 0f),
                        Offset(0f, size.height - side),
                        Offset(size.width - side, size.height - side),
                    ).forEach { drawRect(handleColour, it, Size(side, side)) }
                }
            }.testTag(CameraTags.EDIT_CROP_FRAME)
    Box(frameModifier)
    if (free && enabled) {
        // The handles' drag lives on a layer over the whole preview so a corner can be grabbed from just outside it.
        val slop = with(density) { CameraSendDimens.cropHandleSlop.toPx() }
        Box(Modifier.fillMaxSize().cornerGestures(state, slop) { Pair(current(), state.edits) })
    }
}

/** Free crop's corner drag: the nearest corner within [slop] follows the finger, keeping the frame inside the image. */
private fun Modifier.cornerGestures(
    state: CameraEditState,
    slop: Float,
    now: () -> Pair<Placement, PhotoEdits>,
): Modifier = pointerInput(state) {
    var corner = -1
    var rect: NormRect? = null

    fun frame(): NormRect {
        val (p, edits) = now()
        return FlattenPlan.of(p.plan.srcW, p.plan.srcH, edits).cropRect
    }

    detectDragGestures(
        onDragStart = { offset ->
            val (p, _) = now()
            val r = frame()
            rect = r
            val width = p.plan.outputW * p.fit
            val height = p.plan.outputH * p.fit
            val corners =
                listOf(
                    Offset(p.left + r.left * width, p.top + r.top * height),
                    Offset(p.left + r.right * width, p.top + r.top * height),
                    Offset(p.left + r.left * width, p.top + r.bottom * height),
                    Offset(p.left + r.right * width, p.top + r.bottom * height),
                )
            val nearest = corners.indices.minByOrNull { (corners[it] - offset).getDistance() } ?: -1
            corner = if (nearest >= 0 && (corners[nearest] - offset).getDistance() <= slop) nearest else -1
        },
        onDrag = { change, _ ->
            val start = rect
            if (corner >= 0 && start != null) {
                change.consume()
                val (p, _) = now()
                val nx = ((change.position.x - p.left) / (p.plan.outputW * p.fit)).coerceIn(0f, 1f)
                val ny = ((change.position.y - p.top) / (p.plan.outputH * p.fit)).coerceIn(0f, 1f)
                val moved = movedCorner(start, corner, nx, ny)
                rect = moved
                state.setFreeRect(moved)
            }
        },
        onDragEnd = { corner = -1 },
        onDragCancel = { corner = -1 },
    )
}

/** [rect] with [corner] (0 top-left, 1 top-right, 2 bottom-left, 3 bottom-right) moved to ([x], [y]), not too small. */
private fun movedCorner(
    rect: NormRect,
    corner: Int,
    x: Float,
    y: Float,
): NormRect {
    val min = CameraSendDimens.CROP_MIN_FRACTION
    val left = if (corner % 2 == 0) x.within(0f, rect.right - min) else rect.left
    val right = if (corner % 2 == 1) x.within(rect.left + min, 1f) else rect.right
    val top = if (corner < 2) y.within(0f, rect.bottom - min) else rect.top
    val bottom = if (corner >= 2) y.within(rect.top + min, 1f) else rect.bottom
    return NormRect.clamped(left, top, right, bottom) ?: rect
}

/** This value kept within [low]..[high]; [low] when the range is empty (a frame already smaller than the minimum). */
private fun Float.within(
    low: Float,
    high: Float,
): Float = if (low > high) low else coerceIn(low, high)
