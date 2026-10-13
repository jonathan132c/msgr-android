package app.msgr.core.live

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/** MSGR-3.7-ANDROID: a notification shows the sender and body, or only "New message" while app lock is on. */
class IncomingNoticeTest {
    @Test
    fun `with app lock off the notice carries the sender and the decrypted body`() {
        val notice = IncomingNotice.noticeFor(appLock = false, senderTitle = "Ada", body = "See you at 6")

        assertEquals(IncomingNotice.Detailed("Ada", "See you at 6"), notice, "notice")
    }

    @Test
    fun `with app lock on the notice carries neither sender nor body`() {
        val notice = IncomingNotice.noticeFor(appLock = true, senderTitle = "Ada", body = "See you at 6")

        assertEquals(IncomingNotice.Generic, notice, "notice")
    }

    @Test
    fun `a detailed notice never prints its sender or body`() {
        val printed = IncomingNotice.Detailed("Ada", "See you at 6").toString()

        assertFalse("Ada" in printed || "See you" in printed, "toString leaked: $printed")
    }
}
