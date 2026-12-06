package app.msgr.android.ui.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.OptIn
import androidx.camera.core.Camera
import androidx.camera.video.ExperimentalPersistentRecording
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import app.msgr.android.R
import app.msgr.android.attachments.CaptureStore
import app.msgr.android.log.MsgrLogger
import app.msgr.core.camera.Lens
import app.msgr.core.camera.VideoSpec
import java.io.File

/**
 * The Recorder's configuration (MSGR-31.5-ANDROID), from :core's [VideoSpec]: Quality.FHD (1080p) preferred, and only
 * LOWER qualities as the fallback, so a clip is never above 1080p; a 10 Mbit/s target bitrate, so 60 s fits under the
 * relay's 100 MiB attachment cap; and the output itself bounded in size and duration ([outputOptions]).
 */
internal object RecorderConfig {
    /** The preferred quality: the spec's ceiling. */
    val preferred: Quality = Quality.FHD

    /** Where a lens without FHD falls back: strictly lower qualities, never higher. */
    val fallback: FallbackStrategy = FallbackStrategy.lowerQualityThan(Quality.FHD)

    val selector: QualitySelector = QualitySelector.from(preferred, fallback)

    /** Room under the store's cap for what follows the limit check: the MP4's index written at finalize. */
    private const val SIZE_HEADROOM_BYTES = 1L * 1024 * 1024

    /**
     * The recorder's own file-size bound: [CaptureStore.VIDEO_MAX_BYTES] less [SIZE_HEADROOM_BYTES], so a clip the
     * recorder stopped at its limit is always sealed, never refused by the store's cap after encrypting it.
     */
    const val FILE_SIZE_LIMIT_BYTES = CaptureStore.VIDEO_MAX_BYTES - SIZE_HEADROOM_BYTES

    /** A Recorder built with [selector] and [VideoSpec.TARGET_BITRATE]. */
    fun recorder(): Recorder = Recorder.Builder()
        .setQualitySelector(selector)
        .setTargetVideoEncodingBitRate(VideoSpec.TARGET_BITRATE)
        .build()

    /**
     * The output into [file], bounded by the recorder itself: at most [FILE_SIZE_LIMIT_BYTES] and [VideoSpec.LIMIT_MS]
     * (a bitrate target is not a cap). Reaching either finalizes a kept clip (CameraVideo's KEPT_ERRORS).
     */
    fun outputOptions(file: File): FileOutputOptions = FileOutputOptions.Builder(file)
        .setFileSizeLimit(FILE_SIZE_LIMIT_BYTES)
        .setDurationLimitMillis(VideoSpec.LIMIT_MS)
        .build()
}

/**
 * The audio gate of a recording (MSGR-31.5-ANDROID): [pending] gets [enable] (CameraX's withAudioEnabled) only when
 * RECORD_AUDIO is [granted]; refused, the clip records silently and the status line says so ([statusLine]).
 */
internal object RecordingAudio {
    fun <T> gate(
        pending: T,
        granted: Boolean,
        enable: (T) -> T,
    ): T = if (granted) enable(pending) else pending

    /** The status line's extra words for a recording: "Recording without sound" when it has no audio, else none. */
    fun statusLine(audio: Boolean): Int? = if (audio) null else R.string.camera_recording_no_sound
}

/**
 * CameraX VideoCapture over [RecorderConfig]'s Recorder, bound beside Preview + ImageCapture by [CameraXSession]. A
 * recording is PERSISTENT (CameraX 1.5's asPersistentRecording), so rebinding the use case to the other lens (a flip)
 * continues the same recording into the same file. The output is the capture store's short-lived temp file (see
 * CaptureStore.videoTemp); the route seals it into the encrypted store at once. The flash acts as a torch while
 * recording on the rear lens. Main thread only. A thin adapter: every timing and state rule is :core's.
 */
internal class CameraVideo(
    private val context: Context,
) {
    val useCase: VideoCapture<Recorder> = VideoCapture.withOutput(RecorderConfig.recorder())
    private var active: Recording? = null
    private var torch = false

    val recording: Boolean get() = active != null

    /**
     * Starts recording into [file], remembering whether the flash should be a [torch] ([applyTorch] turns it on);
     * [onFinalized] (main thread) gets whether the file holds a usable clip.
     */
    // MissingPermission: withAudioEnabled is reached only through RecordingAudio.gate, after the explicit
    // checkSelfPermission(RECORD_AUDIO) below; a refused grant records without audio.
    @SuppressLint("MissingPermission")
    @OptIn(ExperimentalPersistentRecording::class)
    fun start(
        file: File,
        audio: Boolean,
        torch: Boolean,
        onFinalized: (Boolean) -> Unit,
    ) {
        if (active != null) return
        val granted =
            audio &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        val pending = useCase.output.prepareRecording(context, RecorderConfig.outputOptions(file))
        val main = ContextCompat.getMainExecutor(context)
        this.torch = torch
        active =
            RecordingAudio.gate(pending, granted) { it.withAudioEnabled() }
                .asPersistentRecording()
                .start(main) { event ->
                    if (event is VideoRecordEvent.Finalize) {
                        val kept = finalizeKept(event, file)
                        // The event name only: the error code and file path are not logged.
                        if (!kept) MsgrLogger.warn(TAG, "video_record_failed")
                        active = null
                        this.torch = false
                        onFinalized(kept)
                    }
                }
    }

    /** Stops the recording (the Finalize event follows); the torch goes off at once. */
    fun stop(camera: Camera?) {
        val recording = active ?: return
        torch = false
        camera?.cameraControl?.enableTorch(false)
        recording.stop()
    }

    /** The torch on [camera] while recording with flash On on the rear lens; off otherwise (the front has no flash). */
    fun applyTorch(
        camera: Camera?,
        lens: Lens?,
    ) {
        val control = camera?.cameraControl ?: return
        if (camera.cameraInfo.hasFlashUnit()) control.enableTorch(torch && recording && lens == Lens.REAR)
    }

    private fun finalizeKept(
        event: VideoRecordEvent.Finalize,
        file: File,
    ): Boolean {
        // A stop forced by the camera going inactive (ON_STOP) or a size/duration limit still leaves a playable file.
        val error = event.error
        val usable = error == VideoRecordEvent.Finalize.ERROR_NONE || error in KEPT_ERRORS
        return usable && file.length() > 0L
    }

    private companion object {
        const val TAG = "msgr.camera"
        val KEPT_ERRORS =
            setOf(
                VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE,
                VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED,
                VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED,
            )
    }
}
