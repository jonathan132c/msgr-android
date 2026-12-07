package app.msgr.core.camera

import java.util.Locale
import kotlin.math.pow

/**
 * The video recorder's limits (MSGR-31.5-ANDROID): at most 1080p ([MAX_QUALITY], CameraX's Quality.FHD) at a target
 * of [TARGET_BITRATE] bits per second, so a [LIMIT_MS] clip (60 s x 10 Mbit/s = 75 MiB) fits under the relay's
 * 100 MiB attachment cap. Pure JVM, so :app's Recorder builder and its unit test read the same numbers.
 */
object VideoSpec {
    /** The longest clip: recording stops by itself at 01:00. */
    const val LIMIT_MS = 60_000L

    /** When "10 seconds left" is announced: 00:50. */
    const val WARN_AT_MS = 50_000L

    /** The quality ceiling's name, CameraX's Quality.FHD (1080p); lower qualities are the only fallback. */
    const val MAX_QUALITY = "FHD"

    /** The ceiling's frame height in pixels. */
    const val MAX_HEIGHT = 1080

    /** The highest bitrate a clip may be encoded at: 10 Mbit/s. */
    const val MAX_BITRATE = 10_000_000

    /** The bitrate asked of the encoder. */
    const val TARGET_BITRATE = 10_000_000

    /** True when a configuration of [height] pixels at [bitrate] bit/s stays inside the spec. */
    fun admits(
        height: Int,
        bitrate: Int,
    ): Boolean = height in 1..MAX_HEIGHT && bitrate in 1..MAX_BITRATE
}

/** How a recording was started: a Video-mode tap, or holding the shutter in Photo mode. */
enum class RecordingTrigger {
    TAP,
    HOLD,
}

/**
 * Why a recording ended. Every reason keeps what was captured; they are distinct so the one-minute limit, an explicit
 * stop, a hold's release and the app leaving the foreground (an incoming call, Home, the screen locking) never read
 * as one another.
 */
enum class StopReason {
    TAP,
    HOLD_RELEASE,
    LIMIT,
    LIFECYCLE,
}

/** What the status line's live region announces, in the order a recording produces them. */
enum class RecordingAnnouncement {
    STARTED,
    TEN_SECONDS_LEFT,
    STOPPED,
}

/** The recorder's state: nothing, a recording since [startedAt] (ms on the controller's clock), or stopped. */
sealed interface Recording {
    data object Idle : Recording

    /** In progress: [audio] is false when RECORD_AUDIO was refused (the clip records silently). */
    data class Active(
        val startedAt: Long,
        val trigger: RecordingTrigger,
        val audio: Boolean,
    ) : Recording

    /** Ended for [reason] after [elapsedMs]; the clip is kept. */
    data class Stopped(
        val reason: StopReason,
        val elapsedMs: Long,
    ) : Recording
}

/**
 * The recording state machine on an injected [clock] (MSGR-31.5-ANDROID): start, the four ways to stop, a lens flip
 * that keeps the same clip, the one-minute limit (read by [tick]) and the live region's announcement sequence. One
 * recording opens ONE output; a flip never opens a second ([outputs] counts them). Main-thread use. Pure JVM, so every
 * timing rule tests without an emulator or a real minute.
 */
