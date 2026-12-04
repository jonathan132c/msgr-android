package app.msgr.android

import androidx.compose.runtime.Composable
import app.msgr.android.ui.group.AddMembersContent
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.groups.GroupMember
import app.msgr.core.groups.GroupOutcome
import app.msgr.core.groups.GroupRecord
import app.msgr.core.groups.GroupRole
import app.msgr.core.groups.GroupState
import app.msgr.core.groups.GroupStateCipher
import app.msgr.core.profile.ContactProfile
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The AddMembers artboard's people as test data (MSGR-6.4-ANDROID): "Tenants Union" with this device (admin) and Priya
 * Lal; direct chats with Mara Okafor (today), Dad (today, earlier), Jonas Reyes (yesterday), Priya (two days ago) and
 * Sofia Okafor (last week), plus a blocked chat and a request that must never appear; discovered contacts Amir, Bea
 * (whose USERNAME contains "jon"), Chen, Jonas, Mara and Priya, each with a number that must never be drawn. Every time
 * is relative to [NOW], the pinned clock.
 */
object AddMembersFixture {
    const val SELF = GroupFixture.SELF
    const val MARA = "0d000000-0000-4000-8000-00000000000d"
    const val DAD = "0f000000-0000-4000-8000-00000000000f"
    const val JONAS = "0e000000-0000-4000-8000-00000000000e"
    const val PRIYA = "01000000-0000-4000-8000-000000000001"
    const val SOFIA = "04000000-0000-4000-8000-000000000004"
    const val AMIR = "05000000-0000-4000-8000-000000000005"
    const val BEA = "06000000-0000-4000-8000-000000000006"
    const val CHEN = "07000000-0000-4000-8000-000000000007"
    const val BLOCKED = "02000000-0000-4000-8000-000000000002"
    const val REQUEST = "03000000-0000-4000-8000-000000000003"

    /** 2026-10-27 12:00 UTC. */
    const val NOW = 1_793_102_400_000L
    val ZONE: ZoneId = ZoneOffset.UTC
    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR

    val group: GroupRecord =
        GroupRecord(
            id = GroupFixture.GROUP_ID,
            revision = 12,
            members = listOf(GroupMember(SELF, GroupRole.Admin), GroupMember(PRIYA, GroupRole.Member)),
            state = GroupState("Tenants Union", ""),
            key = ByteArray(GroupStateCipher.KEY_BYTES),
        )

    /** [group] once Mara and Jonas are on its roster. */
    val groupWithBoth: GroupRecord =
        group.copy(members = group.members + GroupMember(MARA, GroupRole.Member) + GroupMember(JONAS, GroupRole.Member))

    // detekt LongParameterList: a test row builder; every flag is defaulted and each row names the one it varies.
    @Suppress("LongParameterList")
    private fun direct(
        aci: String,
        title: String,
        at: Long,
        blocked: Boolean = false,
        request: Boolean = false,
        verified: Boolean = false,
    ) = ConversationRow(
        id = "c-$aci",
        kind = ConversationKind.Direct,
        peerAci = aci,
        title = title,
        lastMessageAt = at,
        blocked = blocked,
        request = request,
        verified = verified,
    )

    // MSGR-30.2-ANDROID: Mara's safety number is verified, so her tile carries the badge in both tabs.
    val conversations: List<ConversationRow> =
        listOf(
            direct(JONAS, "Jonas Reyes", NOW - DAY),
            direct(MARA, "Mara Okafor", NOW - HOUR, verified = true),
            direct(SOFIA, "Sofia Okafor", NOW - 7 * DAY),
            direct(PRIYA, "Priya Lal", NOW - 2 * DAY),
            direct(DAD, "Dad", NOW - 2 * HOUR),
            direct(BLOCKED, "Blocked Bob", NOW - 1_000, blocked = true),
            direct(REQUEST, "Stranger", NOW - 1_000, request = true),
            ConversationRow(id = "self", kind = ConversationKind.Self, peerAci = SELF, title = "Note to Self"),
        )

    val contacts: List<ContactProfile> =
        listOf(
            ContactProfile(AMIR, name = "Amir Nasser", e164 = "+447700900101"),
            ContactProfile(BEA, name = "Bea Hart", username = "beajon.7", e164 = "+447700900102"),
            ContactProfile(CHEN, name = "Chen Kao", e164 = "+447700900103"),
            ContactProfile(JONAS, name = "Jonas Reyes", username = "jreyes", e164 = "+447700900104"),
            ContactProfile(MARA, name = "Mara Okafor", e164 = "+447700900105"),
            ContactProfile(PRIYA, name = "Priya Lal", e164 = "+447700900106"),
            ContactProfile(BLOCKED, name = "Blocked Bob", e164 = "+447700900107"),
        )

    /** Every number the fixture holds: none may ever appear on screen. */
    val numbers: List<String> = contacts.mapNotNull { it.e164 }

    /** Records every call into the two seams that could reach the network. */
    class Calls {
        val adds = CopyOnWriteArrayList<Pair<List<String>, Map<String, String>>>()
        val rereads = CopyOnWriteArrayList<Unit>()
        val findContacts = CopyOnWriteArrayList<Unit>()
        val backToGroup = CopyOnWriteArrayList<Unit>()
    }

    /** [AddMembersContent] over the fixture; [outcomes] answer the adds in order, [roster] is the stored group after. */
    @Composable
    fun Content(
        calls: Calls,
        contactsGranted: Boolean = true,
        outcomes: List<GroupOutcome> = listOf(GroupOutcome.Patched(13)),
        roster: (attempt: Int) -> GroupRecord = { group },
    ) {
        AddMembersContent(
            group = group,
            selfAci = SELF,
            conversations = conversations,
            contacts = contacts,
            contactsGranted = contactsGranted,
            onFindContacts = { calls.findContacts += Unit },
            add = { acis, names ->
                calls.adds += acis to names
                outcomes[minOf(calls.adds.size, outcomes.size) - 1]
            },
            rosterNow = {
                calls.rereads += Unit
                roster(calls.adds.size)
            },
            onBack = {},
            onBackToGroup = { calls.backToGroup += Unit },
            now = { NOW },
            zone = ZONE,
        )
    }
}
