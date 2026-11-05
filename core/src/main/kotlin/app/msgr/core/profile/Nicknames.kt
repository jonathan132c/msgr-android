package app.msgr.core.profile

import app.msgr.core.content.Content
import app.msgr.core.log.Logger

/**
 * The save side of private nicknames (MSGR-18.4-ANDROID): the nickname sheet's Save and Remove. A change is recorded
 * in [store] first — that write IS the save, with or without linked devices — and then handed to [sync] as ONE
 * `nicknameSync` document for this account's own other devices (MessageSender.syncNickname), never for the peer.
 *
 * Its timestamp is the clock's, but always newer than the stored change, so a local save is never lost to the
 * newest-wins rule behind a sibling's change stamped by a clock that runs ahead. Logs event names only: the nickname
 * and the peer never reach [logger].
 */
class Nicknames(
    private val store: NicknameStore,
    private val sync: (Content.NicknameSync) -> Unit,
    private val clock: () -> Long,
    private val logger: Logger? = null,
) {
    /** The nickname shown for [peerAci], or null when none is set. */
    fun current(peerAci: String): String? = store.nickname(peerAci)?.shown

    /**
     * Saves [input] (trimmed) as [peerAci]'s nickname; false — nothing stored or synced — when it is blank, longer
     * than [NicknameRules.MAX_CHARS] user-perceived characters, or the nickname already set.
     */
    fun save(
        peerAci: String,
        input: String,
    ): Boolean {
        val nickname = NicknameRules.normalize(input)?.takeIf { it.isNotEmpty() }
        if (nickname == null) logger?.warn(TAG, "nickname_save_refused")
        return nickname != null && change(peerAci, nickname)
    }

    /** Removes [peerAci]'s nickname; false when none is set. */
    fun remove(peerAci: String): Boolean = change(peerAci, "")

    private fun change(
        peerAci: String,
        nickname: String,
    ): Boolean {
        val previous = store.nickname(peerAci)
        val timestamp = previous?.updatedAt?.let { maxOf(clock(), it + 1) } ?: clock()
        val changed = previous?.nickname.orEmpty() != nickname && store.apply(peerAci, nickname, timestamp)
        if (!changed) {
            logger?.info(TAG, "nickname_unchanged")
        } else {
            logger?.info(TAG, if (nickname.isEmpty()) "nickname_removed" else "nickname_saved")
            sync(Content.NicknameSync(timestamp, peerAci, nickname))
        }
        return changed
    }

    private companion object {
        const val TAG = "msgr.nickname"
    }
}
