package app.msgr.android.ui.camera

import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.core.graphics.withTranslation
import app.msgr.android.R
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.attachments.EditTextFace
import app.msgr.android.attachments.PhotoEditPainter
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.core.camera.FlattenPlan
import app.msgr.core.camera.PhotoEdits
import app.msgr.core.camera.PxPoint
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * The Text tool's touch and accessibility layer over a preview: while the tool is on, a node per text item at its
 * measured bounds (described by its text, tagged [CameraTags.EDIT_TEXT_ITEM]) and the gestures — a tap selects an item
 * and opens the field, a drag moves the selected one, a pinch resizes it. Nothing is drawn here: the pixels come from
 * [PhotoEditPainter], the same code the send uses, so the bounds a tap tests are the bounds that are drawn. [itemLabel]
 * names what the text sits on: "text on the photo" by default, "text on the video" over a clip.
 */
// detekt LongParameterList: the edit state and its freeze, the face and geometry, the layout and the medium's label.
@Suppress("LongParameterList")
@Composable
internal fun TextLayer(
    state: CameraEditState,
    enabled: Boolean,
    face: Typeface,
    placement: TextPlacement,
    modifier: Modifier = Modifier,
    @StringRes itemLabel: Int = R.string.camera_edit_text_item,
) {
    if (state.tool != EditTool.Text) return
    val current by rememberUpdatedState(placement)
    val density = LocalDensity.current
    val gestures = if (enabled) Modifier.textGestures(state, face) { current } else Modifier
    Box(modifier.then(gestures)) {
        state.edits.texts.forEach { entry ->
            val bounds = PhotoEditPainter.textBounds(entry, placement.plan, placement.shortEdge, face)
            val description = stringResource(itemLabel, entry.text)
            val isSelected = entry.id == state.selectedText
            val glyphs =
                Rect(
                    placement.left + bounds.left * placement.fit,
                    placement.top + bounds.top * placement.fit,
                    placement.left + bounds.right * placement.fit,
                    placement.top + bounds.bottom * placement.fit,
                )
            val select: (() -> Unit)? = if (enabled) ({ state.selectText(entry.id) }) else null
            TextItemNode(glyphs, isSelected, density, description, select)
        }
    }
}

/**
 * One text item's accessibility node (MSGR-11.264-ANDROID): a box at least [CameraSendDimens.textItemMinTarget] on each
 * axis, centred on the item's drawn [glyphs] (screen pixels), so TalkBack, Switch Access and touch-target checks see a
 * 44dp target for a one-letter item. It carries the description, selected state and, when [onSelect] is not null (the
 * layer is enabled), the click that runs it. The inner box is the glyphs'
 * exact box and keeps the selection outline, which is preview only, never sent. Neither box takes pointer input: a
 * touch is still hit-tested by [textGestures] against the glyphs plus textHitSlop, so the padding is semantic only.
 */
@Composable
private fun TextItemNode(
    glyphs: Rect,
    isSelected: Boolean,
    density: Density,
    description: String,
    onSelect: (() -> Unit)?,
) {
    val minPx = with(density) { CameraSendDimens.textItemMinTarget.toPx() }
    val nodeW = maxOf(glyphs.width, minPx)
    val nodeH = maxOf(glyphs.height, minPx)
    val outline =
        if (isSelected) {
            Modifier.border(CameraSendDimens.textSelectedLine, CameraSendDimens.textSelectedColour)
        } else {
            Modifier
        }
    Box(
        Modifier
            .offset {
                IntOffset(
                    (glyphs.left - (nodeW - glyphs.width) / 2f).roundToInt(),
                    (glyphs.top - (nodeH - glyphs.height) / 2f).roundToInt(),
                )
            }.size(with(density) { nodeW.toDp() }, with(density) { nodeH.toDp() })
            .semantics {
                contentDescription = description
                selected = isSelected
                // TalkBack and Switch Access select (and retype) an item through this, as a tap does.
                if (onSelect != null) {
                    onClick {
                        onSelect()
                        true
                    }
                }
            }.testTag(CameraTags.EDIT_TEXT_ITEM),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(with(density) { glyphs.width.toDp() }, with(density) { glyphs.height.toDp() })
                .then(outline)
                .testTag(CameraTags.EDIT_TEXT_GLYPHS),
        )
    }
}

