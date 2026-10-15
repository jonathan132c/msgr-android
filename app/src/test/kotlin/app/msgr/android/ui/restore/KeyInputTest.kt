package app.msgr.android.ui.restore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The restore field's input rule (MSGR-9.2-ANDROID): alphabet only, lowercased, spaces dropped, at most 64. */
class KeyInputTest {
    @Test
    fun `typed text keeps only the alphabet's characters, lowercased and without spaces`() {
        val kept = keyInput("AAAS ea2e-0l1o AWDA")

        assertEquals("aaasea2eawda", kept, "kept $kept")
    }

    @Test
    fun `input stops at 64 characters`() {
        val kept = keyInput("a".repeat(70))

        assertEquals(64, kept.length, "kept ${kept.length} characters")
    }
}
