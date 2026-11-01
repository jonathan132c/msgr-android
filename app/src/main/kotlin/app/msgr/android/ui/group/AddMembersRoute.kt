package app.msgr.android.ui.group

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.msgr.android.R
import app.msgr.android.contacts.ContactDiscoveryRuntime
import app.msgr.android.contacts.ContactsReader
import app.msgr.android.contacts.DiscoveryState
import app.msgr.android.messaging.Messaging
import app.msgr.android.messaging.MessagingRuntime
import app.msgr.android.ui.chatlist.rememberConversationDao
import app.msgr.android.ui.contacts.ContactsPermissionRequester
import app.msgr.android.ui.contacts.SystemContactsPermission
import app.msgr.android.ui.registration.SecureWindow
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.discovery.DiscoveryDecision
import app.msgr.core.discovery.DiscoveryPrompt
import app.msgr.core.discovery.DiscoveryTrigger
import app.msgr.core.groups.AddMembersRules
import app.msgr.core.groups.GroupFailure
import app.msgr.core.groups.GroupOutcome
import app.msgr.core.groups.GroupRecord
import app.msgr.core.profile.ContactProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.ZoneId

/**
 * Add members for group [groupId] (MSGR-6.4-ANDROID), from Group info's "Add members", under [SecureWindow] like
 * Group info: [AddMembersContent] over the stored group, this device's direct conversations (msgr.db), the contacts
 * MSGR-2.8's discovery recorded, and GroupRuntime.addMembers. READ_CONTACTS is asked for only when the user taps
 * "Find contacts" ([DiscoveryPrompt]: the user asked), and a grant starts the same process-wide discovery run Find
 * contacts starts. [onBack] returns to Group info; so does the done state's "Back to group" ([onBackToGroup]).
 */
// detekt LongParameterList: the defaults are production; tests replace the permission, the discovery run and the
// contacts read (MSGR-11.65-ANDROID: counted, to pin that it runs once per finished run).
@Suppress("LongParameterList")
@Composable
fun AddMembersRoute(
    groupId: String,
    onBack: () -> Unit,
    onBackToGroup: () -> Unit,
    granted: (Context) -> Boolean = ContactsReader::granted,
    startDiscovery: (Context) -> Unit = ContactDiscoveryRuntime::start,
    discovery: StateFlow<DiscoveryState> = ContactDiscoveryRuntime.state,
    requestPermission: ContactsPermissionRequester = SystemContactsPermission,
    readContacts: suspend (MessagingRuntime) -> List<ContactProfile> = { it.db.profiles.contactsAsync() },
) {
    SecureWindow()
    val context = LocalContext.current
    val runtime by produceState<MessagingRuntime?>(initialValue = null, context) {
        value = Messaging.guarded("add_members_runtime_failed") { Messaging.get(context.applicationContext) }
    }
    val record by remember(runtime, groupId) { runtime?.groups?.observe(groupId) ?: emptyFlow() }
        .collectAsState(initial = null)
    val dao = rememberConversationDao()
    val conversations by remember(dao) { dao?.conversations ?: emptyFlow() }.collectAsState(initial = null)
    // The last FINISHED run only (MSGR-11.65-ANDROID): Running publishes a new state per lookup, and keying the read on
    // the whole state re-read msgr.db's contacts on every tick. Done values only, so ticks never reach the key; a run
    // that finished before this screen opened arrives as the first collected value.
    val finished by remember(discovery) { discovery.filterIsInstance<DiscoveryState.Done>() }
        .collectAsState(initial = null)
    // Read at open and again when a discovery run finishes, so its matches appear under Contacts.
    val contacts by produceState(emptyList<ContactProfile>(), runtime, finished) {
        val ready = runtime ?: return@produceState
        value = Messaging.guarded("add_members_contacts_failed") { readContacts(ready) }.orEmpty()
    }
    var permission by remember { mutableStateOf(granted(context)) }
    val request =
        requestPermission { ok ->
            permission = ok
            if (ok) startDiscovery(context)
        }
    val group = record ?: return
    val ready = runtime ?: return
    AddMembersContent(
        group = group,
        selfAci = ready.selfAci,
        conversations = conversations.orEmpty(),
        contacts = contacts,
        contactsGranted = permission,
        onFindContacts = {
            when (DiscoveryPrompt.decide(DiscoveryTrigger.UserOpenedFindContacts, permission)) {
                DiscoveryDecision.Run -> startDiscovery(context)
                DiscoveryDecision.RequestPermission -> request()
                DiscoveryDecision.Skip -> Unit
            }
        },
        add = { acis, names -> ready.groups.addMembers(groupId, acis, names) },
        rosterNow = { ready.groups.observe(groupId).first() },
        onBack = onBack,
        onBackToGroup = onBackToGroup,
    )
}

/**
 * The Add members state machine over plain values (MSGR-6.4-ANDROID), so instrumented tests drive it without msgr.db:
 * one aci-keyed selection shared by both tabs, local search, the confirm sheet, and [add]'s outcome mapped to the
 * done state, "Only admins can add members now" (selection kept) or a failure with Retry (selection kept).
 *
 * The done state is re-derived, not taken from the reply alone: after any outcome the stored roster ([rosterNow]) is
 * read, and when every selected person is on it the add happened — so a key share that failed after the PATCH, or a
 * Retry of an add that already landed, still ends in the done state rather than a second PATCH. Nothing here has a
 * transport: typing a search never reaches the network.
 */
