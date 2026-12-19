package app.msgr.core.camera

import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.chatlist.StatusMark
import app.msgr.core.groups.AddCandidate
import app.msgr.core.messaging.MessageStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-31.19-ANDROID: the Send to sheet's pure rules — who is offered and in what order, the local search, the
 * selection, the Send button's state, the discard question and the sending tick's rule.
 */
class SendSheetRulesTest {
    // detekt LongParameterList: a fixture builder; every parameter but the first two is defaulted.
    @Suppress("LongParameterList")
    private fun chat(
        id: String,
        title: String,
        at: Long?,
        kind: ConversationKind = ConversationKind.Direct,
        peer: String? = "peer-$id",
        request: Boolean = false,
        blocked: Boolean = false,
    ) = ConversationRow(id, kind, peer, title, lastMessageAt = at, request = request, blocked = blocked)

    private val mara = chat("mara", "Mara Okafor", at = 300)
    private val union = chat("union", "Tenants Union", at = 200, kind = ConversationKind.Group, peer = null)
    private val dad = chat("dad", "Dad", at = 100)
    private val quiet = chat("quiet", "Quiet", at = null)
    private val rows = listOf(dad, quiet, mara, union)

    private val contacts =
        listOf(
            AddCandidate("aci-mark", "Mark Lee", "marklee"),
            AddCandidate("peer-mara", "Mara Okafor"),
            AddCandidate("aci-zed", "Zed", "zed.z"),
        )

    private fun keys(targets: List<SendTarget>) = targets.map { it.key }

    @Test
    fun `My story comes first, then the chats newest first with an empty chat last, then contacts without a chat`() {
        val targets = SendSheetRules.targets(rows, contacts, SELF)

        assertEquals(
            listOf("story", "chat:mara", "chat:union", "chat:dad", "chat:quiet", "contact:aci-mark", "contact:aci-zed"),
            keys(targets),
            "the sheet's rows",
        )
    }

    @Test
    fun `a group chat carries its roster size for the Group N members line and no other chat does`() {
        val sizes = mapOf("union" to 5, "mara" to 9)

        val chats = SendSheetRules.targets(rows, contacts, SELF, sizes).filterIsInstance<SendTarget.Chat>()

        assertEquals(5, chats.single { it.row.id == "union" }.memberCount, "the group's member count")
        assertEquals(null, chats.single { it.row.id == "mara" }.memberCount, "a direct chat's member count")
        val unread = SendSheetRules.targets(rows, contacts, SELF).filterIsInstance<SendTarget.Chat>()
        assertEquals(null, unread.single { it.row.id == "union" }.memberCount, "a group whose roster was not read")
    }

    @Test
    fun `a blocked chat, a message request and a contact who already has a chat are never offered twice`() {
        val all =
            rows +
                chat("blocked", "Blocked", at = 900, blocked = true) +
                chat("request", "Stranger", at = 800, request = true)

        val targets = SendSheetRules.targets(all, contacts, SELF)

        assertTrue("chat:blocked" !in keys(targets), "a blocked chat was offered: ${keys(targets)}")
        assertTrue("chat:request" !in keys(targets), "a message request was offered: ${keys(targets)}")
        assertTrue("contact:peer-mara" !in keys(targets), "a contact with a chat was listed again: ${keys(targets)}")
    }

    @Test
    fun `a blank search shows every chat and no contact, a typed one filters chats and contacts locally`() {
        val all = SendSheetRules.targets(rows, contacts, SELF)

        assertEquals(
            listOf("story", "chat:mara", "chat:union", "chat:dad", "chat:quiet"),
            keys(SendSheetRules.visible(all, "  ")),
            "blank query",
        )
        assertEquals(
            listOf("story", "chat:mara", "contact:aci-mark"),
            keys(SendSheetRules.visible(all, "Ma")),
            "query Ma",
        )
        assertEquals(listOf("story", "contact:aci-zed"), keys(SendSheetRules.visible(all, "zed.z")), "a username match")
        assertEquals(listOf("story"), keys(SendSheetRules.visible(all, "nobody")), "no match keeps only My story")
    }

    @Test
    fun `toggle adds at the end and removes, keeping the order picked`() {
        val one = SendSheetRules.toggle(emptySet(), "chat:mara")
        val two = SendSheetRules.toggle(one, "chat:dad")
        val back = SendSheetRules.toggle(two, "chat:mara")

        assertEquals(listOf("chat:mara", "chat:dad"), two.toList(), "two picked")
        assertEquals(listOf("chat:dad"), back.toList(), "one unpicked")
    }

