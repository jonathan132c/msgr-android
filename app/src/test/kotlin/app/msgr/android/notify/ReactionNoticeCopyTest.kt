package app.msgr.android.notify

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * MSGR-5.25-ANDROID AC1: the sentence a reaction notification (and the banner) shows, composed from the REAL string
 * resources, with the sender being the reacting contact's display name. MessageNotifierReactionTest covers the same
 * path end to end; this pins the literals independently of the notifier.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ReactionNoticeCopyTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Test
    fun `each verb composes with the sender's display name`() {
        listOf(
            "👍" to "Mara Okafor liked your message",
            "👎" to "Mara Okafor disliked your message",
            "❤" to "Mara Okafor loves your message",
            "❤️" to "Mara Okafor loves your message",
            "👍🏽" to "Mara Okafor liked your message",
        ).forEach { (emoji, expected) ->
            assertEquals("text for $emoji", expected, ReactionNotice.text(context, emoji, "Mara Okafor"))
        }
    }

    @Test
    fun `any other emoji, or none, reads reacted to your message`() {
        val others = listOf("😂", "🔥", "💚", "❤️‍🔥", "", null)
        others.forEach { emoji ->
            val text = ReactionNotice.text(context, emoji, "Mara Okafor")

            assertEquals("text for $emoji", "Mara Okafor reacted to your message", text)
        }
    }

    @Test
    fun `the sender is passed through verbatim`() {
        val multiWord = ReactionNotice.text(context, "👍", "Dr. Jo van der Berg")
        val neutral = ReactionNotice.text(context, "❤", "Someone")

        assertEquals("multi-word sender", "Dr. Jo van der Berg liked your message", multiWord)
        assertEquals("neutral actor", "Someone loves your message", neutral)
    }
}
