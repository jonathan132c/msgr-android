package app.msgr.android.ui.camera

import app.msgr.core.camera.FlattenPlan

/**
 * Where an image or a video frame sits in its preview area (MSGR-31.23-ANDROID): its [left] and [top] corner in pixels,
 * the scale [fit] from [plan]'s output pixels to the screen, and the upright source's [shortEdge] (what a text item's
 * size is a fraction of). One geometry for the photo's preview and the clip's overlay.
 */
internal class TextPlacement(
    val left: Float,
    val top: Float,
    val fit: Float,
    val plan: FlattenPlan,
    val shortEdge: Float,
)
