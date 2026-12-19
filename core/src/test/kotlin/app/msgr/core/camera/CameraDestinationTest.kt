package app.msgr.core.camera

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-31.21-ANDROID: the ONE camera route's navigation argument. All three kinds parse from their tokens, every token
 * round trips (a conversation id holding ':' or '/' included), and anything else is refused (null) rather than guessed.
 */
class CameraDestinationTest {
    @Test
    fun `the three kinds parse from their tokens`() {
        assertEquals(CameraDestination.ChatList, CameraDestination.parse("chats"))
        assertEquals(CameraDestination.Stories, CameraDestination.parse("stories"))
        assertEquals(
            CameraDestination.Conversation("6f000000-0000-4000-8000-000000000001"),
            CameraDestination.parse("conversation:6f000000-0000-4000-8000-000000000001"),
        )
    }

    @Test
    fun `every kind round trips through its token, a conversation id with colons and slashes too`() {
        listOf(
            CameraDestination.ChatList,
            CameraDestination.Stories,
            CameraDestination.Conversation("mara"),
            CameraDestination.Conversation("a:b/c d"),
            CameraDestination.Conversation("conversation:nested"),
        ).forEach { destination ->
            assertEquals(destination, CameraDestination.parse(destination.token), "round trip of ${destination.token}")
        }
        assertEquals("conversation:a:b/c d", CameraDestination.Conversation("a:b/c d").token)
    }

    @Test
    fun `an absent, blank, unknown or id-less token is refused`() {
        listOf(null, "", "   ", "chat", "Chats", "story", "conversation", "conversation:", "conversation:  ", "x:y")
            .forEach { assertNull(CameraDestination.parse(it), "token [$it]") }
    }

    @Test
    fun `only the Stories camera hands its photo picker button to the story composer`() {
        assertTrue(CameraDestination.Stories.picksIntoStoryComposer, "Stories")
        assertFalse(CameraDestination.ChatList.picksIntoStoryComposer, "the chat list")
        assertFalse(CameraDestination.Conversation("mara").picksIntoStoryComposer, "a conversation")
        assertFalse(CameraDestination.Stories.sendsDirect, "Stories still opens the sheet")
    }

    @Test
    fun `only a conversation sends direct, and a conversation never prints its id`() {
        assertTrue(CameraDestination.Conversation("mara").sendsDirect)
        assertFalse(CameraDestination.ChatList.sendsDirect)
        assertFalse(CameraDestination.Stories.sendsDirect)
        assertFalse("mara" in CameraDestination.Conversation("mara").toString(), "toString must not carry the id")
    }
}
