package app.msgr.android.calls

import android.content.Context
import app.msgr.core.calls.IceConfig
import app.msgr.core.calls.IceTransportPolicy
import kotlinx.coroutines.suspendCancellableCoroutine
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RTCStatsReport
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import app.msgr.core.content.IceCandidate as WireCandidate
import org.webrtc.IceCandidate as RtcCandidate

/** What the media engine reports back to [CallRuntime]; called on libwebrtc's own threads, so never blocking. */
internal interface CallEngineListener {
    /** A local ICE candidate was gathered: it joins the 100 ms batch. */
    fun onLocalCandidate(candidate: WireCandidate)

    /** The media path failed for good (ICE or DTLS): the call ends with reason failed. */
    fun onMediaFailed()

    /** The peer's video track arrived; the call screen renders it. */
    fun onRemoteVideo(track: VideoTrack)
}

/**
 * One call's media over libwebrtc (MSGR-8.2-ANDROID): ONE process-wide PeerConnectionFactory with the default
 * JavaAudioDeviceModule, and per call a PeerConnection built from the :core [IceConfig] — every TURN URI with its
 * credentials as one ICE server, iceTransportsType RELAY when "Always relay calls" forced it, else ALL. Media is
 * DTLS-SRTP, libwebrtc's default, which is never turned off here; the DTLS fingerprint in each SDP only ever travels
 * inside the Signal-encrypted `call` document.
 *
 * Every call negotiates one audio and one video transceiver (send and receive), so turning the camera on mid-call needs
 * no renegotiation: the front camera (Camera2Enumerator, 720p at 30 fps) opens only while video is on, and its track
 * is attached to the existing sender. Nothing here logs an SDP, a candidate or an audio level.
 */