    @Test
    fun `the Send button is disabled with nothing picked and reads the count otherwise`() {
        assertEquals(SendButton.Disabled, SendSheetRules.sendButton(0), "nobody")
        assertEquals(SendButton.SendTo(1), SendSheetRules.sendButton(1), "one")
        assertEquals(SendButton.SendTo(2), SendSheetRules.sendButton(2), "two")
    }

    @Test
    fun `the discard question names a photo or a video`() {
        assertEquals(DiscardPrompt.Photo, SendSheetRules.discardPrompt(isVideo = false), "a photo")
        assertEquals(DiscardPrompt.Video, SendSheetRules.discardPrompt(isVideo = true), "a clip")
    }

    @Test
    fun `a plan resolves the picked keys, even ones a search is hiding, and drops keys that name no row`() {
        val all = SendSheetRules.targets(rows, contacts, SELF)

        val plan = SendSheetRules.plan(setOf("contact:aci-mark", "story", "chat:dad", "chat:gone"), all)

        assertTrue(plan.story, "My story was picked")
        assertEquals(listOf("dad"), plan.chats.map { it.id }, "chats")
        assertEquals(listOf("aci-mark"), plan.contacts.map { it.aci }, "contacts")
        assertEquals(3, plan.count, "recipients counted: the stale key is not one")
        assertEquals("Contact(aci=aci-mark)", plan.contacts.single().toString(), "a contact prints its aci only")
    }

    @Test
    fun `a conversation plan is that one chat and nothing else, whatever kind of chat it is`() {
        listOf(mara, union, chat("self", "Note to Self", at = 1, peer = SELF)).forEach { row ->
            val plan = SendSheetRules.conversationPlan(row)

            assertEquals(listOf(row.id), plan.chats.map { it.id }, "chats of ${row.id}")
            assertEquals(false, plan.story, "never My story: ${row.id}")
            assertTrue(plan.contacts.isEmpty(), "no contact: ${row.id}")
            assertEquals(1, plan.count, "one recipient: ${row.id}")
        }
    }

    @Test
    fun `a conversation plan carries view once and HD as they are, and view once never meets the story`() {
        val both = SendSheetRules.conversationPlan(mara, viewOnce = true, hd = true)
        val neither = SendSheetRules.conversationPlan(mara)

        assertTrue(both.viewOnce && both.hd && !both.story, "both on: $both")
        assertTrue(!neither.viewOnce && !neither.hd, "both off: $neither")
        assertEquals(setOf("mara"), setOf(both.chats.single().id), "still that chat")
    }

    @Test
    fun `view once keeps a My story pick but never makes it live, and carries the flag into the plan`() {
        val all = SendSheetRules.targets(rows, contacts, SELF)
        val picked = setOf("story", "chat:mara")

        val off = SendSheetRules.plan(picked, all)
        val on = SendSheetRules.plan(picked, all, viewOnce = true)

        assertTrue(off.story && !off.viewOnce, "view once off: story $off")
        assertEquals(2, off.count, "view once off counts My story")
        assertTrue(!on.story && on.viewOnce, "view once on: $on")
        assertEquals(listOf("mara"), on.chats.map { it.id }, "the chats are unchanged")
        assertEquals(1, on.count, "view once on does not count the retained My story pick")
        val storyOnly = SendSheetRules.plan(setOf("story"), all, viewOnce = true)
        assertEquals(SendButton.Disabled, SendSheetRules.sendButton(storyOnly.count), "a retained pick alone")
    }

    @Test
    fun `only My story is withheld while view once is on, and the note says why`() {
        val all = SendSheetRules.targets(rows, contacts, SELF)

        all.forEach {
            val expected = it != SendTarget.MyStory
            assertEquals(expected, SendSheetRules.offered(it, viewOnce = true), "${it.key} offered under view once")
            assertTrue(SendSheetRules.offered(it, viewOnce = false), "${it.key} offered with view once off")
        }
        assertEquals(SheetNote.ViewOnceNoStories, SendSheetRules.note(viewOnce = true), "the note while on")
        assertEquals(SheetNote.LocationRemoved, SendSheetRules.note(viewOnce = false), "the note while off")
    }

