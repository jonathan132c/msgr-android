package app.msgr.android.ui.camera

import app.msgr.android.ui.theme.CameraSendDimens
import app.msgr.core.camera.NormRect
import kotlin.math.abs

/** One edge of the Free crop's frame (MSGR-11.259-ANDROID). */
internal enum class CropEdge { Left, Top, Right, Bottom }

/**
 * [rect] with [edge] moved by [delta] (a fraction of the image; positive is right or down). The edge stays inside the
 * image and at least [CameraSendDimens.CROP_MIN_FRACTION] from the opposite edge; [rect] itself comes back when the
 * edge cannot move that way (already at its limit, or the frame is already smaller than the minimum).
 */
internal fun nudgedEdge(
    rect: NormRect,
    edge: CropEdge,
    delta: Float,
): NormRect {
    val current = rect.edge(edge)
    val limits = rect.limits(edge)
    val moved = if (limits.isEmpty()) current else (current + delta).coerceIn(limits)
    // Never against the asked direction (a frame already past its limit is not pushed back out by "move in"), and a
    // move under EDGE_EPSILON is float noise at a limit, not a move.
    val stays = abs(moved - current) <= EDGE_EPSILON || (moved - current) * delta < 0f
    return if (stays) rect else rect.withEdge(edge, moved)
}

private fun NormRect.edge(edge: CropEdge): Float = when (edge) {
    CropEdge.Left -> left
    CropEdge.Top -> top
    CropEdge.Right -> right
    CropEdge.Bottom -> bottom
}

/** Where [edge] may be: inside the image and [CameraSendDimens.CROP_MIN_FRACTION] clear of the opposite edge. */
private fun NormRect.limits(edge: CropEdge): ClosedFloatingPointRange<Float> {
    val min = CameraSendDimens.CROP_MIN_FRACTION
    return when (edge) {
        CropEdge.Left -> 0f..(right - min)
        CropEdge.Top -> 0f..(bottom - min)
        CropEdge.Right -> (left + min)..1f
        CropEdge.Bottom -> (top + min)..1f
    }
}

private fun NormRect.withEdge(
    edge: CropEdge,
    value: Float,
): NormRect = when (edge) {
    CropEdge.Left -> NormRect(value, top, right, bottom)
    CropEdge.Top -> NormRect(left, value, right, bottom)
    CropEdge.Right -> NormRect(left, top, value, bottom)
    CropEdge.Bottom -> NormRect(left, top, right, value)
}

private const val EDGE_EPSILON = 1e-4f
