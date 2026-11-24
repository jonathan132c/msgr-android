package app.msgr.android.ui.group

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.core.groups.AddMembersRow

/** The two places the picker offers people from (the artboard's tab row). */
enum class AddMembersTab {
    Recent,
    Contacts,
}

/** A selected person's chip above the tabs: "Remove <short name>". */
data class AddMembersChip(
    val aci: String,
    val shortName: String,
    val initials: String,
) {
    override fun toString(): String = "AddMembersChip(aci=$aci)"
}

/** Why the last confirm did not add anyone; the selection is kept either way. */
enum class AddMembersProblem {
    /** The relay answered 403 (or this device's view refused): "Only admins can add members now". */
    NotAllowed,

    /** No response, or any other failure: a message and Retry. */
    Failed,
}

/**
 * What the Add members screen shows (MSGR-6.4-ANDROID): the group's name and size, the query, the open [tab] and its
 * [rows] (from :core's AddMembersRules), the chips, whether READ_CONTACTS is held ([contactsGranted]: without it the
 * Contacts tab is "Find contacts"), the confirm sheet, a [problem], and the done state ([doneNames], null until added).
 * [selectedNames] are the selected people's short names in selection order, as the sheet and the done state name them.
 */
data class AddMembersUi(
    val groupName: String,
    val memberCount: Int,
    val query: String,
    val tab: AddMembersTab,
    val rows: List<AddMembersRow>,
    val chips: List<AddMembersChip>,
    val contactsGranted: Boolean,
    val confirming: Boolean = false,
    val busy: Boolean = false,
    val problem: AddMembersProblem? = null,
    val doneNames: List<String>? = null,
) {
    /** How many people the bottom button would add. */
    val selectedCount: Int get() = chips.size

    /** The selected people's short names, in selection order. */
    val selectedNames: List<String> get() = chips.map { it.shortName }

    /** Counts only: names and acis stay out of logs. */
    override fun toString(): String = "AddMembersUi(tab=$tab, rows=${rows.size}, selected=${chips.size})"
}

/** The Add members screen's events; [AddMembersRoute] turns them into state, GroupRuntime calls and navigation. */
// detekt TooManyFunctions: one event per control on the AddMembers artboard; the route implements them as one object.
@Suppress("TooManyFunctions")
interface AddMembersActions {
    /** "Back to group info". */
    fun onBack()

    /** The search field changed: filters both lists on this device. */
    fun onQuery(query: String)

    /** "Recent chats" / "Contacts". */
    fun onTab(tab: AddMembersTab)

    /** A row or a chip was tapped: [aci] is selected or unselected (members never change). */
    fun onToggle(aci: String)

    /** The bottom "Add N people": opens the confirm sheet. */
    fun onAdd()

    /** "Add to group" in the sheet. */
    fun onConfirm()

    /** "Cancel" in the sheet, or a tap on its scrim. */
    fun onCancel()

    /** "Retry" after a failed add: the same selection again. */
    fun onRetry()

    /** "Find contacts": MSGR-2.8-ANDROID's in-context READ_CONTACTS request, then discovery. */
    fun onFindContacts()

    /** The done state's "Back to group". */
    fun onBackToGroup()

    /** The done state's "Add more people": a fresh, empty selection. */
    fun onAddMore()
}

/**
 * Add members (MSGR-6.4-ANDROID), exactly as the AddMembers artboard draws it: back "Back to group info", "Add members"
 * over "<group> · <N> members", the "Search name or username" field, the removable chips of the selection, the
 * "Recent chats" / "Contacts" tabs, 64dp checkbox rows (a member: checked, dimmed, "Already in this group"), the
 * history note and the 52dp button ("Select people to add" disabled, "Add 1 person", "Add N people"); then the
 * confirm sheet and the done state above it. Stateless: [ui] comes from the route, every decision goes to [actions].
 * No phone number is ever drawn.
 */
