package app.msgr.android.ui.calls

import app.msgr.core.calls.CallHistoryItem

/** What a Calls-tab row can do (MSGR-8.7-ANDROID): the stateless [CallsScreen] hands every tap to this. */
interface CallsActions {
    /** The row body: open the call's conversation. */
    fun onOpen(item: CallHistoryItem)

    /** A callback button: call the row's peer again, by voice or by [video]. */
    fun onCall(
        item: CallHistoryItem,
        video: Boolean,
    )

    /** The failed-load state's "Try again" (MSGR-11.45-ANDROID): open msgr.db again. */
    fun onRetry() = Unit
}
