package app.msgr.android.profile

/**
 * At most one profile fetch per contact at a time (MSGR-11.24-ANDROID). A peer can share a changed key in message
 * after message, and each one used to start a fresh fetch with its own ~12.5-minute retry chain; now a request for a
 * contact whose fetch is still running only marks it to run ONCE more after the current one ends — however many
 * requests arrived — so the newest key is still fetched with, and the HTTP per contact is bounded. Pure and
 * thread-safe, so the rule unit-tests on the JVM.
 */
internal class FetchCoalescer {
    private val lock = Any()

    /** Contacts with a fetch running, mapped to whether another was asked for meanwhile. */
    private val running = HashMap<String, Boolean>()

    /** True when the caller should start a fetch for [key]; false when one is running (it will run once more). */
    fun request(key: String): Boolean = synchronized(lock) {
        if (key in running) {
            running[key] = true
            false
        } else {
            running[key] = false
            true
        }
    }

    /**
     * The running fetch for [key] ended: true when a request arrived meanwhile, and the caller must fetch again (still
     * holding the slot); false when it is done and the slot is free.
     */
    fun finish(key: String): Boolean = synchronized(lock) {
        if (running[key] == true) {
            running[key] = false
            true
        } else {
            running.remove(key)
            false
        }
    }

    /** The running fetch for [key] was cancelled: frees the slot, dropping any pending re-run. */
    fun abandon(key: String) {
        synchronized(lock) { running.remove(key) }
    }
}
