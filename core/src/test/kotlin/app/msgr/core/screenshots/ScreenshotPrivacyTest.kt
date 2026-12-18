package app.msgr.core.screenshots

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.messaging.MessageKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** MSGR-33.9-ANDROID: the lock rule and the six exact sentences every surface shares. */
class ScreenshotPrivacyTest {
    @Test
    fun `a chat is locked only when it requires blocking and this phone does not block`() {
        // Only (setting off, requirement on) is locked.
        assertEquals(true, ScreenshotPrivacy.locked(blockScreenshots = false, required = true), "off + required")
        assertEquals(false, ScreenshotPrivacy.locked(blockScreenshots = false, required = false), "off + not")
        assertEquals(false, ScreenshotPrivacy.locked(blockScreenshots = true, required = true), "on + required")
        assertEquals(false, ScreenshotPrivacy.locked(blockScreenshots = true, required = false), "on + not")
    }

    @Test
    fun `an unread setting counts as allowing screenshots, so a required chat is locked (fail closed)`() {
        assertEquals(true, ScreenshotPrivacy.locked(blockScreenshots = null, required = true), "null + required")
        assertEquals(false, ScreenshotPrivacy.locked(blockScreenshots = null, required = false), "null + not required")
    }

    @Test
    fun `the chat list's locked rows are the required direct chats and groups while screenshots are allowed`() {
        val mara = ConversationRow(id = "mara", peerAci = "aci-mara")
        val dad = ConversationRow(id = "dad", peerAci = "aci-dad")
        val group = ConversationRow(id = "group", kind = ConversationKind.Group)
        val self = ConversationRow(id = "self", kind = ConversationKind.Self, peerAci = "aci-me")
        val rows = listOf(mara, dad, group, self)
        val required = setOf("aci-mara", "aci-me")
        val groups = setOf("group")

        val off = ScreenshotPrivacy.lockedChats(rows, required, groups, blockScreenshots = false)
        val on = ScreenshotPrivacy.lockedChats(rows, required, groups, blockScreenshots = true)
        val unread = ScreenshotPrivacy.lockedChats(rows, required, groups, blockScreenshots = null)

        assertEquals(setOf("mara", "group"), off, "setting off: only the required direct chat and the group lock")
        assertEquals(emptySet<String>(), on, "setting on: nothing is locked")
        assertEquals(setOf("mara", "group"), unread, "an unread setting fails closed like off")
    }

    @Test
    fun `an unread requirement set locks every chat of its kind until it is read (fail closed)`() {
        val mara = ConversationRow(id = "mara", peerAci = "aci-mara")
        val group = ConversationRow(id = "group", kind = ConversationKind.Group)
        val self = ConversationRow(id = "self", kind = ConversationKind.Self, peerAci = "aci-me")
        val rows = listOf(mara, group, self)

        val unread = ScreenshotPrivacy.lockedChats(rows, null, null, blockScreenshots = false)
        val peersUnread = ScreenshotPrivacy.lockedChats(rows, null, emptySet(), blockScreenshots = false)
        val blocking = ScreenshotPrivacy.lockedChats(rows, null, null, blockScreenshots = true)

        assertEquals(setOf("mara", "group"), unread, "both sets unread: every direct chat and group is locked")
        assertEquals(setOf("mara"), peersUnread, "only the peers unread: the direct chats stay locked")
        assertEquals(emptySet<String>(), blocking, "this phone blocks screenshots: nothing is locked")
    }

    @Test
    fun `the six sentences read exactly as the ticket words them`() {
        val direct = MessageKind.ScreenshotPolicy
        val group = MessageKind.GroupScreenshotPolicy

        assertEquals("You required screenshot blocking", ScreenshotPrivacy.sentence(direct, true, null))
        assertEquals("You stopped requiring screenshot blocking", ScreenshotPrivacy.sentence(direct, false, null))
        assertEquals("Mara requires screenshot blocking", ScreenshotPrivacy.sentence(direct, true, "Mara"))
        assertEquals("Mara stopped requiring screenshot blocking", ScreenshotPrivacy.sentence(direct, false, "Mara"))
        assertEquals(
            "Screenshot blocking is now required in this group",
            ScreenshotPrivacy.sentence(group, true, "Tenants"),
        )
        assertEquals(
            "Screenshot blocking is no longer required in this group",
            ScreenshotPrivacy.sentence(group, false, "Tenants"),
        )
    }

    @Test
    fun `an admin's own group row reads as the You sentence and the body round trips`() {
        assertEquals(
            "You required screenshot blocking",
            ScreenshotPrivacy.sentence(MessageKind.GroupScreenshotPolicy, true, null),
        )
        assertEquals(true, ScreenshotPrivacy.requiredOf(ScreenshotPrivacy.body(true)), "true body")
        assertEquals(false, ScreenshotPrivacy.requiredOf(ScreenshotPrivacy.body(false)), "false body")
        assertEquals(false, ScreenshotPrivacy.requiredOf(null), "an unreadable body")
    }
}
