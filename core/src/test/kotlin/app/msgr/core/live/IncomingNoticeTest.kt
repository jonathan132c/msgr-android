package app.msgr.core.live

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/**
 * MSGR-3.7-ANDROID: a notification shows the sender and body, or only "New message" while app lock is on;
 * MSGR-3.11-ANDROID: also only "New message" while previews are off or the message has no text;
 * MSGR-33.9-ANDROID: and while the chat is locked on this phone (screenshot blocking required, screenshots allowed).
 */
class IncomingNoticeTest {
    private fun notice(
        appLock: Boolean = false,
        previews: Boolean = true,
        body: String? = "See you at 6",
        locked: Boolean = false,
    ) = IncomingNotice.noticeFor(
        appLock = appLock,
        previews = previews,
        senderTitle = "Ada",
        body = body,
        locked = locked,
    )

    @Test
    fun `with app lock off and previews on the notice carries the sender and the decrypted body`() {
        assertEquals(IncomingNotice.Detailed("Ada", "See you at 6"), notice(), "notice")
    }

    @Test
    fun `with app lock on the notice carries neither sender nor body`() {
        assertEquals(IncomingNotice.Generic, notice(appLock = true), "notice")
    }

    @Test
    fun `with previews off an unlocked app's notice carries neither sender nor body`() {
        val notice = notice(previews = false)

        assertEquals(IncomingNotice.Generic, notice, "notice $notice")
    }

    @Test
    fun `app lock wins over previews in every combination`() {
        val notices = listOf(true, false).map { previews -> notice(appLock = true, previews = previews, body = "Hi") }

        assertEquals(listOf(IncomingNotice.Generic, IncomingNotice.Generic), notices, "notices $notices")
    }

    @Test
    fun `a message with no text is generic even with previews on and the app unlocked`() {
        val notices = listOf(null, "", "   ").map { body -> notice(body = body) }

        assertEquals(List(3) { IncomingNotice.Generic }, notices, "notices $notices")
    }

    /** MSGR-33.9-ANDROID: the lock alone — previews on, app unlocked, a real body — is what makes this generic. */
    @Test
    fun `a locked chat's notice carries neither sender nor body with previews on and the app unlocked`() {
        val locked = notice(locked = true)
        val control = notice(locked = false)

        assertEquals(IncomingNotice.Generic, locked, "locked notice $locked")
        assertEquals(IncomingNotice.Detailed("Ada", "See you at 6"), control, "control notice $control")
    }

    @Test
    fun `a detailed notice never prints its sender or body`() {
        val printed = IncomingNotice.Detailed("Ada", "See you at 6").toString()

        assertFalse("Ada" in printed || "See you" in printed, "toString leaked: $printed")
    }
}
