package app.msgr.android.ui.call

import android.os.SystemClock
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.viewinterop.AndroidView
import app.msgr.android.calls.WebRtcCallEngine
import kotlinx.coroutines.delay
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoSink
import org.webrtc.VideoTrack
import java.util.concurrent.atomic.AtomicLong

/**
 * One video track in a call tile (MSGR-8.2-ANDROID): a SurfaceViewRenderer on the engine's shared EGL context, drawn
 * only once its first frame arrived and only while frames keep arriving ([VideoStall]) — otherwise the tile's initials
 * show through, so a peer who turns their camera off is not frozen on their last frame. [mirror] for this device's own
 * front camera. The renderer is released when the tile leaves, and is a secure surface (no screenshots of the video).
 */
@Composable
internal fun VideoTile(
    track: VideoTrack,
    mirror: Boolean,
) {
    var firstFrame by remember(track) { mutableStateOf(false) }
    var live by remember(track) { mutableStateOf(false) }
    var renderer by remember { mutableStateOf<SurfaceViewRenderer?>(null) }
    // Written on libwebrtc's frame thread, read by the check below on the main thread.
    val lastFrameAt = remember(track) { AtomicLong(NO_FRAME) }
    AndroidView(
        modifier = Modifier.fillMaxSize().alpha(if (firstFrame && live) 1f else 0f),
        factory = { context ->
            SurfaceViewRenderer(context).apply {
                // The self tile sits over the full-size remote tile, but two SurfaceViews share one layer behind
                // the window and Compose order does not pick which shows: the self view takes the overlay layer.
                if (mirror) setZOrderMediaOverlay(true)
                init(
                    WebRtcCallEngine.eglBase.eglBaseContext,
                    object : RendererCommon.RendererEvents {
                        override fun onFirstFrameRendered() {
                            post { firstFrame = true }
                        }

                        override fun onFrameResolutionChanged(
                            width: Int,
                            height: Int,
                            rotation: Int,
                        ) = Unit
                    },
                )
                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                setMirror(mirror)
                // A SurfaceView is its own surface: FLAG_SECURE on the window does not cover it, this does.
                setSecure(true)
                renderer = this
            }
        },
        onRelease = { it.release() },
    )
    DisposableEffect(track, renderer) {
        val sink = renderer
        sink?.let(track::addSink)
        onDispose { sink?.let(track::removeSink) }
    }
    // Frames only stop (no signal) when the sender's camera goes off: record each one's arrival time.
    DisposableEffect(track) {
        val frames = VideoSink { lastFrameAt.set(SystemClock.elapsedRealtime()) }
        track.addSink(frames)
        onDispose { track.removeSink(frames) }
    }
    LaunchedEffect(track) {
        while (true) {
            val last = lastFrameAt.get().takeUnless { it == NO_FRAME }
            live = !VideoStall.stalled(last, SystemClock.elapsedRealtime())
            delay(VideoStall.CHECK_MS)
        }
    }
}

private const val NO_FRAME = -1L
