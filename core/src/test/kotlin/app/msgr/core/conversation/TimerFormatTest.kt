package app.msgr.core.conversation

import app.msgr.core.settings.defaultTimerLabel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** formatTimer and the Timer screen's options (MSGR-5.2-ANDROID AC5): the one label rule, pinned on the JVM. */
class TimerFormatTest {
    @Test
    fun `formatTimer gives the option labels and N units for custom values`() {
        val labels =
            listOf(0, 30, 300, 3_600, 28_800, 86_400, 604_800, 2_419_200, 259_200, 90, 7_200, 120, -5)
                .associateWith(::formatTimer)

        assertEquals(
            mapOf(
                0 to "Off",
                30 to "30 seconds",
                300 to "5 minutes",
                3_600 to "1 hour",
                28_800 to "8 hours",
                86_400 to "1 day",
                604_800 to "1 week",
                2_419_200 to "4 weeks",
                259_200 to "3 days",
                90 to "90 seconds",
                7_200 to "2 hours",
                120 to "2 minutes",
                -5 to "Off",
            ),
            labels,
            "labels $labels",
        )
    }

    @Test
    fun `the screen lists exactly the eight presets then Custom time`() {
        val rows = TimerOptions.PRESETS.map(::formatTimer) + TimerOptions.CUSTOM_LABEL

        assertEquals(
            listOf("Off", "30 seconds", "5 minutes", "1 hour", "8 hours", "1 day", "1 week", "4 weeks", "Custom time"),
            rows,
            "rows $rows",
        )
    }

    @Test
    fun `a custom time is bounded to 1 second up to 4 weeks`() {
        assertEquals(1, TimerOptions.custom(1, TimerUnit.Seconds), "1 second")
        assertEquals(259_200, TimerOptions.custom(3, TimerUnit.Days), "3 days")
        assertEquals(2_419_200, TimerOptions.custom(4, TimerUnit.Weeks), "4 weeks")
        assertEquals(2_419_200, TimerOptions.custom(28, TimerUnit.Days), "28 days")
        assertNull(TimerOptions.custom(0, TimerUnit.Minutes), "0 minutes")
        assertNull(TimerOptions.custom(29, TimerUnit.Days), "29 days")
        assertNull(TimerOptions.custom(5, TimerUnit.Weeks), "5 weeks")
        assertNull(TimerOptions.custom(Long.MAX_VALUE, TimerUnit.Seconds), "an overflowing amount")
    }

    @Test
    fun `the sentence label, the Privacy row and the system rows all follow formatTimer`() {
        assertEquals("off", ConversationFormat.timerLabel(0), "sentence label of 0")
        assertEquals("1 week", ConversationFormat.timerLabel(604_800), "sentence label of a week")
        assertEquals("Off", defaultTimerLabel(0), "privacy row of 0")
        assertEquals("3 days", defaultTimerLabel(259_200), "privacy row of 3 days")
        assertEquals(TimerChange(null, "1 hour"), ConversationFormat.timerChange(3_600, null), "you set")
        assertEquals(TimerChange("Mara", "1 week"), ConversationFormat.timerChange(604_800, "Mara"), "set")
        assertEquals(TimerChange(null, null), ConversationFormat.timerChange(0, null), "you off")
        assertEquals(TimerChange("Mara", null), ConversationFormat.timerChange(0, "Mara"), "mara off")
        assertEquals(TimerChange(null, null), ConversationFormat.timerChange(-5, null), "a negative timer is off")
    }
}
