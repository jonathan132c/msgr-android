package app.msgr.android.ui.profile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * When the Profile screen takes input and when Save is live (MSGR-11.24-ANDROID): nothing before the profile loaded —
 * so a late load cannot overwrite typed text — and nothing after a failed load.
 */
class ProfileUiStateTest {
    @Test
    fun `a loaded profile with a fitting name is editable and saveable`() {
        val state = ProfileUiState("Ada", "Engines")

        assertEquals(true, state.editable, "editable: $state")
        assertEquals(true, state.canSave, "canSave: $state")
    }

    @Test
    fun `while loading nothing is editable and Save is off`() {
        val state = ProfileUiState("", "", loading = true)

        assertEquals(false, state.editable, "editable: $state")
        assertEquals(false, state.canSave, "canSave: $state")
        assertEquals(false, ProfileUiState("Ada", "", loading = true).canSave, "canSave with a name while loading")
    }

    @Test
    fun `after a failed load nothing is editable and Save is off`() {
        val state = ProfileUiState("Ada", "", unavailable = true)

        assertEquals(false, state.editable, "editable: $state")
        assertEquals(false, state.canSave, "canSave: $state")
    }

    @Test
    fun `the existing Save rules still hold once loaded`() {
        assertEquals(false, ProfileUiState("   ", "").canSave, "blank name")
        assertEquals(false, ProfileUiState("Ada", "", busy = true).canSave, "busy")
        assertEquals(false, ProfileUiState("x".repeat(NAME_OVER_BUCKET), "").canSave, "name over its bucket")
    }

    private companion object {
        const val NAME_OVER_BUCKET = 129
    }
}