// detekt LongParameterList: the group, the people, the permission and the actions, each a distinct seam.
// LongMethod: one state machine whose events read the same remembered state.
@Suppress("LongParameterList", "LongMethod")
@Composable
fun AddMembersContent(
    group: GroupRecord,
    selfAci: String,
    conversations: List<ConversationRow>,
    contacts: List<ContactProfile>,
    contactsGranted: Boolean,
    onFindContacts: () -> Unit,
    add: suspend (acis: List<String>, names: Map<String, String>) -> GroupOutcome,
    rosterNow: suspend () -> GroupRecord?,
    onBack: () -> Unit,
    onBackToGroup: () -> Unit,
    now: () -> Long = System::currentTimeMillis,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    // Not saveable: the query and the picked people stay out of the instance-state bundle.
    var query by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf(AddMembersTab.Recent) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirming by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<AddMembersProblem?>(null) }
    var doneNames by remember { mutableStateOf<List<String>?>(null) }
    val scope = rememberCoroutineScope()
    val unnamed = stringResource(R.string.add_members_unnamed)
    // Each derived list is remembered on exactly what it is computed from (MSGR-11.65-ANDROID), so a keystroke rebuilds
    // the open tab's rows only, not the candidates, and a toggle does not re-sort them.
    val roster = remember(group) { group.members.map { it.aci }.toSet() }
    val byAci = remember(contacts) { contacts.associateBy { it.aci } }
    val recent =
        remember(conversations, selfAci, byAci, unnamed) {
            AddMembersRules.recentCandidates(conversations, selfAci, byAci::get, unnamed)
        }
    val blocked = remember(conversations) { conversations.filter { it.blocked }.mapNotNull { it.peerAci }.toSet() }
    val discovered =
        remember(contacts, blocked, selfAci, unnamed) {
            AddMembersRules.contactCandidates(contacts, blocked, selfAci, unnamed)
        }
    val names = remember(discovered, recent) { (discovered + recent).associate { it.aci to it.name } }
    // The clock is read when the rows are rebuilt, so the "Messaged today/yesterday" day buckets follow that rebuild.
    val rows =
        remember(tab, query, selected, recent, discovered, roster, zone) {
            when (tab) {
                AddMembersTab.Recent -> AddMembersRules.recentRows(recent, roster, selected, query, now(), zone)
                AddMembersTab.Contacts -> AddMembersRules.contactRows(discovered, roster, selected, query)
            }
        }
    val chips =
        remember(selected, names) {
            selected.mapNotNull { aci ->
                names[aci]?.let { AddMembersChip(aci, AddMembersRules.shortName(it), ChatListFormat.initials(it)) }
            }
        }
    val submit: () -> Unit = {
        val acis = chips.map { it.aci }
        val short = chips.associate { it.aci to it.shortName }
        if (acis.isNotEmpty() && !busy) {
            busy = true
            problem = null
            // Main.immediate: the state below is the composition's, and "Back to group" navigates.
            scope.launch(Dispatchers.Main.immediate) {
                val outcome = Messaging.guarded("add_members_failed") { add(acis, short) }
                val stored = Messaging.guarded("add_members_reread_failed") { rosterNow() }
                val active = stored?.activeMembers?.map { it.aci }?.toSet().orEmpty()
                busy = false
                confirming = false
                when {
                    outcome is GroupOutcome.Patched || active.containsAll(acis) -> {
                        doneNames = acis.mapNotNull { short[it] }
                        selected = emptySet()
                    }
                    outcome == GroupFailure.NotAllowed -> problem = AddMembersProblem.NotAllowed
                    else -> problem = AddMembersProblem.Failed
                }
            }
        }
    }
    // While the add runs Back is consumed and does nothing (MSGR-11.65-ANDROID): the sheet closes when the add ends.
    BackHandler(enabled = confirming) { if (!busy) confirming = false }
    // Captured: inside the actions object these names are its own overrides.
    val back = onBack
    val findContacts = onFindContacts
    val backToGroup = onBackToGroup
    AddMembersScreen(
        ui =
        AddMembersUi(
            groupName = group.title,
            memberCount = group.activeMembers.size,
            query = query,
            tab = tab,
            rows = rows,
            chips = chips,
            contactsGranted = contactsGranted,
            confirming = confirming,
            busy = busy,
            problem = problem,
            doneNames = doneNames,
        ),
        actions =
        object : AddMembersActions {
            override fun onBack() = back()

            override fun onQuery(query: String) {
                setQuery(query)
            }

            override fun onTab(tab: AddMembersTab) {
                setTab(tab)
            }

            override fun onToggle(aci: String) {
                selected = AddMembersRules.toggle(selected, aci, roster)
                problem = null
            }

            override fun onAdd() {
                if (chips.isNotEmpty()) confirming = true
            }

            override fun onConfirm() = submit()

            override fun onCancel() {
                if (!busy) confirming = false
            }

            override fun onRetry() = submit()

            override fun onFindContacts() = findContacts()

            override fun onBackToGroup() = backToGroup()

            override fun onAddMore() {
                doneNames = null
                selected = emptySet()
                query = ""
                problem = null
            }

            private fun setQuery(value: String) {
                query = value
            }

            private fun setTab(value: AddMembersTab) {
                tab = value
            }
        },
    )
}
