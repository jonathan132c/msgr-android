package app.msgr.android.ui.camera

import app.msgr.core.camera.SendButton
import app.msgr.core.camera.SendSheetRules
import app.msgr.core.camera.SendTarget
import app.msgr.core.chatlist.ConversationRow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-31.19-ANDROID: the review screen's held state — the picked rows to the Send label, a double tap sending once,
 * a failed send giving the sheet back, and a search that hides a picked row not dropping the pick.
 */
class CameraSendStateTest {
    private val mara = ConversationRow("mara", peerAci = "aci-mara", title = "Mara Okafor", lastMessageAt = 2)
    private val dad = ConversationRow("dad", peerAci = "aci-dad", title = "Dad", lastMessageAt = 1)
    private val all = SendSheetRules.targets(listOf(mara, dad), emptyList(), "aci-self")

    @Test
    fun `nothing picked reads disabled and two chats read Send to 2`() {
        val state = CameraSendState()
        assertEquals(SendButton.Disabled, state.button(all), "no recipient")

        state.toggle("chat:mara")
        state.toggle("chat:dad")

        assertEquals(SendButton.SendTo(2), state.button(all), "two chats")
        assertNull(CameraSendState().begin(all), "Send with nobody picked starts nothing")
    }

    @Test
    fun `Send fires once however many times it is tapped, and the sheet is read-only while it runs`() {
        val state = CameraSendState()
        state.toggle("chat:mara")
        state.toggle("story")

        val first = state.begin(all)
        val second = state.begin(all)
        state.toggle("chat:dad")

        assertNotNull(first, "the first tap sends")
        assertEquals(listOf("mara"), first?.chats?.map { it.id }, "the plan's chats")
        assertTrue(first?.story == true, "the plan's story")
        assertNull(second, "the second tap sent again")
        assertEquals(listOf("chat:mara", "story"), state.selection.toList(), "the picks changed while sending")
        assertTrue(state.sending, "sending")
    }

    @Test
    fun `a failed send gives the sheet back with its problem and keeps the picks and the caption`() {
        val state = CameraSendState()
        state.caption = "lunch"
        state.toggle("chat:dad")
        state.begin(all)

        state.failed(CameraSendProblem.TooLarge)

        assertEquals(false, state.sending, "sending after the failure")
        assertEquals(CameraSendProblem.TooLarge, state.problem, "the problem")
        assertEquals(listOf("chat:dad"), state.selection.toList(), "the picks")
        assertEquals("lunch", state.caption, "the caption")
        assertNotNull(state.begin(all), "Send works again")
        assertNull(state.problem, "the problem clears on the next try")
    }

    @Test
    fun `a search hides rows but a hidden pick still counts`() {
        val state = CameraSendState()
        state.toggle("chat:dad")

        state.query = "Mar"

        assertEquals(listOf("story", "chat:mara"), state.visible(all).map(SendTarget::key), "rows for Mar")
        assertEquals(SendButton.SendTo(1), state.button(all), "Dad is hidden but still picked")
    }
}
