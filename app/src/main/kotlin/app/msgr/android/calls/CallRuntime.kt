package app.msgr.android.calls

import android.content.Context
import app.msgr.android.log.MsgrLogger
import app.msgr.android.messaging.Messaging
import app.msgr.android.net.MsgrHttp
import app.msgr.core.calls.CallEvent
import app.msgr.core.calls.CallIce
import app.msgr.core.calls.CallRecord
import app.msgr.core.calls.CallSignaling
import app.msgr.core.calls.CallSnapshot
import app.msgr.core.calls.CallState
import app.msgr.core.calls.CallStateMachine
import app.msgr.core.calls.IceCandidateBatcher
import app.msgr.core.calls.IceConfig
import app.msgr.core.calls.IceConfigResult
import app.msgr.core.calls.SpeakingDetector
import app.msgr.core.calls.TurnClient
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.content.Content
import app.msgr.core.content.IceCandidate
import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.settings.Settings
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.webrtc.VideoTrack
import java.util.UUID

/** The call as the screen draws it (MSGR-8.2-ANDROID): the machine's snapshot plus the media and display facts. */
data class CallView(
    val call: CallSnapshot = CallSnapshot(),
    val peerTitle: String = "",
    val selfName: String? = null,
    val relayed: Boolean = false,
    val muted: Boolean = false,
    val cameraOn: Boolean = false,
    val localSpeaking: Boolean = false,
    val remoteSpeaking: Boolean = false,
    val remoteVideo: VideoTrack? = null,
    val localVideo: VideoTrack? = null,
    /** True while the caller hears the ringback tone (MSGR-8.9-ANDROID): an outgoing call not yet answered. */
    val ringbackPlaying: Boolean = false,
)

/**
 * The process-wide 1:1 call runtime (MSGR-8.2-ANDROID), built with the messaging runtime: :core's CallStateMachine,
 * signaling and TURN/ICE rules wired to libwebrtc ([WebRtcCallEngine]), the foreground service, the call notification
 * and the call system rows.
 *
 * Threading, as for messaging: every signaling send runs under the one protocol lock ([Messaging.protocolWork], IO, in
 * the order the machine produced them — one consumer drains a FIFO), and the call row is written with
 * [Messaging.storeWork]. The protocol lock is NEVER held during media work: SDP creation, ICE and the camera run on
 * libwebrtc's own threads, outside it; building and closing an engine, opening the camera for a call and making the
 * offer or answer run on IO, never on the screen's Main scope (MSGR-11.33-ANDROID). Time is [clock], advanced by one
 * ticker every [TICK_MS] while a call is in progress (ring timeout, ICE batches, speaking levels). Logs event names
 * only. The caller's ringback tone (MSGR-8.9-ANDROID) follows the machine's state after every transition, stopping
 * on answer before the answer's media is applied, and on every end.
 */
