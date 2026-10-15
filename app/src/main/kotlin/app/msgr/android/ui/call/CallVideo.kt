package app.msgr.android.ui.call

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.viewinterop.AndroidView
import app.msgr.android.calls.WebRtcCallEngine
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

/**
 * One video track in a call tile (MSGR-8.2-ANDROID): a SurfaceViewRenderer on the engine's shared EGL context, drawn
 * only once its first frame arrived — until then the tile's initials show through. [mirror] for this device's own
 * front camera. The renderer is released when the tile leaves, and is a secure surface (no screenshots of the video).
 */
@Composable
internal fun VideoTile(
    track: VideoTrack,
    mirror: Boolean,
) {
    var rendering by remember(track) { mutableStateOf(false) }
    var renderer by remember { mutableStateOf<SurfaceViewRenderer?>(null) }
    AndroidView(
        modifier = Modifier.fillMaxSize().alpha(if (rendering) 1f else 0f),
        factory = { context ->
            SurfaceViewRenderer(context).apply {
                init(
                    WebRtcCallEngine.eglBase.eglBaseContext,
                    object : RendererCommon.RendererEvents {
                        override fun onFirstFrameRendered() {
                            post { rendering = true }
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
}
