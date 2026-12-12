package app.msgr.core.camera

import kotlin.math.roundToInt

/** A point in output pixels (the flattened image's own pixel grid). */
data class PxPoint(
    val x: Float,
    val y: Float,
)

/** An integer pixel rectangle, [left] inclusive and [right] exclusive. */
data class PxRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/**
 * Where an edit list puts the pixels (MSGR-31.22-ANDROID): the ONE geometry the flattener, the on-screen preview and
 * the touch mapping share, so what the user sees is what is sent. For a [srcW] x [srcH] upright source:
 *
 * - [rotatedW] x [rotatedH] is the source turned by [PhotoEdits.quarterTurns];
 * - [crop] is the integer crop in ROTATED pixels (the whole image when uncropped);
 * - [outputW] x [outputH] is the crop's size, the flattened image's size;
 * - [toOutput] maps a source-normalized point (a stroke's) to output pixels and [toSource] maps back, for touch.
 */
data class FlattenPlan(
    val srcW: Int,
    val srcH: Int,
    val quarterTurns: Int,
    val crop: PxRect,
) {
    val rotatedW: Int get() = if (quarterTurns % 2 == 0) srcW else srcH
    val rotatedH: Int get() = if (quarterTurns % 2 == 0) srcH else srcW
    val outputW: Int get() = crop.width
    val outputH: Int get() = crop.height

    /** The crop as a rectangle normalized in the rotated frame: the seed of a free crop that starts from a preset. */
    val cropRect: NormRect
        get() =
            NormRect(
                crop.left.toFloat() / rotatedW,
                crop.top.toFloat() / rotatedH,
                crop.right.toFloat() / rotatedW,
                crop.bottom.toFloat() / rotatedH,
            )

    /** [p], normalized in the upright source, turned into rotated-frame pixels (before the crop's offset). */
    fun toRotated(p: NormPoint): PxPoint {
        var x = p.x
        var y = p.y
        repeat(quarterTurns) {
            val turnedX = 1f - y
            y = x
            x = turnedX
        }
        return PxPoint(x * rotatedW, y * rotatedH)
    }

    /** Source-normalized [p] in output pixels: rotated, then shifted by the crop's corner. */
    fun toOutput(p: NormPoint): PxPoint {
        val r = toRotated(p)
        return PxPoint(r.x - crop.left, r.y - crop.top)
    }

    /** The inverse of [toOutput]: an output pixel [p] as a source-normalized point (not clamped). */
    fun toSource(p: PxPoint): NormPoint {
        var x = (p.x + crop.left) / rotatedW
        var y = (p.y + crop.top) / rotatedH
        repeat(quarterTurns) {
            // One quarter turn clockwise sent (x,y) to (1-y, x); its inverse sends (x',y') to (y', 1-x').
            val sourceX = y
            y = 1f - x
            x = sourceX
        }
        return NormPoint(x, y)
    }

    companion object {
        /** The plan for a [srcW] x [srcH] upright source under [edits]. */
        fun of(
            srcW: Int,
            srcH: Int,
            edits: PhotoEdits,
        ): FlattenPlan {
            require(srcW > 0 && srcH > 0) { "empty source ${srcW}x$srcH" }
            val turns = edits.quarterTurns
            val w = if (turns % 2 == 0) srcW else srcH
            val h = if (turns % 2 == 0) srcH else srcW
            val crop = edits.crop
            val rect =
                when {
                    crop == null || crop.ratio == CropRatio.Original -> PxRect(0, 0, w, h)
                    crop.ratio == CropRatio.Free -> freeRect(crop.rect ?: NormRect.FULL, w, h)
                    else -> presetRect(crop.ratio, w, h)
                }
            return FlattenPlan(srcW, srcH, turns, rect)
        }

        /**
         * The largest centred rectangle of [ratio] inside [w] x [h]. A fixed ratio's long side follows the image's long
         * side (a portrait photo's 4:3 is 3:4); [CropRatio.Original] and [CropRatio.Free] are the whole image.
         */
        fun presetRect(
            ratio: CropRatio,
            w: Int,
            h: Int,
        ): PxRect {
            if (!ratio.isFixed) return PxRect(0, 0, w, h)
            val landscape = w >= h
            val ratioW = if (landscape) ratio.long else ratio.short
            val ratioH = if (landscape) ratio.short else ratio.long
            // The image is wider than the shape when w/h > ratioW/ratioH: full height, else full width.
            val cropW: Int
            val cropH: Int
            if (w.toLong() * ratioH >= h.toLong() * ratioW) {
                cropH = h
                cropW = (h.toLong() * ratioW / ratioH).toInt().coerceAtLeast(1)
            } else {
                cropW = w
                cropH = (w.toLong() * ratioH / ratioW).toInt().coerceAtLeast(1)
            }
            val left = (w - cropW) / 2
            val top = (h - cropH) / 2
            return PxRect(left, top, left + cropW, top + cropH)
        }

        /** [rect] (clamped into the image) as whole pixels of a [w] x [h] rotated image, at least 1x1. */
        private fun freeRect(
            rect: NormRect,
            w: Int,
            h: Int,
        ): PxRect {
            val left = (rect.left * w).roundToInt().coerceIn(0, w - 1)
            val top = (rect.top * h).roundToInt().coerceIn(0, h - 1)
            val right = (rect.right * w).roundToInt().coerceIn(left + 1, w)
            val bottom = (rect.bottom * h).roundToInt().coerceIn(top + 1, h)
            return PxRect(left, top, right, bottom)
        }
    }
}
