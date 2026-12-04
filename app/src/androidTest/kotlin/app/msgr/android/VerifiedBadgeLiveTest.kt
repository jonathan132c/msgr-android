package app.msgr.android

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.SqlCipherProtocolStore
import app.msgr.android.ui.chatlist.ChatListTags
import app.msgr.android.ui.contact.ContactProfileTags
import app.msgr.android.ui.conversation.ConversationTags
import app.msgr.android.ui.safety.SafetyNumberTags
import app.msgr.core.chatlist.ConversationKind
import app.msgr.core.chatlist.ConversationRow
import app.msgr.core.content.Content
import app.msgr.core.content.ContentCodec
import app.msgr.core.messaging.ContentSender
import app.msgr.core.messaging.EnvelopeType
import app.msgr.core.messaging.IncomingEnvelope
import app.msgr.core.messaging.MessageReceiver
import app.msgr.core.messaging.MessagingPrefs
import app.msgr.core.messaging.ReceiveResult
import app.msgr.core.messaging.SendResult
import app.msgr.core.messaging.TypingState
import app.msgr.core.store.TofuInMemorySignalProtocolStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SessionBuilder
import org.signal.libsignal.protocol.SessionCipher
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.ecc.ECKeyPair
import org.signal.libsignal.protocol.kem.KEMKeyPair
import org.signal.libsignal.protocol.kem.KEMKeyType
import org.signal.libsignal.protocol.message.CiphertextMessage
import org.signal.libsignal.protocol.state.KyberPreKeyRecord
import org.signal.libsignal.protocol.state.PreKeyBundle
import org.signal.libsignal.protocol.state.PreKeyRecord
import org.signal.libsignal.protocol.state.SignedPreKeyRecord
import java.util.Base64
import java.util.UUID

/**
 * MSGR-30.2-ANDROID AC2 and AC4 through the production wiring: MainActivity over the app's real msgr.db, the chat
 * list's derived `verified` and ConversationDao's change Flow. With the chat list open in ONE activity (no relaunch),
 * Mark as verified on the Verify screen makes the avatar badge appear, turning it off removes it, and a re-keyed
 * peer's envelope processed by :core's MessageReceiver over the same msgr.db removes it too. A group whose every
 * member is verified and Note to Self never get one. Every step waits on the node or stored value it changes.
 */
@RunWith(AndroidJUnit4::class)
class VerifiedBadgeLiveTest {
    private val compose = createEmptyComposeRule()

    private val relay = TlsRegistrationServer(emptyMap())

    // ContactProfileRouteTest's order: the database is reset before the credentials are seeded, never after.
    @get:Rule
    val rules: RuleChain =
        RuleChain
            .outerRule(FreshMsgrDbRule())
            .around(SeededCredentialsRule())
            .around(relay)
            .around(FreshSettingsRule())
            .around(compose)

    private val mara = IdentityKeyPair.generate()
    private val maraAddress = SignalProtocolAddress(ConversationFixture.MARA_ACI, 1)
    private val badge: SemanticsMatcher = hasTestTag(ChatListTags.verifiedBadge("mara"))

    private fun db(): MsgrDb = MsgrDb.get(targetContext())

    private fun isVerified(): Boolean = runBlocking { db().withStore { it.isVerified(ConversationFixture.MARA_ACI) } }

    private fun awaitUnmerged(matcher: SemanticsMatcher) = compose.waitUntil(ASYNC_TIMEOUT_MS) {
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun awaitNoUnmerged(matcher: SemanticsMatcher) = compose.waitUntil(ASYNC_TIMEOUT_MS) {
        compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
    }

    /** Mara's conversation and her key on record, verified when [verified]. */
    private fun seedMara(verified: Boolean) {
        seedConversations(ConversationFixture.conversation().copy(expireTimerSeconds = 0))
        runBlocking {
            db().withStore { store ->
                store.saveIdentity(maraAddress, mara.publicKey)
                if (verified) check(store.setVerified(ConversationFixture.MARA_ACI, mara.publicKey.serialize(), true))
            }
        }
    }

    /** From the chat list through Mara's conversation and contact profile to Verify, flips the switch, comes back. */
    private fun flipVerifiedFromTheChatList(
        scenario: ActivityScenario<MainActivity>,
        expected: Boolean,
    ) {
        compose.awaitNode(chatRow("mara"))
        compose.onNode(chatRow("mara")).performClick()
        compose.awaitNode(hasTestTag(ConversationTags.OPEN_PROFILE))
        compose.onNodeWithTag(ConversationTags.OPEN_PROFILE).tapHeaderAvatar()
        compose.awaitNode(hasTestTag(ContactProfileTags.ROOT))
        compose.onNodeWithTag(ContactProfileTags.VERIFY).performScrollTo().performClick()
        compose.awaitNode(hasTestTag(SafetyNumberTags.VERIFIED_SWITCH) and isEnabled())
        compose.onNodeWithTag(SafetyNumberTags.VERIFIED_SWITCH).performScrollTo().performClick()
        compose.waitUntil(ASYNC_TIMEOUT_MS) { isVerified() == expected }
        // Verify → profile → conversation → chat list, in the same activity.
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.awaitNode(hasTestTag(ContactProfileTags.ROOT))
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.awaitNode(hasTestTag(ConversationTags.OPEN_PROFILE))
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.awaitNode(heading("Chats"))
    }

    @Test
    fun markAsVerifiedShowsTheBadgeInTheOpenChatListAndTurningItOffRemovesIt() {
        seedMara(verified = false)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.awaitNode(chatRow("mara"))
            compose.onNode(badge, useUnmergedTree = true).assertDoesNotExist()

            flipVerifiedFromTheChatList(scenario, expected = true)
            awaitUnmerged(badge)
            awaitUnmerged(hasTestTag(ChatListTags.avatar("mara")) and hasContentDescription("Verified"))

            flipVerifiedFromTheChatList(scenario, expected = false)
            awaitNoUnmerged(badge)
            assertFalse("the identity store still reads verified", isVerified())
        }
    }

