package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.backups.BackupsActions
import app.msgr.android.ui.backups.BackupsRoute
import app.msgr.android.ui.backups.BackupsScreen
import app.msgr.android.ui.backups.BackupsStep
import app.msgr.android.ui.backups.BackupsTags
import app.msgr.android.ui.backups.BackupsUiState
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.backup.BackupResult
import app.msgr.core.backup.BackupTier
import app.msgr.core.backup.RecoveryKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The Backups screen (MSGR-9.2-ANDROID AC6): step 2's nodes by their exact copy, "Turn on backups" gated by the
 * acknowledgement, 44dp targets, and FLAG_SECURE on the route. The pure screen needs no DB or network; the route test
 * turns backups on through a fake, so nothing leaves the device.
 */
@RunWith(AndroidJUnit4::class)
class BackupsScreenTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(SeededCredentialsRule()).around(FreshMsgrDbRule()).around(compose)

    private val key = RecoveryKey.fromBytes(ByteArray(RecoveryKey.KEY_BYTES) { it.toByte() })
    private val calls = CopyOnWriteArrayList<String>()

    private val actions =
        object : BackupsActions {
            override fun onBack() {
                calls += "back"
            }

            override fun onTier(tier: BackupTier) {
                calls += "tier:$tier"
            }

            override fun onContinue() {
                calls += "continue"
            }

            override fun onCopy() {
                calls += "copy"
            }

            override fun onPasswordManager() {
                calls += "password_manager"
            }

            override fun onPrint() {
                calls += "print"
            }

            override fun onAcknowledge(checked: Boolean) {
                calls += "ack:$checked"
            }

            override fun onTurnOn() {
                calls += "turn_on"
            }

            override fun onTurnOff() {
                calls += "turn_off"
            }
        }

    private fun showKeyStep(acknowledged: Boolean = false) {
        val state = BackupsUiState(BackupsStep.Key, key.groups, acknowledged = acknowledged)
        compose.setContent { MsgrTheme { BackupsScreen(state = state, actions = actions) } }
    }

    @Test
    fun stepTwoShowsEveryNodeOfTheArtboardByItsCopy() {
        showKeyStep()

        compose.onNode(hasText("Secure backups · step 2 of 3")).assertExists()
        compose.onNode(heading("Save your recovery key")).assertExists()
        compose.onNode(hasText("We never receive it and cannot reset it.", substring = true)).assertExists()
        compose.onNode(hasText("Your key · 64 characters")).assertExists()
        compose.onNode(hasContentDescription("Copy recovery key")).assertHeightIsAtLeast(44.dp)
        compose.onNode(hasText("Password manager")).performScrollTo().assertHeightIsAtLeast(44.dp)
        compose.onNode(hasText("Print or write down")).performScrollTo().assertHeightIsAtLeast(44.dp)
        compose.onNode(hasText("All text")).performScrollTo()
        compose.onNode(hasText("Full history, up to 100 GB")).performScrollTo()
        val acknowledgement = "I understand that if I lose this key, my backup is gone for good and nobody can recover it."
        compose.onNode(hasText(acknowledgement)).performScrollTo().assertHeightIsAtLeast(44.dp)
        compose.onNode(hasText("Daily over Wi-Fi. Turning backups off deletes the stored copy.")).assertExists()
        compose.onAllNodes(hasTestTag(BackupsTags.KEY_GROUP)).assertCountEquals(16)
        compose.onNode(hasText(key.groups.first())).assertExists()
        compose.onNode(hasText("Example key", substring = true)).assertDoesNotExist()
    }

    @Test
    fun turnOnIsDisabledUntilTheAcknowledgementIsCheckedThenReportsATap() {
        showKeyStep()

        compose.onNode(hasTestTag(BackupsTags.TURN_ON)).assertIsNotEnabled().performClick()
        compose.waitForIdle()
        assertEquals("a disabled Turn on reported: $calls", emptyList<String>(), calls.toList())

        compose.onNode(hasTestTag(BackupsTags.ACKNOWLEDGE)).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals("acknowledgement: $calls", listOf("ack:true"), calls.toList())
    }

    @Test
    fun onceAcknowledgedTheHeaderReadsStepThreeAndTurnOnIsEnabled() {
        showKeyStep(acknowledged = true)

        compose.onNode(hasText("Secure backups · step 3 of 3")).assertExists()
        compose.onNode(hasTestTag(BackupsTags.TURN_ON) and hasText("Turn on backups")).assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals("actions: $calls", listOf("turn_on"), calls.toList())
    }

    @Test
    fun whileTheSettingsAreUnreadThereIsNoTierStepAndNoContinue() {
        compose.setContent { MsgrTheme { BackupsScreen(state = BackupsUiState(BackupsStep.Loading), actions = actions) } }

        compose.onNode(heading("Save your recovery key")).assertExists()
        compose.onNode(hasText("Secure backups · step 1 of 3")).assertDoesNotExist()
        compose.onNode(hasTestTag(BackupsTags.CONTINUE)).assertDoesNotExist()
        compose.onNode(hasTestTag(BackupsTags.TURN_ON)).assertDoesNotExist()
        compose.onNode(hasTestTag(BackupsTags.TURN_OFF)).assertDoesNotExist()
        compose.onAllNodes(hasTestTag(BackupsTags.KEY_GROUP)).assertCountEquals(0)
    }

    @Test
    fun theRouteIsSecureAndTurnsBackupsOnOnlyAfterTheAcknowledgement() {
        val turnedOn = CopyOnWriteArrayList<BackupTier>()
        compose.setContent {
            MsgrTheme {
                BackupsRoute(
                    onBack = {},
                    newKey = { key },
                    turnOn = { _, _, tier ->
                        turnedOn += tier
                        BackupResult.Success(Unit)
                    },
                    turnOff = { BackupResult.Success(Unit) },
                )
            }
        }

        compose.awaitNode(hasText("Secure backups · step 1 of 3"))
        compose.waitUntil(ASYNC_TIMEOUT_MS) { compose.activity.isWindowSecure() }
        assertTrue("Backups route: FLAG_SECURE not set", compose.activity.isWindowSecure())
        compose.onNode(hasTestTag(BackupsTags.CONTINUE)).performClick()
        compose.awaitNode(hasText("Secure backups · step 2 of 3"))
        compose.onNode(hasTestTag(BackupsTags.TURN_ON)).assertIsNotEnabled()
        compose.onNode(hasTestTag(BackupsTags.ACKNOWLEDGE)).performScrollTo().performClick()
        compose.onNode(hasTestTag(BackupsTags.TURN_ON)).assertIsEnabled().performClick()

        compose.awaitNode(heading("Backups are on"))
        assertEquals("turnOn calls", listOf(BackupTier.Free), turnedOn.toList())
    }
}
