package app.msgr.android

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.privacy.PrivacyTags
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The Privacy screen opens msgr.db's settings on [MsgrDb.dispatcher]. Until they have loaded its switches must be
 * disabled: before this, they rendered enabled over the defaults and a tap in that window was silently dropped (the
 * write had no settings to go to) — the CI-only PrivacyFlagSecureTest failure whenever the DB dispatcher was busy.
 */
@RunWith(AndroidJUnit4::class)
class PrivacySettingsLoadTest {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain =
        RuleChain.outerRule(SeededCredentialsRule()).around(FreshMsgrDbRule()).around(AppLockRule()).around(compose)

    @Test
    fun switchesStayDisabledUntilSettingsLoadThenATapIsApplied() {
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.awaitNode(heading("Chats"))
            // Occupy the single DB thread (a blocking wait, not a suspension) so the screen's settings cannot open.
            val held = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            CoroutineScope(MsgrDb.dispatcher).launch {
                held.complete(Unit)
                release.await(HOLD_LIMIT_S, TimeUnit.SECONDS)
            }
            try {
                runBlocking { withTimeout(ASYNC_TIMEOUT_MS) { held.await() } }
                compose.openPrivacy()
                compose.onNode(hasTestTag(PrivacyTags.BLOCK_SCREENSHOTS)).assertIsNotEnabled()
            } finally {
                release.countDown()
            }

            compose.tapPrivacyRow(PrivacyTags.BLOCK_SCREENSHOTS)
            compose.awaitNode(hasTestTag(PrivacyTags.BLOCK_SCREENSHOTS) and isOn())
            assertTrue("block_screenshots not stored", runBlocking { privacySettings().blockScreenshots.first() })
        }
    }

    private companion object {
        // An upper bound on the hold only; the test releases it as soon as it has asserted the disabled state.
        const val HOLD_LIMIT_S = 30L
    }
}
