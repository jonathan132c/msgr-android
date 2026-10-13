package app.msgr.core.conversation

import app.msgr.core.chatlist.ChatListFormat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** MSGR-5.4-ANDROID AC6's strings: the speed label cycle and the "0:03 · 1x" pieces the voice bubble shows. */
class VoiceSpeedTest {
    @Test
    fun `tapping the speed label cycles 1x to 1,5x to 2x and back to 1x`() {
        val labels = generateSequence(VoiceSpeed.Normal) { it.next() }.take(4).map { it.label }.toList()

        assertEquals(listOf("1x", "1.5x", "2x", "1x"), labels, "speed cycle")
        assertEquals(listOf(1f, 1.5f, 2f), VoiceSpeed.entries.map { it.factor }, "player factors")
    }

    @Test
    fun `a 3-second note starts as 0 03 at 1x`() {
        val meta = "${ChatListFormat.duration(3_000)} · ${VoiceSpeed.entries.first().label}"

        assertEquals("0:03 · 1x", meta, "voice bubble meta")
    }
}
