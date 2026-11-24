package app.msgr.core.profile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-18.4-ANDROID: the ONE nickname rule — 1 to 32 user-perceived characters (grapheme clusters) after trimming, ""
 * for none — that the sheet's field cap, its Save gate and the codec all read.
 */
class NicknameRulesTest {
    @Test
    fun `the field keeps the first 32 characters of 33 typed`() {
        val typed = "abcdefghijklmnopqrstuvwxyz0123456"

        val kept = NicknameRules.clamp(typed)

        assertEquals(33, typed.length, "fixture length")
        assertEquals(typed.take(32), kept, "kept '$kept'")
        assertEquals(32, NicknameRules.length(kept), "counter value for '$kept'")
    }

    @Test
    fun `32 characters are kept whole`() {
        val typed = "m".repeat(32)

        assertEquals(typed, NicknameRules.clamp(typed), "clamped 32")
        assertEquals(typed, NicknameRules.normalize(typed), "normalized 32")
    }

    @Test
    fun `a character made of several code units counts once and is never cut in half`() {
        val smile = "🙂"
        val accented = "é"
        val typed = smile.repeat(31) + accented + smile

        val kept = NicknameRules.clamp(typed)

        assertEquals(1, NicknameRules.length(smile), "a surrogate-pair emoji")
        assertEquals(1, NicknameRules.length(accented), "e + combining acute")
        assertEquals(smile.repeat(31) + accented, kept, "kept ${kept.length} chars")
        assertEquals(32, NicknameRules.length(kept), "kept characters")
    }

    @Test
    fun `normalizing trims first and refuses more than 32 characters after trimming`() {
        assertEquals("Mars", NicknameRules.normalize("  Mars \t"), "trimmed")
        assertEquals("", NicknameRules.normalize("   "), "spaces only")
        assertEquals("m".repeat(32), NicknameRules.normalize("  " + "m".repeat(32) + "  "), "32 inside spaces")
        assertEquals(null, NicknameRules.normalize("m".repeat(33)), "33")
    }

    @Test
    fun `Save is enabled only for a non-blank change`() {
        assertTrue(NicknameRules.canSave("Mars", null), "a first nickname")
        assertFalse(NicknameRules.canSave("   ", null), "spaces only")
        assertFalse(NicknameRules.canSave("", null), "empty")
        assertFalse(NicknameRules.canSave(" Mars ", "Mars"), "unchanged after trimming")
        assertTrue(NicknameRules.canSave("Red planet", "Mars"), "a different nickname")
    }

    @Test
    fun `a stored or synced value is valid only trimmed and within 32 characters`() {
        assertTrue(NicknameRules.isValid(""), "removed")
        assertTrue(NicknameRules.isValid("Mars"), "Mars")
        assertFalse(NicknameRules.isValid(" Mars"), "leading space")
        assertFalse(NicknameRules.isValid("   "), "spaces only")
        assertFalse(NicknameRules.isValid("m".repeat(33)), "33")
    }
}
