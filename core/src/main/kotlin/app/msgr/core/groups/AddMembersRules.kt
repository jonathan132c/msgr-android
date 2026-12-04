package app.msgr.core.groups

import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.profile.ContactProfile
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * One person the Add members picker can offer (MSGR-6.4-ANDROID), from a direct conversation ([lastMessageAt] set) or
 * from the local contact-discovery store. [name] is never a phone number ([AddMembersRules.displayName]); [username]
 * is matched by search but never shown. [verified] is the direct conversation's derived safety-number flag
 * (MSGR-30.2-ANDROID: the picker shows the verified badge on the tile).
 */
data class AddCandidate(
    val aci: String,
    val name: String,
    val username: String? = null,
    val lastMessageAt: Long? = null,
    val verified: Boolean = false,
) {
    /** The aci only: a name or username never reaches a log line. */
    override fun toString(): String = "AddCandidate(aci=$aci)"
}

/** A row's second line: how recently this device messaged them, "In your contacts", or "Already in this group". */
enum class AddMembersLine {
    MessagedToday,
    MessagedYesterday,
    MessagedThisWeek,
    MessagedLastWeek,
    MessagedEarlier,
    InYourContacts,
    AlreadyInGroup,
}

/**
 * One checkbox row of the picker. The row identity is the [aci]: the same person in both tabs is the same row, so
 * [checked] follows one selection set. A member already in the group is [checked] and not [enabled]. [verified] draws
 * the verified badge on the tile (MSGR-30.2-ANDROID).
 */
data class AddMembersRow(
    val aci: String,
    val name: String,
    val initials: String,
    val line: AddMembersLine,
    val checked: Boolean,
    val enabled: Boolean,
    val verified: Boolean = false,
) {
    override fun toString(): String = "AddMembersRow(aci=$aci, checked=$checked, enabled=$enabled)"
}

/**
 * The Add members screen's rules (MSGR-6.4-ANDROID, the AddMembers artboard), pure so every one is JVM-tested and the
 * Compose screen only renders them: who may appear (no blocked contact, no Note to Self, no message request), the two
 * tabs' order (Recent chats newest first by last_message_at, Contacts by name), one aci-keyed selection shared by both
 * tabs, local search over the display name AND the username, and the names "You added …" shows. No transport
 * parameter exists here, so a search can never reach the network.
 */
// detekt TooManyFunctions: one pure rule per artboard behavior, kept together so the picker has a single rule source.
@Suppress("TooManyFunctions")
object AddMembersRules {
    /**
     * The direct conversations Recent chats offers: accepted (not a request), not blocked, with a peer other than
     * [selfAci] — so Note to Self, groups and blocked people never appear. [contactOf] is what msgr.db knows about a
     * peer (its name and username); [unnamed] names someone known only by a number.
     */
    fun recentCandidates(
        conversations: List<ConversationRow>,
        selfAci: String,
        contactOf: (aci: String) -> ContactProfile?,
        unnamed: String,
    ): List<AddCandidate> = conversations
        .filter { it.kind == ConversationKind.Direct && !it.request && !it.blocked }
        .mapNotNull { row ->
            val aci = row.peerAci?.takeIf { it != selfAci } ?: return@mapNotNull null
            val contact = contactOf(aci)
            val title = ChatListFormat.displayTitle(row)
            val name = displayName(aci, contact, title) ?: unnamed
            AddCandidate(aci, name, contact?.username, row.lastMessageAt, verified = row.verified)
        }

    /**
     * The people MSGR-2.8's discovery matched in this address book ([ContactProfile.e164] recorded), less [blocked]
     * and [selfAci]. The number itself never leaves this function. [verified] holds the peers whose direct
     * conversation reads verified (MSGR-30.2-ANDROID): a safety number is only marked from a conversation, so a
     * contact with no direct conversation is never verified.
     */
    fun contactCandidates(
        contacts: List<ContactProfile>,
        blocked: Set<String>,
        selfAci: String,
        unnamed: String,
        verified: Set<String> = emptySet(),
    ): List<AddCandidate> = contacts
        .filter { it.e164 != null && it.aci != selfAci && it.aci !in blocked }
        .map {
            AddCandidate(it.aci, displayName(it.aci, it, null) ?: unnamed, it.username, verified = it.aci in verified)
        }

    /** The peers of [conversations] whose direct conversation reads verified: the Contacts tab's badge source. */
    fun verifiedPeers(conversations: List<ConversationRow>): Set<String> = conversations
        .filter { it.kind == ConversationKind.Direct && it.verified }
        .mapNotNull { it.peerAci }
        .toSet()

    /**
     * A person's display name, never a phone number: the profile name, then [title] (the conversation's, which the
     * chat list shows) unless it is the number or the aci, then the username; null when only a number is known.
     */
    fun displayName(
        aci: String,
        contact: ContactProfile?,
        title: String?,
    ): String? {
        val name = contact?.name?.trim()?.takeIf { it.isNotEmpty() }
        val username = contact?.username?.trim()?.takeIf { it.isNotEmpty() }
        val fallback =
            title?.trim()?.takeIf { it.isNotEmpty() && it != aci && it != contact?.e164 && !looksLikeNumber(it) }
        return name ?: fallback ?: username
    }

