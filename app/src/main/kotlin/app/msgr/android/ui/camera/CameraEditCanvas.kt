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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.graphics.withTranslation
import app.msgr.android.R
import app.msgr.android.attachments.BlurPatches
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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    val active = state.tool != EditTool.None || !state.edits.isEmpty || state.blurOn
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
    // A failed or timed-out detection and one that found no face are told apart (MSGR-11.278): never both.
    val notice = Modifier.align(Alignment.TopCenter).padding(
        top = CameraSendDimens.blurFailedTop,
        start = CameraSendDimens.blurFailedSideMargin,
        end = CameraSendDimens.blurFailedSideMargin,
    )
    when {
        state.blurFailed -> BlurNoticeLine(R.string.camera_edit_blur_failed, CameraTags.EDIT_BLUR_FAILED, notice)
        state.blurNoFaces -> BlurNoticeLine(R.string.camera_edit_blur_none, CameraTags.EDIT_BLUR_NONE, notice)
    }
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
 *
 * Two layers (MSGR-11.259-ANDROID): the committed one (the photo, the committed strokes and the crop scrim) reads only
 * values captured at composition, and the live one (the stroke in progress) is the only draw block that reads the
 * growing point list and the pen. Each added point therefore re-records only the live layer, so a frame's cost follows
 * the stroke in progress, not every point ever drawn. The text items (MSGR-31.23-ANDROID) have a layer of their own
 * between them, so a text drag or pinch re-records only the text; the display face loads off the main thread and the
 * text shows once it has. The photo's one accessible node is the review's own image, which names itself edited or
 * not; this area carries only its test tag.
 */
@Composable
private fun EditPreview(
    bitmap: android.graphics.Bitmap,
    state: CameraEditState,
    enabled: Boolean,
    modifier: Modifier,
    work: CoroutineDispatcher = Dispatchers.Default,
) {
    val cropping = state.tool == EditTool.Crop
    val drawing = state.tool == EditTool.Draw
    val live = remember(state.tool) { mutableStateListOf<NormPoint>() }
    val face = rememberEditTextFace()
    // The blurred pixels of this photo's areas, cut once per (photo, area): a Draw drag never recomputes a blur. They
    // are cut OFF the main thread (review round 1) and each area shows once its patch is ready; [patchesReady] re-keys
    // the committed layer then. Removed areas' patches are dropped, and all are recycled when the preview leaves.
    val patches = remember(bitmap) { BlurPatches(cutOnDraw = false) }
    DisposableEffect(patches) { onDispose { patches.release() } }
    val blurRects = state.edits.blurs.map { it.rect }
    var patchesReady by remember(patches) { mutableIntStateOf(0) }
    LaunchedEffect(patches, blurRects) {
        withContext(work) { patches.prepare(bitmap, blurRects) }
        patchesReady++
    }
    BoxWithConstraints(modifier = modifier.testTag(CameraTags.EDIT_CANVAS)) {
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
        // The committed layer's draw block is keyed on everything but the text, so a text drag or pinch (which only
        // replaces text entries) never re-records the photo and its strokes; the text has its own layer over it. The
        // keys are the WHOLE list's non-text entries (the crop scrim reads the full plan) and the shown geometry.
        val allUnderText = state.edits.entries.filterNot { it is EditEntry.Text }
        val drawCommitted =
            remember(bitmap, allUnderText, cropping, placement.left, placement.top, fit, patchesReady) {
                committedDraw(bitmap, shownEdits, placement, fullPlan.takeIf { cropping }, patches)
            }
        Canvas(Modifier.fillMaxSize().graphicsLayer(), drawCommitted)
        val textPlacement =
            TextPlacement(placement.left, placement.top, fit, shown, minOf(bitmap.width, bitmap.height).toFloat())
        if (face != null) TextItemsLayer(textPlacement, shownEdits, face)
        if (drawing) {
            val gestures = Modifier.fillMaxSize()
            val layer =
                if (enabled) gestures.strokeGestures(state, live) { currentPlacement } else gestures
            Canvas(layer.graphicsLayer()) {
                if (live.isEmpty()) return@Canvas
                CameraEditProbe.reportPaint(PreviewPaint(0, live.size))
                val stroke = EditEntry.Stroke(live.toList(), state.penWidth, state.penColour)
                drawIntoCanvas { canvas ->
                    canvas.nativeCanvas.withTranslation(placement.left, placement.top) {
                        scale(fit, fit)
                        PhotoEditPainter.paintStroke(this, shown, stroke, shown.outputW, shown.outputH)
                    }
                }
            }
        }
        // The blur layer BEFORE the text layer (MSGR-11.278): a text item's accessibility node is then a later sibling,
        // above an overlapping blur area's, and wins explore-by-touch. The crop frame stays last.
        BlurLayer(state, enabled, textPlacement, Modifier.fillMaxSize())
        if (face != null) TextLayer(state, enabled, face, textPlacement, Modifier.fillMaxSize())
        if (cropping) CropFrame(state, enabled, placement, fullPlan) { currentPlacement }
    }
}

/**
 * The committed layer's draw block: the photo and the committed strokes of [shown] (never its text), and the crop
 * scrim when [cropFull] (the full plan) is given. Reads only what it is built from, so it is rebuilt only when those
 * change.
 */
private fun committedDraw(
    bitmap: android.graphics.Bitmap,
    shown: PhotoEdits,
    placement: Placement,
    cropFull: FlattenPlan?,
    patches: BlurPatches,
): DrawScope.() -> Unit {
    val base = PhotoEdits(shown.entries.filterNot { it is EditEntry.Text })
    val plan = placement.plan
    return {
        CameraEditProbe.reportPaint(PreviewPaint(base.strokes.size, 0))
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.withTranslation(placement.left, placement.top) {
                scale(placement.fit, placement.fit)
                PhotoEditPainter.paintUnderText(this, bitmap, base, plan.outputW, plan.outputH, patches)
            }
        }
        if (cropFull != null) dimOutside(placement, cropFull)
    }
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
            // Thinned: a move shorter than [minStep] from the last kept point adds nothing, so the live stroke the
            // preview repaints per point stays short (only that layer is redrawn, never the committed strokes).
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
    // MSGR-11.259-ANDROID: a drag is not reachable by TalkBack or Switch Access, so a Free frame the user can change
    // carries custom actions that move each edge (the same condition as the corner drag below); the drag is unchanged.
    val access =
        if (free && enabled) {
            Modifier.freeCropSemantics(state) { FlattenPlan.of(full.srcW, full.srcH, state.edits).cropRect }
        } else {
            Modifier
        }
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
            }.then(access)
            .testTag(CameraTags.EDIT_CROP_FRAME)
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
