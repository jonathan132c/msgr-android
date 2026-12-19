package app.msgr.android.attachments

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.withClip
import androidx.core.graphics.withMatrix
import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.core.camera.EditEntry
import app.msgr.core.camera.FlattenPlan
import app.msgr.core.camera.PhotoEdits
import app.msgr.core.camera.TextSizing

/**
 * The ONE place an edit list becomes pixels (MSGR-31.22-ANDROID): the review's on-screen preview and the send's
 * flatten both draw through [paint], so what the user sees is what is sent. The geometry is :core's [FlattenPlan];
 * this only walks it with a Canvas. A later edit tool's entry is drawn here too, never beside it.
 */
internal object PhotoEditPainter {
    /**
     * Draws [upright] (the capture turned upright) under [edits] into [canvas], scaled to an [outW] x [outH] area at
     * the canvas origin: the crop's region, turned by the quarter turns, then every blur area (MSGR-31.9-ANDROID,
     * hard-clipped to its own pixels, so nothing outside it changes), then every stroke in the order it was drawn, then
     * every text item ([paintTexts], in [face]): ink and captions stay crisp over a blur. [outW] x [outH] should be
     * [FlattenPlan.outputW] x [FlattenPlan.outputH] of [upright], up to scale. [patches] caches the blurred pixels.
     */
    // detekt LongParameterList: the canvas, the photo and its edits, the output size, the text's face and the cache.
    @Suppress("LongParameterList")
    fun paint(
        canvas: Canvas,
        upright: Bitmap,
        edits: PhotoEdits,
        outW: Int,
        outH: Int,
        face: Typeface,
        patches: BlurPatches = BlurPatches(),
    ) {
        paintScaled(canvas, upright, edits, outW, outH, patches) { plan, shortEdge ->
            paintTexts(this, plan, edits, shortEdge, face)
        }
    }

    /**
     * [paint] without the text items: the photo and its strokes only. The review's committed preview layer draws this
     * and puts the text on its own layer over it ([paintTexts] with the same plan), so a text drag or pinch re-records
     * only the text, never the photo and every stroke.
     */
    // detekt LongParameterList: paint's own parameters without the face.
    @Suppress("LongParameterList")
    fun paintUnderText(
        canvas: Canvas,
        upright: Bitmap,
        edits: PhotoEdits,
        outW: Int,
        outH: Int,
        patches: BlurPatches = BlurPatches(),
    ) {
        paintScaled(canvas, upright, edits, outW, outH, patches) { _, _ -> }
    }

    // detekt LongParameterList: paint's own parameters plus what is drawn last, inside the same clip and scale.
    @Suppress("LongParameterList")
    private fun paintScaled(
        canvas: Canvas,
        upright: Bitmap,
        edits: PhotoEdits,
        outW: Int,
        outH: Int,
        patches: BlurPatches,
        last: Canvas.(FlattenPlan, Float) -> Unit,
    ) {
        val plan = FlattenPlan.of(upright.width, upright.height, edits)
        val scaleX = outW.toFloat() / plan.outputW
        val scaleY = outH.toFloat() / plan.outputH
        val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        // Upright pixel -> rotated pixel -> shifted by the crop's corner -> scaled to the output area.
        val toOutput = turn(plan).apply {
            postTranslate(-plan.crop.left.toFloat(), -plan.crop.top.toFloat())
            postScale(scaleX, scaleY)
        }
        val shortEdge = minOf(upright.width, upright.height).toFloat()
        // One Paint and one Path for every stroke of this call (reset per stroke), not one of each per stroke.
        val pen = StrokePen(Paint(Paint.ANTI_ALIAS_FLAG), Path())
        patches.fit(edits.blurs.size)
        canvas.withClip(0f, 0f, outW.toFloat(), outH.toFloat()) {
            withMatrix(toOutput) {
                drawBitmap(upright, 0f, 0f, bitmapPaint)
                // A preview's patch not cut yet is null: that area shows once ready (never cut on the main thread).
                // A flatten's cache keeps nothing (MSGR-11.278): each area is cut, drawn and recycled in turn.
                edits.blurs.forEach { patches.drawArea(this, bitmapPaint, upright, it.rect) }
            }
            scale(scaleX, scaleY)
            edits.entries.forEach { entry ->
                if (entry is EditEntry.Stroke) drawStroke(this, plan, entry, shortEdge, pen)
            }
            last(plan, shortEdge)
        }
    }