    /** True for text that reads as a phone number ("+44 7700 900123"), which the picker never shows. */
    fun looksLikeNumber(text: String): Boolean = PHONE.matches(text.trim())

    /**
     * Recent chats: [candidates] newest first by last message (none last), one row per aci, filtered by [query]. A
     * member of [roster] is checked and disabled, "Already in this group".
     */
    // detekt LongParameterList: the candidates, the roster, the selection, the query and the injected clock.
    @Suppress("LongParameterList")
    fun recentRows(
        candidates: List<AddCandidate>,
        roster: Set<String>,
        selected: Set<String>,
        query: String,
        now: Long,
        zone: ZoneId,
    ): List<AddMembersRow> = candidates
        .sortedByDescending { it.lastMessageAt ?: Long.MIN_VALUE }
        .distinctBy { it.aci }
        .filter { matches(it, query) }
        .map { row(it, roster, selected, recency(it.lastMessageAt, now, zone)) }

    /** Contacts: [candidates] by name, one row per aci, filtered by [query]; "In your contacts" unless a member. */
    fun contactRows(
        candidates: List<AddCandidate>,
        roster: Set<String>,
        selected: Set<String>,
        query: String,
    ): List<AddMembersRow> = candidates
        .distinctBy { it.aci }
        .sortedBy { it.name.lowercase() }
        .filter { matches(it, query) }
        .map { row(it, roster, selected, AddMembersLine.InYourContacts) }

    /** Whether [candidate]'s display name or username contains [query], ignoring case; a blank query keeps everyone. */
    fun matches(
        candidate: AddCandidate,
        query: String,
    ): Boolean {
        val needle = query.trim()
        if (needle.isEmpty()) return true
        return candidate.name.contains(needle, ignoreCase = true) ||
            candidate.username?.contains(needle, ignoreCase = true) == true
    }

    /**
     * The selection after a tap on [aci]: added at the end, or removed. A member of [roster] cannot be toggled — the
     * selection comes back unchanged.
     */
    fun toggle(
        selected: Set<String>,
        aci: String,
        roster: Set<String>,
    ): Set<String> = when (aci) {
        in roster -> selected
        in selected -> LinkedHashSet(selected - aci)
        else -> LinkedHashSet(selected + aci)
    }

    /**
     * "Messaged today / yesterday / this week / last week / earlier" for a last message at [at], by calendar day in
     * [zone] as of [now] (an injected clock, so the day boundaries are pinned in tests).
     */
    fun recency(
        at: Long?,
        now: Long,
        zone: ZoneId,
    ): AddMembersLine {
        if (at == null) return AddMembersLine.MessagedEarlier
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(day, today)
        return when {
            days <= 0 -> AddMembersLine.MessagedToday
            days == 1L -> AddMembersLine.MessagedYesterday
            days < WEEK -> AddMembersLine.MessagedThisWeek
            days < 2 * WEEK -> AddMembersLine.MessagedLastWeek
            else -> AddMembersLine.MessagedEarlier
        }
    }

    /** A chip's and the confirm sheet's short name: the first word of the display name ("Mara Okafor" → "Mara"). */
    fun shortName(name: String): String = ConversationFormat.firstName(name).ifEmpty { name }

    /**
     * The artboard's name list: "Mara", "Mara and Jonas", "Mara, Dad and Jonas" — [and] is the conjunction (an :app
     * string resource; "and" here).
     */
    fun joinNames(
        names: List<String>,
        and: String = "and",
    ): String = when (names.size) {
        0 -> ""
        1 -> names.single()
        else -> names.dropLast(1).joinToString(", ") + " $and " + names.last()
    }

    /** The members-added row's body: the added people's short names, in order, as a JSON array. */
    fun namesBody(names: List<String>): String = Json.encodeToString(NAMES, names)

    /** The names a members-added row's [body] holds; empty for a missing or unreadable body. */
    fun namesOf(body: String?): List<String> {
        val text = body ?: return emptyList()
        return runCatching { Json.decodeFromString(NAMES, text) }.getOrNull().orEmpty()
    }

    private fun row(
        candidate: AddCandidate,
        roster: Set<String>,
        selected: Set<String>,
        line: AddMembersLine,
    ): AddMembersRow {
        val member = candidate.aci in roster
        return AddMembersRow(
            aci = candidate.aci,
            name = candidate.name,
            initials = ChatListFormat.initials(candidate.name),
            line = if (member) AddMembersLine.AlreadyInGroup else line,
            checked = member || candidate.aci in selected,
            enabled = !member,
            verified = candidate.verified,
        )
    }

    private const val WEEK = 7L
    private val PHONE = Regex("""\+?[0-9][0-9 ().\-]{4,}""")
    private val NAMES = ListSerializer(String.serializer())
}
