package app.msgr.core.chatlist

/**
 * Contact titles by ACI, read from this device's direct conversations (MSGR-11.150-ANDROID): the ONE row -> title
 * mapping behind every surface that names a group member — the chat list's group typing copy, the "@" picker and
 * Group info — so they cannot drift apart. Pure JVM so the rule unit-tests without a device.
 */
object ContactTitles {
    /**
     * Each direct row's peer ACI to its stored title. Group and Note to Self rows never contribute, and a direct row
     * without a peer ACI or a title is skipped (its member then reads as unknown wherever the map is consulted).
     */
    fun of(rows: List<ConversationRow>): Map<String, String> = rows
        .filter { it.kind == ConversationKind.Direct }
        .mapNotNull { row -> row.peerAci?.let { aci -> row.title?.let { aci to it } } }
        .toMap()
}
