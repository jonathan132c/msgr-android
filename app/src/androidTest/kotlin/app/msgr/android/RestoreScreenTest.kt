package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.backups.BackupsTags
import app.msgr.android.ui.restore.RestoreScreen
import app.msgr.android.ui.restore.RestoreUiState
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.backup.RecoveryKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The restore offer and key entry (MSGR-11.30-ANDROID): its actions are the Backups screen's shared primary and
 * secondary buttons — the same labels, tags, full width, 52dp / 48dp heights, button role, enabled gating and dimmed
 * disabled fill — and each still reports its own event. Pure: the stateless screen, no DB or network.
 */
@RunWith(AndroidJUnit4::class)
class RestoreScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val calls = CopyOnWriteArrayList<String>()
    private val wholeKey =
        RecoveryKey.fromBytes(ByteArray(RecoveryKey.KEY_BYTES) { it.toByte() }).groups.joinToString("")
    private val button = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    private fun show(state: RestoreUiState) {
        compose.setContent {
            MsgrTheme {
                RestoreScreen(
                    state = state,
                    onStart = { calls += "start" },
                    onInput = { calls += "input" },
                    onSubmit = { calls += "submit" },
                    onSkip = { calls += "skip" },
                )
            }
        }
    }

    private fun node(tag: String): SemanticsNodeInteraction = compose.onNode(hasTestTag(tag))

    private fun width(tag: String): Float = node(tag).fetchSemanticsNode().boundsInRoot.width

    @Test
    fun theOfferUsesTheSharedButtonsAndEachReportsItsTap() {
        show(RestoreUiState())

        node(BackupsTags.RESTORE_START)
            .assert(hasText("Restore from backup"))
            .assert(button)
            .assertIsEnabled()
            .assertHeightIsAtLeast(52.dp)
        node(BackupsTags.RESTORE_SKIP)
            .assert(hasText("Not now"))
            .assert(button)
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
        node(BackupsTags.RESTORE_SUBMIT).assertDoesNotExist()
        val start = width(BackupsTags.RESTORE_START)
        assertEquals("Not now is not as wide as Restore from backup", start, width(BackupsTags.RESTORE_SKIP), 0.5f)
        // MSGR-27.11-ANDROID: the shared primary is the accent fade, so its fill pixel is the fade at that point.
        val (startFill, expectedFade) = node(BackupsTags.RESTORE_START).fadeFillPixel(devicePalette())
        assertTrue(
            "Restore from backup fill ${hex(startFill)} is not the fade's ${hex(expectedFade)}",
            nearColor(startFill, expectedFade),
        )
        // MSGR-27.18-ANDROID: the shared secondary is the neutral fade, so its fill pixel is that fade at that point.
        val (skipFill, expectedNeutral) = node(BackupsTags.RESTORE_SKIP).neutralFadeFillPixel(devicePalette())
        assertTrue(
            "Not now fill ${hex(skipFill)} is not the neutral fade's ${hex(expectedNeutral)}",
            nearColor(skipFill, expectedNeutral),
        )

        node(BackupsTags.RESTORE_START).performClick()
        node(BackupsTags.RESTORE_SKIP).performClick()
        compose.waitForIdle()
        assertEquals("actions: $calls", listOf("start", "skip"), calls.toList())
    }

    @Test
    fun restoreIsDisabledAndDimmedUntilTheKeyIsWhole() {
        show(RestoreUiState(entering = true, input = wholeKey.take(10)))

        node(BackupsTags.RESTORE_SUBMIT).assert(hasText("Restore")).assert(button).assertIsNotEnabled().performClick()
        compose.waitForIdle()
        assertEquals("a disabled Restore reported: $calls", emptyList<String>(), calls.toList())
        val (fill, fullFade) = node(BackupsTags.RESTORE_SUBMIT).fadeFillPixel(devicePalette())
        assertFalse("a disabled Restore keeps the full accent fill ${hex(fill)}", nearColor(fill, fullFade))
        node(BackupsTags.RESTORE_START).assertDoesNotExist()
    }

    @Test
    fun aWholeKeyEnablesRestoreWhichReportsItsTap() {
        show(RestoreUiState(entering = true, input = wholeKey))

        node(BackupsTags.RESTORE_SUBMIT).assertIsEnabled().assertHeightIsAtLeast(52.dp).performClick()
        compose.waitForIdle()
        assertEquals("actions: $calls", listOf("submit"), calls.toList())
    }

    @Test
    fun whileRestoringNeitherActionIsEnabled() {
        show(RestoreUiState(busy = true))

        node(BackupsTags.RESTORE_START).assertIsNotEnabled()
        node(BackupsTags.RESTORE_SKIP).assertIsNotEnabled().performClick()
        compose.waitForIdle()
        assertEquals("a busy screen reported: $calls", emptyList<String>(), calls.toList())
    }
}
