package app.msgr.android.ui.camera

import app.msgr.core.camera.CameraDestination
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
    fun `a conversation send is that one chat with the toggles as they stand, and a double tap sends once`() {
        val state = CameraSendState()
        state.toggleViewOnce()
        state.toggleHd()
        // A pick left in the sheet's selection (a state the conversation mode never reaches) must not widen the plan.
        state.toggle("chat:dad")

        val first = state.beginTo(mara)
        val second = state.beginTo(mara)

        assertEquals(SendSheetRules.conversationPlan(mara, viewOnce = true, hd = true), first, "the plan")
        assertEquals(listOf("mara"), first?.chats?.map { it.id }, "only that conversation")
        assertTrue(first?.story == false && first.contacts.isEmpty(), "no story, no contact: $first")
        assertNull(second, "the second tap sent again")
        assertTrue(state.sending, "sending")
    }

    @Test
    fun `a failed conversation send gives Send back with its problem and the next tap sends again`() {
        val state = CameraSendState()
        state.beginTo(mara)

        state.failed(CameraSendProblem.Failed)
        val again = state.beginTo(mara)

        assertNotNull(again, "Send is live again")
        assertNull(state.problem, "the problem clears as the retry begins")
    }

    @Test
    fun `a late HD default never overrides a tap on a conversation capture`() {
        val state = CameraSendState()
        state.toggleHd()

        state.seedHd(false)

        assertEquals(true, state.beginTo(mara)?.hd, "the tap stands")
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
    fun `view once refuses a My story tap, keeps an earlier pick unchecked and uncounted, then gives it back`() {
        val state = CameraSendState()
        state.toggle("story")
        state.toggle("chat:mara")
        assertEquals(SendButton.SendTo(2), state.button(all), "story and Mara before view once")

        state.toggleViewOnce()

        assertTrue(state.viewOnce, "view once")
        assertTrue(!state.offered(SendTarget.MyStory) && state.offered(SendTarget.Chat(mara)), "who is offered")
        assertTrue("story" in state.selection, "the pick is kept")
        assertTrue(!state.isChecked(SendTarget.MyStory) && state.isChecked(SendTarget.Chat(mara)), "what reads checked")
        assertEquals(SendButton.SendTo(1), state.button(all), "My story is not live")
        state.toggle("story")
        assertTrue("story" in state.selection, "a tap on the inert row changed the selection")

        state.toggleViewOnce()

        assertTrue(!state.viewOnce && state.isChecked(SendTarget.MyStory), "My story is back")
        assertEquals(SendButton.SendTo(2), state.button(all), "story and Mara after view once")
    }

    @Test
    fun `view once alone is never a story plan, and a plan carries the flag`() {
        val storyOnly = CameraSendState()
        storyOnly.toggle("story")
        storyOnly.toggleViewOnce()
        assertEquals(SendButton.Disabled, storyOnly.button(all), "only the retained story pick")
        assertNull(storyOnly.begin(all), "Send starts nothing for a retained story pick")

        val state = CameraSendState()
        state.toggle("story")
        state.toggle("chat:dad")
        state.toggleViewOnce()
        val plan = state.begin(all)

        assertEquals(true, plan?.viewOnce, "the plan's view once")
        assertEquals(false, plan?.story, "the plan's story")
        assertEquals(listOf("dad"), plan?.chats?.map { it.id }, "the plan's chats")
        val plain = CameraSendState()
        plain.toggle("chat:dad")
        assertEquals(false, plain.begin(all)?.viewOnce, "default off")
    }

    @Test
    fun `view once is frozen while a send runs`() {
        val state = CameraSendState()
        state.toggle("chat:mara")
        state.begin(all)

        state.toggleViewOnce()

        assertTrue(!state.viewOnce, "view once flipped while sending")
        state.failed(CameraSendProblem.Failed)
        state.toggleViewOnce()
        assertTrue(state.viewOnce, "view once after the failure gave the sheet back")
    }

    @Test
    fun `hd starts from the default, a tap flips it for this send, and the plan carries it with view once`() {
        val on = CameraSendState(hdDefault = true)
        assertTrue(on.hd, "hd with a default of true")
        assertTrue(!CameraSendState().hd, "hd with no default")

        on.toggle("story")
        on.toggleHd()
        assertTrue(!on.hd, "hd after a tap off")
        assertEquals(false, on.begin(all)?.hd, "the plan's hd after a tap off")
        on.failed(CameraSendProblem.Failed)
        on.toggleHd()
        assertEquals(true, on.begin(all)?.hd, "the plan's hd after tapping back on")
        on.failed(CameraSendProblem.Failed)
        on.toggle("story")
        on.toggleViewOnce()
        on.toggle("chat:mara")
        val plan = on.begin(all)
        assertEquals(true to true, plan?.hd to plan?.viewOnce, "hd with view once")
    }

    @Test
    fun `hd is frozen while a send runs`() {
        val state = CameraSendState(hdDefault = true)
        state.toggle("chat:mara")
        state.begin(all)

        state.toggleHd()

        assertTrue(state.hd, "hd flipped while sending")
        state.failed(CameraSendProblem.Failed)
        state.toggleHd()
        assertTrue(!state.hd, "hd after the failure gave the sheet back")
    }

    @Test
    fun `a default seeded late applies only until the first tap and never during a send`() {
        val untouched = CameraSendState()
        untouched.seedHd(true)
        assertTrue(untouched.hd, "an untouched state takes the seeded default")

        val tapped = CameraSendState()
        tapped.toggleHd()
        tapped.seedHd(false)
        assertTrue(tapped.hd, "a default read after the user tapped must not override the tap")

        val sending = CameraSendState()
        sending.toggle("chat:mara")
        sending.begin(all)
        sending.seedHd(true)
        assertTrue(!sending.hd, "a seeded default changed the plan of a send under way")
    }

    private fun storiesState() = CameraSendState(preselected = SendSheetRules.preselected(CameraDestination.Stories))

    @Test
    fun `a Stories review starts with My story checked, reads Send to 1 and sends one story`() {
        val state = storiesState()

        assertTrue(state.isChecked(SendTarget.MyStory), "My story is checked")
        assertEquals(SendButton.SendTo(1), state.button(all), "the button")
        val plan = state.begin(all)
        assertTrue(plan?.story == true, "the plan's story: $plan")
        assertEquals(emptyList<String>(), plan?.chats?.map { it.id }, "the plan's chats")
        assertEquals(1, plan?.count, "the plan's count")
    }

    @Test
    fun `view once on a Stories review unchecks My story, disables Send and refuses a begin`() {
        val state = storiesState()

        state.toggleViewOnce()

        assertTrue(!state.isChecked(SendTarget.MyStory), "My story reads unchecked")
        assertTrue(!state.offered(SendTarget.MyStory), "My story is not offered")
        assertEquals(SendButton.Disabled, state.button(all), "Send is disabled")
        assertNull(state.begin(all), "nothing begins")
        assertTrue(!state.sending, "sending stays false")
    }

    @Test
    fun `view once with Mara picked on a Stories review sends her a view once photo and no story`() {
        val state = storiesState()
        state.toggleViewOnce()

        state.toggle("chat:mara")

        assertEquals(SendButton.SendTo(1), state.button(all), "Send to 1")
        val plan = state.begin(all)
        assertEquals(false, plan?.story, "the plan's story")
        assertEquals(true, plan?.viewOnce, "the plan's view once")
        assertEquals(listOf("mara"), plan?.chats?.map { it.id }, "the plan's chats")
    }

    @Test
    fun `view once off again gives My story back beside Mara`() {
        val state = storiesState()
        state.toggle("chat:mara")
        state.toggleViewOnce()
        state.toggleViewOnce()

        assertTrue(state.isChecked(SendTarget.MyStory), "My story is back")
        assertEquals(SendButton.SendTo(2), state.button(all), "story and Mara")
    }

    @Test
    fun `a tap unchecks the preselected My story`() {
        val state = storiesState()

        state.toggle("story")

        assertTrue(!state.isChecked(SendTarget.MyStory), "unchecked by the tap")
        assertEquals(SendButton.Disabled, state.button(all), "nothing left picked")
    }

    @Test
    fun `the default state starts with nothing picked`() {
        val state = CameraSendState()

        assertEquals(emptySet<String>(), state.selection, "the selection")
        assertEquals(SendButton.Disabled, state.button(all), "the button")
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
