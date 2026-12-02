package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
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
import app.msgr.core.settings.Settings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * The Backups screen (MSGR-9.2-ANDROID AC6): step 2's nodes by their exact copy, "Turn on backups" gated by the
 * acknowledgement, 44dp targets, and FLAG_SECURE on the route. MSGR-11.30-ANDROID: a spinner while the settings load
 * and an error with "Try again" when msgr.db cannot open (never "Save your recovery key"), the disabled button's fill
 * visibly dimmed, and the tier cards one radio group. The pure screen needs no DB or network; the route tests turn
 * backups on through a fake and open the settings through the load seam, so nothing leaves the device.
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

            override fun onRetry() {
                calls += "retry"
            }
        }

    /** A node inside the tier cards' radio group (Modifier.selectableGroup). */
    private val inTierGroup = hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))

    private fun showKeyStep(acknowledged: Boolean = false) {
        val state = BackupsUiState(BackupsStep.Key, key.groups, acknowledged = acknowledged)
        compose.setContent { MsgrTheme { BackupsScreen(state = state, actions = actions) } }
    }

    private fun showStep(step: BackupsStep) {
        compose.setContent { MsgrTheme { BackupsScreen(state = BackupsUiState(step), actions = actions) } }
    }

    private fun assertNoStepOffered() {
        compose.onNode(heading("Save your recovery key")).assertDoesNotExist()
        compose.onNode(hasText("Secure backups · step", substring = true)).assertDoesNotExist()
        compose.onNode(hasTestTag(BackupsTags.CONTINUE)).assertDoesNotExist()
        compose.onNode(hasTestTag(BackupsTags.TURN_ON)).assertDoesNotExist()
        compose.onNode(hasTestTag(BackupsTags.TURN_OFF)).assertDoesNotExist()
        compose.onAllNodes(hasTestTag(BackupsTags.KEY_GROUP)).assertCountEquals(0)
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

    /** MSGR-11.30-ANDROID: the disabled button's FILL is dimmed, not just its label; enabled it is the full accent. */
    @Test
    fun aDisabledTurnOnLooksDisabledAndTheEnabledOneHasTheFullAccentFill() {
        var acknowledged by mutableStateOf(false)
        compose.setContent {
            MsgrTheme {
                BackupsScreen(
                    state = BackupsUiState(BackupsStep.Key, key.groups, acknowledged = acknowledged),
                    actions = actions,
                )
            }
        }

        val turnOn = compose.onNode(hasTestTag(BackupsTags.TURN_ON))
        val (disabled, _) = turnOn.assertIsNotEnabled().fadeFillPixel(devicePalette())
        acknowledged = true
        compose.waitForIdle()
        // MSGR-27.11-ANDROID: the enabled fill is the accent fade at the sampled pixel.
        val (enabled, fade) = turnOn.assertIsEnabled().fadeFillPixel(devicePalette())

        assertTrue("enabled fill ${hex(enabled)} is not the accent fade ${hex(fade)}", nearColor(enabled, fade))
        assertFalse("disabled fill ${hex(disabled)} still the full accent fade ${hex(fade)}", nearColor(disabled, fade))
    }

    @Test
    fun whileTheSettingsAreUnreadTheScreenShowsProgressNotTheKeyStep() {
        showStep(BackupsStep.Loading)

        compose.onNode(hasTestTag(BackupsTags.LOADING) and hasContentDescription("Loading your backup settings"))
            .assertExists()
        compose.onNode(heading("Secure backups")).assertExists()
        compose.onNode(hasTestTag(BackupsTags.ERROR)).assertDoesNotExist()
        compose.onNode(hasTestTag(BackupsTags.RETRY)).assertDoesNotExist()
        assertNoStepOffered()
    }

    @Test
    fun whenTheStoreCannotOpenTheScreenSaysSoAndOffersOnlyTryAgain() {
        showStep(BackupsStep.Error)

        compose.onNode(heading("Could not open backup settings")).assertExists()
        compose.onNode(hasText("Nothing was changed.", substring = true)).assertExists()
        compose.onNode(hasTestTag(BackupsTags.LOADING)).assertDoesNotExist()
        assertNoStepOffered()
        compose.onNode(hasTestTag(BackupsTags.RETRY) and hasText("Try again"))
            .assertIsEnabled()
            .assertHeightIsAtLeast(44.dp)
            .performClick()
        compose.waitForIdle()
        assertEquals("actions: $calls", listOf("retry"), calls.toList())
    }

    /** MSGR-11.30-ANDROID: TalkBack hears one radio group of two cards, exactly one selected, on both tier steps. */
    @Test
    fun theTierCardsAreOneRadioGroupWithExactlyOneSelected() {
        var chosen by mutableStateOf(BackupTier.Free)
        compose.setContent {
            val tracking =
                remember {
                    object : BackupsActions by actions {
                        override fun onTier(tier: BackupTier) {
                            actions.onTier(tier)
                            chosen = tier
                        }
                    }
                }
            MsgrTheme { BackupsScreen(state = BackupsUiState(BackupsStep.Tier, tier = chosen), actions = tracking) }
        }

        val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
        compose.onAllNodes(isSelectable() and inTierGroup).assertCountEquals(2)
        compose.onAllNodes(isSelectable() and inTierGroup and radio).assertCountEquals(2)
        compose.onNode(hasTestTag(BackupsTags.TIER_FREE) and inTierGroup).assert(radio).assertIsSelected()
        compose.onNode(hasTestTag(BackupsTags.TIER_PAID) and inTierGroup).assert(radio).assertIsNotSelected()
        compose.onAllNodes(isSelected() and inTierGroup).assertCountEquals(1)

        compose.onNode(hasTestTag(BackupsTags.TIER_PAID)).performClick()
        compose.waitForIdle()

        assertEquals("actions: $calls", listOf("tier:Paid"), calls.toList())
        compose.onNode(hasTestTag(BackupsTags.TIER_PAID)).assertIsSelected()
        compose.onNode(hasTestTag(BackupsTags.TIER_FREE)).assertIsNotSelected()
        compose.onAllNodes(isSelected() and inTierGroup).assertCountEquals(1)
    }

    @Test
    fun theKeyStepsTierCardsAreTheSameRadioGroup() {
        showKeyStep()

        compose.onNode(hasTestTag(BackupsTags.TIER_FREE)).performScrollTo()
        compose.onAllNodes(isSelectable() and inTierGroup).assertCountEquals(2)
        compose.onAllNodes(isSelected() and inTierGroup).assertCountEquals(1)
        compose.onNode(hasTestTag(BackupsTags.TIER_FREE) and inTierGroup).assertIsSelected()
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

    /**
     * MSGR-11.30-ANDROID: an open still running is the spinner; once it finishes without a store the route shows the
     * error, and "Try again" opens it again — this time msgr.db itself — reaching step 1.
     */
    @Test
    fun theRouteShowsProgressThenTheOpenFailureAndTryAgainRecovers() {
        val firstOpen = CompletableDeferred<Settings?>()
        val opens = AtomicInteger(0)
        compose.setContent {
            MsgrTheme {
                BackupsRoute(
                    onBack = {},
                    newKey = { key },
                    load = { context ->
                        if (opens.getAndIncrement() == 0) {
                            firstOpen.await()
                        } else {
                            withContext(MsgrDb.dispatcher) { MsgrDb.get(context).privacy }
                        }
                    },
                )
            }
        }

        compose.awaitNode(hasTestTag(BackupsTags.LOADING))
        compose.onNode(hasTestTag(BackupsTags.ERROR)).assertDoesNotExist()
        compose.onNode(heading("Save your recovery key")).assertDoesNotExist()

        firstOpen.complete(null)
        compose.awaitNode(hasTestTag(BackupsTags.ERROR))
        compose.onNode(hasTestTag(BackupsTags.LOADING)).assertDoesNotExist()
        compose.onNode(hasTestTag(BackupsTags.CONTINUE)).assertDoesNotExist()
        compose.onNode(heading("Save your recovery key")).assertDoesNotExist()

        compose.onNode(hasTestTag(BackupsTags.RETRY)).performClick()
        compose.awaitNode(hasText("Secure backups · step 1 of 3"))
        compose.onNode(hasTestTag(BackupsTags.ERROR)).assertDoesNotExist()
        assertEquals("settings opens", 2, opens.get())
    }
}
