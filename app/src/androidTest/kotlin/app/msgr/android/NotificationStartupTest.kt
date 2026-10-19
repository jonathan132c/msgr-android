package app.msgr.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.notify.PendingOpen
import app.msgr.android.ui.nav.NotificationEffects
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Notification delivery must wait for the shell's delayed NavHost graph, including under the test clock. */
@RunWith(AndroidJUnit4::class)
class NotificationStartupTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @After
    fun clear() {
        PendingOpen.conversationId.value?.let(PendingOpen::consume)
    }

    @Test
    fun initialNotificationWaitsForTheGraphAndIsConsumedAfterNavigation() {
        verifyDelayedGraph(replacePending = false)
    }

    @Test
    fun newerNotificationReplacesTheRequestWaitingForTheGraph() {
        verifyDelayedGraph(replacePending = true)
    }

    private fun verifyDelayedGraph(replacePending: Boolean) {
        val ready = mutableStateOf(false)
        val id = "startup-notification"
        lateinit var controller: NavHostController
        PendingOpen.open(id)
        compose.setContent {
            val nav = rememberNavController()
            controller = nav
            NotificationEffects(nav)
            if (ready.value) {
                NavHost(navController = nav, startDestination = "chats") {
                    composable("chats") { }
                    composable("chats/{conversationId}") { }
                }
            }
        }
        compose.runOnIdle {
            assertEquals(id, PendingOpen.conversationId.value)
            assertNull(controller.currentDestination)
            if (replacePending) PendingOpen.open("newer-notification")
        }
        compose.runOnIdle {
            ready.value = true
        }
        compose.waitUntil {
            controller.currentDestination?.route == "chats/{conversationId}"
        }
        compose.runOnIdle {
            val expected = if (replacePending) "newer-notification" else id
            assertEquals(expected, controller.currentBackStackEntry?.arguments?.getString("conversationId"))
            assertNull(PendingOpen.conversationId.value)
        }
    }
}
