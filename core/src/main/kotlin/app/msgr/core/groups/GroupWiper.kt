package app.msgr.core.groups

/**
 * MSGR-33.13-ANDROID: the ONE group-wipe entry point. A confirmed groupDisband ([GroupReceiver.onGroupDisband]), a 404
 * from any group route for a held group ([GroupClient]'s onGroupGone) and the later Disband action all wipe through
 * it, so a disbanded group leaves nothing behind whichever way this device learned of it.
 *
 * :core's [GroupStore.wipeGroup] is the database half (one transaction); :app's implementation then deletes the
 * group's attachment files and cancels its notifications, after the commit. Idempotent: wiping a group this device no
 * longer holds does nothing and answers null.
 */
fun interface GroupWiper {
    /** Wipes group [groupId] from this device; what went, or null when nothing of it was held. */
    fun wipe(groupId: String): GroupWipe?

    /** The wipers :core ships. */
    companion object {
        /** The database half only: [GroupStore.wipeGroup] (the :core tests, which hold no files or notifications). */
        fun of(store: GroupStore): GroupWiper = GroupWiper { store.wipeGroup(it) }
    }
}
