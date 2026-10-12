package app.msgr.android.ui.chatlist

import app.msgr.core.chatlist.ChatFilter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The chip ChatListRoute shows while the settings store opens off the main thread (MSGR-11.7-ANDROID). */
class EffectiveChipKeyTest {
    private val work = ChatFilter.Folder("Work").key

    @Test
    fun `nothing chosen and nothing stored shows All`() {
        val key = effectiveChipKey(chosen = null, stored = null)
        assertEquals(ChatFilter.All.key, key, "effective key was $key")
    }

    @Test
    fun `a stored chip is restored once the store has loaded`() {
        val key = effectiveChipKey(chosen = null, stored = work)
        assertEquals(work, key, "effective key was $key")
    }

    @Test
    fun `the user's in-session choice wins over the stored chip`() {
        val key = effectiveChipKey(chosen = ChatFilter.Unread.key, stored = work)
        assertEquals(ChatFilter.Unread.key, key, "effective key was $key")
    }
}
