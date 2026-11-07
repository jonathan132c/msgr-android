package app.msgr.android.notify

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.SystemClock
import app.msgr.android.R
import app.msgr.android.messaging.AttachmentSendOutcome
import app.msgr.core.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/** Where the in-app tones go (MSGR-20.1-ANDROID): [SoundPoolOutput] in production, a recording fake in tests. */
internal interface MessageSoundOutput {
    /** Plays message_incoming once. */
    fun incoming()

    /** Plays message_outgoing once. */
    fun outgoing()
}

/**
 * The in-app message tones (MSGR-20.1-ANDROID) over three seams — the [output], whether the ringer is on normal
 * ([ringerNormal]) and a clock ([now]) — so every decision is a JVM test with a fake player (MessageSoundsTest).
 * [MessageSoundGate] holds the rules; this adds the incoming window: several messages inside one second play one tone.
 * Thread-safe: messages arrive on IO threads, sends on the main thread. Nothing here is logged.
 *
 * MSGR-20.4-ANDROID: [soundsEnabled] is Privacy's In-app sounds switch, read FIRST on every event — off plays
 * neither tone and leaves the incoming window untouched, so the first arrival after turning it back on sounds at once.
 * Production reads [MessageSounds.inAppSoundsOn], the live follower of msgr.db's in_app_sounds.
 */
internal class MessageSoundPlayer(
    private val output: MessageSoundOutput,
    private val ringerNormal: () -> Boolean,
    private val now: () -> Long,
    private val soundsEnabled: () -> Boolean = { true },
) {
    private val lock = Any()
    private var lastIncomingAt: Long? = null

    /**
     * A received message in a conversation [muted] or not, a group or not ([isGroup]), mentioning this user or not
     * ([mentionsSelf]), with the app lock requiring authentication or not ([locked]); true when the tone played.
     */
    fun incoming(
        muted: Boolean,
        isGroup: Boolean,
        mentionsSelf: Boolean,
        locked: Boolean,
    ): Boolean {
        // The switch first: off returns before the gate and the window, so it leaves no trace for the next arrival.
        if (!soundsEnabled() || !MessageSoundGate.incoming(ringerNormal(), locked, muted, isGroup, mentionsSelf)) {
            return false
        }
        val play =
            synchronized(lock) {
                val at = now()
                (!MessageSoundGate.coalesced(lastIncomingAt, at)).also { if (it) lastIncomingAt = at }
            }
        if (play) output.incoming()
        return play
    }

    /** Send pressed on [body] (trimmed), saving an edit or not ([editing]); true when the tone played. */
    fun sentText(
        body: String,
        editing: Boolean,
    ): Boolean {
        val play = soundsEnabled() && MessageSoundGate.outgoingText(ringerNormal(), body, editing)
        if (play) output.outgoing()
        return play
    }

    /** An attachment send ended as [outcome]; true when the tone played (only a send that reached the outbox). */
    fun sentAttachment(outcome: AttachmentSendOutcome): Boolean {
        val play = soundsEnabled() && MessageSoundGate.outgoingAttachment(ringerNormal(), outcome)
        if (play) output.outgoing()
        return play
    }

    override fun toString(): String = "MessageSoundPlayer"
}

/**
 * The production [MessageSoundOutput]: one SoundPool loading raw/message_incoming and raw/message_outgoing once, as
 * notification-event sounds (so they follow the notification volume). A tone asked for before its sample finished
 * loading plays when the load completes, so the first message after a cold start is not silent.
 */
