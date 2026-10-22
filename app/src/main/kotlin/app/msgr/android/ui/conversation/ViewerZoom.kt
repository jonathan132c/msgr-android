package app.msgr.android.ui.conversation

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center

/**
 * The image viewer's zoom and pan (MSGR-5.8-ANDROID) as a plain value, so its rules test on the JVM without an emulator
 * (ViewerZoomTest). [scale] is the image's scale about the viewport's centre (1 = fitted, as first shown) and [offset]
 * its translation in px after scaling — exactly what the viewer hands to graphicsLayer. The image never shrinks below
 * fitted, never zooms past [MAX_SCALE], and never pans further than the scaled viewport reaches, so a pan can not lose
 * the image off screen; at 1x there is nothing to pan.
 */
internal data class ViewerZoom(
    val scale: Float = MIN_SCALE,
    val offset: Offset = Offset.Zero,
) {
    /** True once the image is larger than fitted: a double tap then resets instead of zooming in. */
    val zoomed: Boolean get() = scale > MIN_SCALE

    /**
     * One pinch or drag frame over a [viewport]: [zoom] (the frame's scale factor) about [centroid] (viewport px), then
     * [pan]. The point under the fingers stays under them while the scale changes; the result is clamped.
     */
    fun transformed(
        viewport: Size,
        centroid: Offset,
        pan: Offset,
        zoom: Float,
    ): ViewerZoom {
        val next = (scale * zoom).coerceIn(MIN_SCALE, MAX_SCALE)
        val focus = centroid - viewport.center
        val moved = focus - (focus - offset) * (next / scale) + pan
        return ViewerZoom(next, clamp(moved, next, viewport))
    }

    /** A double tap at [tap]: zoom to [DOUBLE_TAP_SCALE] around it from fitted, or back to fitted when zoomed. */
    fun toggled(
        viewport: Size,
        tap: Offset,
    ): ViewerZoom = if (zoomed) RESET else transformed(viewport, tap, Offset.Zero, DOUBLE_TAP_SCALE / scale)

    /** The accessibility "Zoom in" / "Zoom out" actions: [factor] about the viewport's centre. */
    fun stepped(
        viewport: Size,
        factor: Float,
    ): ViewerZoom = transformed(viewport, viewport.center, Offset.Zero, factor)

    /** The limits and the fitted state. */
    companion object {
        /** Fitted: the whole image in the viewport. */
        const val MIN_SCALE = 1f

        /** The closest a pinch may zoom. */
        const val MAX_SCALE = 5f

        /** Where a double tap from fitted zooms to. */
        const val DOUBLE_TAP_SCALE = 2.5f

        /** One accessibility zoom step. */
        const val STEP = 1.5f

        /** Fitted and centred: how the viewer opens, and what a reset returns to. */
        val RESET = ViewerZoom()

        /** [offset] held so the image scaled by [scale] still covers the [viewport] it started in. */
        fun clamp(
            offset: Offset,
            scale: Float,
            viewport: Size,
        ): Offset {
            // Fitted is exactly centred (and never a negative zero, which an Offset does not equal Offset.Zero).
            if (scale <= MIN_SCALE) return Offset.Zero
            val maxX = viewport.width * (scale - MIN_SCALE) / 2f
            val maxY = viewport.height * (scale - MIN_SCALE) / 2f
            return Offset(offset.x.coerceIn(-maxX, maxX), offset.y.coerceIn(-maxY, maxY))
        }
    }
}