// detekt TooManyFunctions / LongParameterList: the runtime is the call feature's one wiring point for the UI, the
// receiver and the notification actions; each parameter is one collaborator Messaging already built. ReturnCount: start
// and answer are guard-clause sequences, each early return one reason the call cannot proceed.
@Suppress("TooManyFunctions", "LongParameterList", "ReturnCount")
class CallRuntime internal constructor(
    private val app: Context,
    sender: ContentSender,
    private val messages: MessageStore,
    private val settings: Settings,
    private val selfAci: String,
    private val clock: () -> Long,
    private val scope: CoroutineScope,
    /** The caller's ringback tone (MSGR-8.9-ANDROID); instrumented tests pass a recording one. */
    private val ringback: RingbackPlayer = ToneRingbackPlayer(app),
    private val selfName: suspend () -> String?,
) {
    private val signaling = CallSignaling(sender, clock, MsgrLogger)
    private val outgoing = Channel<Pair<String, Content.Call>>(Channel.UNLIMITED)
    private val machine = CallStateMachine(clock, { peer, call -> outgoing.trySend(peer to call) }, MsgrLogger)
    private val ice = CallIce(TurnClient(MsgrHttp, clock, MsgrLogger), settings)
    private val batcher = IceCandidateBatcher(clock, { machine.sendCandidates(it) })
    private val localSpeech = SpeakingDetector(clock)
    private val remoteSpeech = SpeakingDetector(clock)
    private val view = MutableStateFlow(CallView())
    private val ringbackLock = Any()

    @Volatile
    private var engine: WebRtcCallEngine? = null

    @Volatile
    private var pendingOffer: String? = null
    private val heldRemote = mutableListOf<IceCandidate>()
    private var finishedCallId: String? = null
    private var ticker: Job? = null

    /** The latest engine close running on [mediaDispatcher]; guarded by this runtime's lock. */
    private var closing: Job? = null

    /**
     * Where engine construction, the camera, SDP creation and teardown run (MSGR-11.33-ANDROID): start and answer are
     * launched from the call screen's Main scope, and libwebrtc and Camera2 block.
     */
    // detekt InjectDispatcher: this blocking media work belongs on IO, like the TURN GET in iceConfig.
    @Suppress("InjectDispatcher")
    private val mediaDispatcher: CoroutineDispatcher = Dispatchers.IO

    /** The current call for the screen and the service; Idle when there is none. */
    val state: StateFlow<CallView> = view.asStateFlow()

    init {
        // The one consumer: signaling leaves in the order the machine produced it, each send under the protocol lock.
        scope.launch {
            for ((peer, call) in outgoing) {
                Messaging.guarded("call_signal_failed") { Messaging.protocolWork { signaling.send(peer, call) } }
            }
        }
    }

    /**
     * Places a call to [peerAci] (the caller already holds RECORD_AUDIO, and CAMERA for [video]): TURN credentials,
     * the offer, then the ringing state. False when a call is in progress or no TURN credential could be had.
     */
    suspend fun start(
        peerAci: String,
        video: Boolean,
    ): Boolean {
        if (machine.snapshot.value.inProgress) return false
        // A fresh view naming this callee, as ring() does: nothing of the last call (its peer, mute, relay, camera)
        // shows on "Calling…" while TURN and the offer are fetched and made.
        view.value = CallView(machine.snapshot.value, cameraOn = video)
        view.update { it.copy(peerTitle = title(peerAci), selfName = selfName()) }
        val config =
            when (val result = iceConfig()) {
                is IceConfigResult.Ready -> result.config
                is IceConfigResult.Unavailable -> return false.also { MsgrLogger.warn(TAG, "call_turn_unavailable") }
            }
        closeEngineAndWait()
        // Leave while the offer is being made cancels this call (the screen cancels the job): the media is released
        // and nothing reaches the peer. Checked right before the offer is sent, so a cancelled start never rings.
        // Any other failure (an SdpException from the offer, the camera) releases the media too (MSGR-11.33-ANDROID),
        // then reaches the caller's guard. The engine, the camera and the offer are made off the caller's (Main)
        // thread.
        val offer =
            try {
                withContext(mediaDispatcher) {
                    val media = newEngine(config)
                    media.setCamera(video)
                    media.createOffer()
                }.also { currentCoroutineContext().ensureActive() }
            } catch (
                // detekt TooGenericExceptionCaught: cancelled (a CancellationException) or failed in any way, the
                // engine and camera must not stay open; the exception is rethrown unchanged.
                @Suppress("TooGenericExceptionCaught") e: Exception,
            ) {
                closeEngineAndWait()
                throw e
            }
        if (!machine.startOutgoing(peerAci, UUID.randomUUID().toString(), offer, video)) {
            closeEngine()
            return false
        }
        // The offer is out: the rest of the setup always completes, and a Leave from here on hangs up the machine.
        withContext(NonCancellable) {
            view.value = CallView(machine.snapshot.value, title(peerAci), selfName(), config.relayed, cameraOn = video)
        }
        afterMachine()
        refreshVideo()
        // Ended meanwhile (Leave, or the peer hung up): finish() already stopped everything; start nothing again.
        if (!machine.snapshot.value.inProgress) return true
        startTicker()
        CallService.start(app, video)
        return true
    }

    /** Answers the ringing call (RECORD_AUDIO already granted); false when nothing rings or setup failed. */
    suspend fun answer(): Boolean {
        val offer = pendingOffer ?: return false
        val call = machine.snapshot.value
        if (call.state != CallState.IncomingRinging) return false
        val config =
            when (val result = iceConfig()) {
                is IceConfigResult.Ready -> result.config
                is IceConfigResult.Unavailable -> {
                    MsgrLogger.warn(TAG, "call_turn_unavailable")
                    machine.fail()
                    afterMachine()
                    return false
                }
            }
        closeEngineAndWait()
        val camera = call.video && CallPermissions.camera(app)
        // Off the caller's (Main) thread, and a failed answer (an SdpException, the camera) or a cancelled one leaves
        // no engine open and no camera capturing (MSGR-11.33-ANDROID); the failure is rethrown to the caller's guard.
        val (media, answer) =
            try {
                withContext(mediaDispatcher) {
                    val media = newEngine(config)
                    media.setCamera(camera)
                    media.addRemoteCandidates(
                        synchronized(heldRemote) { heldRemote.toList().also { heldRemote.clear() } },
                    )
                    media to media.answer(offer)
                }
            } catch (
                // detekt TooGenericExceptionCaught: cancelled (a CancellationException) or failed in any way, the
                // engine and camera must not stay open; the exception is rethrown unchanged.
                @Suppress("TooGenericExceptionCaught") e: Exception,
            ) {
                closeEngineAndWait()
                throw e
            }
        pendingOffer = null
        machine.answer(answer)
        CallNotifier.cancelRinging(app)
        view.update { it.copy(relayed = config.relayed, cameraOn = media.localVideo != null) }
        afterMachine()
        refreshVideo()
        CallService.start(app, media.localVideo != null)
        return true
    }

    /** Declines the ringing call (the notification's Decline, or the screen's). */
    fun decline() {
        machine.decline()
        afterMachine()
    }

    /** Leaves (or cancels) the current call. */
    fun hangup() {
        machine.hangup()
        afterMachine()
    }

    /** Mutes or unmutes the microphone. */
    fun setMuted(muted: Boolean) {
        engine?.setMuted(muted)
        view.update { it.copy(muted = muted, localSpeaking = it.localSpeaking && !muted) }
    }

    /** Turns the camera on (CAMERA already granted) or off; the service's type follows. */
    fun setCamera(on: Boolean) {
        val media = engine ?: return
        media.setCamera(on)
        val opened = media.localVideo != null
        view.update { it.copy(cameraOn = opened) }
        refreshVideo()
        if (machine.snapshot.value.inProgress) CallService.start(app, opened)
    }

    /**
     * One decrypted signaling message (from MessagingRuntime, after the protocol lock is released): the machine
     * decides, then the media follows. An offer rings the full-screen notification; nothing here blocks.
     */
    fun onSignal(signal: ReceiveResult.CallSignal) {
        when (val event = machine.onSignal(signal.peerAci, signal.call)) {
            is CallEvent.Ringing -> ring(signal.peerAci, event.offerSdp)
            is CallEvent.Answered -> {
                // MSGR-8.9-ANDROID: the ringback stops here, synchronously, before the answer's media is applied.
                syncRingback()
                scope.launch { Messaging.guarded("call_answer_failed") { engine?.applyAnswer(event.answerSdp) } }
            }
            is CallEvent.RemoteCandidates ->
                engine?.addRemoteCandidates(event.candidates)
                    ?: synchronized(heldRemote) { heldRemote += event.candidates }
            is CallEvent.Ended, CallEvent.BusySent, CallEvent.Ignored -> Unit
        }
        afterMachine()
    }

    /** A peer's offer rings here: its SDP waits for Answer, and the full-screen notification names the caller. */
    private fun ring(
        peerAci: String,
        offerSdp: String,
    ) {
        pendingOffer = offerSdp
        // An Answer still waiting (behind the app lock) was tapped for an earlier call: it must not answer this one.
        CallLaunch.dropAnswer()
        synchronized(heldRemote) { heldRemote.clear() }
        val snapshot = machine.snapshot.value
        // A fresh view: nothing of the last call (mute, camera, video tracks) carries over.
        view.value = CallView(snapshot)
        scope.launch {
            Messaging.guarded("call_ring_failed") {
                val title = title(peerAci)
                view.update { it.copy(peerTitle = title, selfName = selfName()) }
                CallNotifier.ring(app, title, snapshot.video, settings.appLock.first())
            }
        }
        startTicker()
    }

    /** Publishes the machine's state; an ended call is finished exactly once (media, service, notification, row). */
    private fun afterMachine() {
        val (snapshot, ringing) = syncRingback()
        view.update { it.copy(call = snapshot, ringbackPlaying = ringing) }
        val finishing =
            synchronized(this) {
                (snapshot.state == CallState.Ended && snapshot.callId != finishedCallId).also { ending ->
                    if (ending) finishedCallId = snapshot.callId
                }
            }
        if (finishing) finish(snapshot)
    }

    /**
     * Starts or stops the ringback for the machine's current state (MSGR-8.9-ANDROID: [RingbackRule]), read under
     * [ringbackLock] so the ticker, the receiver and the UI can never leave it playing after a later state stopped it.
     */
    private fun syncRingback(): Pair<CallSnapshot, Boolean> = synchronized(ringbackLock) {
        val snapshot = machine.snapshot.value
        val ringing = RingbackRule.plays(snapshot)
        if (ringing) ringback.start(snapshot.video) else ringback.stop()
        snapshot to ringing
    }

    private fun finish(call: CallSnapshot) {
        ringback.stop()
        closeEngine()
        batcher.clear()
        pendingOffer = null
        // An Answer recorded for this call but not yet carried out (it waits behind the app lock) dies with the call.
        CallLaunch.dropAnswer()
        ticker?.cancel()
        CallService.stop(app)
        CallNotifier.cancelRinging(app)
        val record = call.record() ?: return
        val peer = call.peerAci ?: return
        scope.launch {
            Messaging.guarded("call_record_failed") {
                Messaging.storeWork {
                    CallRecord.store(messages, peer, selfAci, call.outgoing, record, call.startedAt ?: clock(), clock())
                }
            }
        }
    }

    /** This call's media engine, with a listener that knows which engine it reports for. */
    private fun newEngine(config: IceConfig): WebRtcCallEngine {
        val listener = Listener()
        return WebRtcCallEngine(app, config, listener).also {
            listener.media = it
            engine = it
        }
    }

    /**
     * Detaches the current engine at once (nothing reports for it or draws its video from here on) and closes it on
     * [mediaDispatcher], never on the caller's thread (MSGR-11.33-ANDROID): stopping the camera and disposing the
     * PeerConnection block. Closes run one after another, in the order they were asked for.
     */
    private fun closeEngine() {
        synchronized(this) {
            val media = engine ?: return@synchronized
            engine = null
            val previous = closing
            closing =
                scope.launch(mediaDispatcher) {
                    previous?.join()
                    Messaging.guarded("call_close_failed") { media.close() }
                }
        }
        view.update { it.copy(remoteVideo = null, localVideo = null) }
    }

    /**
     * [closeEngine], then waits — even when cancelled — until every close asked for so far is done, so a new engine
     * never opens the camera while an old one still holds it.
     */
    private suspend fun closeEngineAndWait() {
        closeEngine()
        val pending = synchronized(this) { closing }
        withContext(NonCancellable) { pending?.join() }
    }

    private fun refreshVideo() {
        view.update { it.copy(localVideo = engine?.localVideo) }
    }

    /** One loop while a call rings or lasts: ICE batches and the ring timeout every tick, levels every other one. */
    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker =
            scope.launch {
                var tick = 0L
                while (isActive && machine.snapshot.value.inProgress) {
                    delay(TICK_MS)
                    tick++
                    batcher.tick()
                    if (machine.tick()) afterMachine()
                    if (tick % LEVEL_TICKS == 0L) sampleStats(tick % LOG_TICKS == 0L)
                }
            }
    }

    private fun sampleStats(log: Boolean) {
        engine?.stats { report ->
            val levels = AudioLevels.of(report)
            val local = levels.local?.let(localSpeech::onLevel) ?: false
            val remote = levels.remote?.let(remoteSpeech::onLevel) ?: false
            view.update { it.copy(localSpeaking = local && !it.muted, remoteSpeaking = remote) }
            if (log) CallStatsLog.onStats(report)
        }
    }

    /** TURN credentials (one GET, or the cache) and always_relay_calls, on IO: never under the protocol lock. */
    // detekt InjectDispatcher: the TURN GET is blocking network work, which belongs on IO.
    @Suppress("InjectDispatcher")
    private suspend fun iceConfig(): IceConfigResult = withContext(Dispatchers.IO) { ice.forCall() }

    private suspend fun title(peerAci: String): String = Messaging.storeWork {
        messages.findDirectConversation(peerAci)?.let(ChatListFormat::displayTitle).orEmpty()
    }

    private inner class Listener : CallEngineListener {
        /** The engine this listener reports for; a late failure of an engine already replaced ends nothing. */
        @Volatile
        var media: WebRtcCallEngine? = null

        override fun onLocalCandidate(candidate: IceCandidate) = batcher.add(candidate)

        /**
         * Called on libwebrtc's signaling thread, inside the PeerConnection's own observer: the teardown closes
         * and disposes that PeerConnection, so it runs on [scope], never on this callback's frame.
         */
        override fun onMediaFailed() {
            scope.launch {
                if (media == null || engine !== media) return@launch
                machine.fail()
                afterMachine()
            }
        }

        override fun onRemoteVideo(track: VideoTrack) {
            view.update { it.copy(remoteVideo = track) }
        }
    }

    private companion object {
        const val TAG = "msgr.call"

        /** The ticker's period: the ICE batching interval. */
        const val TICK_MS = IceCandidateBatcher.INTERVAL_MS

        /** Audio levels every 200 ms (for the 300 ms speaking rule); the debug stats log every 5 s. */
        const val LEVEL_TICKS = 2L
        const val LOG_TICKS = 50L
    }
}
