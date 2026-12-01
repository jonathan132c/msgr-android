package app.msgr.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.share.SharePickerSheet
import app.msgr.android.ui.share.ShareTags
import app.msgr.android.ui.theme.MsgrTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * MSGR-28.3-ANDROID review round 1: the stateless share picker while msgr.db opens is a spinner, and after a failed
 * open it says so with a Try again row, never a blank "Send to" sheet for good; a loaded empty list is the empty text.
 * The sheet is shown over a host surface, as it is over the shell in production.
 */
@RunWith(AndroidJUnit4::class)
class SharePickerStatesTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theSheetShowsASpinnerWhileMsgrDbOpens() {
        show { SharePickerSheet(targets = null, failed = false, onRetry = {}, onPick = {}, onDismiss = {}) }

        compose.awaitNode(hasTestTag(ShareTags.LOADING))
        assertGone(ShareTags.FAILED, ShareTags.RETRY, ShareTags.EMPTY)
    }

    @Test
    fun aFailedOpenSaysSoAndTryAgainAsksAgain() {
        var retries = 0
        var failed by mutableStateOf(true)
        show {
            SharePickerSheet(
                targets = null,
                failed = failed,
                onRetry = {
                    retries++
                    failed = false
                },
                onPick = {},
                onDismiss = {},
            )
        }

        compose.awaitNode(hasTestTag(ShareTags.FAILED))
        assertGone(ShareTags.LOADING, ShareTags.EMPTY)
        compose.onNodeWithTag(ShareTags.RETRY).assertIsDisplayed().performClick()

        compose.awaitNode(hasTestTag(ShareTags.LOADING))
        assertEquals("Try again taps", 1, retries)
        assertGone(ShareTags.FAILED, ShareTags.RETRY)
    }

    @Test
    fun aLoadedEmptyListShowsTheEmptyText() {
        show { SharePickerSheet(targets = emptyList(), failed = false, onRetry = {}, onPick = {}, onDismiss = {}) }

        compose.awaitNode(hasTestTag(ShareTags.EMPTY))
        assertGone(ShareTags.LOADING, ShareTags.FAILED, ShareTags.RETRY)
    }

    /**
     * Shows [sheet] over a host surface and waits, bounded, until the host's compose root is registered and composed:
     * a lookup before that finds no compose hierarchy at all and throws instead of waiting.
     */
    private fun show(sheet: @Composable () -> Unit) {
        compose.setContent {
            MsgrTheme(dark = true) {
                Box(Modifier.fillMaxSize()) {
                    Text(text = "host", modifier = Modifier.testTag(HOST))
                    sheet()
                }
            }
        }
        compose.waitUntil(HOST_TIMEOUT_MS) {
            runCatching { compose.onAllNodes(hasTestTag(HOST)).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)
        }
    }

    private fun assertGone(vararg tags: String) {
        tags.forEach { tag ->
            val nodes = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes()
            assertTrue("$tag shown: ${nodes.size}", nodes.isEmpty())
        }
    }

    private companion object {
        const val HOST = "share.test.host"
        const val HOST_TIMEOUT_MS = 10_000L
    }
}
