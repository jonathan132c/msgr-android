package app.msgr.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.MessageDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.SqlCipherProtocolStore
import app.msgr.android.ui.conversation.ComposerState
import app.msgr.android.ui.conversation.ConversationActions
import app.msgr.android.ui.conversation.ConversationScreen
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.conversation.ConversationUiState
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.conversation.ConversationFormat
import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.EnvelopeType
import app.msgr.core.messaging.IncomingEnvelope
import app.msgr.core.messaging.MessageKind
import app.msgr.core.messaging.MessageReceiver
import app.msgr.core.messaging.MessageRow
import app.msgr.core.messaging.MessagingPrefs
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.SendResult
import app.msgr.core.messaging.TypingState
import app.msgr.core.store.TofuInMemorySignalProtocolStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SessionBuilder
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.UntrustedIdentityException
import org.signal.libsignal.protocol.ecc.ECKeyPair
import org.signal.libsignal.protocol.kem.KEMKeyPair
import org.signal.libsignal.protocol.kem.KEMKeyType
import org.signal.libsignal.protocol.message.CiphertextMessage
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.PreKeyBundle
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.SignedPreKeyRecord
import java.security.SecureRandom
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID

/**
 * MSGR-2.6-ANDROID AC3, instrumented: the system message on a key change, over the REAL device stack — alice's
 * SqlCipherProtocolStore, MessageDao and :core's MessageReceiver on a throwaway SQLCipher msgr.db. Bob writes, alice
 * verifies bob, bob reinstalls with a new identity key and writes again. Alice's conversation must hold the change
 * notice above the new message, verified must be cleared, sending must be refused until the user taps "Accept new
 * safety number" on the rendered screen, and work after it.
 */
@RunWith(AndroidJUnit4::class)
class SafetyNumberChangeTest {
    @get:Rule
    val compose = createComposeRule()

    private val name = "safety-change-${UUID.randomUUID()}.db"
    private val aliceIdentity = IdentityKeyPair.generate()
    private val aliceAddress = SignalProtocolAddress(ALICE, 1)
    private val bobAddress = SignalProtocolAddress(BOB, 1)
    private var now = T0
    private lateinit var db: SupportSQLiteDatabase
    private lateinit var store: SqlCipherProtocolStore
    private lateinit var messages: MessageDao
    private lateinit var receiver: MessageReceiver

    @Before
    fun open() {
        db = MsgrDb.openEncrypted(targetContext(), name, ByteArray(32).also(SecureRandom()::nextBytes))
        SqlCipherProtocolStore.seedIdentity(db, aliceIdentity.serialize(), ALICE_REGISTRATION_ID)
        store = SqlCipherProtocolStore(db) { now }
        messages = MessageDao(db, ConversationDao(db))
        val receipts = ContentSender { _, _, _ -> SendResult.Sent }
        receiver =
            MessageReceiver(
                store,
                store,
                messages,
                receipts,
                TypingState { now },
                object : MessagingPrefs {},
                ALICE,
                { now },
            )
    }

    @After
    fun delete() {
        db.close()
        targetContext().deleteDatabase(name)
    }

    /** One of alice's pre-key bundles, its keys stored in her SQLCipher store under [id]. */
    private fun aliceBundle(id: Int): PreKeyBundle {
        val preKey = PreKeyRecord(id, ECKeyPair.generate())
        val signed = ECKeyPair.generate()
        val signedSignature = aliceIdentity.privateKey.calculateSignature(signed.publicKey.serialize())
        val kyber = KEMKeyPair.generate(KEMKeyType.KYBER_1024)
        val kyberSignature = aliceIdentity.privateKey.calculateSignature(kyber.publicKey.serialize())
        store.storePreKey(id, preKey)
        store.storeSignedPreKey(id, SignedPreKeyRecord(id, now, signed, signedSignature))
        store.storeKyberPreKey(id, KyberPreKeyRecord(id, now, kyber, kyberSignature))
        return PreKeyBundle(
            ALICE_REGISTRATION_ID,
            1,
            id,
            preKey.keyPair.publicKey,
            id,
            signed.publicKey,
            signedSignature,
            aliceIdentity.publicKey,
            id,
            kyber.publicKey,
            kyberSignature,
        )
    }

    /** A fresh install of bob ([identity]) that starts a session from alice's bundle [bundleId] and sends [body]. */
    private fun bobInstallSends(
        identity: IdentityKeyPair,
        bundleId: Int,
        body: String,
    ): ReceiveResult {
        val bob = TofuInMemorySignalProtocolStore(identity, BOB_REGISTRATION_ID + bundleId)
        SessionBuilder(bob, aliceAddress).process(aliceBundle(bundleId))
        val ciphertext = SessionCipher(bob, aliceAddress).encrypt(ContentCodec.encode(Content.Text(now, body)))
        check(ciphertext.type == CiphertextMessage.PREKEY_TYPE) { "first message type ${ciphertext.type}" }
        val envelope =
            IncomingEnvelope(
                guid = UUID.randomUUID().toString(),
                type = EnvelopeType.PREKEY,
                sourceAci = BOB,
                sourceDeviceId = 1,
                timestamp = now,
                content = Base64.getEncoder().encodeToString(ciphertext.serialize()),
            )
        return receiver.process(envelope)
    }

