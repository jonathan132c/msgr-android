package app.msgr.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.Messaging
import app.msgr.android.ui.group.GroupInfoRoute
import app.msgr.android.ui.group.GroupInfoTags
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.discovery.DefaultDiscoveryClient
import app.msgr.core.groups.GroupMember
import app.msgr.core.groups.GroupRecord
import app.msgr.core.groups.GroupRole
import app.msgr.core.groups.GroupState
import app.msgr.core.groups.GroupStateCipher
import app.msgr.core.messaging.MessageKind
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * MSGR-33.9-ANDROID AC3 (route half): the production GroupInfoRoute over a real msgr.db, the app's own messaging
 * runtime and MsgrHttp against a request-RECORDING TLS MockWebServer, this account the group's admin. Toggling the
 * switch sends exactly ONE PATCH /v1/groups/{id} at the stored revision with blockScreenshotters: true; while the relay
 * holds its answer the switch reads On, then a 403 puts it back to Off and shows "Only admins can change this" under
 * its own tag, with the stored flag still false at the same revision and no "You required…" row. A relay error that is
 * not a 403 reverts it too, but without the admins-only words.
 */
@RunWith(AndroidJUnit4::class)
class GroupScreenshotRouteTest {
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

    /** The relay's view the route's own refresh reads, with the flag off: anything else would wipe the group (404). */
    private fun groupJson(): String = JSONObject()
        .put("id", group.id)
        .put("revision", REVISION)
        .put(
            "members",
            org.json.JSONArray()
                .put(JSONObject().put("aci", SERVED_ACI).put("role", "admin"))
                .put(JSONObject().put("aci", PRIYA).put("role", "member")),
        ).put(
            "permissions",
            JSONObject().put("addMembers", "admins").put("sendMessages", "members").put("editInfo", "admins")
                .put("pinMessages", "admins"),
        ).put("stateCiphertext", "AAAA")
        .put("inviteLinkApproval", false)
        .put("blockScreenshotters", false)
        .toString()

    private fun open() {
        routes["PUT ${DefaultDiscoveryClient.DISCOVERABILITY_PATH}"] = MockResponse().setResponseCode(204)
        routes["GET /groups/${group.id}"] = MockResponse().setResponseCode(200).setBody(groupJson())
        runBlocking {
            withContext(MsgrDb.dispatcher) {
                val groups = MsgrDb.get(targetContext()).groups
                groups.putGroup(group)
                groups.groupConversation(group.id, "Tenants Union", 0, System.currentTimeMillis())
            }
            checkNotNull(Messaging.get(targetContext())) { "no messaging runtime" }
        }
        compose.setContent {
            MsgrTheme { GroupInfoRoute(groupId = group.id, onBack = {}, onLeft = {}, onOpenTimer = {}) }
        }
        compose.awaitNode(hasTestTag(GroupInfoTags.ROOT))
        compose.onNodeWithTag(GroupInfoTags.ROOT).performScrollToNode(hasTestTag(GroupInfoTags.SCREENSHOTS))
    }

    private fun patches(): List<RecordedRequest> = server.recorded.filter {
        it.method == "PATCH" && it.path == "/v1/groups/${group.id}"
    }

    private fun stored(): GroupRecord = runBlocking {
        withContext(MsgrDb.dispatcher) { checkNotNull(MsgrDb.get(targetContext()).groups.group(group.id)) }
    }

    private fun policyRows(): Int = runBlocking {
        withContext(MsgrDb.dispatcher) {
            val rows = MsgrDb.get(targetContext()).messages.messages(group.id)
            rows.count { it.kind == MessageKind.GroupScreenshotPolicy }
        }
    }

    @Test
    fun aRelay403RevertsTheSwitchAndShowsOnlyAdminsCanChangeThisSavingNothing() {
        // The answer is held for a moment, so the optimistic On is observed rather than inferred.
        routes["PATCH /groups/${group.id}"] =
            MockResponse().setResponseCode(403).setBody("{}").setBodyDelay(HELD_SECONDS, TimeUnit.SECONDS)
        open()

        compose.onNodeWithTag(GroupInfoTags.SCREENSHOTS).performClick()
        compose.onNodeWithTag(GroupInfoTags.SCREENSHOTS).assertIsOn()
        // The PATCH runs under the protocol lock, which a launch pre-key refresh may still hold: wait for the request
        // itself to reach the relay, then for its held 403. The toggleable row merges its caption, so the refused
        // caption's own tag is only in the unmerged tree.
        compose.waitUntil(ASYNC_TIMEOUT_MS) { patches().isNotEmpty() }
        compose.waitUntil(ASYNC_TIMEOUT_MS) { refusedCaptions() > 0 }

        compose.onNodeWithTag(GroupInfoTags.SCREENSHOTS).assertIsOff()
        compose.onNodeWithTag(GroupInfoTags.SCREENSHOTS_REFUSED, useUnmergedTree = true).assertIsDisplayed()
        val sent = patches()
        assertEquals("PATCH count; recorded ${server.recorded.map { it.path }}", 1, sent.size)
        val body = JSONObject(sent.single().body.clone().readUtf8())
        assertEquals("revision in $body", REVISION, body.getInt("revision"))
        assertEquals("blockScreenshotters in $body", true, body.getBoolean("blockScreenshotters"))
        val saved = stored()
        assertFalse("the refused change was saved", saved.blockScreenshotters)
        assertEquals("the refused change moved the revision", REVISION, saved.revision)
        assertEquals("GroupScreenshotPolicy rows after a refusal", 0, policyRows())
    }

    @Test
    fun aRelayErrorThatIsNotA403RevertsTheSwitchWithoutTheAdminsOnlyWords() {
        routes["PATCH /groups/${group.id}"] = MockResponse().setResponseCode(500).setBody("{}")
        open()

        compose.onNodeWithTag(GroupInfoTags.SCREENSHOTS).performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { patches().isNotEmpty() }
        compose.waitUntil(ASYNC_TIMEOUT_MS) {
            runCatching { compose.onNodeWithTag(GroupInfoTags.SCREENSHOTS).assertIsOff() }.isSuccess
        }

        assertEquals("refused captions", 0, refusedCaptions())
        assertFalse("the failed change was saved", stored().blockScreenshotters)
    }

    private fun refusedCaptions(): Int {
        val nodes = compose.onAllNodes(hasTestTag(GroupInfoTags.SCREENSHOTS_REFUSED), useUnmergedTree = true)
        return nodes.fetchSemanticsNodes().size
    }

    private companion object {
        const val REVISION = 12
        const val HELD_SECONDS = 3L
        const val PRIYA = AddMembersFixture.PRIYA
    }
}