@Composable
fun AddMembersScreen(
    ui: AddMembersUi,
    actions: AddMembersActions,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize().background(MsgrColors.background).testTag(AddMembersTags.ROOT)) {
        // Under the confirm sheet's dim the picker is hidden from accessibility (MSGR-11.65-ANDROID), so a screen
        // reader reaches only the sheet, as a touch does (the MSGR-11.53 ChatListMenuLayer precedent).
        Column(
            modifier =
            Modifier
                .fillMaxSize()
                .then(if (ui.confirming) Modifier.semantics { hideFromAccessibility() } else Modifier),
        ) {
            AddMembersHeader(ui.groupName, ui.memberCount, actions::onBack)
            AddMembersSearch(ui.query, actions::onQuery)
            if (ui.chips.isNotEmpty()) SelectedChips(ui.chips, actions::onToggle)
            AddMembersTabs(ui.tab, actions::onTab)
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                if (ui.tab == AddMembersTab.Contacts && !ui.contactsGranted) {
                    FindContacts(actions::onFindContacts)
                } else {
                    PeopleList(ui, actions)
                }
            }
            AddMembersBottomBar(ui, actions)
        }
        if (ui.confirming) ConfirmSheet(ui, actions)
        ui.doneNames?.let { DoneState(it, actions) }
    }
}

/**
 * The people list's scroll state for the open tab (MSGR-17.5-ANDROID): a fresh [LazyListState] per tab, so each tab
 * scrolls from its own top. A LazyColumn keeps its place by the KEY of its first visible item, so ONE state shared by
 * both tabs opened Contacts scrolled to Mara (first under Recent chats, fifth under Contacts) and, on CI's 320x640dp
 * screen, hid Amir, Bea and Chen above the viewport (nightly run 41019905554).
 */
@Composable
internal fun rememberAddMembersListState(tab: AddMembersTab): LazyListState = remember(tab) { LazyListState() }

/**
 * Where [PeopleList] gets its scroll state. The app never provides it, so the default is always
 * [rememberAddMembersListState]; GroupAddMembersTabScrollTest provides the pre-MSGR-17.5 shared state to show that its
 * regression assertion is red against it and green against this rule, in the same gate run.
 */
internal val LocalAddMembersListState =
    staticCompositionLocalOf<@Composable (AddMembersTab) -> LazyListState> {
        { tab -> rememberAddMembersListState(tab) }
    }

/** The open tab's rows, the empty state, and (Contacts) the footnote, scrolling together. */
@Composable
private fun PeopleList(
    ui: AddMembersUi,
    actions: AddMembersActions,
) {
    val listState = LocalAddMembersListState.current(ui.tab)
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag(AddMembersTags.LIST)) {
        items(ui.rows, key = { it.aci }) { row -> PersonRow(row, actions::onToggle) }
        // An empty Contacts tab without a query says nothing more than its footnote.
        if (ui.rows.isEmpty() && (ui.query.isNotBlank() || ui.tab == AddMembersTab.Recent)) {
            item(key = "empty") {
                val text =
                    if (ui.query.isBlank()) {
                        stringResource(R.string.add_members_no_recent)
                    } else {
                        stringResource(R.string.add_members_no_match, ui.query.trim())
                    }
                Text(
                    text = text,
                    style = MsgrTypography.body,
                    color = MsgrColors.muted,
                    textAlign = TextAlign.Center,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(MsgrDimens.addMembersEmptyMargin)
                        .testTag(AddMembersTags.EMPTY),
                )
            }
        }
        if (ui.tab == AddMembersTab.Contacts) {
            item(key = "note") {
                Text(
                    text = stringResource(R.string.add_members_contacts_note),
                    style = MsgrTypography.caption,
                    color = MsgrColors.muted,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            start = MsgrDimens.screenHorizontalPadding,
                            end = MsgrDimens.screenHorizontalPadding,
                            top = MsgrDimens.addMembersNoteTop,
                            bottom = MsgrDimens.addMembersNoteBottom,
                        ).testTag(AddMembersTags.CONTACTS_NOTE),
                )
            }
        }
    }
}
