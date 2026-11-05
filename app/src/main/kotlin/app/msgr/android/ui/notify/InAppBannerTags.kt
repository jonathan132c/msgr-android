package app.msgr.android.ui.notify

/** Stable test tags of the in-app message banner (MSGR-19.1-ANDROID). */
object InAppBannerTags {
    /** The banner card itself: the polite live region, the held-press and swipe-up surface. */
    const val BANNER = "in-app-banner"

    /** The tap target that opens the banner's conversation ("Open <name>"). */
    const val OPEN = "in-app-banner-open"

    /** The close button ("Dismiss"). */
    const val DISMISS = "in-app-banner-dismiss"

    /** The 2dp accent line counting down the banner's life (absent under reduced motion). */
    const val TIMER = "in-app-banner-timer"
}
