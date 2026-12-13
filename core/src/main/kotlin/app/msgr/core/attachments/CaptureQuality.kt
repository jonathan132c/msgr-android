package app.msgr.core.attachments

/**
 * The size a camera capture is sent at (MSGR-31.7-ANDROID): [Original] when the review's HD toggle is on, [Standard]
 * (MSGR-5.4's photo edge, [StandardVideoSize]'s 1280x720) when it is off. Pure, so the rule is JVM-tested and the :app
 * strip only carries it out.
 */
enum class CaptureQuality {
    /** HD on: the camera's own resolution, metadata still stripped. */
    Original,

    /** HD off: the standard size. */
    Standard,
    ;

    /**
     * The size a [width] x [height] clip is scaled to, or null to keep it as it is (re-muxed only): [Original] never
     * scales, [Standard] fits [StandardVideoSize].
     */
    fun videoTarget(
        width: Int,
        height: Int,
    ): VideoSize? = when (this) {
        Original -> null
        Standard -> StandardVideoSize.fit(width, height)
    }

    /** What [of] maps to. */
    companion object {
        /** The quality for the send plan's `hd` signal. */
        fun of(hd: Boolean): CaptureQuality = if (hd) Original else Standard
    }
}
