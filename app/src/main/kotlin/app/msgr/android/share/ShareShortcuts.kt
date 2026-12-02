package app.msgr.android.share

import android.content.Context
import android.content.Intent
import androidx.core.app.Person
import androidx.core.content.LocusIdCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.msgr.android.MainActivity
import app.msgr.android.device.DeviceCredentialStore
import app.msgr.android.log.MsgrLogger
import app.msgr.android.notify.MessageNotifier
import app.msgr.android.ui.chatlist.openConversationDao
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.chatlist.ShareShortcutRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

/**
 * Publishes recent conversations as sharing shortcuts (MSGR-28.2-ANDROID), so they can appear as direct-share targets
 * in the system share sheet's suggestion row and a tap shares straight into that chat (PendingShare, ShareEffects).
 *
 * One process-wide loop follows ConversationDao.conversations — re-emitted on every msgr.db conversation write, so the
 * set follows the chats the user messages — and replaces the dynamic shortcuts with :core's
 * [ShareShortcutRules.published] set whenever that set changes, debounced (the platform rate-limits background
 * updates). A shortcut carries only what the launcher needs: the chat's stored name (label and Person name), its avatar
 * ([ShareShortcutIcons]) and its conversation id (shortcut id, locus id, launcher-tap extra) — never a preview, draft
 * or message. Started on process start and every app foreground; with no device credential (never registered, or the
 * server refused it) it withdraws every shortcut and ends.
 */
object ShareShortcuts {
    /** The category every published shortcut carries; res/xml/shortcuts.xml's share-target names the same one. */
    const val CATEGORY = "app.msgr.android.category.SHARE_TARGET"

    private const val DEBOUNCE_MS = 500L
    private const val TAG = "msgr.share"

    // detekt InjectDispatcher: a process-lifetime background loop; the DAO hops its reads onto MsgrDb.dispatcher.
    @Suppress("InjectDispatcher")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val publishedIds = MutableStateFlow<List<String>?>(null)

    /**
     * The conversation ids last handed to the launcher, in order; null until the first publish of this loop. The
     * signal a test waits on, so a publisher that never runs cannot pass a test of what it would publish.
     */
    val published: StateFlow<List<String>?> = publishedIds.asStateFlow()

    /** Starts the loop each time the whole app comes to the foreground (a registration may just have finished). */
    fun foregroundObserver(context: Context): DefaultLifecycleObserver {
        val app = context.applicationContext
        return object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = start(app)
        }
    }

    /** Runs the loop when it is not running. */
    fun start(context: Context) {
        val app = context.applicationContext
        synchronized(this) {
            if (job?.isActive != true) job = scope.launch { guarded(app) }
        }
    }

    /** [run], with a failure (Keystore, msgr.db, the shortcut service) logged as an event and the loop ended. */
    private suspend fun guarded(context: Context) = try {
        run(context)
    } catch (e: CancellationException) {
        throw e
    } catch (
        // detekt TooGenericExceptionCaught: any failure ends this best-effort loop; the next foreground restarts it.
        @Suppress("TooGenericExceptionCaught") e: Exception,
    ) {
        MsgrLogger.error(TAG, "share_shortcuts_failed", e)
    }

    /** Tests only: ends the loop and forgets what it published, so the next [start] follows a fresh msgr.db. */
    fun stopForTest() {
        synchronized(this) {
            job?.cancel()
            job = null
        }
        publishedIds.value = null
    }

    @OptIn(FlowPreview::class)
    private suspend fun run(context: Context) {
        if (!signedIn(context)) {
            withdraw(context)
            return
        }
        val dao = openConversationDao(context, "share_shortcuts_db_open_failed") ?: return
        val max = minOf(ShortcutManagerCompat.getMaxShortcutCountPerActivity(context), ShareShortcutRules.MAX_PUBLISHED)
        dao.conversations
            .map { rows -> ShareShortcutRules.published(rows, max).map(ShareTarget::of) }
            .distinctUntilChanged()
            .debounce(DEBOUNCE_MS)
            .takeWhile { signedIn(context) }
            .collect { targets -> publish(context, targets) }
        // Reached only once the credential is gone: a signed-out device's launcher stops offering its chats.
        withdraw(context)
    }

    private fun publish(
        context: Context,
        targets: List<ShareTarget>,
    ) {
        val shortcuts = targets.mapIndexed { rank, target -> shortcutOf(context, target, rank) }
        if (ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)) {
            publishedIds.value = targets.map { it.id }
            MsgrLogger.info(TAG, "share_shortcuts_published")
        } else {
            MsgrLogger.warn(TAG, "share_shortcuts_rate_limited")
        }
    }

    private fun withdraw(context: Context) {
        ShortcutManagerCompat.removeAllDynamicShortcuts(context)
        publishedIds.value = emptyList()
    }

    private fun signedIn(context: Context): Boolean = DeviceCredentialStore.get(context).load() != null

    /**
     * The sharing shortcut for [target] at [rank] (0 = most recent): name, avatar and conversation id only. A tap from
     * the share sheet sends ACTION_SEND with this shortcut's id to MainActivity (res/xml/shortcuts.xml); a tap from the
     * launcher's own shortcut menu opens the conversation through the same extra a message notification uses.
     */
    internal fun shortcutOf(
        context: Context,
        target: ShareTarget,
        rank: Int,
    ): ShortcutInfoCompat = ShortcutInfoCompat
        .Builder(context, target.id)
        .setShortLabel(target.title)
        .setRank(rank)
        .setLongLived(true)
        .setLocusId(LocusIdCompat(target.id))
        .setPerson(Person.Builder().setName(target.title).build())
        .setCategories(setOf(CATEGORY))
        .setIcon(ShareShortcutIcons.icon(context, target.title, target.peerAci))
        .setIntent(
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .putExtra(MessageNotifier.EXTRA_CONVERSATION_ID, target.id),
        ).build()

    /** What one published shortcut is built from: never the row's preview, draft or anything else. */
    internal data class ShareTarget(
        val id: String,
        val title: String,
        val peerAci: String?,
    ) {
        /** Id only, like ConversationRow: a title never reaches a log line by accident. */
        override fun toString(): String = "ShareTarget(id=$id)"

        companion object {
            /** The published fields of [row], which [ShareShortcutRules.published] only returns with a title. */
            fun of(row: ConversationRow): ShareTarget = ShareTarget(row.id, row.title.orEmpty(), row.peerAci)
        }
    }
}
