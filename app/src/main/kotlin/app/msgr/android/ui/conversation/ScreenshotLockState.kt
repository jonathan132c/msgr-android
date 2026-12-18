package app.msgr.android.ui.conversation

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.Messaging
import app.msgr.android.ui.nav.openSettings
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.screenshots.ScreenshotPrivacy
import app.msgr.core.settings.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Why a conversation shows the lock card instead of its messages and composer (MSGR-33.9-ANDROID, part 5): this phone
 * allows screenshots while the chat requires them blocked. [Pending] is the moment before msgr.db has said whether the
 * chat requires it — the screen draws its header and nothing else, never content — and [Direct] / [Group] pick the
 * card's explanation.
 */
enum class ScreenshotLock {
    Pending,
    Direct,
    Group,
}

/** The pure rule that turns "does this chat require blocking" and the setting into a [ScreenshotLock], or null. */
internal object ScreenshotLockRule {
    /**
     * [requires]: the peer's requirement of this phone (direct) or the group's flag; null while not read. [setting]:
     * the Block screenshots setting; null while not read, which counts as allowing — so a chat that requires blocking
     * shows no content before the setting is known (fail closed). A chat that does not require it is open whatever
     * the setting says.
     */
    fun of(
        requires: Boolean?,
        setting: Boolean?,
        group: Boolean,
    ): ScreenshotLock? = when {
        requires == null -> ScreenshotLock.Pending
        ScreenshotPrivacy.locked(setting, requires) -> if (group) ScreenshotLock.Group else ScreenshotLock.Direct
        else -> null
    }
}

/**
 * This conversation's screenshot-privacy state for the route: the [lock] (null: open), whether the peer reports being
 * locked out of this chat ([peerLocked], the banner above the composer) and [turnOn], the lock card's button.
 */
internal class ScreenshotChat(
    val lock: ScreenshotLock?,
    val peerLocked: Boolean,
    val turnOn: () -> Unit,
)

/**
 * The conversation's [ScreenshotChat], read live from msgr.db: the requirement from the screenshot_requirements table
 * (a direct chat) or the group's flag, and the Block screenshots setting as a `Boolean?` that is null until read. It
 * deliberately does NOT reuse the shell's rememberBlockScreenshots, which seeds `true` — that would read as "blocking
 * is on" and show content before the first read.
 */
@Composable
internal fun rememberScreenshotChat(conversation: ConversationRow?): ScreenshotChat {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val db by produceState<MsgrDb?>(initialValue = null, context) { value = openDb(context) }
    val settings by produceState<Settings?>(initialValue = null, context) { value = openSettings(context) }
    val kind = conversation?.kind
    val peerAci = conversation?.peerAci
    val id = conversation?.id
    // The lock decides whether the message list exists at all, so the values it is derived from are written on the
    // main thread: a LazyColumn first composed by a recomposition off a looper thread (as a compose test's unconfined
    // effect dispatcher runs one when msgr.db's dispatcher emits) fails in Choreographer.getInstance().
    val requires by remember(db, kind, peerAci, id) {
        requirementFlow(db, kind, peerAci, id)
    }.collectAsState(initial = null, context = Dispatchers.Main.immediate)
    val setting by remember(settings) {
        settings?.blockScreenshots?.map<Boolean, Boolean?> { it } ?: flowOf(null)
    }.collectAsState(initial = null, context = Dispatchers.Main.immediate)
    val peerLocked by remember(db, peerAci, kind) {
        val dao = db?.screenshots
        if (dao != null && peerAci != null && kind == ConversationKind.Direct) {
            dao.peerReportsLockedFlow(peerAci)
        } else {
            flowOf(false)
        }
    }.collectAsState(initial = false)
    val isGroup = kind == ConversationKind.Group
    // A conversation row not read yet is Pending, never open: the message page is collected apart from it and may
    // arrive first, and nothing of a chat that requires blocking may show before that is known (fail closed).
    val lock = ScreenshotLockRule.of(requires.takeIf { conversation != null }, setting, isGroup)
    return ScreenshotChat(lock, peerLocked, turnOn = { scope.launch { settings?.setBlockScreenshots(true) } })
}

/**
 * The Block screenshots setting from msgr.db as a `Boolean?` that is null until the first read — which counts as
 * allowing screenshots, so anything gated on it fails closed ([ScreenshotPrivacy.locked]). Not the shell's
 * rememberBlockScreenshots, which seeds `true`.
 */
@Composable
internal fun rememberBlockScreenshotsSetting(): Boolean? {
    val context = LocalContext.current.applicationContext
    val settings by produceState<Settings?>(initialValue = null, context) { value = openSettings(context) }
    val setting by remember(settings) {
        settings?.blockScreenshots?.map<Boolean, Boolean?> { it } ?: flowOf(null)
    }.collectAsState(initial = null)
    return setting
}

/** Whether this chat requires screenshot blocking of this phone; a flow of null until msgr.db is open. */
private fun requirementFlow(
    db: MsgrDb?,
    kind: ConversationKind?,
    peerAci: String?,
    id: String?,
): Flow<Boolean?> = when {
    db == null || kind == null || id == null -> flowOf(null)
    kind == ConversationKind.Group -> db.groups.blocksScreenshottersFlow(id)
    kind == ConversationKind.Direct && peerAci != null -> db.screenshots.theirsFlow(peerAci)
    else -> flowOf(false)
}

private suspend fun openDb(context: Context): MsgrDb? = Messaging.guarded("screenshot_db_open_failed") {
    withContext(MsgrDb.dispatcher) { MsgrDb.get(context) }
}

/** This state with [chat]'s screenshot privacy applied: a locked view, or the peer-locked banner flag. */
internal fun ConversationUiState.withScreenshots(chat: ScreenshotChat): ConversationUiState {
    val lock = chat.lock ?: return copy(peerLocked = chat.peerLocked)
    return lockedBy(lock)
}

/**
 * This state as a locked conversation shows it: the header's facts only. No message, notice, pinned banner, reaction,
 * menu, viewer, typing row or video store — the route feeds a locked chat no rows at all — and [lock] set so the screen
 * draws the card.
 */
internal fun ConversationUiState.lockedBy(lock: ScreenshotLock): ConversationUiState = copy(
    messages = emptyList(),
    pinned = null,
    peerTyping = false,
    viewOnceOpen = null,
    imageOpen = null,
    videos = null,
    reactions = emptyMap(),
    menu = null,
    scrollTo = null,
    notice = null,
    olderMessagesMayExist = false,
    screenshotLock = lock,
)
