package app.msgr.android.notify

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The one banner on screen (MSGR-19.1-ANDROID): which conversation, its title, how many messages it stands for
 * (a reaction counts none: 0 for a reaction alone, MSGR-19.4-ANDROID, and over the same chat's messages their count
 * stays, MSGR-11.203-ANDROID) and the latest arrival's text (null: previews off or no text).
 * [shownAt] changes on every show or update, so the host restarts its life and keys the slide-in on [conversationId].
 * Never printed: it carries a name and message text.
 */
internal data class InAppBannerModel(
    val conversationId: String,
    val title: String,
    val peerAci: String?,
    val isGroup: Boolean,
    val count: Int,
    val latestText: String?,
    val shownAt: Long,
) {
    val body: BannerBody get() = InAppBannerGate.body(count, latestText)

    override fun toString(): String = "InAppBannerModel(count=$count)"
}

/**
 * The in-app banner's state machine (MSGR-19.1-ANDROID) on an injected clock [now], plain Kotlin so the grouping,
 * replacement, 4 s life and held-press pause are a JVM test (InAppBannerStateTest). At most one banner exists: a newer
 * message from the SAME conversation updates it in place (count + 1, latest text, life restarted), one from ANOTHER
 * conversation replaces it. A finger held on it pauses the life until release. Thread-safe: messages arrive on IO
 * threads, gestures and the life's poll on the main thread.
 */
internal class InAppBannerState(
    private val now: () -> Long,
) {
    private val lock = Any()
    private val current = MutableStateFlow<InAppBannerModel?>(null)

    /** The banner to draw, or null. */
    val banner: StateFlow<InAppBannerModel?> = current.asStateFlow()

    /** True while an activity hosting the shell is resumed: only then does a message show a banner. */
    @Volatile
    var activityResumed: Boolean = false

    /** What the shell shows behind the banner, as the host last reported it. */
    @Volatile
    var screen: BannerScreen = BannerScreen()
        private set

    // Life bookkeeping, under [lock]: life used before the current run, when the current run started, held or not.
    private var usedBefore = 0L
    private var runStart = 0L
    private var held = false

    /**
     * Shows [arrival] when [InAppBannerGate.shows] allows it over the current [screen] ([locked]: the app lock wants
     * authentication); true when a banner now stands for it. Nothing is shown otherwise, and an earlier banner stays.
     * [message] false (MSGR-19.4-ANDROID: a reaction) shows its own text as the latest without counting a message: it
     * keeps the count of a banner already standing for the same chat's messages (MSGR-11.203-ANDROID), else 0.
     */
    fun offer(
        arrival: BannerArrival,
        locked: Boolean,
        message: Boolean = true,
    ): Boolean = synchronized(lock) {
        if (!InAppBannerGate.shows(arrival, screen, locked)) return@synchronized false
        val at = now()
        val shown = current.value
        val before = if (shown?.conversationId == arrival.conversationId) shown.count else 0
        // A reaction keeps the same chat's message count (MSGR-11.203-ANDROID); before is 0 for a fresh or other chat.
        val count = if (message) before + 1 else before
        current.value =
            InAppBannerModel(
                conversationId = arrival.conversationId,
                title = arrival.title,
                peerAci = arrival.peerAci,
                isGroup = arrival.isGroup,
                count = count,
                latestText = arrival.text,
                shownAt = at,
            )
        restartLife(at)
        true
    }

    /**
     * The host's report of what is behind the banner: a banner for the conversation now on top of the back stack, or
     * any banner once the call screen shows, is removed — those screens never show one.
     */
    fun onScreen(screen: BannerScreen) = synchronized(lock) {
        this.screen = screen
        val shown = current.value ?: return@synchronized
        if (screen.callShowing || screen.topConversationId == shown.conversationId) clear()
    }

    /** A finger went down on the banner: its life stops until [release]. */
    fun hold() = synchronized(lock) {
        if (current.value == null || held) return@synchronized
        usedBefore += now() - runStart
        held = true
    }

    /** The finger came up: the life runs on from where it stopped. */
    fun release() = synchronized(lock) {
        if (!held) return@synchronized
        held = false
        runStart = now()
    }

    /** How much of [LIFE_MS] is left (0 once it ran out); [LIFE_MS] with no banner. */
    fun remainingMs(): Long = synchronized(lock) {
        if (current.value == null) return@synchronized LIFE_MS
        val used = usedBefore + if (held) 0L else now() - runStart
        (LIFE_MS - used).coerceAtLeast(0L)
    }

    /** Removes the banner once its life ran out (never while held); true when it did. */
    fun expire(): Boolean = synchronized(lock) {
        if (current.value == null || held) return@synchronized false
        if (usedBefore + now() - runStart < LIFE_MS) return@synchronized false
        clear()
        true
    }

    /** The close button or a swipe up: removes the banner at once. */
    fun dismiss() = synchronized(lock) { clear() }

    /** A tap: removes the banner and returns the conversation it opens, or null when none was showing. */
    fun open(): String? = synchronized(lock) { current.value?.conversationId?.also { clear() } }

    private fun restartLife(at: Long) {
        usedBefore = 0L
        runStart = at
        held = false
    }

    private fun clear() {
        current.value = null
        restartLife(now())
    }

    /** The banner's timing. */
    companion object {
        /** A banner removes itself this long after it was last shown or updated. */
        const val LIFE_MS = 4_000L
    }
}

/**
 * The life clock the process-wide banner reads (MSGR-19.1-ANDROID). Production reads the monotonic uptime clock; an
 * instrumented test pins it, so the 4 s life is moved by the test, never slept through. Like FolderUndoClock, not
 * `@VisibleForTesting`: production reads it.
 */
object InAppBannerClock {
    /** The current time in milliseconds, as the banner's life reads it. */
    @Volatile
    var now: () -> Long = SystemClock::uptimeMillis
}

/**
 * The process-wide in-app banner (MSGR-19.1-ANDROID): MessageNotifier offers messages to it while an activity is
 * resumed, and the shell's banner host draws it. Mirrors the repo's other process-wide state holders (PendingOpen,
 * AppLockController).
 */
internal object InAppBannerController {
    /** The one state machine, on [InAppBannerClock]. */
    val state = InAppBannerState { InAppBannerClock.now() }
}