    /** True when alice can encrypt to bob's key on record: what every send does first. */
    private fun aliceCanEncrypt(): Boolean = try {
        SessionCipher(store, bobAddress).encrypt(ContentCodec.encode(Content.Text(now, "are you there?")))
        true
    } catch (_: UntrustedIdentityException) {
        false
    }

    @Test
    fun aVerifiedContactsNewKeyStoresTheNoticeClearsVerifiedAndBlocksSendingUntilAccepted() {
        val first = bobInstallSends(IdentityKeyPair.generate(), bundleId = 1, body = "hi")
        assertTrue("bob's first message: $first", first is ReceiveResult.Stored)
        val oldKey = checkNotNull(store.getIdentity(bobAddress)).serialize()
        assertTrue("alice could not verify bob", store.setVerified(BOB, oldKey, true))
        assertTrue("verified did not read back", store.isVerified(BOB))

        now += 60_000
        val second = bobInstallSends(IdentityKeyPair.generate(), bundleId = 2, body = "new phone")

        assertTrue("bob's re-keyed message: $second", second is ReceiveResult.Stored)
        val conversation = checkNotNull(messages.findDirectConversation(BOB)) { "no conversation with bob" }
        val rows = messages.messages(conversation.id)
        assertEquals(
            "stored rows",
            listOf(MessageKind.Text, MessageKind.SafetyNumberChange, MessageKind.Text),
            rows.map { it.kind },
        )
        assertEquals("the message after the notice", "new phone", rows.last().body)
        assertFalse("verified survived the key change", store.isVerified(BOB))
        assertTrue("the changed key is not flagged", store.isFlagged(BOB))
        assertFalse("alice could encrypt to bob's unaccepted key", aliceCanEncrypt())

        val newKey = checkNotNull(store.getIdentity(bobAddress)).serialize()
        render(rows, onAccept = { store.acceptIdentity(BOB, newKey) })
        val notice = rows[1]
        compose.onNodeWithTag(ConversationTags.safetyNumberNotice(notice.id), useUnmergedTree = true).assertExists()
        // Once as the notice row, once on the gate.
        compose.onAllNodesWithText("Your safety number with Bob has changed", useUnmergedTree = true).assertCountEquals(2)
        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).assertDoesNotExist()

        compose.onNodeWithTag(ConversationTags.ACCEPT_SAFETY_NUMBER).assertIsDisplayed().performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { !store.isFlagged(BOB) }

        compose.onNodeWithTag(ConversationTags.COMPOSER_FIELD).assertIsDisplayed()
        assertTrue("alice still cannot encrypt to bob after accepting", aliceCanEncrypt())
        assertFalse("accepting the new key verified it", store.isVerified(BOB))
    }

    @Test
    fun anUnverifiedContactsNewKeyStoresTheNoticeAndKeepsSending() {
        bobInstallSends(IdentityKeyPair.generate(), bundleId = 1, body = "hi")

        now += 60_000
        bobInstallSends(IdentityKeyPair.generate(), bundleId = 2, body = "new phone")

        val conversation = checkNotNull(messages.findDirectConversation(BOB)) { "no conversation with bob" }
        assertEquals(
            "stored rows",
            listOf(MessageKind.Text, MessageKind.SafetyNumberChange, MessageKind.Text),
            messages.messages(conversation.id).map { it.kind },
        )
        assertFalse("an unverified contact's key was left blocking sends", store.isFlagged(BOB))
        assertTrue("alice cannot encrypt to an unverified contact's new key", aliceCanEncrypt())
    }

    /** The conversation screen over [rows], gated while bob is flagged; Accept runs [onAccept] and re-reads. */
    private fun render(
        rows: List<MessageRow>,
        onAccept: () -> Unit,
    ) {
        compose.setContent {
            var changed by remember { mutableStateOf(store.isFlagged(BOB)) }
            val actions =
                object : ConversationActions {
                    override fun onBack() = Unit

                    override fun onComposerChange(text: String) = Unit

                    override fun onSend() = Unit

                    override fun onReply(message: MessageRow) = Unit

                    override fun onCancelReply() = Unit

                    override fun onRetry(message: MessageRow) = Unit

                    override fun onAcceptSafetyNumber() {
                        onAccept()
                        changed = store.isFlagged(BOB)
                    }
                }
            val state =
                ConversationUiState(
                    title = "Bob",
                    selfAci = ALICE,
                    verified = store.isVerified(BOB),
                    messages = rows,
                    safetyNumberChanged = changed,
                )
            MsgrTheme { ConversationScreen(state, ComposerState(), actions, ConversationFormat(ZoneOffset.UTC)) }
        }
    }

    private companion object {
        const val T0 = 1_772_000_000_000L
        const val ALICE = "00000000-0000-4000-8000-0000000000a1"
        const val BOB = "00000000-0000-4000-8000-0000000000b0"
        const val ALICE_REGISTRATION_ID = 1111
        const val BOB_REGISTRATION_ID = 2000
    }
}
