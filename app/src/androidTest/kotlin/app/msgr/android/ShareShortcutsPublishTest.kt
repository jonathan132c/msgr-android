package app.msgr.android

import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.share.ShareShortcuts
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-28.2-ANDROID, the published half of AC1 and the metadata half of AC2, on the device's real ShortcutManager:
 * conversations written to msgr.db through the production ConversationDao, the production publisher
 * ([ShareShortcuts.start]) following them, and the dynamic shortcuts read back from the system.
 *
 * - recently messaged chats are published most recent first, each as a sharing shortcut in the share target's
 *   category; blocked chats, unanswered requests, Note to Self and never-messaged chats are not;
 * - a newer message in another chat re-publishes the set in the new order, and blocking a chat drops it;
 * - every published field — labels, intent, intent extras, shortcut extras — holds the stored name and routing id
 *   only: the seeded message preview and draft (unique markers) appear nowhere.
 *
 * Every wait is on the publisher's own published signal, bounded ([awaitPublishedShortcuts]), never a sleep.
 */
@RunWith(AndroidJUnit4::class)
class ShareShortcutsPublishTest {
    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(FreshShareShortcutsRule())

    private val preview = uniqueText("shortcut-preview-marker")
    private val draft = uniqueText("shortcut-draft-marker")
    private val now = System.currentTimeMillis()

    private val mara =
        ConversationRow(
            id = MARA,
            peerAci = Peer().aci,
            title = "Mara Okafor",
            previewKind = "text",
            previewText = preview,
            lastMessageAt = now - HOUR_MS,
            draft = draft,
        )
    private val family =
        ConversationRow(id = FAMILY, kind = ConversationKind.Group, title = "Family", lastMessageAt = now - 2 * HOUR_MS)
    private val jonas =
        ConversationRow(id = JONAS, peerAci = Peer().aci, title = "Jonas", lastMessageAt = now - 3 * HOUR_MS)

    @Test
    fun recentChatsArePublishedAsSharingShortcutsAndFollowNewMessages() {
        seedConversations(
            mara,
            family,
            jonas,
            ConversationRow(id = "c-blocked", title = "Blocked", lastMessageAt = now, blocked = true),
            ConversationRow(id = "c-request", title = "Stranger", lastMessageAt = now, request = true),
            ConversationRow(id = "c-self", kind = ConversationKind.Self, peerAci = SERVED_ACI, lastMessageAt = now),
            ConversationRow(id = "c-quiet", title = "Never messaged"),
        )

        ShareShortcuts.start(targetContext())

        awaitPublishedShortcuts(listOf(MARA, FAMILY, JONAS))
        assertDynamicShortcuts(listOf(MARA to "Mara Okafor", FAMILY to "Family", JONAS to "Jonas"))

        // The user messages Jonas: his chat is now the most recent, and the set is published again in that order.
        seedConversations(jonas.copy(previewText = uniqueText("newer"), lastMessageAt = now))
        awaitPublishedShortcuts(listOf(JONAS, MARA, FAMILY))
        assertDynamicShortcuts(listOf(JONAS to "Jonas", MARA to "Mara Okafor", FAMILY to "Family"))

        // A chat blocked since publishing is withdrawn on the next publish.
        seedConversations(mara.copy(blocked = true))
        awaitPublishedShortcuts(listOf(JONAS, FAMILY))
        assertDynamicShortcuts(listOf(JONAS to "Jonas", FAMILY to "Family"))
    }

    @Test
    fun publishedShortcutFieldsHoldNoMessageContent() {
        seedConversations(mara, family)

        ShareShortcuts.start(targetContext())
        awaitPublishedShortcuts(listOf(MARA, FAMILY))

        val shortcuts = ShortcutManagerCompat.getDynamicShortcuts(targetContext())
        assertEquals("published", setOf(MARA, FAMILY), shortcuts.map { it.id }.toSet())
        val leaks =
            shortcuts.flatMap { shortcut ->
                publishedStrings(shortcut)
                    .filter { (_, value) -> preview in value || draft in value }
                    .map { (field, _) -> "${shortcut.id}.$field" }
            }
        assertTrue("message content in published shortcut fields: $leaks", leaks.isEmpty())
        val maraFields = publishedStrings(shortcuts.single { it.id == MARA }).toMap()
        assertEquals("Mara's label", "Mara Okafor", maraFields["shortLabel"])
    }

    /** The system's dynamic shortcuts, by rank, are exactly [expected] (id to label), all in the share category. */
    private fun assertDynamicShortcuts(expected: List<Pair<String, String>>) {
        val shortcuts = ShortcutManagerCompat.getDynamicShortcuts(targetContext()).sortedBy { it.rank }
        assertEquals("published ids and labels", expected, shortcuts.map { it.id to it.shortLabel.toString() })
        shortcuts.forEach { shortcut ->
            assertEquals("${shortcut.id} categories", setOf(ShareShortcuts.CATEGORY), shortcut.categories)
        }
    }

    /**
     * Every text-bearing field the launcher receives for [shortcut], by name. Bundle.get is deprecated for typed
     * reads; here each value is read untyped, only to be scanned as text.
     */
    @Suppress("DEPRECATION")
    private fun publishedStrings(shortcut: ShortcutInfoCompat): List<Pair<String, String>> {
        val intent = shortcut.intent
        val intentExtras = intent.extras
        val extras = shortcut.extras
        return listOfNotNull(
            "shortLabel" to shortcut.shortLabel.toString(),
            shortcut.longLabel?.let { "longLabel" to it.toString() },
            shortcut.disabledMessage?.let { "disabledMessage" to it.toString() },
            "intent" to intent.toUri(0),
        ) +
            intentExtras?.keySet().orEmpty().map { "intent.$it" to intentExtras?.get(it).toString() } +
            extras?.keySet().orEmpty().map { "extras.$it" to extras?.get(it).toString() }
    }

    private companion object {
        const val MARA = "c-mara"
        const val FAMILY = "c-family"
        const val JONAS = "c-jonas"
    }
}
