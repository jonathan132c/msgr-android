package app.msgr.android.contacts

import app.msgr.android.db.DiscoveredRecord
import app.msgr.core.discovery.DiscoveredContact
import app.msgr.core.discovery.PhoneNumbers

/**
 * One address-book phone row as [ContactsReader.entries] reads it (MSGR-2.11-ANDROID): the number (the provider's
 * E.164 form when it has one) and the display name of the contact it belongs to, or null when the card has none.
 * Only [number] ever goes to contact discovery; [name] stays on the device.
 */
data class PhoneEntry(
    val number: String,
    val name: String?,
) {
    /** Flags only: a number or a name never reaches a log line. */
    override fun toString(): String = "PhoneEntry(name=${name != null})"
}

/**
 * The join between a discovery run's matches and the address book's names (MSGR-2.11-ANDROID), pure so it tests on
 * the JVM. Discovery matched E.164 numbers it normalized with [PhoneNumbers]; the names are keyed the same way here,
 * with the same national normalizer, so a number written "(555) 555-0100" in the book still finds its match.
 */
object ContactNames {
    /**
     * Each E.164 number in [entries] mapped to the first non-blank name the book gives it (book order), trimmed. A
     * number with no name, or one that does not normalize, is absent.
     */
    fun byE164(
        entries: List<PhoneEntry>,
        national: (String) -> String?,
    ): Map<String, String> {
        val names = LinkedHashMap<String, String>()
        entries.forEach { entry ->
            val name = entry.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
            val e164 = PhoneNumbers.normalize(entry.number, national) ?: return@forEach
            if (e164 !in names) names[e164] = name
        }
        return names
    }

    /** [matches] as msgr.db records them: each with its OWN number's name in [names], or null — never another's. */
    fun join(
        matches: List<DiscoveredContact>,
        names: Map<String, String>,
    ): List<DiscoveredRecord> = matches.map { DiscoveredRecord(it.aci, it.e164, names[it.e164]) }
}
