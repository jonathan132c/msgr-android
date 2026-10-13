package app.msgr.core.username

import app.msgr.core.settings.NumberVisibility
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The username rules (MSGR-3.9-ANDROID): nickname check, lookup hash, link, share text and countdown. */
class UsernameRulesTest {
    @Test
    fun `nicknames are case-folded then checked against the server's pattern`() {
        val cases =
            mapOf(
                "Rowan" to "rowan",
                " rowan " to "rowan",
                "_ro" to "_ro",
                "a".repeat(32) to "a".repeat(32),
                "ro" to null,
                "9abc" to null,
                "rowan!" to null,
                "row an" to null,
                "a".repeat(33) to null,
                "rowan.42" to null,
            )
        cases.forEach { (raw, expected) ->
            val actual = UsernameRules.checkNickname(raw)
            assertEquals(expected, actual, "checkNickname('$raw') -> $actual")
        }
    }

    @Test
    fun `the lookup hash is lowercase hex SHA-256 of the canonical username`() {
        // Independently computed: printf 'rowan.42' | shasum -a 256
        val hash = UsernameRules.hashHex(UsernameRules.canonical(" Rowan.42"))
        assertEquals("d3e787bc27943e4fbb40b9a5360b1fc182c9d455747cb6dc7f443fbadc096db8", hash, "hash $hash")
    }

    @Test
    fun `a username splits into its nickname and two digits`() {
        assertEquals("rowan", UsernameRules.nickname("rowan.42"), "nickname")
        assertEquals("42", UsernameRules.discriminator("rowan.42"), "discriminator")
        val shapes = listOf("rowan.42", "rowan.4", "ro.42", "Rowan.42").map(UsernameRules::isUsername)
        assertEquals(listOf(true, false, false, false), shapes, "isUsername $shapes")
    }

    @Test
    fun `the link joins the public base and the username, and the share text is only the link`() {
        val link = UsernameRules.link("https://msgr.invalid/", "rowan.42")
        assertEquals("https://msgr.invalid/u/rowan.42", link, "link $link")
        assertEquals(link, UsernameRules.link("https://msgr.invalid", "rowan.42"), "no trailing slash")
        NumberVisibility.entries.forEach { visibility ->
            val text = UsernameRules.shareText(link, visibility)
            assertEquals(link, text, "share text for $visibility: $text")
        }
    }

    @Test
    fun `the reservation countdown reads m colon ss and stops at zero`() {
        val remaining = listOf(UsernameRules.RESERVATION_TTL_MS, 61_000L, 59_001L, 1L, 0L, -5_000L)
        val labels = remaining.map(UsernameRules::countdownLabel)
        assertEquals(listOf("5:00", "1:01", "1:00", "0:01", "0:00", "0:00"), labels, "labels $labels")
    }
}
