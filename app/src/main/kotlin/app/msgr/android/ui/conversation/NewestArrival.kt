package app.msgr.android.ui.conversation

/**
 * Decides when the conversation list scrolls to the bottom (MSGR-3.10-ANDROID): only when a message that was not in
 * the previous emission becomes the newest one. Pure so it unit-tests on the JVM.
 *
 * - The first non-empty emission is a baseline, never an arrival: the route starts from an empty list and then emits
 *   the loaded rows each time the list re-enters composition (back from the timer screen, a rotation), and scrolling
 *   then would override the position the list state just restored.
 * - Removing the newest row (a disappearing message expiring) makes an older, already-shown row the newest; that is
 *   not an arrival either.
 */
internal class NewestArrival {
    private var known: Set<String> = emptySet()

    /** Records [ids] (oldest first) and returns the newest ID when it just arrived, else null. */
    fun observe(ids: List<String>): String? {
        val previous = known
        known = ids.toHashSet()
        val newest = ids.lastOrNull() ?: return null
        return if (previous.isEmpty() || newest in previous) null else newest
    }
}
