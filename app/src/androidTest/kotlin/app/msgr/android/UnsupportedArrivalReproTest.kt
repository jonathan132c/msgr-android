package app.msgr.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.messaging.LiveDelivery
import app.msgr.android.messaging.Messaging
import app.msgr.core.messaging.EnvelopeType
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * MSGR-3.22-ANDROID on a device, over the real receive path and the real SQLCipher msgr.db: documents another client
 * wrote — account-state kinds and a desktop group copy from this account's OWN other device, and an iOS-shaped text from
 * a peer — are served by the TLS relay stand-in as PQXDH ciphertext and drained exactly as a wake drain does. Only KINDS
 * and COUNTS are ever read from msgr.db (never a body), once after arrival and once after msgr.db is closed and
 * reopened, so a row that was Unsupported on arrival is told apart from one that became Unsupported after a reopen.
 *
 * Pre-fix (cdc9b9a) the own device's three documents each stored one body-less `unsupported` row in Note to Self, and the
 * failure message names the counts.
 */
@RunWith(AndroidJUnit4::class)
class UnsupportedArrivalReproTest {
    private val mailbox = MailboxServer()

    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(mailbox)
            .around(FreshSettingsRule())

    private val context = targetContext()
    private val tablet = Peer.sibling()
    private val mara = Peer()

    @Before
    fun ready() {
        LiveDelivery.resetForTest()
        awaitProtocolLockFree()
        val runtime = runBlocking { withTimeoutOrNull(ASYNC_TIMEOUT_MS) { Messaging.get(context) } }
        assertNotNull("messaging runtime was not ready within $ASYNC_TIMEOUT_MS ms", runtime)
    }

    @After
    fun clear() {
        LiveDelivery.resetForTest()
    }

    private fun serve(
        from: Peer,
        json: String,
        type: String,
    ) {
        val (guid, envelope) = from.envelopeOfDocument(json, type)
        mailbox.enqueue(guid, envelope)
        val result = runBlocking { LiveDelivery.drain(context, null) }
        assertNotNull("the drain did not run (no runtime?)", result)
    }

    /** kind -> count over every stored conversation, read through the DAO: kinds and counts only, never a body. */
    private fun kindCounts(): Map<String, Int> = runBlocking {
        val db = msgrDb()
        val rows = storedConversations().flatMap { conversation ->
            withContext(MsgrDb.dispatcher) { db.messages.messages(conversation.id) }
        }
        rows.groupingBy { it.kind.sql }.eachCount()
    }

    @Test
    fun anOwnDevicesUnreadableDocumentsStoreNoRowAndAPeersIosTextStaysText() {
        val unknownGroup = "11111111-2222-4333-8444-555555555555"
        val own =
            listOf(
                """{"kind":"readSync","targetAuthorAci":"${mara.aci}","timestamp":1800000000500,"timestamps":[1],""" +
                    """"type":"read","v":1}""",
                """{"kind":"snapshotRequest","timestamp":1800000001000,"v":1}""",
                """{"content":{"body":"x","kind":"text","timestamp":1800000780000,"v":1},"groupId":"$unknownGroup",""" +
                    """"kind":"groupSentSync","timestamp":1800000780000,"v":1}""",
            )
        own.forEach { serve(tablet, it, EnvelopeType.SYNC) }
        // msgr-ios writes a text with sorted keys.
        serve(mara, """{"body":"hello","kind":"text","timestamp":1800000002000,"v":1}""", EnvelopeType.PREKEY)

        val arrived = kindCounts()
        assertEquals("kind counts after arrival (kind -> rows)", mapOf("text" to 1), arrived)

        closeMsgrDb()
        val reopened = kindCounts()
        assertEquals("kind counts after msgr.db was closed and reopened", arrived, reopened)
    }
}
