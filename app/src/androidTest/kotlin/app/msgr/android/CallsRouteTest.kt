package app.msgr.android

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MessageDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.ui.calls.CallsRoute
import app.msgr.android.ui.calls.CallsTags
import app.msgr.android.ui.theme.MsgrTheme
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * MSGR-11.45-ANDROID, the Calls route's two failure paths, composed directly over msgr.db with its seams:
 * - a safety-number lookup that FAILED (Messaging.guarded's null) is not a "no change": the callback opens the
 *   conversation, where the accept gate is, instead of placing the call — while a lookup that answered "unchanged"
 *   still calls. [CallsRoute]'s onCall is recorded, so nothing reaches the call runtime or a permission prompt.
 * - msgr.db failing to open is a failed state with "Try again" (44dp), told apart from the blank loading state and from
 *   the empty state; "Try again" opens msgr.db again and the history appears.
 */
@RunWith(AndroidJUnit4::class)
class CallsRouteTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(FreshSettingsRule())
            .around(compose)

    private val history = CallsFixture.history(System.currentTimeMillis() - HOUR_MS)
    private val opened = CopyOnWriteArrayList<String>()
    private val placed = CopyOnWriteArrayList<String>()

    private fun showRoute(
        safetyNumber: suspend (Context, String) -> Boolean?,
        // Null: the route's production open of msgr.db.
        openDao: (suspend (Context) -> MessageDao?)? = null,
    ) {
        compose.setContent {
            MsgrTheme {
                if (openDao == null) {
                    CallsRoute(
                        onOpenConversation = { opened += it },
                        onCall = { peer, video -> placed += "$peer video=$video" },
                        safetyNumber = safetyNumber,
                    )
                } else {
                    CallsRoute(
                        onOpenConversation = { opened += it },
                        onCall = { peer, video -> placed += "$peer video=$video" },
                        safetyNumber = safetyNumber,
                        openDao = openDao,
                    )
                }
            }
        }
    }

    /** Taps the incoming voice call from Ines and waits for the tap's own outcome: a navigation or a placed call. */
    private fun tapInesVoiceCallback() {
        val ines = history.single { it.record.callId == "in-voice" }
        val voice = CallsTags.voice(ines.rowId)
        compose.awaitNode(hasTestTag(voice))
        compose.onNode(hasTestTag(voice)).assertIsEnabled().performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { opened.isNotEmpty() || placed.isNotEmpty() }
    }

    @Test
    fun aFailedSafetyNumberLookupOpensTheConversationInsteadOfCalling() {
        seedCalls(history, CallsFixture.mara, CallsFixture.ines)
        showRoute(safetyNumber = { _, _ -> null })

        tapInesVoiceCallback()

        assertEquals("calls placed after a failed safety-number lookup", emptyList<String>(), placed.toList())
        assertEquals("conversations opened", listOf(CallsFixture.ines.id), opened.toList())
    }

    @Test
    fun anUnchangedSafetyNumberStillPlacesTheCall() {
        seedCalls(history, CallsFixture.mara, CallsFixture.ines)
        showRoute(safetyNumber = { _, _ -> false })

        tapInesVoiceCallback()

        assertEquals("calls placed", listOf("${CallsFixture.INES_ACI} video=false"), placed.toList())
        assertEquals("conversations opened", emptyList<String>(), opened.toList())
    }

    @Test
    fun aFailedOpenShowsTheErrorWithTryAgainNotABlankOrEmptyTab() {
        seedCalls(history, CallsFixture.mara, CallsFixture.ines)
        val opens = AtomicInteger(0)
        showRoute(safetyNumber = { _, _ -> false }, openDao = {
            opens.incrementAndGet()
            null
        })

        compose.awaitNode(hasTestTag(CallsTags.ERROR))
        compose.onNode(hasTestTag(CallsTags.LIST)).assertDoesNotExist()
        compose.onNode(hasTestTag(CallsTags.EMPTY)).assertDoesNotExist()
        compose
            .onNode(hasTestTag(CallsTags.RETRY))
            .assertIsEnabled()
            .assertHeightIsAtLeast(44.dp)
            .assertWidthIsAtLeast(44.dp)
        assertEquals("msgr.db opens", 1, opens.get())
    }

    @Test
    fun tryAgainAfterAFailedOpenShowsTheHistory() {
        seedCalls(history, CallsFixture.mara, CallsFixture.ines)
        val opens = AtomicInteger(0)
        showRoute(safetyNumber = { _, _ -> false }, openDao = { context ->
            if (opens.getAndIncrement() == 0) null else withContext(MsgrDb.dispatcher) { MsgrDb.get(context).messages }
        })

        compose.awaitNode(hasTestTag(CallsTags.ERROR))
        compose.onNode(hasTestTag(CallsTags.RETRY)).performClick()

        compose.awaitNode(hasTestTag(CallsTags.LIST))
        compose.onNode(hasTestTag(CallsTags.ERROR)).assertDoesNotExist()
        compose.onNode(hasTestTag(CallsTags.RETRY)).assertDoesNotExist()
        // The newest row: the top of the list, so it is composed whatever the screen height.
        compose.awaitNode(hasTestTag(CallsTags.row(history.last().rowId)))
        assertEquals("msgr.db opens", 2, opens.get())
    }
}
