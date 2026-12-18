package app.msgr.android.ui.stories

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import app.msgr.android.R
import app.msgr.android.ui.group.AddMembersChip
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.groups.AddMembersRules
import app.msgr.core.stories.StoryList
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.util.UUID

/**
 * The "New custom list" picker's state (MSGR-23.8-ANDROID): the name, the search and the people picked from Recent
 * chats ([AddMembersRules]' offer: accepted, unblocked direct chats, never Note to Self or a request, one aci-keyed
 * selection). [onSave] stores the finished list; [onBack] returns to the composer with nothing saved. Nothing here has
 * a transport: a search stays on the device.
 */
@Composable
internal fun StoryListPickerRoute(
    conversations: List<ConversationRow>,
    selfAci: String,
    onSave: suspend (StoryList) -> Unit,
    onBack: () -> Unit,
) {
    // Not saveable: the name and the people picked stay out of the instance-state bundle.
    var name by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val zone = ZoneId.systemDefault()
    val unnamed = stringResource(R.string.add_members_unnamed)
    val candidates = AddMembersRules.recentCandidates(conversations, selfAci, { null }, unnamed)
    val rows = AddMembersRules.recentRows(candidates, emptySet(), selected, query, System.currentTimeMillis(), zone)
    val names = candidates.associate { it.aci to it.name }
    val chips =
        selected.mapNotNull { aci ->
            names[aci]?.let { AddMembersChip(aci, AddMembersRules.shortName(it), ChatListFormat.initials(it)) }
        }
    val canSave = !saving && name.isNotBlank() && chips.isNotEmpty()
    // Captured: inside the actions object these names are its own overrides.
    val back = onBack
    val persist = onSave
    StoryListPickerScreen(
        ui = StoryListPickerUi(name, query, rows, chips, canSave),
        actions =
        object : StoryListPickerActions {
            override fun onBack() = back()

            override fun onName(name: String) = setName(name)

            override fun onQuery(query: String) = setQuery(query)

            override fun onToggle(aci: String) {
                selected = AddMembersRules.toggle(selected, aci, emptySet())
            }

            override fun onSave() {
                if (!canSave) return
                saving = true
                val list = StoryList(UUID.randomUUID().toString(), name.trim(), chips.map { it.aci })
                scope.launch {
                    persist(list)
                    saving = false
                }
            }

            private fun setName(value: String) {
                name = value.take(NAME_MAX)
            }

            private fun setQuery(value: String) {
                query = value
            }
        },
    )
}

private const val NAME_MAX = 40
