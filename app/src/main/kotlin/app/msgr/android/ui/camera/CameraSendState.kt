package app.msgr.android.ui.camera

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.msgr.android.messaging.CaptureSendOutcome
import app.msgr.core.camera.CaptureSendPlan
import app.msgr.core.camera.SendButton
import app.msgr.core.camera.SendSheetRules
import app.msgr.core.camera.SendTarget

/** Why the last Send did not go: shown as one error line on the sheet, the capture kept for another try. */
enum class CameraSendProblem { Failed, TooLarge }

/**
 * Starts the send of capture [captureId] (MSGR-31.19-ANDROID); [done] runs on the main thread. The seam the review
 * route calls: production is [productionCaptureSender] (the messaging runtime's AttachmentRuntime.sendCapture), tests
 * pass their own.
 */
fun interface CaptureSender {
    fun send(
        captureId: String,
        plan: CaptureSendPlan,
        caption: String?,
        done: (CaptureSendOutcome) -> Unit,
    )
}

/**
 * What the review and send screen holds between taps (MSGR-31.19-ANDROID): the search text, the caption, the picked
 * rows (by [SendTarget.key], so a pick survives a search that hides its row) and whether a send is under way. Plain
 * values with no Android types, so every rule is JVM-tested; the route owns one per capture and the stateless screen
 * only renders it. The rows themselves are rules in :core ([SendSheetRules]).
 */
class CameraSendState {
    var query by mutableStateOf("")
    var caption by mutableStateOf("")

    /** The picked rows' keys, in the order picked. */
    var selection by mutableStateOf<Set<String>>(emptySet())
        private set

    /** True from the tap on Send until the send came back: the sheet is read-only and Send cannot fire again. */
    var sending by mutableStateOf(false)
        private set

    var problem by mutableStateOf<CameraSendProblem?>(null)
        private set

    /** Taps [key]; ignored while sending, so the plan that went out cannot change under it. */
    fun toggle(key: String) {
        if (!sending) selection = SendSheetRules.toggle(selection, key)
    }

    /** The rows still shown for the typed search. */
    fun visible(all: List<SendTarget>): List<SendTarget> = SendSheetRules.visible(all, query)

    /** The Send button for what is picked among [all] (a pick naming no row counts for nothing). */
    fun button(all: List<SendTarget>): SendButton = SendSheetRules.sendButton(SendSheetRules.plan(selection, all).count)

    /**
     * The tap on Send: the plan to send, and from now on [sending]; null (nothing happens) when nobody is picked or a
     * send is already under way — a double tap sends once.
     */
    fun begin(all: List<SendTarget>): CaptureSendPlan? {
        val plan = SendSheetRules.plan(selection, all).takeIf { !sending && it.count > 0 }
        if (plan != null) {
            sending = true
            problem = null
        }
        return plan
    }

    /** The send did not go: the sheet is live again, with [why] on it. */
    fun failed(why: CameraSendProblem) {
        sending = false
        problem = why
    }

    companion object {
        /** The caption field's cap: a caption is a line or two, and the document it rides in is small. */
        const val MAX_CAPTION_CHARS = 1_000
    }
}
