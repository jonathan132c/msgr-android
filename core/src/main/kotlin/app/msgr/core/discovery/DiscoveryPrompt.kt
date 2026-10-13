package app.msgr.core.discovery

/** What can start contact discovery. Only [UserOpenedFindContacts] is the user asking for it. */
enum class DiscoveryTrigger {
    /** The user opened "Find contacts" (or tapped its "Allow access" button). */
    UserOpenedFindContacts,

    /** The app process started. */
    AppLaunch,

    /** The app came to the foreground. */
    Foreground,

    /** A message arrived. */
    MessageReceived,

    /** Any automatic, background refresh. */
    BackgroundRefresh,
}

/** What to do for one trigger. */
enum class DiscoveryDecision {
    /** The contacts permission is held: read the numbers and look them up. */
    Run,

    /** Ask for the contacts permission now (in context, because the user asked for this). */
    RequestPermission,

    /** No permission and the user did not ask: skip silently, the app carries on without discovery. */
    Skip,
}

/**
 * The contacts-permission policy (MSGR-2.8-ANDROID AC4): READ_CONTACTS is requested in context and never at launch.
 * Without it the app continues without discovery, and the ONLY thing that may prompt again is the user opening "Find
 * contacts" — launch, foreground, a received message or any automatic refresh skip silently. Pure, so every trigger ×
 * permission combination is a JVM test.
 */
object DiscoveryPrompt {
    /** True only for the user opening "Find contacts" without the permission. */
    fun shouldRequest(
        trigger: DiscoveryTrigger,
        granted: Boolean,
    ): Boolean = trigger == DiscoveryTrigger.UserOpenedFindContacts && !granted

    /** Run with the permission; request it only when [shouldRequest]; otherwise skip. */
    fun decide(
        trigger: DiscoveryTrigger,
        granted: Boolean,
    ): DiscoveryDecision = when {
        granted -> DiscoveryDecision.Run
        shouldRequest(trigger, granted) -> DiscoveryDecision.RequestPermission
        else -> DiscoveryDecision.Skip
    }
}
