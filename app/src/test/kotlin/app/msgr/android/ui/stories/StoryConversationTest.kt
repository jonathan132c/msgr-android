package app.msgr.android.ui.stories

import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.stories.StoryOwner
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StoryConversationTest {
    private val rows = listOf(
        ConversationRow(id = "direct-id", peerAci = "mara", title = "Mara"),
        ConversationRow(id = "group-id", kind = ConversationKind.Group, title = "Tenants Union"),
    )

    @Test
    fun `person row keys resolve by peer ACI and group row keys resolve by group ID`() {
        assertEquals("direct-id", storyConversationId(StoryOwner.Person("mara"), rows), "direct conversation ID")
        assertEquals("group-id", storyConversationId(StoryOwner.Group("group-id"), rows), "group conversation ID")
        assertEquals(null, storyConversationId(StoryOwner.Person("direct-id"), rows), "ID mistaken for peer ACI")
    }
}
