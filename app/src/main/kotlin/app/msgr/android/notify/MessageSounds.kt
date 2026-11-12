package app.msgr.android.notify

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.SystemClock
import app.msgr.android.R
import app.msgr.android.log.MsgrLogger
import app.msgr.android.messaging.AttachmentSendOutcome
import app.msgr.core.settings.PrivacySettings
import app.msgr.core.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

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

/** The two in-app tones (MSGR-11.107-ANDROID names them so a tone asked for before its pool exists can wait). */
internal enum class MessageTone { Incoming, Outgoing }

/**
 * A test-only observation seam on [SoundPoolOutput] (MSGR-11.107-ANDROID): null in production, so nothing is
 * recorded. MessageSoundFirstSendTest installs a listener to learn which thread built the SoundPool and when a tone's
 * play call was made, so it waits on those signals instead of a sleep.
 */
internal object MessageSoundProbe {
    /** What the probe reports; both calls run on whichever thread did the work. */
    interface Listener {
        /** SoundPool.Builder().build() just returned on [thread]. */
        fun poolBuilt(thread: Thread)

        /** SoundPool.play was just called for [tone]. */
        fun toneStarted(tone: MessageTone)
    }

    /** The installed listener; null (production) records nothing. */
    @Volatile
    var listener: Listener? = null
}

/**
 * Which asked-for tones may start (MSGR-11.107-ANDROID), pure so it tests on the JVM (ToneQueueTest). The pool is
 * built on a worker, so a tone can be asked for before its sample id exists, before its load completed, or after;
 * SoundPool's load-complete callback can also arrive before the worker has recorded the ids. Every call returns the
 * tones to start now, and a waiting tone starts exactly once, when both its id is known and its load succeeded; a
 * failed load drops it silently (as before). Asking twice before the load plays once. Thread-safe under one lock.
 */
internal class ToneQueue {
    /** A tone ready to start on [sample]. */
    data class Ready(
        val tone: MessageTone,
        val sample: Int,
    )

    private val lock = Any()
    private val samples = mutableMapOf<MessageTone, Int>()
    private val loadedOk = mutableSetOf<Int>()
    private val failed = mutableSetOf<Int>()
    private val waiting = mutableSetOf<MessageTone>()

    /** [tone] asked for: the tone to start at once when its sample is loaded, else null (it waits). */
    fun request(tone: MessageTone): Ready? = synchronized(lock) {
        val sample = samples[tone]
        if (sample != null && sample in loadedOk) {
            Ready(tone, sample)
        } else {
            waiting += tone
            null
        }
    }

    /** The pool issued [ids]' loads; returns the waiting tones whose load already completed. */
    fun issued(ids: Map<MessageTone, Int>): List<Ready> = synchronized(lock) {
        samples.putAll(ids)
        drain()
    }

    /** [sample]'s load completed, [ok] or not; returns the waiting tones it makes ready. */
    fun loaded(
        sample: Int,
        ok: Boolean,
    ): List<Ready> = synchronized(lock) {
        if (ok) loadedOk += sample else failed += sample
        drain()
    }

    /** Under [lock]: removes every waiting tone whose load finished, returning the ones that succeeded. */
    private fun drain(): List<Ready> {
        val finished =
            waiting.mapNotNull { tone ->
                samples[tone]?.takeIf { it in loadedOk || it in failed }?.let { Ready(tone, it) }
            }
        finished.forEach { waiting.remove(it.tone) }
        return finished.filter { it.sample in loadedOk }
    }
}

/**
 * The production [MessageSoundOutput]: one SoundPool loading raw/message_incoming and raw/message_outgoing once, as
 * notification-event sounds (so they follow the notification volume). A tone asked for before its sample finished
 * loading plays when the load completes, so the first message after a cold start is not silent.
 *
 * MSGR-11.107-ANDROID: constructing this never builds the pool on the caller's thread (onSend calls it on the main
 * thread). The SoundPool is built, and both samples' loads issued, on one daemon worker thread, as ToneRingbackPlayer
 * builds its tone; a tone asked for before then waits in [ToneQueue] and starts once its sample has loaded.
 */
