package app.msgr.core.chatlist

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class NewMessageInputTest {
    @Test
    fun `a UUID reads as an aci, lower-cased`() {
        val target = NewMessageInput.parse(" 0B6B8A5E-3A8F-4A62-9C0E-6F0F3B2D8E44 ")

        assertEquals(NewMessageTarget.Aci("0b6b8a5e-3a8f-4a62-9c0e-6f0f3b2d8e44"), target, "parsed as $target")
    }

    @Test
    fun `a plus-prefixed number reads as E164 with separators dropped`() {
        val target = NewMessageInput.parse("+1 (650) 253-0000")

        assertEquals(NewMessageTarget.PhoneNumber("+16502530000"), target, "parsed as $target")
    }

    @Test
    fun `anything else without spaces reads as a username`() {
        val target = NewMessageInput.parse("@mara.42")

        assertEquals(NewMessageTarget.Username("mara.42"), target, "parsed as $target")
    }

    @Test
    fun `blank input and words with spaces are invalid`() {
        listOf("", "   ", "mara okafor").forEach { raw ->
            val target = NewMessageInput.parse(raw)
            assertEquals(NewMessageTarget.Invalid, target, "'$raw' parsed as $target")
        }
    }
}
