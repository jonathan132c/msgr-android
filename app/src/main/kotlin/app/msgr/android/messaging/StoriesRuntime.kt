package app.msgr.android.messaging

import android.content.Context
import app.msgr.android.BuildConfig
import app.msgr.android.db.MsgrDb
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.keys.dbHopping
import app.msgr.android.log.MsgrLogger
import app.msgr.core.groups.GroupStore
import app.msgr.core.messaging.MessageStore
import app.msgr.core.messaging.StoryQuoteExcerpts
import app.msgr.core.stories.StoredStory
import app.msgr.core.stories.StoryExpiry
import app.msgr.core.stories.StoryReceiver
import app.msgr.core.stories.StoryStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * MSGR-23.2-ANDROID: the story gate wired to msgr.db — the stories table and the groups behind the single-writer hop,
 * and [storiesOn], the LIVE Stories switch (the runtime's followed privacy settings, read on every story, never a
 * cached first read) — so an incoming story while the switch is off is acknowledged and dropped before storing.
 */
internal fun storyReceiver(
    db: MsgrDb,
    messages: MessageStore,
    storiesOn: () -> Boolean,
): StoryReceiver = StoryReceiver(
    store = probed(dbHopping(StoryStore::class.java, db.stories, MsgrDb.dispatcher)),
    messages = messages,
    groups = dbHopping(GroupStore::class.java, db.groups, MsgrDb.dispatcher),
    enabled = storiesOn,
    logger = MsgrLogger,
)

/**
 * MSGR-11.156-ANDROID debug-only seams (both null by default): StoriesOffRaceTest holds each race window open on
 * its own signal — the settings follower before it adopts a value, a gate-passed story before its insert — so the test
 * proves a story lands IN the window instead of hoping a drain's timing puts it there. Release skips both callbacks
 * regardless of their values (MSGR-11.159-ANDROID), so a test hook cannot stall its privacy gate or story inserts.
 */
internal object StoriesRaceProbe {
    /** Debug only: called with each Stories value the follower is about to adopt; may suspend to hold it. */
    @Volatile
    var beforeFollow: (suspend (stories: Boolean) -> Unit)? = null

    /** Debug only: called on the receiving thread (never msgr.db's dispatcher) before a story is inserted. */
    @Volatile
    var beforeInsert: ((StoredStory) -> Unit)? = null
}

/** Debug runs the probe on the caller's thread before [store]'s database hop; release returns [store] untouched. */
private fun probed(store: StoryStore): StoryStore {
    if (!BuildConfig.DEBUG) return store
    return object : StoryStore by store {
        override fun insert(story: StoredStory): Boolean {
            StoriesRaceProbe.beforeInsert?.invoke(story)
            return store.insert(story)
        }
    }
}

/**
 * MSGR-11.156-ANDROID, the second clear's rule, pure so it unit-tests on the JVM: wait until the story gate's followed
 * value reads off ([awaitOff]), then — only if [storiesOn] still reads off, since a newer on may have landed
 * meanwhile — [clear] once more. Every story whose gate check read on was inserted on msgr.db's single writer before
 * this clear runs, or re-checks the switch after its insert (StoryReceiver) and finds it off. True when it cleared.
 */
internal suspend fun clearOnceOff(
    awaitOff: suspend () -> Unit,
    storiesOn: () -> Boolean,
    clear: suspend () -> Unit,
): Boolean {
    awaitOff()
    if (storiesOn()) return false
    clear()
    return true
}

/**
 * Keystore-encrypted viewer files, named by (author, timestamp). Expiry and Privacy clear delete the same files;
 * StoryMediaRuntime validates publication on the database writer so a late download cannot restore a deleted story.
 */
object StoryFiles {
    /** The directory every story file lives in. */
    fun dir(context: Context): File = File(context.applicationContext.filesDir, "stories")

    /** [story]'s file (which may not exist). */
    fun fileFor(
        context: Context,
        story: StoredStory,
    ): File {
        require(story.authorAci.isNotBlank() && story.authorAci.none { it == '/' || it == '\\' }) { "bad story author" }
        return File(dir(context), "${story.authorAci}_${story.timestamp}")
    }

    /** Deletes every one of [stories]' files that exists. */
    fun delete(
        context: Context,
        stories: List<StoredStory>,
    ) {
        stories.forEach { fileFor(context, it).delete() }
    }
}

/**
 * Story expiry on the device (MSGR-23.2-ANDROID), shaped like [ExpiryRunner]: one coroutine runs :core's
 * [StoryExpiry] over msgr.db's stories table — deleting every story at its expires_at and its file — then waits until
 * the next expires_at, or until [wake] (the Stories tab opened, a story arrived). Started at process start (MsgrApp)
 * and by the Stories tab; ends while the device has no credential. [clear] is the Stories switch's explicit deletion,
 * and [switched] runs it once more after the receive gate has seen the off (MSGR-11.156-ANDROID).
 */
object StoryExpiryRunner {
    /** After an unexpected failure (msgr.db, Keystore), the runner tries again this much later. */
    private const val ERROR_RETRY_MS = 30_000L

    /** How long the second clear waits for the follower to read off before giving up (the runtime was replaced). */
    private const val SETTLE_TIMEOUT_MS = 60_000L

    // detekt InjectDispatcher: a process-lifetime background loop; its store work hops onto MsgrDb.dispatcher.
    @Suppress("InjectDispatcher")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wakeUps = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null
    private var pendingClear: Job? = null

    /** The clock expiry reads; tests pin it. */
    @Volatile
    var clock: () -> Long = System::currentTimeMillis

