package app.msgr.android.calls

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import androidx.annotation.VisibleForTesting
import app.msgr.android.log.MsgrLogger
import app.msgr.core.calls.CallSnapshot
import app.msgr.core.calls.CallState
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The caller's ringback tone (MSGR-8.9-ANDROID): what CallRuntime plays while an outgoing call waits for the callee.
 * Both calls are idempotent and thread-safe; [stop] is synchronous, so once it returns nothing is playing.
 */
internal interface RingbackPlayer {
    /** Starts the repeating tone; [video] routes it to the speaker (or the current route) instead of the earpiece. */
    fun start(video: Boolean)

    /** Stops and releases the tone; a no-op when nothing plays. */
    fun stop()
}

/** The one ringback rule (MSGR-8.9-ANDROID), pure so it tests on the JVM: only this device's ringing offer plays. */
internal object RingbackRule {
    /** True while [call] is an outgoing call that has not been answered, declined, timed out or hung up. */
    fun plays(call: CallSnapshot): Boolean = call.outgoing && call.state == CallState.OutgoingRinging
}

/**
 * [RingbackPlayer] over the platform's call audio (MSGR-8.9-ANDROID): ToneGenerator's supervisory ring tone, which
 * repeats until stopped, on STREAM_VOICE_CALL — so the call volume governs it — with the audio mode set to
 * MODE_IN_COMMUNICATION while it plays (earpiece for voice; for video the speaker unless a headset or other external
 * route is current). The tone is built on a worker thread (ToneGenerator opens an AudioTrack); [stop] runs on the
 * caller's thread and also cancels a start still being built, so no tone can begin after it.
 */
internal class ToneRingbackPlayer(
    context: Context,
) : RingbackPlayer {
    private val audio: AudioManager? = context.applicationContext.getSystemService(AudioManager::class.java)
    private val lock = Any()

    /** Bumped by every start and stop: a tone built for an older generation is released unplayed. */
    private var generation = 0L
    private var requested = false
    private var tone: ToneGenerator? = null
    private var previousMode: Int? = null
    private var forcedSpeaker = false

    /** True while a tone is actually playing (tests read it). */
    @get:VisibleForTesting
    val isPlaying: Boolean get() = synchronized(lock) { tone != null }

    override fun start(video: Boolean) {
        val mine =
            synchronized(lock) {
                if (requested) return
                requested = true
                ++generation
            }
        worker.execute { begin(mine, video) }
    }

    override fun stop() {
        synchronized(lock) {
            if (!requested) return
            requested = false
            generation++
            tone?.let {
                it.stopTone()
                it.release()
            }
            tone = null
            restoreRoute()
        }
    }

    /** Waits (bounded) until every start asked for so far has been carried out or dropped (tests only). */
    @VisibleForTesting
    fun settle(timeoutMs: Long) {
        worker.submit {}.get(timeoutMs, TimeUnit.MILLISECONDS)
    }

    private fun begin(
        mine: Long,
        video: Boolean,
    ) {
        val created = newTone() ?: return
        synchronized(lock) {
            if (mine != generation || !requested) {
                created.release()
                return
            }
            route(video)
            tone = created
            created.startTone(ToneGenerator.TONE_SUP_RINGTONE)
        }
    }

    private fun newTone(): ToneGenerator? = try {
        ToneGenerator(AudioManager.STREAM_VOICE_CALL, TONE_VOLUME)
    } catch (
        // detekt TooGenericExceptionCaught: ToneGenerator throws a bare RuntimeException when the audio system has no
        // track for it; the call goes on silently rather than failing.
        @Suppress("TooGenericExceptionCaught") e: RuntimeException,
    ) {
        MsgrLogger.error(TAG, "call_ringback_unavailable", e)
        null
    }

    /** Call audio for the tone; the earlier mode and speaker state come back in [restoreRoute]. Under [lock]. */
    private fun route(video: Boolean) {
        val manager = audio ?: return
        previousMode = manager.mode
        manager.mode = AudioManager.MODE_IN_COMMUNICATION
        if (video && onEarpiece(manager)) forcedSpeaker = speaker(manager, true)
    }

    /** Under [lock]. */
    private fun restoreRoute() {
        val manager = audio ?: return
        if (forcedSpeaker) speaker(manager, false)
        forcedSpeaker = false
        previousMode?.let { manager.mode = it }
        previousMode = null
    }

    // detekt/Kotlin DEPRECATION: before API 31 the speakerphone and headset checks exist only as the deprecated calls.
    @Suppress("DEPRECATION")
    private fun onEarpiece(manager: AudioManager): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        manager.communicationDevice?.type.let { it == null || it == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
    } else {
        !manager.isWiredHeadsetOn && !manager.isBluetoothScoOn
    }

    // Kotlin DEPRECATION: setSpeakerphoneOn is the only speaker switch before API 31.
    @Suppress("DEPRECATION")
    private fun speaker(
        manager: AudioManager,
        on: Boolean,
    ): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (on) {
            manager.availableCommunicationDevices
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                ?.let(manager::setCommunicationDevice) == true
        } else {
            manager.clearCommunicationDevice()
            true
        }
    } else {
        manager.isSpeakerphoneOn = on
        true
    }

    private companion object {
        const val TAG = "msgr.call"

        /** ToneGenerator's relative volume (0-100) within the call stream's own volume. */
        const val TONE_VOLUME = 80

        /** One daemon thread builds every ringback tone, in order, off the caller's (often the main) thread. */
        val worker: ExecutorService =
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "msgr-ringback").apply { isDaemon = true }
            }
    }
}