    @Test
    fun `a plan that is both view once and My story is refused, not trusted`() {
        val thrown =
            assertThrows(IllegalArgumentException::class.java) {
                CaptureSendPlan(story = true, chats = emptyList(), contacts = emptyList(), viewOnce = true)
            }

        assertTrue("My story" in thrown.message.orEmpty(), "the message: ${thrown.message}")
    }

    @Test
    fun `hd is carried into the plan, defaults to off and combines with My story and with view once`() {
        val all = SendSheetRules.targets(rows, contacts, SELF)
        val picked = setOf("story", "chat:mara")

        assertEquals(false, SendSheetRules.plan(picked, all).hd, "the default plan's hd")
        assertEquals(true, SendSheetRules.plan(picked, all, hd = true).hd, "hd = true carried")
        assertEquals(true, SendSheetRules.plan(picked, all, hd = true).story, "hd with My story keeps the story")
        val once = SendSheetRules.plan(picked, all, viewOnce = true, hd = true)
        assertEquals(true to true, once.viewOnce to once.hd, "view once with hd")
        val bare = CaptureSendPlan(story = true, chats = emptyList(), contacts = emptyList())
        assertEquals(false, bare.hd, "the constructor's default hd")
    }

    @Test
    fun `only the Stories entry starts with My story picked`() {
        assertEquals(setOf("story"), SendSheetRules.preselected(CameraDestination.Stories), "Stories")
        assertEquals(emptySet<String>(), SendSheetRules.preselected(CameraDestination.ChatList), "the chat list")
        assertEquals(
            emptySet<String>(),
            SendSheetRules.preselected(CameraDestination.Conversation("mara")),
            "a conversation",
        )
    }

    @Test
    fun `the Stories preselection alone is a one-recipient story plan and reads Send to 1`() {
        val all = SendSheetRules.targets(rows, contacts, SELF)

        val plan = SendSheetRules.plan(SendSheetRules.preselected(CameraDestination.Stories), all)

        assertTrue(plan.story, "the plan posts My story")
        assertEquals(emptyList<String>(), plan.chats.map { it.id }, "no chat")
        assertEquals(emptyList<SendTarget.Contact>(), plan.contacts, "no contact")
        assertEquals(1, plan.count, "the count")
        assertEquals(SendButton.SendTo(1), SendSheetRules.sendButton(plan.count), "the button")
    }

    @Test
    fun `view once drops the preselected My story from the plan and Send is disabled until another pick`() {
        val all = SendSheetRules.targets(rows, contacts, SELF)
        val picked = SendSheetRules.preselected(CameraDestination.Stories)

        val alone = SendSheetRules.plan(picked, all, viewOnce = true)
        val withMara = SendSheetRules.plan(picked + "chat:mara", all, viewOnce = true)

        assertEquals(false, alone.story, "view once never posts My story")
        assertEquals(0, alone.count, "the retained pick counts for nothing")
        assertEquals(SendButton.Disabled, SendSheetRules.sendButton(alone.count), "Send is disabled")
        assertEquals(false, withMara.story, "still no story with Mara picked")
        assertEquals(listOf("mara"), withMara.chats.map { it.id }, "Mara alone")
        assertEquals(SendButton.SendTo(1), SendSheetRules.sendButton(withMara.count), "Send to 1")
    }

    @Test
    fun `with Stories off there is no My story row, so the preselected pick counts nothing`() {
        // Stories switched off: the review offers the chats only (no My story target).
        val withoutStory = SendSheetRules.targets(rows, contacts, SELF).filterNot { it == SendTarget.MyStory }

        val plan = SendSheetRules.plan(SendSheetRules.preselected(CameraDestination.Stories), withoutStory)

        assertEquals(false, plan.story, "no row, no story")
        assertEquals(0, plan.count, "the count")
        assertEquals(SendButton.Disabled, SendSheetRules.sendButton(plan.count), "the button")
    }

    @Test
    fun `the chat list marks only a message that is still sending or has failed`() {
        fun mark(status: MessageStatus?) = ChatListFormat.statusMark(mara.copy(lastStatus = status))

        assertEquals(StatusMark.Sending, mark(MessageStatus.Sending), "sending")
        assertEquals(StatusMark.Failed, mark(MessageStatus.Failed), "failed")
        listOf(MessageStatus.Sent, MessageStatus.Delivered, MessageStatus.Read, null).forEach {
            assertEquals(null, mark(it), "$it draws no mark")
        }
    }

    private companion object {
        const val SELF = "aci-self"
    }
}
