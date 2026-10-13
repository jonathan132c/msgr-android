package app.msgr.android.push

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs [work] in [scope] and blocks the caller at most [budgetMs] (MSGR-11.20-ANDROID); true when it finished in
 * time. onMessageReceived must return inside Android's ~10 s window, but an in-flight HTTP or receipt call cannot be
 * cancelled cooperatively, and interrupting it mid protocol work is not safe. So the wait is bounded, not the work:
 * past the budget the call finishes in the background, and MailboxFetcher's own deadline stops the drain before the
 * next envelope or page. Anything unfinished stays on the server (DELETE only after Ack).
 */
internal fun runWithinBudget(
    scope: CoroutineScope,
    budgetMs: Long,
    work: suspend () -> Unit,
): Boolean = runBlocking {
    val job = scope.launch { work() }
    withTimeoutOrNull(budgetMs) { job.join() } != null
}
