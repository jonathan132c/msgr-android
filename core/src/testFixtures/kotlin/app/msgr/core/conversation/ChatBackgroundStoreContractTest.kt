package app.msgr.core.conversation

import org.junit.jupiter.api.Test

/**
 * The chat-background store CONTRACT (MSGR-29.1-ANDROID): what any [ChatBackgroundStore] must keep for a background
 * to apply to its own conversation only, survive being read back byte for byte, and go on remove. :core runs it
 * against [InMemoryChatBackgroundStore]; :app's androidTest runs the SAME methods against SqlChatBackgroundStore over
 * msgr.db from a JUnit 4 subclass that re-annotates each override — shaped like NicknameStoreContractTest: `open`
 * camelCase methods and plain `check`s carrying the actual values. A JUnit 4 subclass must re-annotate every NEW method.
 */
abstract class ChatBackgroundStoreContractTest {
    /** A fresh, empty store. */
    protected abstract fun newStore(): ChatBackgroundStore

    @Test
    open fun aConversationStartsWithTheDefaultBackground() {
        val stored = newStore().background(CHAT)
        check(stored == null) { "stored ${stored?.size} bytes" }
    }

    @Test
    open fun aSetImageReadsBackByteForByte() {
        val store = newStore()

        store.set(CHAT, IMAGE, T)

        val stored = store.background(CHAT)
        check(stored.contentEquals(IMAGE)) { "stored ${stored?.size} bytes, expected ${IMAGE.size}" }
    }

    @Test
    open fun aSecondSetReplacesTheFirst() {
        val store = newStore().also { it.set(CHAT, IMAGE, T) }

        store.set(CHAT, OTHER_IMAGE, T + 1)

        val stored = store.background(CHAT)
        check(stored.contentEquals(OTHER_IMAGE)) { "stored ${stored?.toList()}" }
    }

    @Test
    open fun removeRestoresTheDefaultBackground() {
        val store = newStore().also { it.set(CHAT, IMAGE, T) }

        val removed = store.remove(CHAT)
        val again = store.remove(CHAT)

        check(removed) { "remove of a set background reported none" }
        check(!again) { "a second remove reported a background" }
        val stored = store.background(CHAT)
        check(stored == null) { "still stored ${stored?.size} bytes" }
    }

    @Test
    open fun conversationsAreKeptApart() {
        val store = newStore()

        store.set(CHAT, IMAGE, T)

        val other = store.background(OTHER_CHAT)
        check(other == null) { "the other conversation shows ${other?.size} bytes" }
        store.set(OTHER_CHAT, OTHER_IMAGE, T)
        store.remove(OTHER_CHAT)
        val kept = store.background(CHAT)
        check(kept.contentEquals(IMAGE)) { "removing the other conversation's background changed this one: $kept" }
    }

    @Test
    open fun anEmptyOrOversizedImageIsRefusedAndNothingIsStored() {
        val store = newStore()
        val oversized = ByteArray(ChatBackgroundStore.MAX_IMAGE_BYTES + 1)

        val emptyRefused = runCatching { store.set(CHAT, ByteArray(0), T) }.exceptionOrNull()
        val oversizedRefused = runCatching { store.set(CHAT, oversized, T) }.exceptionOrNull()

        check(emptyRefused is IllegalArgumentException) { "empty image: $emptyRefused" }
        check(oversizedRefused is IllegalArgumentException) { "oversized image: $oversizedRefused" }
        val stored = store.background(CHAT)
        check(stored == null) { "a refused image was stored: ${stored?.size} bytes" }
    }

    private companion object {
        const val CHAT = "chat-a"
        const val OTHER_CHAT = "chat-b"
        const val T = 1_767_225_600_000L

        /** A JPEG's SOI marker and some bytes: the store keeps bytes, never decodes them. */
        val IMAGE = byteArrayOf(-1, -40, -1, -32, 0, 16, 74, 70, 73, 70, 0, 1, 2, 3, 4, 5)
        val OTHER_IMAGE = byteArrayOf(-1, -40, -1, -32, 9, 8, 7, 6)
    }
}
