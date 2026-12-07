package app.msgr.core.camera

import kotlin.math.abs
import kotlin.math.pow

/** Which camera the viewfinder shows (MSGR-31.3-ANDROID); the camera opens on [REAR]. */
enum class Lens {
    REAR,
    FRONT,
    ;

    /** The other lens: what "Switch to front/rear camera" binds. */
    fun flipped(): Lens = if (this == REAR) FRONT else REAR
}

/** Photo / Video, the control area's switch: Photo takes a photo on a tap; Video records (MSGR-31.5-ANDROID). */
enum class CaptureMode {
    PHOTO,
    VIDEO,
}

/**
 * The flash setting the top row cycles: Auto fires only in low light, On on every photo, Off never. [key] is the
 * stored form (a device-local setting, MSGR-31.3-ANDROID) and [word] what the flash button shows beside its icon.
 */
enum class FlashMode(
    val key: String,
    val word: String,
) {
    AUTO("auto", "Auto"),
    ON("on", "On"),
    OFF("off", "Off"),
    ;

    /** The next mode in the Auto → On → Off → Auto cycle. */
    fun next(): FlashMode = entries[(ordinal + 1) % entries.size]

    /** Reads a stored [key] back; a missing or unknown one is the default, Auto. */
    companion object {
        fun fromKey(key: String?): FlashMode = entries.firstOrNull { it.key == key } ?: AUTO
    }
}

/** The zoom ratios the bound lens supports (CameraX's ZoomState min/max). */
data class ZoomRange(
    val min: Float,
    val max: Float,
) {
    /** [ratio] held inside the range: a pinch never asks the lens for a ratio it cannot do. */
    fun clamp(ratio: Float): Float = ratio.coerceIn(min, max)
}

/** One zoom pill: its [ratio], the artboard's [label] (".5", "1×", "2") and the [spoken] name ("0.5×"). */
data class ZoomStop(
    val ratio: Float,
    val label: String,
    val spoken: String,
)

/** The artboard's zoom pills, kept to the stops the bound lens can actually do. Pure JVM, so it tests off device. */
object ZoomPills {
    /** Every stop the artboard draws, in its order. */
    val STOPS: List<ZoomStop> =
        listOf(
            ZoomStop(0.5f, ".5", "0.5×"),
            ZoomStop(1.0f, "1×", "1×"),
            ZoomStop(2.0f, "2", "2×"),
        )

    /** CameraX reports its ratios as floats; a range a hair inside a stop still offers it. */
    private const val EPSILON = 0.001f

    /** The stops inside [range] (a 1.0–4.0 lens has no .5 pill). */
    fun of(range: ZoomRange): List<ZoomStop> = STOPS.filter { range.offers(it.ratio) }

    private fun ZoomRange.offers(ratio: Float): Boolean = ratio >= min - EPSILON && ratio <= max + EPSILON

    /** The pill drawn checked for the current [ratio]: the nearest stop, so a pinch between stops still marks one. */
    fun selected(
        stops: List<ZoomStop>,
        ratio: Float,
    ): ZoomStop? = stops.minByOrNull { abs(it.ratio - ratio) }
}

/**
 * What the camera screen shows and binds: lens, zoom ratio, mode, flash and the rule-of-thirds grid. [initial] is
 * the rear lens at 1× in Photo mode (AC1), seeded with the device's stored flash and grid choices.
 */
data class CameraState(
    val lens: Lens,
    val zoomRatio: Float,
    val mode: CaptureMode,
    val flash: FlashMode,
    val grid: Boolean,
) {
    /** Flash to the next mode of the cycle. */
    fun cycleFlash(): CameraState = copy(flash = flash.next())

    /** The grid overlay on/off. */
    fun toggleGrid(): CameraState = copy(grid = !grid)

    /**
     * Photo / Video (MSGR-31.5-ANDROID). Refused (unchanged) while [recording]: switching never discards a capture in
     * progress.
     */
    fun withMode(
        mode: CaptureMode,
        recording: Boolean = false,
    ): CameraState = if (recording) this else copy(mode = mode)

    /** The other lens, which starts at 1× like the first. */
    fun flip(): CameraState = copy(lens = lens.flipped(), zoomRatio = DEFAULT_ZOOM)

    /** Zoom to [ratio], clamped into [range]. */
    fun zoomTo(
        ratio: Float,
        range: ZoomRange,
    ): CameraState = copy(zoomRatio = range.clamp(ratio))

    /** The opening state. */
    companion object {
        const val DEFAULT_ZOOM = 1.0f

        fun initial(
            flash: FlashMode = FlashMode.AUTO,
            grid: Boolean = false,
        ): CameraState = CameraState(Lens.REAR, DEFAULT_ZOOM, CaptureMode.PHOTO, flash, grid)
    }
}

