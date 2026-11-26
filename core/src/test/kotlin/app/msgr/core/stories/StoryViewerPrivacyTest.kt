package app.msgr.core.stories

import app.msgr.core.content.Content
import app.msgr.core.content.StoryFont
import app.msgr.core.content.StoryText
import app.msgr.core.messaging.FakeRelay
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.Party
import app.msgr.core.messaging.SendResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StoryViewerPrivacyTest {
    @Test
    fun `viewing received stories writes only local viewed flags and submits zero envelopes`() {
        val now = 1_800_000_000_000L
        val relay = FakeRelay()
        val me = Party(ME, relay, { now })
        val mara = Party(MARA, relay, { now })
        val conversation = me.messages.directConversation(MARA, now, request = false)
        repeat(3) { index ->
            val story = Content.Story(now - 100 + index, text = StoryText("story $index", "#3E6B14", StoryFont.Display))
            assertEquals(SendResult.Sent, mara.sender.send(ME, story, now), "fixture delivery")
        }
        me.pump()
        val baseline = relay.calls.size
        val sections = StoryFormat.sections(me.stories.all(), now, { "Mara Okafor" }, { "Group" })
        val viewer = StoryViewer(sections, me.stories.all(), MARA, now)
        repeat(3) {
            StoryViewer.shown(me.stories, checkNotNull(viewer.selection).identity)
            viewer.update(me.stories.all(), now)
            viewer.next()
        }
        val viewed = StoryFormat.sections(me.stories.all(), now, { "Mara Okafor" }, { "Group" })
        assertTrue(me.stories.all().all { it.viewed }, "viewed flags ${me.stories.all()}")
        assertTrue(viewed.fresh.isEmpty(), "Mara stayed in New")
        assertEquals(1, viewed.viewed.size, "Mara moved to Viewed")
        assertEquals(emptyList<Any>(), relay.calls.drop(baseline), "viewer submitted requests/envelopes")
        assertEquals(emptyList<MessageRow>(), me.messages.messages(conversation.id), "viewing created chat rows")
        assertTrue(me.messages.dueOutbox(now).isEmpty(), "viewing queued an outbox entry")
    }

    private companion object {
        const val ME = "00000000-0000-4000-8000-0000000000a1"
        const val MARA = "00000000-0000-4000-8000-0000000000b2"
    }
}
