package app.msgr.android.notify

import app.msgr.core.messaging.EnvelopeOutcome
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.ReceiveResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * MSGR-20.4-ANDROID AC3 at unit level: with In-app sounds off and the app in the background, MessageNotifier's
 * decision to post on `messages_v2` is unchanged. MessageNotifier itself needs a Context and NotificationManagerCompat,
 * so it cannot run on the JVM; this pins the parts it is built from — the channel ids, [NotificationGate]'s candidacy
 * and notify rule (which take no sounds input) evaluated with the player's switch off and on, and the notifier's source
 * never reading the switch. The end-to-end proof (posted on messages_v2, channel sound unchanged) stays the
 * instrumented InAppSoundsNotificationTest.
 */
class MessageNotifierInAppSoundsIndependenceTest {
    private class RecordingOutput : MessageSoundOutput {
        var incoming = 0
        var outgoing = 0

        override fun incoming() {
            incoming++
        }

        override fun outgoing() {
            outgoing++
        }
    }

    private val output = RecordingOutput()
    private var soundsOn = true
    private val player =
        MessageSoundPlayer(output, ringerNormal = { true }, now = { NOW }, soundsEnabled = { soundsOn })

    private fun row(
        sender: String = PEER,
        kind: MessageKind = MessageKind.Text,
        body: String? = "hi",
    ) = MessageRow(id = "m1", conversationId = "c1", senderAci = sender, sentAt = 1, body = body, kind = kind)

    /** NotificationGate's whole background decision over the NotificationGateTest fixtures, in a fixed order. */
    private fun backgroundDecision(): List<Any?> = listOf(
        NotificationGate.candidate(STORED, foreground = false),
        NotificationGate.candidate(STORED, foreground = true),
        NotificationGate.candidate(EnvelopeOutcome.Ack(null), foreground = false),
        NotificationGate.notifies(row(), SELF),
        NotificationGate.notifies(row(sender = SELF), SELF),
        NotificationGate.notifies(row(kind = MessageKind.TimerUpdate), SELF),
        NotificationGate.notifies(row(kind = MessageKind.Unsupported, body = null), SELF),
    )

    @Test
    fun `the notification channel is still messages_v2 and the legacy messages channel is still the deleted one`() {
        assertEquals("messages_v2", MessageNotifier.CHANNEL_ID, "CHANNEL_ID")
        assertEquals("messages", MessageNotifier.LEGACY_CHANNEL_ID, "LEGACY_CHANNEL_ID")
    }

    @Test
    fun `the background notification decision is the same with In-app sounds on and off`() {
        soundsOn = true
        val on = backgroundDecision()
        soundsOn = false
        val off = backgroundDecision()

        assertEquals(on, off, "NotificationGate decision with the switch on vs off")
        assertEquals(listOf("m1", null, null, true, false, false, false), off, "decision with the switch off")
    }

    @Test
    fun `switching In-app sounds off silences the player but the incoming text is still a notification`() {
        soundsOn = false
        val played = player.incoming(muted = false, isGroup = false, mentionsSelf = false, locked = false)
        val candidate = NotificationGate.candidate(STORED, foreground = false)
        val notifies = NotificationGate.notifies(row(), SELF)

        assertFalse(played, "the in-app tone with the switch off")
        assertEquals(0, output.incoming, "incoming plays with the switch off")
        assertEquals("m1", candidate, "background candidacy with the switch off")
        assertTrue(notifies, "an incoming text notifies with the switch off")
    }

    @Test
    fun `MessageNotifier's source never reads the In-app sounds switch or the in-app player`() {
        val source = File(NOTIFIER_SOURCE)
        assertTrue(source.isFile, "missing ${source.absolutePath}")
        val text = source.readText()

        val found = FORBIDDEN.filter { text.contains(it, ignoreCase = true) }

        assertEquals(emptyList<String>(), found, "in-app sounds references in $NOTIFIER_SOURCE")
    }

    private companion object {
        const val SELF = "00000000-0000-4000-8000-00000000000a"
        const val PEER = "00000000-0000-4000-8000-00000000000b"
        const val NOW = 10_000L
        val STORED = EnvelopeOutcome.Ack(ReceiveResult.Stored("m1", startedCountdown = false))

        /** Gradle runs :app's unit tests with the module directory as the working directory (as SoundAssetsTest). */
        const val NOTIFIER_SOURCE = "src/main/kotlin/app/msgr/android/notify/MessageNotifier.kt"

        /** The switch's names in :core and :app and the in-app player's call sites (not the KDoc's link). */
        val FORBIDDEN =
            listOf("inAppSounds", "soundsEnabled", "in_app_sounds", "MessageSounds.", "MessageSoundPlayer")
    }
}