/**
 * The text items' own preview layer (MSGR-31.23-ANDROID): [PhotoEditPainter.paintTexts] at [placement], clipped to the
 * output, the code the send draws with. Over a photo it sits on the committed layer (the photo and strokes), so a text
 * drag or pinch re-records only this layer; over a clip it sits on the player.
 */
@Composable
internal fun TextItemsLayer(
    placement: TextPlacement,
    edits: PhotoEdits,
    face: Typeface,
) {
    if (edits.texts.isEmpty()) return
    val plan = placement.plan
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.withTranslation(placement.left, placement.top) {
                scale(placement.fit, placement.fit)
                clipRect(0f, 0f, plan.outputW.toFloat(), plan.outputH.toFloat())
                PhotoEditPainter.paintTexts(this, plan, edits, placement.shortEdge, face)
            }
        }
    }
}

/**
 * The display face for the review's text (MSGR-31.23-ANDROID), loaded on [io] — the first load is a resource read —
 * so the review's first frame never waits for it: null until it has loaded (the text shows once it has).
 */
@Composable
internal fun rememberEditTextFace(io: CoroutineDispatcher = Dispatchers.IO): Typeface? {
    val context = LocalContext.current.applicationContext
    return produceState(EditTextFace.displayIfLoaded(), context) {
        if (value == null) value = withContext(io) { EditTextFace.display(context) }
    }.value
}

/**
 * A tap inside an item's bounds (plus a touch slop) selects it and opens its field. A gesture that STARTS on an item
 * first grabs that item (selected, field left as it is), so a drag moves the item under the finger; one that starts
 * elsewhere acts on the item already selected (a pinch beside small text). A transform gesture moves the selected item
 * by the centroid's pan (through [FlattenPlan.toSource], so it stays on the content under a crop or turn) and resizes
 * it by the pinch's zoom. Consumed, so the review's swipe-down-to-discard never sees it.
 */
private fun Modifier.textGestures(
    state: CameraEditState,
    face: Typeface,
    placement: () -> TextPlacement,
): Modifier = pointerInput(state) {
    val slop = CameraSendDimens.textHitSlop.toPx()
    // The Initial pass runs before the transform detector sees the gesture, so the grab is in place for its first move.
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        hitText(state, face, placement(), down.position, slop)?.let { state.grabText(it) }
    }
}.pointerInput(state) {
    val slop = CameraSendDimens.textHitSlop.toPx()
    detectTapGestures { offset ->
        hitText(state, face, placement(), offset, slop)?.let { state.selectText(it) }
    }
}.pointerInput(state) {
    detectTransformGestures { _, pan, zoom, _ ->
        val id = state.selectedText ?: return@detectTransformGestures
        val entry = state.edits.texts.firstOrNull { it.id == id } ?: return@detectTransformGestures
        val p = placement()
        if (pan != Offset.Zero) {
            val at = p.plan.toOutput(entry.position)
            state.moveText(id, p.plan.toSource(PxPoint(at.x + pan.x / p.fit, at.y + pan.y / p.fit)))
        }
        if (zoom != 1f) state.scaleText(id, zoom)
    }
}

/** The id of the topmost item whose drawn box, grown by [slop] screen pixels, holds [offset]; null when none does. */
private fun hitText(
    state: CameraEditState,
    face: Typeface,
    p: TextPlacement,
    offset: Offset,
    slop: Float,
): Long? {
    val x = (offset.x - p.left) / p.fit
    val y = (offset.y - p.top) / p.fit
    val reach = slop / p.fit
    return state.edits.texts.lastOrNull { entry ->
        val box = PhotoEditPainter.textBounds(entry, p.plan, p.shortEdge, face)
        box.inset(-reach, -reach)
        box.contains(x, y)
    }?.id
}

/**
 * The text entry field (MSGR-31.23-ANDROID), shown while the Text tool is on and its field is open: the selected item's
 * text in the display face, at least 44dp high, focused with the keyboard up; while empty it shows the "Add text…" hint
 * (MSGR-11.264-ANDROID), like the message field. Typing edits the list at once (so Send
 * never misses a half-typed item); Done or Back closes only the field — the item stays and the next Back asks to
 * discard.
 */
