package app.msgr.core.stories

import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * MSGR-23.2-ANDROID: the Stories tab's pure rules over AC1's fixture on a pinned clock — sections, order, meta lines,
 * the min/h age rule and the artboard's accessibility label (typographic apostrophe).
 */
class StoryFormatTest {
    private val sections = StoryFormat.sections(FIXTURE, NOW, { PEOPLE.getValue(it) }, { GROUPS.getValue(it) })

    @Test
    fun `New holds rows with any unviewed story and Viewed the rest, each newest first`() {
        assertEquals(listOf("Mara Okafor", "Tenants Union", "Jonas Reyes"), sections.fresh.map { it.title }, "New")
        assertEquals(listOf("Dad", "Priya Lal"), sections.viewed.map { it.title }, "Viewed")
    }

    @Test
    fun `meta lines read the artboard's copy`() {
        val meta = (sections.fresh + sections.viewed).map { StoryFormat.meta(it, NOW) }

        assertEquals(
            listOf(
                "3 updates · 2 h ago",
                "Group story · 4 h ago",
                "1 update · 7 h ago",
                "1 update · 9 h ago",
                "2 updates · 20 h ago",
            ),
            meta,
            "meta",
        )
    }

    @Test
    fun `the label is the artboard's with a typographic apostrophe`() {
        val label = StoryFormat.label(sections.fresh.first(), NOW)

        assertEquals("View Mara Okafor’s story, 3 updates · 2 h ago", label, "label")
    }

    @Test
    fun `age is minutes under an hour and whole hours from then on`() {
        assertEquals("0 min ago", StoryFormat.age(NOW, NOW), "now")
        assertEquals("0 min ago", StoryFormat.age(NOW + 5_000, NOW), "a future timestamp")
        assertEquals("59 min ago", StoryFormat.age(NOW - HOUR + 1, NOW), "just under an hour")
        assertEquals("1 h ago", StoryFormat.age(NOW - HOUR, NOW), "an hour")
        assertEquals("23 h ago", StoryFormat.age(NOW - 24 * HOUR + 1, NOW), "just under a day")
    }

    @Test
    fun `an expired story is never a row, and one person's group story is the group's row`() {
        val expired = story(MARA, 30)
        val only = StoryFormat.sections(listOf(expired), NOW, { "x" }, { "y" })

        assertTrue(only.isEmpty, "an expired story rendered: $only")
        val tenants = sections.fresh[1]
        assertEquals(StoryOwner.Group(TENANTS), tenants.owner, "the group row's owner")
        assertEquals("TU", tenants.initials, "initials")
    }

    private companion object {
        const val HOUR = 3_600_000L
        const val NOW = 1_767_225_600_000L
        const val MARA = "00000000-0000-4000-8000-0000000000a1"
        const val JONAS = "00000000-0000-4000-8000-0000000000a2"
        const val DAD = "00000000-0000-4000-8000-0000000000a3"
        const val PRIYA = "00000000-0000-4000-8000-0000000000a4"
        const val TENANTS = "tenants-union"
        val PEOPLE = mapOf(MARA to "Mara Okafor", JONAS to "Jonas Reyes", DAD to "Dad", PRIYA to "Priya Lal")
        val GROUPS = mapOf(TENANTS to "Tenants Union")

        fun story(
            author: String,
            hoursAgo: Long,
            viewed: Boolean = false,
            group: String? = null,
        ) = StoredStory(
            authorAci = author,
            timestamp = NOW - hoursAgo * HOUR,
            groupId = group,
            text = StoryText("x", "#1C2226", StoryFont.Body),
            receivedAt = NOW - hoursAgo * HOUR,
            viewed = viewed,
        )

        /** AC1's fixture: Mara 3 unviewed (newest 2 h), Tenants Union 4 h, Jonas 7 h, Dad 9 h and Priya viewed. */
        val FIXTURE =
            listOf(
                story(MARA, 2),
                story(MARA, 3),
                story(MARA, 5),
                story(PRIYA, 20, viewed = true),
                story(PRIYA, 22, viewed = true),
                story(DAD, 9, viewed = true),
                story(JONAS, 7),
                story(DAD, 4, group = TENANTS),
            )
    }
}
