package app.msgr.core.stories

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** MSGR-23.8-ANDROID: [StoryListStoreContractTest] over [InMemoryStoryListStore]; :app runs it over msgr.db. */
class InMemoryStoryListStoreContractTest : StoryListStoreContractTest() {
    override fun newStore(): StoryListStore = InMemoryStoryListStore()

    @Test
    fun `a list prints neither its name nor an aci`() {
        val text = StoryList("id", "Secret friends", listOf("aci-1", "aci-2")).toString()

        assertFalse("Secret" in text || "aci-1" in text, "toString leaked: $text")
    }

    @Test
    fun `the codec round trips and refuses what is not an array of strings`() {
        assertEquals(listOf("a", "b"), StoryListCodec.decode(StoryListCodec.encode(listOf("a", "b"))))
        assertNull(StoryListCodec.decode("""{"a":1}"""), "an object decoded")
        assertNull(StoryListCodec.decode("""[1,2]"""), "numbers decoded")
        assertNull(StoryListCodec.decode("not json"), "garbage decoded")
    }
}
