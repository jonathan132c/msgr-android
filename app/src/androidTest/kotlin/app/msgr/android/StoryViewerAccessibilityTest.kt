package app.msgr.android

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StoryViewerAccessibilityTest : StoryViewerDeviceTest() {
    @Test
    fun stageReadsTheTextAndCustomActionsChangeThePositionWithNoProgressSemantics() {
        show()
        compose.onNode(hasContentDescription(TOMATOES)).assertExists()
        val custom = stage().fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals("stage custom actions", listOf("Previous story", "Next story"), custom.map { it.label })
        assertTrue("previous action result", invokeCustom("Previous story"))
        step(32)
        compose.onNode(hasText("2 h ago · 1 of 3")).assertExists()
        assertTrue("next action result", invokeCustom("Next story"))
        step(32)
        compose.onNode(hasText("2 h ago · 2 of 3")).assertExists()
        val progress = SemanticsMatcher("progress range exists") {
            it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) != null
        }
        listOf(false, true).forEach { unmerged ->
            assertTrue("progress exposed in semantics (unmerged=$unmerged)", compose.onAllNodes(progress, unmerged).fetchSemanticsNodes().isEmpty())
        }
        assertEquals("bars still drawn", 3, bars.get().size)
    }

    private fun invokeCustom(label: String): Boolean {
        val action = stage().fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == label }
        var handled = false
        compose.runOnUiThread { handled = action.action() }
        return handled
    }
}
