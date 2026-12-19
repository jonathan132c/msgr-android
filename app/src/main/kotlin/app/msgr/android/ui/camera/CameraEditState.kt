package app.msgr.android.ui.camera

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.msgr.android.BuildConfig
import app.msgr.android.messaging.CaptureSendOutcome
import app.msgr.android.messaging.CaptureSendResult
import app.msgr.core.camera.CropRatio
import app.msgr.core.camera.EditEntry
import app.msgr.core.camera.NormPoint
import app.msgr.core.camera.NormRect
import app.msgr.core.camera.PenColour
import app.msgr.core.camera.PenWidth
import app.msgr.core.camera.PhotoEdits
import app.msgr.core.camera.TextSizing

private const val HALF = 0.5f

/**
 * The toolbar's tools (MSGR-31.22-ANDROID; Text is MSGR-31.23-ANDROID): at most one is on, as the artboard's single
 * `tool` state. Blur faces (MSGR-31.9-ANDROID) is deliberately not one: the artboard keeps `blur` apart from `tool`.
 */
enum class EditTool { None, Crop, Draw, Text }

/**
 * What the review's edit tools hold between taps (MSGR-31.22-ANDROID): the non-destructive [edits] list over the
 * capture, the [tool] that is on, and the pen. Nothing here touches the stored capture; the list is flattened only
 * when Send is tapped. The route keeps one per capture id, so a Retake, a Discard or a new capture starts empty.
 * Frozen while [frozen] says a send is under way, like the rest of the sheet.
 */
