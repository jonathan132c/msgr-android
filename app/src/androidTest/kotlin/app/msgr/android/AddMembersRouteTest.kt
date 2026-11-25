package app.msgr.android

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.contacts.DiscoveryState
import app.msgr.android.db.MsgrDb
import app.msgr.android.keys.PreKeySync
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.ui.group.AddMembersRoute
import app.msgr.android.ui.group.AddMembersTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.discovery.DefaultDiscoveryClient
import app.msgr.core.groups.AddMembersRules
import app.msgr.core.groups.GroupMember
import app.msgr.core.groups.GroupRecord
import app.msgr.core.groups.GroupRole
import app.msgr.core.groups.GroupState
import app.msgr.core.groups.GroupStateCipher
import app.msgr.core.messaging.MessageKind
import app.msgr.core.profile.ContactProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Add members through the production route (MSGR-6.4-ANDROID AC5/AC6/AC7) over a real msgr.db, the app's own
 * messaging runtime and MsgrHttp pointed at a request-RECORDING TLS MockWebServer: typing "jon" filters Recent chats
 * with no HTTP request recorded; "Add to group" sends exactly one PATCH /v1/groups/{id} at the stored revision whose
 * full roster carries Mara and Jonas as member; a 200 ends in the done state with one "members added" row in msgr.db,
 * a 403 shows "Only admins can add members now" with the selection kept and writes no row. The relay half (the group
 * key on every new device) is :core's GroupAddMembersFlowTest. Every wait is on its own signal, bounded.
 */
@RunWith(AndroidJUnit4::class)
class AddMembersRouteTest {
    private val compose = createComposeRule()

    private val routes = ConcurrentHashMap<String, MockResponse>()

    private val server = TlsRegistrationServer(routes)

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(SeededCredentialsRule())
            .around(FreshMsgrDbRule())
            .around(server)
            .around(compose)

    private val group =
        GroupRecord(
            id = GroupFixture.GROUP_ID,
            revision = REVISION,
            members = listOf(GroupMember(SERVED_ACI, GroupRole.Admin), GroupMember(PRIYA, GroupRole.Member)),
            state = GroupState("Tenants Union", ""),
            key = ByteArray(GroupStateCipher.KEY_BYTES),
        )

    private fun direct(
        aci: String,
        title: String,
        at: Long,
    ) = ConversationRow(id = "c-$aci", kind = ConversationKind.Direct, peerAci = aci, title = title, lastMessageAt = at)

