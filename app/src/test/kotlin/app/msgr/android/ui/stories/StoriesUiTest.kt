package app.msgr.android.ui.stories

import app.msgr.android.ui.theme.DarkPalette
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import app.msgr.core.stories.StoredStory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-23.2-ANDROID: the route's mapping from msgr.db rows to the screen — people titled by their direct conversation,
 * groups by theirs, "Unknown" / "Group" when none is stored, and each row's meta and artboard label.
 */
class StoriesUiTest {
    @Test
    fun `rows take their titles from the conversations and carry the artboard's meta and label`() {
        val rows =
            listOf(
                ConversationRow(id = "c1", kind = ConversationKind.Direct, peerAci = MARA, title = "Mara Okafor"),
                ConversationRow(id = GROUP, kind = ConversationKind.Group, title = "Tenants Union"),
            )
        val stories = listOf(story(MARA, 2), story(MARA, 3, viewed = true), story(JONAS, 4, group = GROUP))

        val ui = storiesUi(stories, rows, NOW, "RO", DarkPalette)

        assertEquals(listOf("Mara Okafor", "Tenants Union"), ui.fresh.map { it.title }, "New")
        assertEquals("2 updates · 2 h ago", ui.fresh[0].meta, "Mara's meta")
        assertEquals("View Mara Okafor’s story, 2 updates · 2 h ago", ui.fresh[0].label, "Mara's label")
        assertEquals("Group story · 4 h ago", ui.fresh[1].meta, "the group's meta")
        assertEquals(GROUP, ui.fresh[1].key, "the group row's key")
        assertEquals("RO", ui.selfInitials, "My story initials")
    }

    @Test
    fun `an author or group with no stored conversation is never titled by its id`() {
        val ui = storiesUi(listOf(story(JONAS, 1), story(MARA, 1, group = GROUP)), emptyList(), NOW, "", DarkPalette)

        assertEquals(setOf("Unknown", "Group"), ui.fresh.map { it.title }.toSet(), "fallback titles")
    }

    private fun story(
        author: String,
        hoursAgo: Long,
        viewed: Boolean = false,
        group: String? = null,
    ) = StoredStory(
        authorAci = author,
        timestamp = NOW - hoursAgo * HOUR,
        groupId = group,
        text = StoryText("x", "#B4532A", StoryFont.Body),
        receivedAt = NOW - hoursAgo * HOUR,
        viewed = viewed,
    )

    private companion object {
        const val HOUR = 3_600_000L
        const val NOW = 1_767_225_600_000L
        const val MARA = "00000000-0000-4000-8000-0000000000a1"
        const val JONAS = "00000000-0000-4000-8000-0000000000a2"
        const val GROUP = "tenants-union"
    }
}