// detekt TooManyFunctions: one mutator per user action of the three tools (crop, draw, text), all through change().
@Suppress("TooManyFunctions")
class CameraEditState(
    private val frozen: () -> Boolean = { false },
) {
    var edits by mutableStateOf(PhotoEdits.None)
        private set

    var tool by mutableStateOf(EditTool.None)
        private set

    var penWidth by mutableStateOf(PenWidth.Medium)
        private set

    var penColour by mutableStateOf(PenColour.White)
        private set

    /** The crop choice in force: Original while the photo is uncropped. */
    val ratio: CropRatio get() = edits.crop?.ratio ?: CropRatio.Original

    /** Whether Undo stroke has a stroke to take back. */
    val canUndo: Boolean get() = edits.strokes.isNotEmpty()

    /** The text item a drag or pinch acts on (the last one typed or tapped), or null. */
    var selectedText by mutableStateOf<Long?>(null)
        private set

    /**
     * Whether Blur faces is on (MSGR-31.9-ANDROID). NOT an [EditTool]: like the artboard's `blur` it is independent of
     * the one exclusive [tool], so Crop, Draw and Text can be used with it on.
     */
    var blurOn by mutableStateOf(false)
        private set

    /**
     * Bumped every time Blur faces turns on OR off. The review's detection is keyed on it and hands its answer back
     * with the generation it was asked for, so an answer that arrives after Blur faces was turned off (an explicit
     * stop), or after a later turn on, is dropped.
     */
    var blurGeneration by mutableIntStateOf(0)
        private set

    // Snapshot state, so [detecting] (which holds Send) recomposes the Send button when the answer lands.
    private var detectedGeneration by mutableIntStateOf(-1)

    /**
     * True while Blur faces is on and its detection has not answered (review round 1): the review holds Send, so a
     * photo never leaves with the faces unblurred while the switch reads on.
     */
    val detecting: Boolean get() = awaiting(blurGeneration)

    /**
     * The current detection failed or timed out ([detected] with null): the review says so, the switch stays on so an
     * area can still be dragged, and turning it off clears it.
     */
    var blurFailed by mutableStateOf(false)
        private set

    /**
     * The current detection SUCCEEDED and found no face (MSGR-11.278-ANDROID): [detected] with an empty list. Told
     * apart from [blurFailed] (null, a failure or timeout), so the review says "No faces found" instead of staying
     * silent; the switch stays on so an area can still be dragged, and turning it off clears it.
     */
    var blurNoFaces by mutableStateOf(false)
        private set

    /** Whether the text entry field is open (the Text tool is on and a keyboard is up for the selected item). */
    var fieldOpen by mutableStateOf(false)
        private set

    /** The selected text item's text, or "" when none is selected (the entry field's value). */
    val selectedValue: String get() = edits.texts.firstOrNull { it.id == selectedText }?.text.orEmpty()

    /** Turns [target] on, or off when it already is; a tool replaces the one that was on. Ignored while frozen. */
    fun toggle(target: EditTool) {
        if (frozen()) return
        if (target == EditTool.Text && tool != EditTool.Text) {
            startText()
        } else {
            tool = if (tool == target) EditTool.None else target
            fieldOpen = false
            selectedText = null
        }
    }

    /** The Text tool on with its entry field open for a NEW item. Ignored while frozen. */
    fun startText() {
        if (frozen()) return
        tool = EditTool.Text
        selectedText = null
        fieldOpen = true
    }

    /**
     * The entry field's text became [value]. With no item selected the first non-blank text adds one at the photo's
     * centre; afterwards the selected item is retyped, and blank text removes it. The list is always current, so Send
     * never misses a half-typed item.
     */
    fun typeText(value: String) {
        if (frozen()) return
        val id = selectedText
        val text = TextSizing.clip(value)
        if (id == null) {
            if (text.isBlank()) return
            val next = (edits.texts.maxOfOrNull { it.id } ?: 0L) + 1L
            change(edits.withText(EditEntry.Text(next, text, NormPoint(HALF, HALF), 1f)))
            selectedText = next
        } else {
            change(edits.editedText(id, text))
            if (text.isBlank()) selectedText = null
        }
    }

    /** Selects text [id] and opens the field on it (a tap on the item). Ignored while frozen or for an unknown id. */
    fun selectText(id: Long) {
        if (frozen() || edits.texts.none { it.id == id }) return
        tool = EditTool.Text
        selectedText = id
        fieldOpen = true
    }

    /**
     * Makes text [id] the one a drag or pinch acts on (a gesture that starts on it), leaving the field as it is.
     * Ignored while frozen or for an unknown id.
     */
    fun grabText(id: Long) {
        if (frozen() || edits.texts.none { it.id == id }) return
        selectedText = id
    }

    /** Text [id] dragged so its centre is at [to] (source-normalized, clamped into the photo). */
    fun moveText(
        id: Long,
        to: NormPoint,
    ) {
        if (!frozen()) change(edits.movedText(id, to))
    }

    /** Text [id] pinched by the factor [by] (clamped to the limits). */
    fun scaleText(
        id: Long,
        by: Float,
    ) {
        if (!frozen()) change(edits.scaledText(id, by))
    }

    /** Closes the entry field (Done or Back); the tool stays on and the item stays selected for drag and pinch. */
    fun closeText() {
        fieldOpen = false
    }

    /**
     * Chooses the crop's [choice]. [seed] is where a Free crop starts when it was not already free (the preset's
     * rectangle, so the frame does not jump); it is ignored for every other choice.
     */
    fun selectRatio(
        choice: CropRatio,
        seed: NormRect? = null,
    ) {
        if (frozen()) return
        val current = edits.crop
        change(
            when {
                choice == CropRatio.Original -> edits.withoutCrop()
                choice == CropRatio.Free && current?.ratio == CropRatio.Free -> edits
                else -> edits.withCrop(choice, seed)
            },
        )
    }

    /** One quarter turn clockwise. */
    fun rotate() {
        if (!frozen()) change(edits.rotated())
    }

    /** The free crop's frame dragged to [rect] (in the rotated image's frame). */
    fun setFreeRect(rect: NormRect) {
        if (!frozen()) change(edits.withCrop(CropRatio.Free, rect))
    }

    /** A finished drag: one stroke in the pen's width and colour, [points] in the upright source's frame. */
    fun addStroke(points: List<NormPoint>) {
        if (!frozen() && points.isNotEmpty()) change(edits.withStroke(EditEntry.Stroke(points, penWidth, penColour)))
    }

    /**
     * Blur faces tapped (MSGR-31.9-ANDROID). Off to on: asks for a detection (a new generation). On to off: an explicit
     * stop — every blur area goes with it and a detection still on its way is dropped. Ignored while frozen.
     */
    fun toggleBlur() {
        if (frozen()) return
        blurGeneration++
        blurFailed = false
        blurNoFaces = false
        if (blurOn) {
            blurOn = false
            change(edits.withoutBlurs())
        } else {
            blurOn = true
        }
    }

    /**
     * The detector answered for [generation] with [rects] (source-normalized, in detection order): they become detected
     * blur areas, once, and only while Blur faces is still on for that very generation. Anything else is dropped. Null
     * [rects] is a failed or timed-out detection: it answers the generation (Send is free) and sets [blurFailed]. An
     * EMPTY list is a detection that succeeded and found nothing: it sets [blurNoFaces] instead.
     */
    fun detected(
        generation: Int,
        rects: List<NormRect>?,
    ) {
        if (frozen() || !awaiting(generation)) return
        detectedGeneration = generation
        blurFailed = rects == null
        blurNoFaces = rects?.isEmpty() == true
        if (!rects.isNullOrEmpty()) change(edits.withBlurs(rects, detected = true))
    }

    /** True while Blur faces is on for [generation] and its detection has not been answered yet. */
    private fun awaiting(generation: Int): Boolean {
        val current = blurOn && generation == blurGeneration
        return current && generation != detectedGeneration
    }

    /** A dragged area ([rect], source-normalized) while Blur faces is on. */
    fun addBlur(rect: NormRect) {
        if (!frozen() && blurOn) change(edits.withBlur(rect))
    }

    /** The tapped area [id] taken away; the others stay. */
    fun removeBlur(id: Long) {
        if (!frozen()) change(edits.withoutBlur(id))
    }

    /** Takes back the last stroke; nothing when there is none. */
    fun undo() {
        if (!frozen()) change(edits.undoStroke())
    }

    fun selectWidth(width: PenWidth) {
        if (!frozen()) penWidth = width
    }

    fun selectColour(colour: PenColour) {
        if (!frozen()) penColour = colour
    }

    /**
     * The edits went into the stored capture (a send flattened them and then failed): the list starts empty again so a
     * retry cannot flatten them a second time. Not frozen — it runs right after the failed send unfroze.
     */
    fun commitConsumed() {
        tool = EditTool.None
        selectedText = null
        fieldOpen = false
        blurFailed = false
        blurNoFaces = false
        if (blurOn) {
            blurOn = false
            blurGeneration++
        }
        change(PhotoEdits.None)
    }

    private fun change(next: PhotoEdits) {
        edits = next
        CameraEditProbe.report(next)
    }
}

