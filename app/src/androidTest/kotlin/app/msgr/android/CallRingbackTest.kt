package app.msgr.android

import android.Manifest
import android.media.AudioManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.calls.CallPermissions
import app.msgr.android.calls.CallRuntime
import app.msgr.android.calls.CallView
import app.msgr.android.calls.RingbackPlayer
import app.msgr.android.calls.ToneRingbackPlayer
import app.msgr.android.net.MsgrHttp
import app.msgr.core.calls.CallState
import app.msgr.core.calls.CallStateMachine
import app.msgr.core.calls.TransitionReason
import app.msgr.core.content.CallEndReason
import app.msgr.core.content.CallMessageType
import app.msgr.core.content.Content
import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.InMemoryMessageStore
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.SendResult
import app.msgr.core.settings.Settings
import app.msgr.core.settings.SettingsStorage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext

/**
 * MSGR-8.9-ANDROID: the caller's ringback over the real CallRuntime — the real WebRtcCallEngine makes the offer, TURN
 * credentials come from a TLS stub through MsgrHttp, time is a pinned clock — with a recording [RingbackPlayer] in
 * place of the tone. It plays while the outgoing call rings (voice and video), stops on answer before the answer's
 * media is applied and never restarts, and stops on decline, busy, timeout and hangup. Whether the tone is AUDIBLE is
 * the manual step in docs/manual-tests.md; this proves the player's state, never the sound.
 */
@RunWith(AndroidJUnit4::class)
class CallRingbackTest {
    @get:Rule
    val turn =
        TlsRegistrationServer(
            mapOf(
                "GET /calling/turn" to
                    MockResponse().setHeader("Content-Type", "application/json").setBody(TURN_BODY),
            ),
        )

    /** Ringback calls and the answer's launch, in the order they happened. */
    private val events: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val player = RecordingRingback(events)
    private val clock = AtomicLong(START_MS)
    private val sent = CopyOnWriteArrayList<Content>()
    private lateinit var dispatcher: RecordingDispatcher
    private lateinit var runtime: CallRuntime

    @Before
    fun setUp() {
        // CAMERA for the video call's front camera; RECORD_AUDIO is read as missing so CallService (a microphone
        // foreground service, refused to a backgrounded instrumentation process) is never started.
        grantCallPermissions()
        CallPermissions.check = { context, permission ->
            permission != Manifest.permission.RECORD_AUDIO && CallPermissions.system(context, permission)
        }
        MsgrHttp.setAuthHeaderSupplier { TEST_AUTH }
        dispatcher = RecordingDispatcher(events, Thread.currentThread())
        runtime =
            CallRuntime(
                targetContext(),
                ContentSender { _, content, _ -> SendResult.Sent.also { sent += content } },
                InMemoryMessageStore(),
                Settings(MemorySettings()),
                SELF_ACI,
                clock::get,
                CoroutineScope(SupervisorJob() + dispatcher),
                player,
            ) { null }
    }

    @After
    fun tearDown() {
        runtime.hangup()
        CallPermissions.check = CallPermissions.system
    }

    @Test
    fun outgoingVoiceCallPlaysTheRingbackWhileRinging() {
        place(video = false)

        val view = runtime.state.value
        assertEquals("state", CallState.OutgoingRinging, view.call.state)
        assertTrue("view.ringbackPlaying: $view", view.ringbackPlaying)
        assertTrue("player playing", player.playing)
        assertEquals("start calls (video flag each)", listOf(false), player.starts.toList())
    }

    @Test
    fun outgoingVideoCallPlaysTheSameRingbackRoutedForVideo() {
        place(video = true)

        val view = runtime.state.value
        assertEquals("state", CallState.OutgoingRinging, view.call.state)
        assertTrue("call is video: ${view.call}", view.call.video)
        assertTrue("view.ringbackPlaying: $view", view.ringbackPlaying)
        assertEquals("start calls (video flag each)", listOf(true), player.starts.toList())
    }

    @Test
    fun answerStopsTheRingbackBeforeTheAnswerIsAppliedAndItNeverRestarts() {
        val callId = place(video = false)
        val mark = events.size

        runtime.onSignal(ReceiveResult.CallSignal(PEER_ACI, answer(callId)))

        val after = synchronized(events) { events.drop(mark) }
        val stop = after.indexOf(STOP)
        val launch = after.indexOf(DISPATCH)
        assertTrue("the answer's media was launched: $after", launch >= 0)
        assertTrue("ringback stopped before the answer's media was launched: $after", stop in 0 until launch)
        val connected = awaitView { it.call.state == CallState.Connected }
        assertFalse("view.ringbackPlaying once connected: $connected", connected.ringbackPlaying)

        // The rest of the call: the ticker keeps running (each tick is one dispatch), the ring timeout passes and the
        // answer is delivered again — the ringback never starts a second time.
        awaitTicks(TICKS)
        clock.addAndGet(CallStateMachine.RING_TIMEOUT_MS + 1)
        runtime.onSignal(ReceiveResult.CallSignal(PEER_ACI, answer(callId)))
        awaitTicks(TICKS)
        val later = runtime.state.value
        assertEquals("state after the timeout window", CallState.Connected, later.call.state)
        assertFalse("view.ringbackPlaying later: $later", later.ringbackPlaying)
        assertFalse("player playing later", player.playing)
        assertEquals("start calls over the whole call", 1, player.starts.size)
    }

    @Test
    fun calleeDeclineStopsTheRingback() {
        val callId = place(video = false)

        val hangup = Content.Call(callId, CallMessageType.Hangup, reason = CallEndReason.Declined)
        runtime.onSignal(ReceiveResult.CallSignal(PEER_ACI, hangup))

        assertEnded(TransitionReason.RemoteHangup)
    }