// detekt TooManyFunctions: the engine is the one adapter between the call runtime and libwebrtc's callback API.
@Suppress("TooManyFunctions")
internal class WebRtcCallEngine(
    private val app: Context,
    config: IceConfig,
    private val listener: CallEngineListener,
) {
    private val factory = factory(app)
    private val peer: PeerConnection =
        checkNotNull(factory.createPeerConnection(rtcConfiguration(config), Observer())) { "no PeerConnection" }
    private val audio: AudioTrack =
        factory.createAudioTrack(AUDIO_TRACK_ID, factory.createAudioSource(MediaConstraints())).also {
            peer.addTrack(it, listOf(STREAM_ID))
        }
    private val videoTransceiver: RtpTransceiver =
        peer.addTransceiver(
            MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,
            RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_RECV, listOf(STREAM_ID)),
        )
    private var camera: Camera? = null
    private val pendingRemote = mutableListOf<RtcCandidate>()
    private var remoteDescriptionSet = false

    /** The local camera track while the camera is on (the self tile renders it), else null. */
    val localVideo: VideoTrack? get() = camera?.track

    /** Creates this device's offer and sets it as the local description; returns its SDP. */
    suspend fun createOffer(): String {
        val offer = awaitCreate { peer.createOffer(it, MediaConstraints()) }
        awaitSet { peer.setLocalDescription(it, offer) }
        return offer.description
    }

    /** Applies the caller's [offerSdp], then creates and sets this device's answer; returns its SDP. */
    suspend fun answer(offerSdp: String): String {
        applyRemote(SessionDescription(SessionDescription.Type.OFFER, offerSdp))
        val answer = awaitCreate { peer.createAnswer(it, MediaConstraints()) }
        awaitSet { peer.setLocalDescription(it, answer) }
        return answer.description
    }

    /** Applies the callee's [answerSdp]. */
    suspend fun applyAnswer(answerSdp: String) {
        applyRemote(SessionDescription(SessionDescription.Type.ANSWER, answerSdp))
    }

    /** Adds the peer's trickled candidates; held until the remote description is set, as libwebrtc requires. */
    @Synchronized
    fun addRemoteCandidates(candidates: List<WireCandidate>) {
        val rtc = candidates.map { RtcCandidate(it.sdpMid, it.sdpMLineIndex, it.candidate) }
        if (remoteDescriptionSet) rtc.forEach(peer::addIceCandidate) else pendingRemote += rtc
    }

    /** Mutes or unmutes the microphone track (the device stays open; nothing is sent while muted). */
    fun setMuted(muted: Boolean) {
        audio.setEnabled(!muted)
    }

    /** Opens the front camera (720p, 30 fps) and sends it, or stops and releases it. */
    fun setCamera(on: Boolean) {
        if (on == (camera != null)) return
        val sender = videoTransceiver.sender
        if (on) {
            val opened = Camera.open(app, factory) ?: return
            camera = opened
            sender.setTrack(opened.track, false)
        } else {
            sender.setTrack(null, false)
            camera?.close()
            camera = null
        }
    }

    /** One stats snapshot, delivered on libwebrtc's thread: audio levels for "speaking", and the debug log. */
    fun stats(onReport: (RTCStatsReport) -> Unit) {
        peer.getStats { report -> onReport(report) }
    }

    /** Ends the call's media: camera, tracks and the PeerConnection. The process-wide factory stays. */
    fun close() {
        setCamera(false)
        peer.close()
        peer.dispose()
    }

    private suspend fun applyRemote(description: SessionDescription) {
        awaitSet { peer.setRemoteDescription(it, description) }
        val held =
            synchronized(this) {
                remoteDescriptionSet = true
                pendingRemote.toList().also { pendingRemote.clear() }
            }
        held.forEach(peer::addIceCandidate)
    }

    private inner class Observer : PeerConnection.Observer {
        override fun onIceCandidate(candidate: RtcCandidate) {
            listener.onLocalCandidate(WireCandidate(candidate.sdpMid.orEmpty(), candidate.sdpMLineIndex, candidate.sdp))
        }

        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
            if (newState == PeerConnection.PeerConnectionState.FAILED) listener.onMediaFailed()
        }

        override fun onTrack(transceiver: RtpTransceiver) {
            (transceiver.receiver.track() as? VideoTrack)?.let(listener::onRemoteVideo)
        }

        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit

        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit

        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit

        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit

        override fun onIceCandidatesRemoved(candidates: Array<out RtcCandidate>) = Unit

        override fun onAddStream(stream: MediaStream) = Unit

        override fun onRemoveStream(stream: MediaStream) = Unit

        override fun onDataChannel(channel: DataChannel) = Unit

        override fun onRenegotiationNeeded() = Unit
    }

    /** The front camera's capture pipeline; [open] returns null on a device without a usable front camera. */
    private class Camera(
        private val capturer: CameraVideoCapturer,
        private val helper: SurfaceTextureHelper,
        private val source: VideoSource,
        val track: VideoTrack,
    ) {
        fun close() {
            try {
                capturer.stopCapture()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            capturer.dispose()
            helper.dispose()
            track.dispose()
            source.dispose()
        }

        companion object {
            // detekt ReturnCount: two guard clauses, one per piece of camera hardware that may be missing.
            @Suppress("ReturnCount")
            fun open(
                app: Context,
                factory: PeerConnectionFactory,
            ): Camera? {
                val enumerator = Camera2Enumerator(app)
                val front = enumerator.deviceNames.firstOrNull(enumerator::isFrontFacing) ?: return null
                val capturer = enumerator.createCapturer(front, null) ?: return null
                val helper = SurfaceTextureHelper.create(CAPTURE_THREAD, eglBase.eglBaseContext)
                val source = factory.createVideoSource(capturer.isScreencast)
                capturer.initialize(helper, app, source.capturerObserver)
                capturer.startCapture(CAPTURE_WIDTH, CAPTURE_HEIGHT, CAPTURE_FPS)
                return Camera(capturer, helper, source, factory.createVideoTrack(VIDEO_TRACK_ID, source))
            }
        }
    }

    /** The process-wide libwebrtc state: one factory, one EGL context shared by capture and every renderer. */
    companion object {
        private const val STREAM_ID = "msgr"
        private const val AUDIO_TRACK_ID = "msgr-audio"
        private const val VIDEO_TRACK_ID = "msgr-video"
        private const val CAPTURE_THREAD = "msgr-camera"

        /** 720p at 30 fps from the front camera. */
        private const val CAPTURE_WIDTH = 1280
        private const val CAPTURE_HEIGHT = 720
        private const val CAPTURE_FPS = 30

        /** The EGL context the camera and the call screen's renderers share. */
        val eglBase: EglBase by lazy { EglBase.create() }

        @Volatile
        private var shared: PeerConnectionFactory? = null

        /** The ONE PeerConnectionFactory, built on first use with the default JavaAudioDeviceModule. */
        @Synchronized
        private fun factory(app: Context): PeerConnectionFactory = shared ?: run {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(app).createInitializationOptions(),
            )
            PeerConnectionFactory
                .builder()
                .setAudioDeviceModule(JavaAudioDeviceModule.builder(app).createAudioDeviceModule())
                .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
                .createPeerConnectionFactory()
                .also { shared = it }
        }

        /** [config] as libwebrtc's RTCConfiguration: one ICE server with every TURN URI, RELAY or ALL. */
        fun rtcConfiguration(config: IceConfig): PeerConnection.RTCConfiguration {
            val server =
                PeerConnection.IceServer
                    .builder(config.uris)
                    .setUsername(config.username)
                    .setPassword(config.password)
                    .createIceServer()
            return PeerConnection.RTCConfiguration(listOf(server)).apply {
                sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                iceTransportsType =
                    when (config.transportPolicy) {
                        IceTransportPolicy.Relay -> PeerConnection.IceTransportsType.RELAY
                        IceTransportPolicy.All -> PeerConnection.IceTransportsType.ALL
                    }
                continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            }
        }
    }
}

/** Why a libwebrtc SDP step failed; the message is libwebrtc's own and is never logged. */
internal class SdpException(
    message: String,
) : Exception(message)

/** Starts one libwebrtc SDP step with the observer that resumes the caller. */
private typealias SdpStep = (SdpObserver) -> Unit

private suspend fun awaitCreate(start: SdpStep): SessionDescription = suspendCancellableCoroutine { cont ->
    start(
        object : SdpObserver {
            override fun onCreateSuccess(description: SessionDescription) = cont.resume(description)

            override fun onCreateFailure(error: String) = cont.resumeWithException(SdpException(error))

            override fun onSetSuccess() = Unit

            override fun onSetFailure(error: String) = Unit
        },
    )
}

private suspend fun awaitSet(start: SdpStep): Unit = suspendCancellableCoroutine { cont ->
    start(
        object : SdpObserver {
            override fun onSetSuccess() = cont.resume(Unit)

            override fun onSetFailure(error: String) = cont.resumeWithException(SdpException(error))

            override fun onCreateSuccess(description: SessionDescription) = Unit

            override fun onCreateFailure(error: String) = Unit
        },
    )
}
