package app.msgr.android.notify

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-19.1-ANDROID: when a received message may show the in-app banner (any screen but its own open conversation, a
 * call or the app lock; muted chats never, a muted group's mention of this user still does) and what the banner says
 * under the notification_previews setting.
 */
class InAppBannerGateTest {
    private fun arrival(
        conversationId: String = MARA,
        isGroup: Boolean = false,
        muted: Boolean = false,
        mentionsSelf: Boolean = false,
    ) = BannerArrival(
        conversationId = conversationId,
        title = "Mara Okafor",
        peerAci = null,
        isGroup = isGroup,
        muted = muted,
        mentionsSelf = mentionsSelf,
        text = "hi",
    )

    private fun shows(
        arrival: BannerArrival,
        screen: BannerScreen = BannerScreen(),
        locked: Boolean = false,
    ) = InAppBannerGate.shows(arrival, screen, locked)

    @Test
    fun `the chat list, another screen and a different conversation all show it`() {
        assertTrue(shows(arrival()), "chat list")
        assertTrue(shows(arrival(), BannerScreen(topConversationId = DAD)), "Dad's conversation open")
    }

    @Test
    fun `the conversation on top of the back stack shows nothing`() {
        assertFalse(shows(arrival(), BannerScreen(topConversationId = MARA)), "Mara's conversation open")
    }

    @Test
    fun `a call screen or a locked app shows nothing`() {
        assertFalse(shows(arrival(), BannerScreen(callShowing = true)), "call screen")
        assertFalse(shows(arrival(), locked = true), "app lock requires authentication")
    }

    @Test
    fun `a muted direct chat never shows it, a muted group only for a mention of this user`() {
        assertFalse(shows(arrival(muted = true)), "muted direct")
        assertFalse(shows(arrival(muted = true, mentionsSelf = true)), "muted direct with a mention flag")
        assertFalse(shows(arrival(isGroup = true, muted = true)), "muted group, no mention")
        assertTrue(shows(arrival(isGroup = true, muted = true, mentionsSelf = true)), "muted group, mention")
        assertTrue(shows(arrival(isGroup = true)), "unmuted group")
    }

    @Test
    fun `a mention never reaches past the lock, a call or the open chat`() {
        val mention = arrival(isGroup = true, muted = true, mentionsSelf = true)
        assertFalse(shows(mention, locked = true), "locked")
        assertFalse(shows(mention, BannerScreen(callShowing = true)), "call")
        assertFalse(shows(mention, BannerScreen(topConversationId = MARA)), "open chat")
    }

    @Test
    fun `previews on carry the text, previews off or no text carry none`() {
        val row = ConversationRow(id = MARA, title = "Mara Okafor", peerAci = PEER)

        val on = arrivalOf(row, body = "coffee at 4?", previews = true)
        val off = arrivalOf(row, body = "coffee at 4?", previews = false)
        val blank = arrivalOf(row, body = " ", previews = true)

        assertEquals("coffee at 4?", on.text, "previews on")
        assertNull(off.text, "previews off")
        assertNull(blank.text, "blank body")
        assertEquals("Mara Okafor", off.title, "previews off keeps the name as the title")
        assertEquals(PEER, on.peerAci, "a direct chat's peer, for its picture")
    }

    /** MSGR-33.9-ANDROID: a chat locked on this phone shows neither the text nor the sender, previews on or not. */
    @Test
    fun `a locked chat's banner carries no text and not the sender's name`() {
        val row = ConversationRow(id = MARA, title = "Mara Okafor", peerAci = PEER)

        val locked = arrivalOf(row, body = "meet at nine", previews = true, chatLocked = true)
        val control = arrivalOf(row, body = "meet at nine", previews = true, chatLocked = false)

        assertNull(locked.text, "a locked chat's banner text")
        assertEquals("msgr", locked.title, "a locked chat's banner title")
        assertEquals("meet at nine", control.text, "the unlocked control separates the lock from the previews switch")
        assertEquals("Mara Okafor", control.title, "the unlocked control's title")
    }

    private fun arrivalOf(
        row: ConversationRow,
        body: String?,
        previews: Boolean,
        chatLocked: Boolean = false,
        titleOverride: String? = null,
    ) = InAppBannerGate.arrival(
        row,
        body = body,
        previews = previews,
        fallbackTitle = "msgr",
        chatLocked = chatLocked,
        titleOverride = titleOverride,
    )

    @Test
    fun `the arrival reads the chat's kind, mute, mention and title`() {
        val group =
            ConversationRow(
                id = GROUP,
                kind = ConversationKind.Group,
                title = "Tenants Union",
                muted = true,
                previewMeta = """{"mention":true}""",
            )
        val untitled = ConversationRow(id = DAD, title = null)

        val fromGroup = arrivalOf(group, body = "@you", previews = true)
        val fromUntitled = arrivalOf(untitled, body = "hi", previews = true)

        assertTrue(fromGroup.isGroup && fromGroup.muted && fromGroup.mentionsSelf, "group, muted, mention")
        assertNull(fromGroup.peerAci, "a group has no single peer picture")
        assertEquals("Tenants Union", fromGroup.title, "group title")
        assertEquals("msgr", fromUntitled.title, "a chat with no title yet")
    }

    @Test
    fun `a reaction's title overrides a nickname-titled chat's display title`() {
        val nicknamed = ConversationRow(id = MARA, title = "Coach M", peerAci = PEER)

        val reaction =
            arrivalOf(nicknamed, "Mara Okafor liked your comment", previews = true, titleOverride = "Mara Okafor")
        val blank = arrivalOf(nicknamed, body = "hi", previews = true, titleOverride = " ")

        assertEquals("Mara Okafor", reaction.title, "the reactor's profile name, as the notification")
        assertEquals("Mara Okafor liked your comment", reaction.text, "the composed reaction text")
        assertEquals("Coach M", blank.title, "a blank override keeps the display title")
    }

    @Test
    fun `the body is the text, New message, or the grouped forms`() {
        assertEquals(BannerBody.Single("hi"), InAppBannerGate.body(1, "hi"), "one, previews on")
        assertEquals(BannerBody.NewMessage, InAppBannerGate.body(1, null), "one, previews off")
        assertEquals(BannerBody.Grouped(2, "latest"), InAppBannerGate.body(2, "latest"), "two, previews on")
        assertEquals(BannerBody.GroupedGeneric(3), InAppBannerGate.body(3, null), "three, previews off")
    }

    @Test
    fun `nothing it carries prints a name or message text`() {
        val printed =
            listOf(arrival().toString(), BannerBody.Single("hi").toString(), BannerBody.Grouped(2, "hi").toString())

        assertTrue(printed.none { "hi" in it || "Mara" in it }, "printed: $printed")
    }

    private companion object {
        const val MARA = "c-mara"
        const val DAD = "c-dad"
        const val GROUP = "c-group"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
    }
}