class RecordingController(
    private val clock: () -> Long,
) {
    var state: Recording = Recording.Idle
        private set

    /** How many outputs (files) recordings have opened: one per start, never one per flip. */
    var outputs: Int = 0
        private set

    private val announced = mutableListOf<RecordingAnnouncement>()

    /** Every announcement so far, oldest first. */
    val announcements: List<RecordingAnnouncement> get() = announced.toList()

    /** The latest announcement, what the live region reads now; null before any recording. */
    val latest: RecordingAnnouncement? get() = announced.lastOrNull()

    val recording: Boolean get() = state is Recording.Active

    /** Starts a recording; false (and nothing changes) while one is already running. */
    fun start(
        trigger: RecordingTrigger,
        audio: Boolean,
    ): Boolean {
        if (recording) return false
        state = Recording.Active(clock(), trigger, audio)
        outputs += 1
        announced += RecordingAnnouncement.STARTED
        return true
    }

    /** A Video-mode tap on the recording shutter. */
    fun tapStop(): Recording.Stopped? = stop(StopReason.TAP)

    /** The finger lifted after a Photo-mode hold. */
    fun release(): Recording.Stopped? = stop(StopReason.HOLD_RELEASE)

    /** The lifecycle went to ON_STOP (incoming call, background, screen lock); nothing while idle. */
    fun onLifecycleStop(): Recording.Stopped? = stop(StopReason.LIFECYCLE)

    /** A lens flip: the recording, if any, continues into the same output. True while one is running. */
    fun onFlip(): Boolean = recording

    /** Milliseconds recorded so far (capped at the limit); 0 when not recording. */
    fun elapsed(): Long {
        val active = state as? Recording.Active ?: return 0L
        return (clock() - active.startedAt).coerceIn(0L, VideoSpec.LIMIT_MS)
    }

    /**
     * Reads the clock: announces "10 seconds left" once at [VideoSpec.WARN_AT_MS] and stops at [VideoSpec.LIMIT_MS]
     * (returning the stop); otherwise null. Call it at least once a second while recording.
     */
    fun tick(): Recording.Stopped? {
        val active = state as? Recording.Active ?: return null
        val elapsed = clock() - active.startedAt
        if (elapsed >= VideoSpec.WARN_AT_MS && RecordingAnnouncement.TEN_SECONDS_LEFT !in sinceStart()) {
            announced += RecordingAnnouncement.TEN_SECONDS_LEFT
        }
        return if (elapsed >= VideoSpec.LIMIT_MS) stop(StopReason.LIMIT) else null
    }

    /** How long until the next [tick] can change something: the next whole second, the warning or the limit. */
    fun untilNextTick(): Long? {
        val active = state as? Recording.Active ?: return null
        val elapsed = clock() - active.startedAt
        return (SECOND_MS - elapsed % SECOND_MS).coerceIn(1L, SECOND_MS)
    }

    private fun sinceStart(): List<RecordingAnnouncement> = announced.subList(
        announced.lastIndexOf(RecordingAnnouncement.STARTED).coerceAtLeast(0),
        announced.size,
    )

    private fun stop(reason: StopReason): Recording.Stopped? {
        val active = state as? Recording.Active ?: return null
        val stopped = Recording.Stopped(reason, (clock() - active.startedAt).coerceIn(0L, VideoSpec.LIMIT_MS))
        state = stopped
        announced += RecordingAnnouncement.STOPPED
        return stopped
    }

    private companion object {
        const val SECOND_MS = 1_000L
    }
}

/** The status line's elapsed / limit timer, "00:07 / 01:00". */
object RecordingTimer {
    private const val SECONDS_PER_MINUTE = 60

    /** [elapsedMs] (whole seconds, capped at the limit) over the limit, both mm:ss. */
    fun label(elapsedMs: Long): String {
        val elapsed = mmss(elapsedMs.coerceIn(0L, VideoSpec.LIMIT_MS))
        return "$elapsed / ${mmss(VideoSpec.LIMIT_MS)}"
    }

    private const val MS_PER_SECOND = 1_000L

    // Locale.ROOT: the timer is always ASCII digits, as the design draws it in JetBrains Mono.
    private fun mmss(ms: Long): String {
        val seconds = (ms / MS_PER_SECOND).toInt()
        val minutes = seconds / SECONDS_PER_MINUTE
        return String.format(Locale.ROOT, "%02d:%02d", minutes, seconds % SECONDS_PER_MINUTE)
    }
}

/**
 * Dragging up while holding the shutter zooms in (Photo mode's hold to record): every [doublingPx] of upward travel
 * doubles the ratio the hold started at; dragging back down returns to it, never below. The caller clamps to the lens.
 */
object HoldZoom {
    fun ratio(
        startRatio: Float,
        upPx: Float,
        doublingPx: Float,
    ): Float {
        if (doublingPx <= 0f || upPx <= 0f) return startRatio
        return startRatio * 2f.pow(upPx / doublingPx)
    }
}
