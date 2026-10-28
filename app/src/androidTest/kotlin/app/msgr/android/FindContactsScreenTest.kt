package app.msgr.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.contacts.DiscoveryState
import app.msgr.android.ui.contacts.ContactsPermissionRequester
import app.msgr.android.ui.contacts.FindContactsActions
import app.msgr.android.ui.contacts.FindContactsMatch
import app.msgr.android.ui.contacts.FindContactsRoute
import app.msgr.android.ui.contacts.FindContactsScreen
import app.msgr.android.ui.contacts.FindContactsTags
import app.msgr.android.ui.contacts.FindContactsUi
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.discovery.DiscoveredContact
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Find contacts (MSGR-2.8-ANDROID AC4): the stateless screen's states, and the route's permission rule with an injected
 * permission seam — one request when the screen opens without permission, none on recomposition, a denial shows the
 * explanation and "Allow access", and only tapping it asks again; re-entering it (a rotation) keeps a running or recent
 * run instead of starting another. No real permission, database or network.
 */
@RunWith(AndroidJUnit4::class)
class FindContactsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = CopyOnWriteArrayList<String>()

    private val actions =
        object : FindContactsActions {
            override fun onBack() {
                calls += "back"
            }

            override fun onAllowAccess() {
                calls += "allow"
            }

            override fun onOpenSettings() {
                calls += "settings"
            }

            override fun onRetry() {
                calls += "retry"
            }

            override fun onOpen(aci: String) {
                calls += "open:$aci"
            }
        }

    @Test
    fun deniedShowsTheExplanationAndAnAllowAccessButton() {
        compose.setContent { MsgrTheme { FindContactsScreen(FindContactsUi.Denied, actions) } }

        compose.onNode(hasText("Without access to your contacts", substring = true)).assertExists()
        compose.onNode(hasTestTag(FindContactsTags.ALLOW)).assertHeightIsAtLeast(44.dp).performClick()

        assertEquals("taps", listOf("allow"), calls)
    }

    @Test
    fun matchesListTheirNumberAndOpenTheirConversation() {
        val match = FindContactsMatch(PEER, "+15555550100", "+15555550100")
        compose.setContent { MsgrTheme { FindContactsScreen(FindContactsUi.Done(listOf(match), true), actions) } }

        compose.onNode(hasTestTag(FindContactsTags.match(PEER))).performClick()

        assertEquals("taps", listOf("open:$PEER"), calls)
    }

    @Test
    fun noMatchesAndAPartialRunSayWhatHappened() {
        compose.setContent { MsgrTheme { FindContactsScreen(FindContactsUi.Done(emptyList(), false), actions) } }

        compose.onNode(hasText("None of your contacts use msgr yet")).assertExists()
        compose.onNode(hasText("Some contacts could not be checked yet", substring = true)).assertExists()
    }

    @Test
    fun aPartialRunOffersTryAgain() {
        val match = FindContactsMatch(PEER, "Ada Lovelace", "+15555550100")
        compose.setContent { MsgrTheme { FindContactsScreen(FindContactsUi.Done(listOf(match), false), actions) } }

        compose.onNode(hasTestTag(FindContactsTags.RETRY)).assertHeightIsAtLeast(44.dp).performClick()

        assertEquals("taps", listOf("retry"), calls)
    }

    @Test
    fun aCompleteRunOffersNoTryAgain() {
        val match = FindContactsMatch(PEER, "Ada Lovelace", "+15555550100")
        compose.setContent { MsgrTheme { FindContactsScreen(FindContactsUi.Done(listOf(match), true), actions) } }

        compose.onNode(hasTestTag(FindContactsTags.RETRY)).assertDoesNotExist()
    }

    @Test
    fun aTitledMatchShowsItsTitleAndNumber() {
        val match = FindContactsMatch(PEER, "Ada Lovelace", "+15555550100")
        compose.setContent { MsgrTheme { FindContactsScreen(FindContactsUi.Done(listOf(match), true), actions) } }

        compose.onNode(hasText("Ada Lovelace")).assertExists()
        compose.onNode(hasText("+15555550100")).assertExists()
    }

    @Test
    fun aPermanentDenialOffersOpenSettingsNotAnotherRequest() {
        compose.setContent { MsgrTheme { FindContactsScreen(FindContactsUi.DeniedForGood, actions) } }

        compose.onNode(hasTestTag(FindContactsTags.ALLOW)).assertDoesNotExist()
        compose.onNode(hasTestTag(FindContactsTags.OPEN_SETTINGS)).assertHeightIsAtLeast(44.dp).performClick()

        assertEquals("taps", listOf("settings"), calls)
    }

    @Test
    fun theRouteOpensSettingsOnceAndroidWillNoLongerAsk() {
        val settings = CopyOnWriteArrayList<String>()
        val denyingRequester: ContactsPermissionRequester = { onResult -> { onResult(false) } }
        compose.setContent {
            MsgrTheme {
                FindContactsRoute(
                    onBack = {},
                    onOpenConversation = {},
                    granted = { false },
                    startDiscovery = {},
                    discovery = MutableStateFlow(DiscoveryState.Idle),
                    requestPermission = denyingRequester,
                    permanentlyDenied = { true },
                    openSettings = { settings += "open" },
                )
            }
        }
        compose.waitForIdle()

        compose.onNode(hasTestTag(FindContactsTags.OPEN_SETTINGS)).performClick()
        compose.waitForIdle()

        assertEquals("settings opened", listOf("open"), settings.toList())
    }

    @Test
    fun theRouteAsksOnceOnOpenNeverOnRecompositionAndAgainOnlyFromAllowAccess() {
        var requests = 0
        var recompose by mutableIntStateOf(0)
        val starts = CopyOnWriteArrayList<String>()
        val denyingRequester: ContactsPermissionRequester = { onResult ->
            {
                requests++
                onResult(false)
            }
        }
        compose.setContent {
            MsgrTheme {
                // Read so that bumping it recomposes the route.
                if (recompose >= 0) {
                    FindContactsRoute(
                        onBack = {},
                        onOpenConversation = {},
                        granted = { false },
                        startDiscovery = { starts += "start" },
                        discovery = MutableStateFlow(DiscoveryState.Idle),
                        requestPermission = denyingRequester,
                        permanentlyDenied = { false },
                    )
                }
            }
        }
        compose.waitForIdle()
        assertEquals("requests after opening", 1, requests)
        compose.onNode(hasText("Without access to your contacts", substring = true)).assertExists()

        repeat(3) {
            recompose++
            compose.waitForIdle()
        }
        assertEquals("requests after recompositions", 1, requests)

        compose.onNode(hasTestTag(FindContactsTags.ALLOW)).performClick()
        compose.waitForIdle()
        assertEquals("requests after Allow access", 2, requests)
        assertEquals("discovery runs without the permission", emptyList<String>(), starts.toList())
    }

    @Test
    fun withThePermissionTheRouteStartsDiscoveryAndNeverAsks() {
        var requests = 0
        val starts = openRoute(DiscoveryState.Idle) { requests++ }

        assertEquals("requests", 0, requests)
        assertEquals("discovery starts", listOf("start"), starts.toList())
    }

    @Test
    fun reEnteringTheRouteKeepsARunningOrRecentRunInsteadOfStartingAnother() {
        val running = openRoute(DiscoveryState.Running(1, 3))
        assertEquals("starts while a run is in progress", emptyList<String>(), running.toList())
        compose.onNode(hasText("Progress: 1 of 3")).assertExists()
    }

    @Test
    fun aRecentResultIsShownAgainWithoutANewRun() {
        val found = DiscoveredContact(PEER, "+15555550100")
        val starts = openRoute(DiscoveryState.Done(listOf(found), complete = true, finishedAt = NOW - 60_000L))

        assertEquals("starts with a one-minute-old result", emptyList<String>(), starts.toList())
        compose.onNode(hasTestTag(FindContactsTags.match(PEER))).assertExists()
    }

    /** MSGR-2.11-ANDROID: a match msgr.db titled by its address-book name shows that name, its number beneath. */
    @Test
    fun aMatchKnownOnlyByItsAddressBookNameShowsThatName() {
        val found = DiscoveredContact(PEER, "+15555550100")
        val done =
            DiscoveryState.Done(
                listOf(found),
                complete = true,
                finishedAt = NOW - 60_000L,
                titles = mapOf(PEER to "Ada Lovelace"),
            )

        openRoute(done)

        compose
            .onNode(hasTestTag(FindContactsTags.match(PEER)))
            .assert(hasText("Ada Lovelace"))
            .assert(hasText("+15555550100"))
    }

    /** Opens the route with the permission held over [state]; returns the recorded discovery starts. */
    private fun openRoute(
        state: DiscoveryState,
        onRequest: () -> Unit = {},
    ): List<String> {
        val starts = CopyOnWriteArrayList<String>()
        compose.setContent {
            MsgrTheme {
                FindContactsRoute(
                    onBack = {},
                    onOpenConversation = {},
                    granted = { true },
                    startDiscovery = { starts += "start" },
                    discovery = MutableStateFlow(state),
                    requestPermission = { _ -> onRequest },
                    now = { NOW },
                )
            }
        }
        compose.waitForIdle()
        return starts
    }

    private companion object {
        const val PEER = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val NOW = 1_800_000_000_000L
    }
}
