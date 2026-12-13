package app.msgr.android.ui.camera

import androidx.compose.runtime.getValue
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

/** The toolbar's tools (MSGR-31.22-ANDROID): at most one is on, as the artboard's single `tool` state. */
enum class EditTool { None, Crop, Draw }

/**
 * What the review's edit tools hold between taps (MSGR-31.22-ANDROID): the non-destructive [edits] list over the
 * capture, the [tool] that is on, and the pen. Nothing here touches the stored capture; the list is flattened only
 * when Send is tapped. The route keeps one per capture id, so a Retake, a Discard or a new capture starts empty.
 * Frozen while [frozen] says a send is under way, like the rest of the sheet.
 */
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

    /** Turns [target] on, or off when it already is; a tool replaces the one that was on. Ignored while frozen. */
    fun toggle(target: EditTool) {
        if (!frozen()) tool = if (tool == target) EditTool.None else target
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