    /**
     * Seeds the group and three direct chats, builds the runtime, finishes the foreground pre-key refresh and waits
     * for the runtime's start-up request (the discoverability reconcile a fresh msgr.db always sends), then opens the
     * route. Returns the requests recorded so far: anything recorded after this point is the screen's doing.
     */
    private fun open(
        discovery: StateFlow<DiscoveryState> = MutableStateFlow(DiscoveryState.Idle),
        readContacts: suspend (MessagingRuntime) -> List<ContactProfile> = { it.db.profiles.contactsAsync() },
    ): List<String> {
        routes["PUT ${DefaultDiscoveryClient.DISCOVERABILITY_PATH}"] = MockResponse().setResponseCode(204)
        val now = System.currentTimeMillis()
        seedConversations(
            direct(MARA, "Mara Okafor", now - HOUR_MS),
            direct(DAD, "Dad", now - 2 * HOUR_MS),
            direct(JONAS, "Jonas Reyes", now - 2 * HOUR_MS - HOUR_MS),
        )
        runBlocking {
            withContext(MsgrDb.dispatcher) {
                val groups = MsgrDb.get(targetContext()).groups
                groups.putGroup(group)
                groups.groupConversation(group.id, "Tenants Union", 0, now)
            }
            checkNotNull(Messaging.get(targetContext())) { "no messaging runtime" }
            // The activity's start fires the foreground pre-key refresh, which on this fresh msgr.db generates the
            // whole initial key set while holding the ONE protocol lock — the lock GroupRuntime.addMembers waits for.
            // Run that refresh to completion here (it waits for a refresh already running; the relay's 404 then
            // backs every later trigger off), so its key generation is never inside a wait below.
            PreKeySync.sync(targetContext())
        }
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            server.recorded.any { it.path.orEmpty().endsWith(DefaultDiscoveryClient.DISCOVERABILITY_PATH) }
        }
        compose.setContent {
            MsgrTheme {
                AddMembersRoute(
                    groupId = group.id,
                    onBack = {},
                    onBackToGroup = {},
                    granted = { false },
                    startDiscovery = {},
                    discovery = discovery,
                    readContacts = readContacts,
                )
            }
        }
        compose.awaitNode(hasTestTag(AddMembersTags.row(JONAS)))
        return requests()
    }

    /**
     * Every request the route made, in order — minus live delivery's own socket upgrade, which the runtime opens in
     * the background on its own schedule (it landed mid-search on the hosted emulator) and no Add-members claim is
     * about.
     */
    private fun requests(): List<String> = server.recorded.filterNot { it.path == "/v1/websocket" }.map { "${it.method} ${it.path}" }

    private fun patches(): List<RecordedRequest> = server.recorded.filter {
        it.method == "PATCH" && it.path == "/v1/groups/${group.id}"
    }

    private fun membersAddedRows(): List<List<String>> = runBlocking {
        withContext(MsgrDb.dispatcher) {
            MsgrDb.get(targetContext()).messages.messages(group.id)
                .filter { it.kind == MessageKind.MembersAdded }
                .map { AddMembersRules.namesOf(it.body) }
        }
    }

    private fun selectMaraAndJonasAndConfirm() {
        compose.onNodeWithTag(AddMembersTags.row(MARA)).performClick()
        compose.onNodeWithTag(AddMembersTags.row(JONAS)).performClick()
        compose.onNodeWithTag(AddMembersTags.ADD).performClick()
        compose.awaitNode(hasTestTag(AddMembersTags.CONFIRM))
        compose.onNodeWithTag(AddMembersTags.CONFIRM).performClick()
    }

    /** The one PATCH's body: the stored revision and the FULL roster, with both new people as member. */
    private fun assertOnePatchAddingBoth() {
        val sent = patches()
        assertEquals("PATCH /v1/groups/{id} count; recorded ${requests()}", 1, sent.size)
        val body = JSONObject(sent.single().body.clone().readUtf8())
        assertEquals("revision in $body", REVISION, body.getInt("revision"))
        val roster = body.getJSONArray("members")
        val roles = (0 until roster.length()).associate {
            roster.getJSONObject(it).getString("aci") to roster.getJSONObject(it).getString("role")
        }
        val expected = mapOf(SERVED_ACI to "admin", PRIYA to "member", MARA to "member", JONAS to "member")
        assertEquals("roster sent in $body", expected, roles)
    }

    @Test
    fun typingJonFiltersOnThisDeviceAndRecordsNoRequest() {
        val before = open()

        compose.onNodeWithTag(AddMembersTags.SEARCH).performTextInput("jon")
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            compose.onAllNodes(hasTestTag(AddMembersTags.row(MARA))).fetchSemanticsNodes().isEmpty()
        }

        compose.onNodeWithTag(AddMembersTags.row(JONAS)).assertExists()
        compose.onNodeWithTag(AddMembersTags.row(DAD)).assertDoesNotExist()
        compose.waitForIdle()
        assertEquals("requests recorded while searching", before, requests())
    }

    /**
     * MSGR-11.65-ANDROID nit 1: the contacts table is read when the route opens and again when a discovery run
     * finishes — not on each progress tick. Each tick is published and the composition settles on it before the next,
     * so a tick-keyed read would run once per tick; the Done read's own count is the barrier, then the total is exact.
     * The claim is counted from the settled open, not from zero: the full instrumented suite once recorded one more
     * read than open + Done on the loaded emulator while this class alone recorded exactly two, so each read records
     * the discovery state it ran under and a failure names where the extra one came from.
     */
    @Test
    fun theContactsAreReadOnceAtOpenAndOnceWhenADiscoveryRunFinishesNotOnEachTick() {
        val discovery = MutableStateFlow<DiscoveryState>(DiscoveryState.Idle)
        val reads = CopyOnWriteArrayList<String>()
        open(discovery) { runtime ->
            reads.add(discovery.value::class.simpleName.orEmpty())
            runtime.db.profiles.contactsAsync()
        }
        compose.waitUntil(ASYNC_TIMEOUT_MS) { reads.isNotEmpty() }
        compose.waitForIdle()
        val atOpen = reads.size

        (1..TICKS).forEach { done ->
            compose.runOnIdle { discovery.value = DiscoveryState.Running(done, TICKS) }
            compose.waitForIdle()
        }
        assertEquals("contacts reads during $TICKS ticks; reads $reads", atOpen, reads.size)
        compose.runOnIdle { discovery.value = DiscoveryState.Done(emptyList(), complete = true, finishedAt = 1L) }
        compose.waitUntil(ASYNC_TIMEOUT_MS) { reads.size >= atOpen + 1 }
        compose.waitForIdle()

        assertEquals("contacts reads after Done; reads $reads", atOpen + 1, reads.size)
        assertEquals("the Done read ran under Done; reads $reads", "Done", reads.last())
    }

    @Test
    fun confirmingSendsOnePatchWithBothAsMemberAndWritesOneYouAddedRow() {
        routes["PATCH /groups/${group.id}"] = MockResponse().setResponseCode(200).setBody("""{"revision":13}""")
        open()

        selectMaraAndJonasAndConfirm()
        compose.awaitNode(hasTestTag(AddMembersTags.DONE))

        assertOnePatchAddingBoth()
        compose.onNode(hasText("2 people added")).assertExists()
        assertEquals("members-added rows in msgr.db", listOf(listOf("Mara", "Jonas")), membersAddedRows())
    }

    @Test
    fun a403ShowsOnlyAdminsCanAddMembersNowKeepsTheSelectionAndWritesNoRow() {
        routes["PATCH /groups/${group.id}"] = MockResponse().setResponseCode(403).setBody("{}")
        open()

        selectMaraAndJonasAndConfirm()
        compose.awaitNode(hasTestTag(AddMembersTags.PROBLEM))

        assertOnePatchAddingBoth()
        compose.onNode(hasText("Only admins can add members now")).assertExists()
        compose.onNodeWithContentDescription("Remove Mara").assertExists()
        compose.onNode(hasContentDescription("Remove Jonas")).assertExists()
        compose.onNode(hasTestTag(AddMembersTags.ADD) and hasText("Add 2 people")).assertIsEnabled()
        compose.onNodeWithTag(AddMembersTags.DONE).assertDoesNotExist()
        assertEquals("members-added rows in msgr.db", emptyList<List<String>>(), membersAddedRows())
    }

    private companion object {
        const val REVISION = 12
        const val HOUR_MS = 3_600_000L
        const val TICKS = 3
        const val MARA = AddMembersFixture.MARA
        const val DAD = AddMembersFixture.DAD
        const val JONAS = AddMembersFixture.JONAS
        const val PRIYA = AddMembersFixture.PRIYA
    }
}