    @Test
    fun aSafetyNumberChangeRemovesTheBadgeFromTheOpenChatList() {
        seedMara(verified = true)
        ActivityScenario.launch(MainActivity::class.java).use {
            awaitUnmerged(badge)

            val result = runBlocking { db().withStore { store -> maraReinstallSends(store, "new phone") } }

            assertTrue("mara's re-keyed message: $result", result is ReceiveResult.Stored)
            awaitNoUnmerged(badge)
            compose.awaitNode(chatRow("mara") and hasText("new phone", substring = true))
            assertFalse("verified survived mara's key change", isVerified())
        }
    }

    @Test
    fun aGroupOfVerifiedMembersAndNoteToSelfNeverShowTheBadge() {
        seedMara(verified = true)
        val members = listOf(ConversationFixture.MARA_ACI, GROUP_MEMBER)
        seedConversations(
            ConversationRow(id = "tenants", kind = ConversationKind.Group, title = "Tenants Union", lastMessageAt = 1L),
            ConversationRow(id = "note", kind = ConversationKind.Self, peerAci = SERVED_ACI, lastMessageAt = 2L),
        )
        runBlocking {
            db().withStore { store ->
                val member = IdentityKeyPair.generate().publicKey
                store.saveIdentity(SignalProtocolAddress(GROUP_MEMBER, 1), member)
                check(store.setVerified(GROUP_MEMBER, member.serialize(), true))
                // Even this account's own aci verified on a second device: Note to Self is never a verified chat.
                val own = IdentityKeyPair.generate().publicKey
                store.saveIdentity(SignalProtocolAddress(SERVED_ACI, 2), own)
                check(store.setVerified(SERVED_ACI, own.serialize(), true))
                check(members.all(store::isVerified)) { "a member is not verified" }
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            // The verified direct chat proves the badge can draw in this list; the others' absence is not vacuous.
            awaitUnmerged(badge)
            compose.awaitNode(chatRow("tenants"))
            compose.awaitNode(chatRow("note"))
            listOf("tenants", "note").forEach { id ->
                compose.onNode(hasTestTag(ChatListTags.verifiedBadge(id)), useUnmergedTree = true).assertDoesNotExist()
            }
            assertTrue(
                "msgr.db derived verified for a group or Note to Self",
                storedConversations().filter { it.id in setOf("tenants", "note") }.none { it.verified },
            )
        }
    }

    /** Mara reinstalls (a new identity key) and her first message reaches this device's [store] and msgr.db. */
    private fun maraReinstallSends(
        store: SqlCipherProtocolStore,
        body: String,
    ): ReceiveResult {
        val reinstalled = TofuInMemorySignalProtocolStore(IdentityKeyPair.generate(), MARA_REGISTRATION_ID)
        val self = SignalProtocolAddress(SERVED_ACI, 1)
        SessionBuilder(reinstalled, self).process(ownBundle(store))
        val now = System.currentTimeMillis()
        val ciphertext = SessionCipher(reinstalled, self).encrypt(ContentCodec.encode(Content.Text(now, body)))
        check(ciphertext.type == CiphertextMessage.PREKEY_TYPE) { "first message type ${ciphertext.type}" }
        val envelope =
            IncomingEnvelope(
                guid = UUID.randomUUID().toString(),
                type = EnvelopeType.PREKEY,
                sourceAci = ConversationFixture.MARA_ACI,
                sourceDeviceId = 1,
                timestamp = now,
                content = Base64.getEncoder().encodeToString(ciphertext.serialize()),
            )
        val receiver =
            MessageReceiver(
                store,
                store,
                db().messages,
                ContentSender { _, _, _ -> SendResult.Sent },
                TypingState { now },
                object : MessagingPrefs {},
                SERVED_ACI,
                { now },
            )
        return receiver.process(envelope)
    }

    /** A pre-key bundle of this device, its keys stored in [store] under ids no pre-key refresh hands out. */
    private fun ownBundle(store: SqlCipherProtocolStore): PreKeyBundle {
        val identity = store.identityKeyPair
        val now = System.currentTimeMillis()
        val preKey = PreKeyRecord(BUNDLE_ID, ECKeyPair.generate())
        val signed = ECKeyPair.generate()
        val signedSignature = identity.privateKey.calculateSignature(signed.publicKey.serialize())
        val kyber = KEMKeyPair.generate(KEMKeyType.KYBER_1024)
        val kyberSignature = identity.privateKey.calculateSignature(kyber.publicKey.serialize())
        store.storePreKey(BUNDLE_ID, preKey)
        store.storeSignedPreKey(BUNDLE_ID, SignedPreKeyRecord(BUNDLE_ID, now, signed, signedSignature))
        store.storeKyberPreKey(BUNDLE_ID, KyberPreKeyRecord(BUNDLE_ID, now, kyber, kyberSignature))
        return PreKeyBundle(
            store.localRegistrationId,
            1,
            BUNDLE_ID,
            preKey.keyPair.publicKey,
            BUNDLE_ID,
            signed.publicKey,
            signedSignature,
            identity.publicKey,
            BUNDLE_ID,
            kyber.publicKey,
            kyberSignature,
        )
    }

    private companion object {
        const val GROUP_MEMBER = "00000000-0000-4000-8000-0000000000e0"
        const val MARA_REGISTRATION_ID = 4_242
        const val BUNDLE_ID = 0xFF_FF00
    }
}