/** The front lens has no flash unit: it lights the face with a full-screen white flash instead. */
object ScreenFlash {
    /** True when a photo on [lens] with [flash] uses the white screen flash; Auto only when [lowLight]. */
    fun fires(
        lens: Lens,
        flash: FlashMode,
        lowLight: Boolean,
    ): Boolean = lens == Lens.FRONT &&
        when (flash) {
            FlashMode.ON -> true
            FlashMode.AUTO -> lowLight
            FlashMode.OFF -> false
        }
}

/**
 * Whether the scene is dark enough for Flash Auto on the front lens, read from the exposure the camera's auto-exposure
 * chose for the live preview: its EV100 = log2(N² / t) - log2(ISO / 100) below [THRESHOLD_EV100] (a dim interior).
 * A frame with no exposure reading yet is not low light, so Auto then takes the photo without the white screen.
 */
object LowLight {
    /** EV100 under which a scene counts as low light: 5 is a dimly lit room. */
    const val THRESHOLD_EV100 = 5.0

    /** The f-number assumed when a frame reports none (typical of phone front cameras). */
    const val DEFAULT_APERTURE = 2.0

    private const val NANOS_PER_SECOND = 1_000_000_000.0
    private const val BASE_ISO = 100.0

    /** True when a frame metered at [iso] for [exposureNs] through f/[aperture] is below [THRESHOLD_EV100]. */
    fun of(
        iso: Int?,
        exposureNs: Long?,
        aperture: Float?,
    ): Boolean {
        val sensitivity = iso?.takeIf { it > 0 }
        val nanos = exposureNs?.takeIf { it > 0L }
        if (sensitivity == null || nanos == null) return false
        val n = aperture?.takeIf { it > 0f }?.toDouble() ?: DEFAULT_APERTURE
        val seconds = nanos / NANOS_PER_SECOND
        // EV100 < T  <=>  N² · 100 < 2^T · t · ISO: compared as a product, so the boundary is exact.
        return n * n * BASE_ISO < 2.0.pow(THRESHOLD_EV100) * seconds * sensitivity
    }
}

/** A point on the viewfinder, in its own pixels. */
data class FocusPoint(
    val x: Float,
    val y: Float,
)

/** The focus square's state: none yet, a tap's metering (shown for [FocusRules.SHOWN_MS]), or a long press's lock. */
sealed interface Focus {
    /** Nothing tapped. */
    data object Idle : Focus

    /** A tap at [point] at [tappedAt] (ms on the caller's clock). */
    data class Metering(
        val point: FocusPoint,
        val tappedAt: Long,
    ) : Focus

    /** A long press at [point]: focus and exposure stay locked until the next tap. */
    data class Locked(
        val point: FocusPoint,
    ) : Focus
}

/**
 * Tap-to-focus: a tap shows the 78 dp square for one second; a long press locks focus and exposure (and keeps the
 * square) until the next tap. Timer expiry and the explicit lock are distinct states, on an injected clock.
 */
object FocusRules {
    const val SHOWN_MS = 1_000L

    fun tap(
        point: FocusPoint,
        now: Long,
    ): Focus = Focus.Metering(point, now)

    fun longPress(point: FocusPoint): Focus = Focus.Locked(point)

    /** Where the square is drawn at [now], or null when it is not. */
    fun shownAt(
        focus: Focus,
        now: Long,
    ): FocusPoint? = when (focus) {
        Focus.Idle -> null
        is Focus.Locked -> focus.point
        is Focus.Metering -> focus.point.takeIf { now - focus.tappedAt < SHOWN_MS }
    }

    /** How long after [now] the square goes (0 = already gone); null when no timer runs. */
    fun hideAfter(
        focus: Focus,
        now: Long,
    ): Long? = (focus as? Focus.Metering)?.let { (it.tappedAt + SHOWN_MS - now).coerceAtLeast(0L) }
}