    /** Runs the loop when it is not running, and wakes it so it deletes what is due and re-reads the next due time. */
    fun start(context: Context) {
        val app = context.applicationContext
        synchronized(this) {
            if (job?.isActive != true) job = scope.launch { loop(app) }
        }
        wake()
    }

    /** Something may be due earlier: a running loop runs a pass at once. */
    fun wake() {
        wakeUps.trySend(Unit)
    }

    /**
     * Deletes every expired story now, on the caller's coroutine (the Stories tab's open), so an expired story never
     * renders even for one frame; returns the next due time.
     */
    // detekt InjectDispatcher: the expiry's store calls hop onto MsgrDb.dispatcher; the blocking leg belongs on IO.
    @Suppress("InjectDispatcher")
    suspend fun expireNow(context: Context): Long? {
        val expiry = expiry(context) ?: return null
        return withContext(Dispatchers.IO) { expiry.runOnce() }
    }

    /** Deletes EVERY stored story and its file (Privacy's Stories switch turned off). */
    @Suppress("InjectDispatcher")
    suspend fun clear(context: Context) {
        expiry(context)?.let { withContext(Dispatchers.IO) { it.clear() } }
    }

    /**
     * MSGR-11.156-ANDROID: Privacy's Stories switch was set [on], in tap order (called on the main thread). Off
     * launches the SECOND clear on this process-lifetime scope — leaving Privacy never cancels it — which waits until
     * the runtime's followed settings value (the one the story gate reads) reads off, then clears again
     * ([clearOnceOff]): a story that passed the gate before the follower caught up is deleted with the rest. Any newer
     * tap supersedes a pending one, so a quick off → on never clears after the user turned Stories back on.
     */
    fun switched(
        context: Context,
        on: Boolean,
    ) {
        val app = context.applicationContext
        synchronized(this) {
            pendingClear?.cancel()
            pendingClear = if (on) null else scope.launch { clearWhenSettled(app) }
        }
    }

    private suspend fun clearWhenSettled(app: Context) {
        Messaging.guarded("stories_clear_failed") {
            val runtime = Messaging.get(app)
            if (runtime != null) {
                clearOnceOff(
                    awaitOff = { withTimeoutOrNull(SETTLE_TIMEOUT_MS) { runtime.awaitStories(false) } },
                    storiesOn = runtime.storiesOn,
                    clear = { clear(app) },
                )
            }
        }
    }

    @Suppress("InjectDispatcher")
    private suspend fun loop(context: Context) {
        while (true) {
            val runner = Messaging.guarded("story_expiry_open_failed") { expiry(context) } ?: return
            val passStartedAt = clock()
            val next =
                Messaging.guarded("story_expiry_failed") { withContext(Dispatchers.IO) { Due(runner.runOnce()) } }
            val nowAfterPass = clock()
            val wait = waitAfter(
                passFailed = next == null,
                nextAt = next?.at,
                passStartedAt = passStartedAt,
                nowAfterPass = nowAfterPass,
            )
            when (wait) {
                Wait.ForWake -> wakeUps.receive()
                is Wait.For -> withTimeoutOrNull(wait.ms) { wakeUps.receive() }
            }
        }
    }

    /**
     * What the loop waits after a pass that started at [passStartedAt] (MSGR-11.157-ANDROID), pure so a JVM test pins
     * it: [ERROR_RETRY_MS] after a failed pass; a wake-up alone when nothing is stored ([nextAt] null). A [nextAt] at
     * or before the pass's start was due for that pass, so it is a row the pass could not delete (or a clock that moved
     * back): the loop backs off [ERROR_RETRY_MS] rather than passing again at once, so it never spins on Keystore
     * loads and SQLCipher queries. Otherwise the wait is measured from [nowAfterPass], read after the pass completes
     * (MSGR-11.158-ANDROID), so its duration does not extend the deadline. A deadline reached or crossed during the
     * pass waits 1 ms. Never a wait of 0 or less.
     */
    internal fun waitAfter(
        passFailed: Boolean,
        nextAt: Long?,
        passStartedAt: Long,
        nowAfterPass: Long,
    ): Wait = when {
        passFailed -> Wait.For(ERROR_RETRY_MS)
        nextAt == null -> Wait.ForWake
        nextAt > passStartedAt -> Wait.For((nextAt - nowAfterPass).coerceAtLeast(1L))
        else -> Wait.For(ERROR_RETRY_MS)
    }

    /** :core's expiry over msgr.db, or null while the device has no credential (nothing is stored then). */
    // detekt InjectDispatcher: the credential read is Keystore IPC plus disk, which belongs on IO, as in Messaging.get.
    @Suppress("InjectDispatcher")
    private suspend fun expiry(context: Context): StoryExpiry? {
        val app = context.applicationContext
        withContext(Dispatchers.IO) { DeviceCredentialStore.get(app).load() } ?: return null
        val db = withContext(MsgrDb.dispatcher) { MsgrDb.get(app) }
        val store = dbHopping(StoryStore::class.java, db.stories, MsgrDb.dispatcher)
        val quotes = dbHopping(StoryQuoteExcerpts::class.java, db.messages, MsgrDb.dispatcher)
        return StoryExpiry(store, quotes, clock, { StoryFiles.delete(app, it) }, MsgrLogger)
    }

    /** The next due time a pass found (null: nothing stored). */
    private class Due(
        val at: Long?,
    )

    /** What the loop does after a pass. */
    internal sealed interface Wait {
        /** Nothing stored: wait for a wake-up alone. */
        data object ForWake : Wait

        /** Wait [ms] (always more than 0), or until a wake-up. */
        data class For(
            val ms: Long,
        ) : Wait
    }
}
