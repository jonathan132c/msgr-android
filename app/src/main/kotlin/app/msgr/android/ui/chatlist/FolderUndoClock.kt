package app.msgr.android.ui.chatlist

/**
 * The undo window's clock source for [ChatFoldersRoute]. Production reads the wall clock; an instrumented test pins
 * it, so a loaded emulator can never let the 5 s window lapse between two taps, and the expiry is driven by moving
 * the pinned time — never by sleeping. Production code only reads [now]; only tests assign it. Deliberately not
 * `@VisibleForTesting`: the route reads it in production, which lint's VisibleForTests check refuses.
 */
object FolderUndoClock {
    /** The current time in milliseconds, as the undo window reads it. */
    @Volatile
    var now: () -> Long = System::currentTimeMillis
}
