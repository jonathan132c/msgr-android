package app.msgr.core.live

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/**
 * MSGR-3.7-ANDROID: a notification shows the sender and body, or only "New message" while app lock is on;
 * MSGR-3.11-ANDROID: also only "New message" while previews are off or the message has no text.
 */
class IncomingNoticeTest {
    @Test
    fun `with app lock off and previews on the notice carries the sender and the decrypted body`() {
        val notice =
            IncomingNotice.noticeFor(appLock = false, previews = true, senderTitle = "Ada", body = "See you at 6")

        assertEquals(IncomingNotice.Detailed("Ada", "See you at 6"), notice, "notice")
    }

    @Test
    fun `with app lock on the notice carries neither sender nor body`() {
        val notice =
            IncomingNotice.noticeFor(appLock = true, previews = true, senderTitle = "Ada", body = "See you at 6")

        assertEquals(IncomingNotice.Generic, notice, "notice")
    }

    @Test
    fun `with previews off an unlocked app's notice carries neither sender nor body`() {
        val notice =
            IncomingNotice.noticeFor(appLock = false, previews = false, senderTitle = "Ada", body = "See you at 6")

        assertEquals(IncomingNotice.Generic, notice, "notice $notice")
    }

    @Test
    fun `app lock wins over previews in every combination`() {
        val notices =
            listOf(true, false).map { previews ->
                IncomingNotice.noticeFor(appLock = true, previews = previews, senderTitle = "Ada", body = "Hi")
            }

        assertEquals(listOf(IncomingNotice.Generic, IncomingNotice.Generic), notices, "notices $notices")
    }

    @Test
    fun `a message with no text is generic even with previews on and the app unlocked`() {
        val notices =
            listOf(null, "", "   ").map { body ->
                IncomingNotice.noticeFor(appLock = false, previews = true, senderTitle = "Ada", body = body)
            }

        assertEquals(List(3) { IncomingNotice.Generic }, notices, "notices $notices")
    }

    @Test
    fun `a detailed notice never prints its sender or body`() {
        val printed = IncomingNotice.Detailed("Ada", "See you at 6").toString()

        assertFalse("Ada" in printed || "See you" in printed, "toString leaked: $printed")
    }
}