/**
 * How a send came out ([result]) for the review: Enqueued leaves it ([onSent]); a failure puts its line on the sheet
 * and, when the send had already flattened the edits into the stored capture, has [edits] forget them and asks
 * [reload] for the preview to be read again — a retry then sends none and never draws them twice.
 */
internal fun CameraSendState.settle(
    result: CaptureSendResult,
    edits: CameraEditState,
    onSent: () -> Unit,
    reload: () -> Unit,
) {
    when (result.outcome) {
        CaptureSendOutcome.Enqueued -> onSent()
        CaptureSendOutcome.TooLarge -> failed(CameraSendProblem.TooLarge)
        CaptureSendOutcome.Failed -> failed(CameraSendProblem.Failed)
    }
    if (result.outcome != CaptureSendOutcome.Enqueued && result.editsCommitted) {
        edits.commitConsumed()
        reload()
    }
}

/**
 * Test-only observation of the edit list: [onEdits] is null in production and a release build never calls it even if
 * set (the CameraSendVideoProbe pattern). It reports the current list after every change; no control is exposed.
 */
internal object CameraEditProbe {
    var onEdits: ((PhotoEdits) -> Unit)? = null

    /** MSGR-11.259: told once per draw of a preview layer, so a test counts the paint work a drag causes. */
    var onPreviewPaint: ((PreviewPaint) -> Unit)? = null

    fun report(edits: PhotoEdits) {
        if (BuildConfig.DEBUG) onEdits?.invoke(edits)
    }

    fun reportPaint(paint: PreviewPaint) {
        if (BuildConfig.DEBUG) onPreviewPaint?.invoke(paint)
    }
}

/** What one draw of a preview layer painted: [committedStrokes] of the edit list, [livePoints] of the live stroke. */
internal data class PreviewPaint(
    val committedStrokes: Int,
    val livePoints: Int,
)
