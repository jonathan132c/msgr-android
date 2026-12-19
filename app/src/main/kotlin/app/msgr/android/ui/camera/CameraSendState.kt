package app.msgr.android.ui.camera

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.msgr.android.messaging.CaptureSendResult
import app.msgr.core.camera.CaptureSendPlan
import app.msgr.core.camera.PhotoEdits
import app.msgr.core.camera.SendButton
import app.msgr.core.camera.SendSheetRules
import app.msgr.core.camera.SendTarget
import app.msgr.core.chatlist.ConversationRow

/** Why the last Send did not go: shown as one error line on the sheet, the capture kept for another try. */
enum class CameraSendProblem { Failed, TooLarge }

/**
 * Starts the send of capture [captureId] (MSGR-31.19-ANDROID); [done] runs on the main thread. The seam the review
 * route calls: production is [productionCaptureSender] (the messaging runtime's AttachmentRuntime.sendCapture), tests
 * pass their own. [edits] (MSGR-31.22-ANDROID) has NO default, so no caller can silently drop the user's edits; [done]
 * says whether they went into the stored capture ([CaptureSendResult.editsCommitted]).
 */
fun interface CaptureSender {
    fun send(
        captureId: String,
        plan: CaptureSendPlan,
        caption: String?,
        edits: PhotoEdits,
        done: (CaptureSendResult) -> Unit,
    )
}

/**
 * What the review and send screen holds between taps (MSGR-31.19-ANDROID): the search text, the caption, the picked
 * rows (by [SendTarget.key], so a pick survives a search that hides its row) and whether a send is under way. Plain
 * values with no Android types, so every rule is JVM-tested; the route owns one per capture and the stateless screen
 * only renders it. The rows themselves are rules in :core ([SendSheetRules]). [hdDefault] (MSGR-31.7-ANDROID) is what
 * HD starts as for this capture; a later [seedHd] can replace it until the user taps the toggle. [preselected]
 * (MSGR-31.11-ANDROID, [SendSheetRules.preselected]) is what the review starts with picked: My story for the Stories
 * entry. It is an ordinary selection, so a tap unchecks it and View once keeps it but ignores it.
 */
// detekt TooManyFunctions: one door per tap (the sheet's `begin`, a conversation's `beginTo`) and one per held toggle;
// the rules are one object's state, and splitting it would scatter what a double tap must see together.
@Suppress("TooManyFunctions")
class CameraSendState(
    hdDefault: Boolean = false,
    preselected: Set<String> = emptySet(),
) {
    var query by mutableStateOf("")
    var caption by mutableStateOf("")

    /** The picked rows' keys, in the order picked. */
    var selection by mutableStateOf(preselected)
        private set

    /** True from the tap on Send until the send came back: the sheet is read-only and Send cannot fire again. */
    var sending by mutableStateOf(false)
        private set

    var problem by mutableStateOf<CameraSendProblem?>(null)
        private set

    private var hold: () -> Boolean = { false }

    /**
     * Send waits while [condition] holds (MSGR-31.9-ANDROID review round 1: Blur faces' detection still on its way), so
     * the route wires its edit state's `detecting` here. [condition] should read snapshot state, so [held] recomposes.
     */
    fun holdWhile(condition: () -> Boolean) {
        hold = condition
    }

    /** Whether Send is held now: drawn as such, and [begin] / [beginTo] start nothing. */
    val held: Boolean get() = !sending && hold()

    /**
     * View once (MSGR-31.20-ANDROID): every chat message is a view-once photo, and My story is neither selectable nor
     * live. Frozen while sending like the rest of the sheet.
     */
    var viewOnce by mutableStateOf(false)
        private set

    /** Flips View once; ignored while sending. A My story pick made before is kept (it is live again when off). */
    fun toggleViewOnce() {
        if (!sending) viewOnce = !viewOnce
    }

    /**
     * HD (MSGR-31.7-ANDROID): this send goes at the original resolution. It starts as the server-chosen default and a
     * tap overrides it for THIS capture only — the next capture's state starts from the default again. It combines with
     * View once and with My story, and is frozen while sending like the rest of the sheet.
     */
    var hd by mutableStateOf(hdDefault)
        private set

    private var hdTouched = false

    /** Flips HD; ignored while sending. From the first tap on, [seedHd] no longer replaces the user's choice. */
    fun toggleHd() {
        if (sending) return
        hdTouched = true
        hd = !hd
    }

    /**
     * Applies the default read after the screen opened (the stored value is read off the main thread: on IO inside
     * MediaConfigSync.hdDefault, MSGR-11.254-ANDROID): only while the user has not tapped the toggle and no send runs,
     * so a late read never overrides a choice or a send's plan.
     */
    fun seedHd(default: Boolean) {
        if (!hdTouched && !sending) hd = default
    }

    /** Whether [target] can be picked now: My story cannot while View once is on. */
    fun offered(target: SendTarget): Boolean = SendSheetRules.offered(target, viewOnce)

    /** Whether [target]'s box reads checked: picked AND offered (a retained My story pick is drawn unchecked). */
    fun isChecked(target: SendTarget): Boolean = target.key in selection && offered(target)

    /**
     * Taps [key]; ignored while sending, so the plan that went out cannot change under it, and for My story while
     * View once is on.
     */
    fun toggle(key: String) {
        val refused = viewOnce && key == SendTarget.MyStory.key
        if (!sending && !refused) selection = SendSheetRules.toggle(selection, key)
    }

    /** The rows still shown for the typed search. */
    fun visible(all: List<SendTarget>): List<SendTarget> = SendSheetRules.visible(all, query)

    /** The Send button for what is picked among [all] (a pick naming no row counts for nothing). */
    fun button(all: List<SendTarget>): SendButton {
        val plan = SendSheetRules.plan(selection, all, viewOnce)
        return SendSheetRules.sendButton(plan.count)
    }

    /**
     * The tap on Send: the plan to send, and from now on [sending]; null (nothing happens) when nobody is picked or a
     * send is already under way — a double tap sends once.
     */
    fun begin(all: List<SendTarget>): CaptureSendPlan? {
        val plan = SendSheetRules.plan(selection, all, viewOnce, hd).takeIf { !sending && !held && it.count > 0 }
        if (plan != null) {
            sending = true
            problem = null
        }
        return plan
    }

    /**
     * The tap on a conversation camera's Send (MSGR-31.21-ANDROID): the plan for [row] alone
     * ([SendSheetRules.conversationPlan], with this capture's View once and HD), and from now on [sending]; null
     * (nothing happens) while a send is already under way — a double tap sends once.
     */
    fun beginTo(row: ConversationRow): CaptureSendPlan? {
        if (sending || held) return null
        sending = true
        problem = null
        return SendSheetRules.conversationPlan(row, viewOnce, hd)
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
