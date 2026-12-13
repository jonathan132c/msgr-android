package app.msgr.core.attachments

import kotlin.math.max
import kotlin.math.min

/** A video frame size in pixels, as coded (before any rotation hint is applied). */
data class VideoSize(
    val width: Int,
    val height: Int,
)

/**
 * The size a camera clip is sent at with HD off (MSGR-31.19-ANDROID; MSGR-31.7's [CaptureQuality.Original] skips it):
 * at most 1280x720 — the long edge at most [LONG_EDGE], the short edge at most [SHORT_EDGE], whichever way the frame
 * is coded. Pure, so the rule is
 * JVM-tested and the :app transcoder only carries it out.
 */
object StandardVideoSize {
    const val LONG_EDGE = 1280
    const val SHORT_EDGE = 720

    /**
     * The size a [width] x [height] clip is scaled to, keeping its aspect ratio with both edges even (an encoder's
     * requirement); null when it already fits, so it is sent as it is (re-muxed only).
     */
    fun fit(
        width: Int,
        height: Int,
    ): VideoSize? {
        require(width > 0 && height > 0) { "video size ${width}x$height" }
        val long = max(width, height)
        val short = min(width, height)
        if (long <= LONG_EDGE && short <= SHORT_EDGE) return null
        val scale = min(LONG_EDGE.toDouble() / long, SHORT_EDGE.toDouble() / short)
        return VideoSize(even(width * scale), even(height * scale))
    }

    private fun even(edge: Double): Int = max(2, edge.toInt() / 2 * 2)
}