    @Test
    fun calleeBusyStopsTheRingback() {
        val callId = place(video = true)

        runtime.onSignal(ReceiveResult.CallSignal(PEER_ACI, Content.Call(callId, CallMessageType.Busy, video = true)))

        assertEnded(TransitionReason.RemoteBusy)
    }

    @Test
    fun unansweredTimeoutStopsTheRingback() {
        place(video = false)

        // The ticker's next machine.tick() sees the 60 s ring timeout on the pinned clock: no explicit stop here.
        clock.addAndGet(CallStateMachine.RING_TIMEOUT_MS)

        assertEnded(TransitionReason.Timeout)
    }

    @Test
    fun callerHangupStopsTheRingback() {
        place(video = false)

        runtime.hangup()

        assertEnded(TransitionReason.LocalHangup)
    }

    @Test
    fun productionTonePlaysUntilStoppedAndRestoresTheAudioMode() {
        val context = targetContext()
        val audio = checkNotNull(context.getSystemService(AudioManager::class.java)) { "no AudioManager" }
        val modeBefore = audio.mode
        val tone = ToneRingbackPlayer(context)

        tone.start(video = false)
        tone.start(video = false)
        tone.settle(ASYNC_TIMEOUT_MS)
        assertTrue("tone playing after start", tone.isPlaying)

        tone.stop()
        assertFalse("tone playing after stop", tone.isPlaying)
        assertEquals("audio mode after stop", modeBefore, audio.mode)
        tone.stop()

        // A stop that lands while the tone is still being built: nothing plays afterwards.
        tone.start(video = true)
        tone.stop()
        tone.settle(ASYNC_TIMEOUT_MS)
        assertFalse("tone playing after a stop racing the start", tone.isPlaying)
        assertEquals("audio mode after the raced stop", modeBefore, audio.mode)
    }

    /** Places a call to the fixture peer and waits until it rings; returns its callId. */
    private fun place(video: Boolean): String {
        val placed = runBlocking { withTimeout(START_TIMEOUT_MS) { runtime.start(PEER_ACI, video) } }
        assertTrue("start() placed the call", placed)
        val ringing = awaitView { it.call.state == CallState.OutgoingRinging && it.ringbackPlaying }
        return checkNotNull(ringing.call.callId) { "ringing call without an id: ${ringing.call}" }
    }

    /** The call ended for [reason], the ringback is stopped, it started once and the published state says so. */
    private fun assertEnded(reason: TransitionReason) {
        val ended = awaitView { it.call.state == CallState.Ended }
        assertEquals("endReason", reason, ended.call.endReason)
        assertFalse("view.ringbackPlaying after the end: $ended", ended.ringbackPlaying)
        assertFalse("player playing after the end", player.playing)
        assertEquals("events: ${events.toList()}", STOP, events.last { it != DISPATCH })
        assertEquals("start calls", 1, player.starts.size)
    }

    private fun awaitView(predicate: (CallView) -> Boolean): CallView = runBlocking {
        withTimeout(ASYNC_TIMEOUT_MS) { runtime.state.first(predicate) }
    }

    /** Waits (bounded) until [count] more coroutine dispatches ran on the runtime's scope — the ticker's own pulse. */
    private fun awaitTicks(count: Int) = runBlocking {
        val target = dispatcher.total.value + count
        withTimeout(ASYNC_TIMEOUT_MS) { dispatcher.total.first { it >= target } }
    }

    private fun answer(callId: String) = Content.Call(callId, CallMessageType.Answer, sdp = ANSWER_SDP)

    /** A [RingbackPlayer] that records its calls, idempotent like the real one. */
    private class RecordingRingback(
        private val events: MutableList<String>,
    ) : RingbackPlayer {
        val starts = CopyOnWriteArrayList<Boolean>()

        @Volatile
        var playing = false
            private set

        @Synchronized
        override fun start(video: Boolean) {
            if (playing) return
            playing = true
            starts += video
            events += START
        }

        @Synchronized
        override fun stop() {
            if (!playing) return
            playing = false
            events += STOP
        }
    }

    /**
     * Dispatchers.Default that counts every dispatch and records, in [events], each one made on [watched] — the
     * test's thread, where onSignal launches the answer's media work.
     */
    private class RecordingDispatcher(
        private val events: MutableList<String>,
        private val watched: Thread,
    ) : CoroutineDispatcher() {
        val total = MutableStateFlow(0L)

        override fun dispatch(
            context: CoroutineContext,
            block: Runnable,
        ) {
            if (Thread.currentThread() === watched) events += DISPATCH
            total.update { it + 1 }
            Dispatchers.Default.dispatch(context, block)
        }
    }

    /** msgr.db's settings table stand-in: every default (always_relay_calls off). */
    private class MemorySettings : SettingsStorage {
        override val values = MutableStateFlow<Map<String, String?>>(emptyMap())

        override suspend fun put(
            key: String,
            value: String,
        ) = values.update { it + (key to value) }
    }

    private companion object {
        const val SELF_ACI = "0b6b8a5e-3a8f-4a62-9c0e-6f0f3b2d8e44"
        const val PEER_ACI = "00000000-0000-4000-8000-0000000000b0"
        const val START_MS = 1_700_000_000_000L
        const val START_TIMEOUT_MS = 30_000L
        const val TICKS = 5
        const val START = "start"
        const val STOP = "stop"
        const val DISPATCH = "dispatch"
        const val TEST_AUTH = "Basic dGVzdDp0ZXN0"
        const val ANSWER_SDP = "v=0\r\no=- 2 2 IN IP4 127.0.0.1\r\n"
        const val TURN_BODY =
            """{"username":"1700003600:test","password":"secret",""" +
                """"uris":["turn:127.0.0.1:3478?transport=udp"],"ttl":3600}"""
    }
}