    /**
     * Draws every text item of [edits] into [canvas], whose pixels are [plan]'s OUTPUT pixels (the plain output, or
     * scaled to it by the caller). Each is centred on [FlattenPlan.toOutput] of its source-frame position, upright in
     * the output whatever the quarter turns, as tall as [TextSizing.BASE_FRACTION] x [shortEdge] x its scale — or
     * smaller, so its one line is at most [TextSizing.MAX_WIDTH_FRACTION] of the output's width — in
     * [CameraSendDimens.textInk]. [shortEdge] is the UPRIGHT source's short edge. The ONE text path: the photo's
     * preview and flatten and the video's burn-in overlay all come here.
     */
    fun paintTexts(
        canvas: Canvas,
        plan: FlattenPlan,
        edits: PhotoEdits,
        shortEdge: Float,
        face: Typeface,
    ) {
        val texts = edits.texts
        if (texts.isEmpty()) return
        // One Paint for every item of this call.
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = CameraSendDimens.textInk.toArgb()
            textAlign = Paint.Align.CENTER
            typeface = face
        }
        texts.forEach { entry ->
            val at = plan.toOutput(entry.position)
            paint.textSize = fittedSize(paint, entry, plan, shortEdge)
            val metrics = paint.fontMetrics
            canvas.drawText(entry.text, at.x, baseline(at.y, metrics), paint)
        }
    }

    /**
     * The box [entry] covers in [plan]'s output pixels: what a tap must hit to select it and what the tests read to
     * find its pixels. Measured with the same face and size [paintTexts] draws with.
     */
    fun textBounds(
        entry: EditEntry.Text,
        plan: FlattenPlan,
        shortEdge: Float,
        face: Typeface,
    ): RectF {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face }
        paint.textSize = fittedSize(paint, entry, plan, shortEdge)
        val at = plan.toOutput(entry.position)
        val metrics = paint.fontMetrics
        val base = baseline(at.y, metrics)
        val half = paint.measureText(entry.text) / 2f
        return RectF(at.x - half, base + metrics.ascent, at.x + half, base + metrics.descent)
    }

    /**
     * The text size [paintTexts] and [textBounds] both use: the glyph height ([TextSizing.BASE_FRACTION] x [shortEdge]
     * x the item's scale), scaled down (never up) so the line is at most [TextSizing.MAX_WIDTH_FRACTION] of [plan]'s
     * output width. [paint] carries the face; its size is overwritten.
     */
    private fun fittedSize(
        paint: Paint,
        entry: EditEntry.Text,
        plan: FlattenPlan,
        shortEdge: Float,
    ): Float {
        val wanted = TextSizing.BASE_FRACTION * shortEdge * entry.scale
        paint.textSize = wanted
        val width = paint.measureText(entry.text)
        val room = TextSizing.MAX_WIDTH_FRACTION * plan.outputW
        return if (width <= room) wanted else wanted * room / width
    }

    /** The baseline that puts the glyph box's vertical middle on [centreY]. */
    private fun baseline(
        centreY: Float,
        metrics: Paint.FontMetrics,
    ): Float = centreY - (metrics.ascent + metrics.descent) / 2f

    /**
     * Draws only [stroke], exactly as [paint] draws it among the entries of the edits [plan] was made from (the same
     * clip, scale and pen), without the photo or any other entry (MSGR-11.259). The preview's live stroke goes through
     * here, on its own layer over the committed one, so a drag repaints one stroke, not every stroke ever drawn.
     * [plan] is [FlattenPlan.of] the upright capture and the edits shown, and [outW] x [outH] the output area, as in
     * [paint].
     */
    fun paintStroke(
        canvas: Canvas,
        plan: FlattenPlan,
        stroke: EditEntry.Stroke,
        outW: Int,
        outH: Int,
    ) {
        val scaleX = outW.toFloat() / plan.outputW
        val scaleY = outH.toFloat() / plan.outputH
        val pen = StrokePen(Paint(Paint.ANTI_ALIAS_FLAG), Path())
        canvas.withClip(0f, 0f, outW.toFloat(), outH.toFloat()) {
            scale(scaleX, scaleY)
            drawStroke(this, plan, stroke, minOf(plan.srcW, plan.srcH).toFloat(), pen)
        }
    }

    /** The reusable drawing objects of one [paint] call. */
    private class StrokePen(
        val paint: Paint,
        val path: Path,
    )

    /** The matrix taking an upright pixel to its place in the rotated image (before the crop's offset). */
    private fun turn(plan: FlattenPlan): Matrix = Matrix().apply {
        when (plan.quarterTurns) {
            ONE_TURN -> {
                postRotate(DEGREES_QUARTER)
                postTranslate(plan.srcH.toFloat(), 0f)
            }
            TWO_TURNS -> {
                postRotate(DEGREES_HALF)
                postTranslate(plan.srcW.toFloat(), plan.srcH.toFloat())
            }
            THREE_TURNS -> {
                postRotate(DEGREES_THREE_QUARTERS)
                postTranslate(0f, plan.srcW.toFloat())
            }
        }
    }

    private fun drawStroke(
        canvas: Canvas,
        plan: FlattenPlan,
        stroke: EditEntry.Stroke,
        shortEdge: Float,
        pen: StrokePen,
    ) {
        val width = stroke.width.fraction * shortEdge
        val paint =
            pen.paint.apply {
                color = CameraSendDimens.pen(stroke.colour).toArgb()
                strokeWidth = width
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
        val first = plan.toOutput(stroke.points[0])
        if (stroke.points.size == 1) {
            // A tap draws a dot: a one-point path has no length to stroke.
            paint.style = Paint.Style.FILL
            canvas.drawCircle(first.x, first.y, width / 2f, paint)
            return
        }
        paint.style = Paint.Style.STROKE
        val path = pen.path.apply {
            reset()
            moveTo(first.x, first.y)
        }
        for (i in 1 until stroke.points.size) {
            val p = plan.toOutput(stroke.points[i])
            path.lineTo(p.x, p.y)
        }
        canvas.drawPath(path, paint)
    }

    private const val ONE_TURN = 1
    private const val TWO_TURNS = 2
    private const val THREE_TURNS = 3
    private const val DEGREES_QUARTER = 90f
    private const val DEGREES_HALF = 180f
    private const val DEGREES_THREE_QUARTERS = 270f
}