@Composable
internal fun TextEntryField(
    state: CameraEditState,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val focus = remember { FocusRequester() }
    val description = stringResource(R.string.camera_edit_text_field)
    val hint = stringResource(R.string.camera_edit_text_hint)
    LaunchedEffect(focus) { focus.requestFocus() }
    BackHandler { state.closeText() }
    BasicTextField(
        value = state.selectedValue,
        onValueChange = { if (enabled) state.typeText(it) },
        textStyle = CameraSendDimens.textFieldStyle.copy(color = CameraSendDimens.textInk),
        singleLine = true,
        cursorBrush = SolidColor(CameraSendDimens.textInk),
        keyboardOptions =
        KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { state.closeText() }),
        modifier =
        modifier
            .fillMaxWidth()
            .padding(horizontal = CameraSendDimens.optionsSide)
            .height(CameraSendDimens.textFieldHeight)
            .background(CameraSendDimens.fieldBackground, RoundedCornerShape(CameraSendDimens.textFieldRadius))
            .focusRequester(focus)
            .semantics { contentDescription = description }
            .testTag(CameraTags.EDIT_TEXT_FIELD),
        decorationBox = { field ->
            Box(Modifier.fillMaxSize().padding(horizontal = CameraSendDimens.textFieldPadding), Alignment.CenterStart) {
                // MSGR-11.264: an empty field says what it is for, as the message field's hint does.
                if (state.selectedValue.isEmpty()) {
                    Text(hint, style = CameraSendDimens.textFieldStyle, color = CameraSendDimens.textHint)
                }
                field()
            }
        },
    )
}

/**
 * The review's clip with its text (MSGR-31.23-ANDROID): [CameraReviewVideo] with the edit list's text drawn over its
 * frame by [PhotoEditPainter.paintTexts] — the code the burn-in draws with — so the preview shows what Send burns. The
 * overlay sits on the player's RESIZE_MODE_FIT rectangle, computed from the upright size the player reports. A
 * text-only list is the identity [FlattenPlan], so no crop or turn is involved. Text is the only tool a clip has: its
 * field, touch layer and gestures are the photo's. The route keys this on its reload counter: a failed send that
 * already burned the text rebuilds the player over the replaced clip.
 */
// detekt LongParameterList: the capture and its store, the edit state and its freeze, the layout and the IO seam.
@Suppress("LongParameterList")
@Composable
internal fun CameraReviewVideoEdits(
    captureId: String,
    store: CaptureStore,
    state: CameraEditState,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    io: CoroutineDispatcher = Dispatchers.IO,
) {
    val face = rememberEditTextFace(io)
    var frame by remember(captureId) { mutableStateOf<IntSize?>(null) }
    Box(modifier) {
        CameraReviewVideo(captureId, store, Modifier.fillMaxSize(), io) { frame = it }
        val size = frame
        val hasText = state.tool == EditTool.Text || !state.edits.isEmpty
        if (face != null && size != null && hasText) {
            VideoTextLayer(state, enabled, face, size)
        }
        if (state.tool == EditTool.Text && state.fieldOpen) {
            val above = Modifier.align(Alignment.BottomCenter).padding(bottom = CameraSendDimens.editPanelBottom)
            TextEntryField(state, enabled, above)
        }
    }
}

@Composable
private fun VideoTextLayer(
    state: CameraEditState,
    enabled: Boolean,
    face: Typeface,
    frame: IntSize,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val plan = FlattenPlan.of(frame.width, frame.height, state.edits)
        val fit = minOf(constraints.maxWidth.toFloat() / plan.outputW, constraints.maxHeight.toFloat() / plan.outputH)
        val placement =
            TextPlacement(
                (constraints.maxWidth - plan.outputW * fit) / 2f,
                (constraints.maxHeight - plan.outputH * fit) / 2f,
                fit,
                plan,
                minOf(frame.width, frame.height).toFloat(),
            )
        TextItemsLayer(placement, state.edits, face)
        TextLayer(state, enabled, face, placement, itemLabel = R.string.camera_edit_text_item_video)
    }
}