internal class SoundPoolOutput(
    context: Context,
) : MessageSoundOutput {
    private val pool =
        SoundPool
            .Builder()
            .setMaxStreams(MAX_STREAMS)
            .setAudioAttributes(
                AudioAttributes
                    .Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            ).build()
    private val lock = Any()
    private val loaded = mutableSetOf<Int>()
    private val waiting = mutableSetOf<Int>()
    private val incomingSample: Int
    private val outgoingSample: Int

    init {
        pool.setOnLoadCompleteListener { _, sample, status ->
            val playNow =
                synchronized(lock) {
                    if (status == LOAD_OK) loaded += sample
                    waiting.remove(sample) && status == LOAD_OK
                }
            if (playNow) start(sample)
        }
        incomingSample = pool.load(context, R.raw.message_incoming, PRIORITY)
        outgoingSample = pool.load(context, R.raw.message_outgoing, PRIORITY)
    }

    override fun incoming() = play(incomingSample)

    override fun outgoing() = play(outgoingSample)

    private fun play(sample: Int) {
        val ready = synchronized(lock) { (sample in loaded).also { if (!it) waiting += sample } }
        if (ready) start(sample)
    }

    private fun start(sample: Int) {
        pool.play(sample, FULL_VOLUME, FULL_VOLUME, PRIORITY, NO_LOOP, NORMAL_RATE)
    }

    private companion object {
        /** Left and right volume: the stream's own volume decides how loud. */
        const val FULL_VOLUME = 1f

        /** Every tone has the same priority, so none pre-empts another. */
        const val PRIORITY = 1

        /** Played once, never looped. */
        const val NO_LOOP = 0

        /** The recorded speed. */
        const val NORMAL_RATE = 1f

        /** An incoming and an outgoing tone may overlap. */
        const val MAX_STREAMS = 2

        /** SoundPool's load status for success. */
        const val LOAD_OK = 0
    }
}

/**
 * The clock the process-wide tones' incoming window reads (MSGR-20.1-ANDROID): the monotonic uptime clock; an
 * instrumented test pins it, like [InAppBannerClock]. Production reads it.
 */
object MessageSoundClock {
    /** The current time in milliseconds, as the incoming window reads it. */
    @Volatile
    var now: () -> Long = SystemClock::uptimeMillis
}

/**
 * The process-wide in-app tones (MSGR-20.1-ANDROID): [InAppBannerFeed] plays the incoming one, the conversation's
 * onSend / onSendPicked the outgoing one. Built on first use over the application context (SoundPool, the ringer mode
 * from AudioManager, [MessageSoundClock]); a test installs its own [player] first. Mirrors InAppBannerController.
 * MSGR-20.4-ANDROID: the player's switch is [inAppSoundsOn], fed by [follow] from msgr.db's in_app_sounds.
 */
internal object MessageSounds {
    /** The one player; null until first use (or a test's install). */
    @Volatile
    var player: MessageSoundPlayer? = null

    /** The followed in_app_sounds of the current messaging runtime's msgr.db; null until a runtime follows it. */
    @Volatile
    private var inAppSounds: StateFlow<Boolean>? = null

    /** What [inAppSoundsOn] reads, for a test to await a write's emission on (null until a runtime follows). */
    internal val followedInAppSounds: StateFlow<Boolean>? get() = inAppSounds

    /**
     * Privacy's In-app sounds switch as last stored (MSGR-20.4-ANDROID): read on every tone, never a database read on
     * the caller's (often main) thread. On (the default) until a runtime has read msgr.db.
     */
    fun inAppSoundsOn(): Boolean = inAppSounds?.value ?: true

    /**
     * Follows [settings]' in_app_sounds in [scope] (the messaging runtime's settings scope, so a replaced runtime's
     * database stops being followed once the new one follows its own); returns once the stored value has been read,
     * so the first tone after a runtime build already honors a switch turned off before a relaunch. Every Privacy
     * write emits through the same flow, so a toggle reaches the next tone without a relaunch.
     */
    suspend fun follow(
        settings: Settings,
        scope: CoroutineScope,
    ) {
        inAppSounds = settings.inAppSounds.stateIn(scope)
    }

    /** The process-wide player, built over [context]'s application context on first use. */
    fun get(context: Context): MessageSoundPlayer {
        player?.let { return it }
        return synchronized(this) { player ?: build(context.applicationContext).also { player = it } }
    }

    private fun build(context: Context): MessageSoundPlayer {
        val audio = context.getSystemService(AudioManager::class.java)
        return MessageSoundPlayer(
            output = SoundPoolOutput(context),
            ringerNormal = { audio?.ringerMode == AudioManager.RINGER_MODE_NORMAL },
            now = { MessageSoundClock.now() },
            soundsEnabled = ::inAppSoundsOn,
        )
    }
}
