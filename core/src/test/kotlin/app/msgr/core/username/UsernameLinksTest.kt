package app.msgr.core.username

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** MSGR-31.13-ANDROID: a username share link reads back to exactly the username UsernameRules.link wrote. */
class UsernameLinksTest {
    @Test
    fun `the link the Username screen shares reads back to its username`() {
        val link = UsernameRules.link(BASE, "mara.42")

        assertEquals("mara.42", UsernameLinks.username(link, BASE), "the shared link $link")
        assertEquals("mara.42", UsernameLinks.username("$BASE/u/Mara.42", "$BASE/"), "case and a trailing slash")
        val withPath = UsernameLinks.username("https://h.example/app/u/mara.42", "https://h.example/app")
        assertEquals("mara.42", withPath, "a base path")
    }

    @Test
    fun `any other host, scheme, path, query or name is not a username link`() {
        listOf(
            "https://evil.example/u/mara.42",
            "http://msgr.example/u/mara.42",
            "$BASE/g/mara.42",
            "$BASE/u/mara",
            "$BASE/u/mara.4",
            "$BASE/u/ma.42",
            "$BASE/u/mara.42/x",
            "$BASE/u/mara.42?x=1",
            "$BASE/u/mara.42#f",
            "msgr://u/mara.42",
            "mara.42",
            "not a link at all",
        ).forEach { assertNull(UsernameLinks.username(it, BASE), "'$it' read as a username link") }
    }

    private companion object {
        const val BASE = "https://msgr.example"
    }
}