internal class SoundPoolOutput(
    context: Context,
) : MessageSoundOutput {
    private val queue = ToneQueue()

    /** Set by the worker before any sample id is known, so every [start] finds it. */
    @Volatile
    private var pool: SoundPool? = null

    init {
        val app = context.applicationContext
        worker.execute { build(app) }
    }

    override fun incoming() = play(MessageTone.Incoming)

    override fun outgoing() = play(MessageTone.Outgoing)

    private fun play(tone: MessageTone) {
        queue.request(tone)?.let(::start)
    }

    /**
     * On [worker]: builds the pool and issues both loads, then starts whatever was asked for and has loaded. A failure
     * never escapes: an uncaught throw on the worker would kill the process, where on the caller's thread it once
     * failed only the send; the tones stay silent instead, as a failed load leaves them.
     */
    private fun build(context: Context) {
        try {
            buildPool(context)
        } catch (
            // detekt TooGenericExceptionCaught: SoundPool and its loads throw bare RuntimeExceptions when the audio
            // system or the raw resource is unavailable; the app goes on without in-app tones (as ToneRingbackPlayer).
            @Suppress("TooGenericExceptionCaught") e: RuntimeException,
        ) {
            MsgrLogger.error(TAG, "message_sounds_unavailable", e)
        }
    }

    private fun buildPool(context: Context) {
        val built =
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
        MessageSoundProbe.listener?.poolBuilt(Thread.currentThread())
        pool = built
        // The worker has no Looper, so SoundPool delivers this on the main looper, as it did when built on main.
        built.setOnLoadCompleteListener { _, sample, status ->
            queue.loaded(sample, status == LOAD_OK).forEach(::start)
        }
        val ids =
            mapOf(
                MessageTone.Incoming to built.load(context, R.raw.message_incoming, PRIORITY),
                MessageTone.Outgoing to built.load(context, R.raw.message_outgoing, PRIORITY),
            )
        queue.issued(ids).forEach(::start)
    }

    /**
     * Releases the SoundPool on [worker], after its build (MessageSounds.reset — a test dropping the process-wide
     * player releases it instead of leaving it to the finalizer). A tone asked for afterwards starts nothing.
     */
    fun release() {
        worker.execute {
            pool?.release()
            pool = null
        }
    }

    private fun start(ready: ToneQueue.Ready) {
        // Null only after release(): a sample becomes ready only after build() recorded its id, after `pool = built`.
        val current = pool ?: return
        current.play(ready.sample, FULL_VOLUME, FULL_VOLUME, PRIORITY, NO_LOOP, NORMAL_RATE)
        MessageSoundProbe.listener?.toneStarted(ready.tone)
    }

    private companion object {
        /** The log tag of the one event this logs (an event name, never content). */
        const val TAG = "msgr.sounds"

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

        /** One daemon thread builds the pool and issues its loads, off the caller's (often the main) thread. */
        val worker: ExecutorService =
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "msgr-sounds").apply { isDaemon = true }
            }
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
 * Whether the ringer is on normal, as the process-wide tones read it (MSGR-11.107-ANDROID): null in production, so
 * AudioManager's ringer mode decides; an instrumented test pins it, like [MessageSoundClock], so its tone clause is
 * asserted whatever the emulator's ringer is.
 */
internal object MessageSoundRinger {
    /** The pinned answer; null (production) reads AudioManager. */
    @Volatile
    var normal: (() -> Boolean)? = null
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
    ) = follow(settings.privacy.stateIn(scope), scope)

    /**
     * Follows in_app_sounds out of [privacy], the runtime's one already-followed settings flow (MSGR-11.137-ANDROID):
     * no second subscription to the settings table, and no second first read — [privacy] already holds the stored
     * value, so this returns at once with the switch as stored. Each later [privacy] emission reaches the next tone.
     */
    suspend fun follow(
        privacy: StateFlow<PrivacySettings>,
        scope: CoroutineScope,
    ) {
        inAppSounds = privacy.map { it.inAppSounds }.stateIn(scope)
    }

    /** The SoundPool output [get] built, so [reset] can release it; null until then. */
    private var output: SoundPoolOutput? = null

    /**
     * The process-wide player, built over [context]'s application context on first use — the first tone asked for.
     * Main-safe: building it only hands the SoundPool's construction to the sounds worker (MSGR-11.107-ANDROID).
     */
    fun get(context: Context): MessageSoundPlayer {
        player?.let { return it }
        return synchronized(this) { player ?: build(context.applicationContext).also { player = it } }
    }

    /**
     * Drops the process-wide player and releases the SoundPool [get] built for it (MSGR-11.107-ANDROID), so the next
     * use builds a fresh one. For instrumented tests: production keeps one player for the process.
     */
    fun reset() {
        synchronized(this) {
            player = null
            output?.release()
            output = null
        }
    }

    private fun build(context: Context): MessageSoundPlayer {
        val audio = context.getSystemService(AudioManager::class.java)
        val sounds = SoundPoolOutput(context).also { output = it }
        return MessageSoundPlayer(
            output = sounds,
            ringerNormal = {
                MessageSoundRinger.normal?.invoke() ?: (audio?.ringerMode == AudioManager.RINGER_MODE_NORMAL)
            },
            now = { MessageSoundClock.now() },
            soundsEnabled = ::inAppSoundsOn,
        )
    }
}
