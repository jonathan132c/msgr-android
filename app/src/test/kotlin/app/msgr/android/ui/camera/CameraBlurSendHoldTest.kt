package app.msgr.android.ui.camera

import app.msgr.core.camera.NormRect
import app.msgr.core.camera.SendSheetRules
import app.msgr.core.chatlist.ConversationRow
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-31.9-ANDROID review (round 1, important): Send never starts while Blur faces is on and its detection has not
 * answered, so a photo cannot leave with the faces unblurred while the switch reads on.
 */
class CameraBlurSendHoldTest {
    private val mara = ConversationRow("mara", peerAci = "aci-mara", title = "Mara Okafor", lastMessageAt = 2)
    private val all = SendSheetRules.targets(listOf(mara), emptyList(), "aci-self")
    private val face = NormRect(0.1f, 0.2f, 0.3f, 0.4f)

    /** The two states wired as the review route wires them. */
    private fun wired(): Pair<CameraSendState, CameraEditState> {
        val send = CameraSendState()
        val edit = CameraEditState { send.sending }
        send.holdWhile { edit.detecting }
        return send to edit
    }

    @Test
    fun `Send is held while a detection is on its way, on the sheet and in a conversation`() {
        val (send, edit) = wired()
        send.toggle("chat:mara")

        edit.toggleBlur()

        assertTrue(edit.detecting, "detecting right after the switch turned on")
        assertTrue(send.held, "Send held while detecting")
        assertNull(send.begin(all), "the sheet's Send started while detecting")
        assertNull(send.beginTo(mara), "the conversation's Send started while detecting")
        assertFalse(send.sending, "nothing is under way")
    }

    @Test
    fun `Send is free once the detector answered, and its areas are in the list the send flattens`() {
        val (send, edit) = wired()
        send.toggle("chat:mara")
        edit.toggleBlur()

        edit.detected(edit.blurGeneration, listOf(face))

        assertFalse(edit.detecting, "answered")
        assertNotNull(send.begin(all), "Send after the answer")
        assertTrue(edit.edits.hasBlur, "the detected face is in the list: ${edit.edits.blurs}")
    }

    @Test
    fun `a failed detection frees Send, keeps the switch on for dragged areas and says it failed`() {
        val (send, edit) = wired()
        edit.toggleBlur()

        edit.detected(edit.blurGeneration, null)

        assertFalse(edit.detecting, "a failure is an answer")
        assertTrue(edit.blurFailed, "the failure is shown")
        assertTrue(edit.blurOn, "the switch stays on so an area can still be dragged")
        assertFalse(send.held, "Send is free again")
        edit.toggleBlur()
        assertFalse(edit.blurFailed, "turning the switch off clears the failure line")
    }

    @Test
    fun `turning Blur faces off while detecting frees Send`() {
        val (send, edit) = wired()
        edit.toggleBlur()

        edit.toggleBlur()

        assertFalse(edit.detecting, "nothing awaited once off")
        assertFalse(send.held, "Send free once off")
    }
}
