package app.msgr.core.discovery

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * MSGR-2.8-ANDROID AC4: with the contacts permission denied the app carries on without discovery and never prompts
 * again until the user opens "Find contacts". Every trigger × permission combination.
 */
class DiscoveryPromptTest {
    @Test
    fun `only the user opening Find contacts without the permission requests it`() {
        DiscoveryTrigger.entries.forEach { trigger ->
            listOf(true, false).forEach { granted ->
                val expected = trigger == DiscoveryTrigger.UserOpenedFindContacts && !granted

                assertEquals(expected, DiscoveryPrompt.shouldRequest(trigger, granted), "$trigger, granted=$granted")
            }
        }
    }

    @Test
    fun `denied automatic triggers skip silently and a granted permission always runs`() {
        DiscoveryTrigger.entries.forEach { trigger ->
            val denied = DiscoveryPrompt.decide(trigger, granted = false)
            val expected =
                if (trigger == DiscoveryTrigger.UserOpenedFindContacts) {
                    DiscoveryDecision.RequestPermission
                } else {
                    DiscoveryDecision.Skip
                }

            assertEquals(expected, denied, "$trigger denied")
            assertEquals(DiscoveryDecision.Run, DiscoveryPrompt.decide(trigger, granted = true), "$trigger granted")
        }
    }
}
