package app.msgr.android

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.db.ConversationDao
import app.msgr.android.db.MsgrDb
import app.msgr.android.db.SqlChatBackgroundStore
import app.msgr.core.conversation.ChatBackgroundStore
import app.msgr.core.conversation.ChatBackgroundStoreContractTest
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom
import java.util.UUID

/**
 * :core's chat-background store contract against SqlChatBackgroundStore over SQLCipher on a device (MSGR-29.1-ANDROID,
 * instrumented half): each test gets its own throwaway database opened with MsgrDb's exact recipe (pragmas + every
 * migration, so 0021's conversation_backgrounds table is what the contract writes). Each override re-annotates the
 * inherited contract method for JUnit 4, which is what devices run. Plus the two msgr.db-only rules: a background
 * survives closing and reopening the database, and deleting the conversation deletes its background.
 */
@RunWith(AndroidJUnit4::class)
class SqlChatBackgroundStoreContractTest : ChatBackgroundStoreContractTest() {
    private val random = SecureRandom()
    private val databases = mutableListOf<Pair<String, SupportSQLiteDatabase>>()
    private val keys = mutableMapOf<String, ByteArray>()

    override fun newStore(): ChatBackgroundStore = SqlChatBackgroundStore(open().second)

    /** Opens (creating on first use) the throwaway database [name] under its own random key, kept for a reopen. */
    private fun open(name: String = "backgrounds-${UUID.randomUUID()}.db"): Pair<String, SupportSQLiteDatabase> {
        val key = keys.getOrPut(name) { ByteArray(KEY_BYTES).also(random::nextBytes) }
        val db = MsgrDb.openEncrypted(targetContext(), name, key)
        databases += name to db
        return name to db
    }

    @After
    fun deleteDatabases() {
        databases.forEach { (name, db) ->
            if (db.isOpen) db.close()
            targetContext().deleteDatabase(name)
        }
    }

    @Test
    override fun aConversationStartsWithTheDefaultBackground() = super.aConversationStartsWithTheDefaultBackground()

    @Test
    override fun aSetImageReadsBackByteForByte() = super.aSetImageReadsBackByteForByte()

    @Test
    override fun aSecondSetReplacesTheFirst() = super.aSecondSetReplacesTheFirst()

    @Test
    override fun removeRestoresTheDefaultBackground() = super.removeRestoresTheDefaultBackground()

    @Test
    override fun conversationsAreKeptApart() = super.conversationsAreKeptApart()

    @Test
    override fun anEmptyOrOversizedImageIsRefusedAndNothingIsStored() = super.anEmptyOrOversizedImageIsRefusedAndNothingIsStored()

    /** AC4's store half: the bytes are read back from the encrypted file after it was closed, as after a restart. */
    @Test
    fun aBackgroundSurvivesClosingAndReopeningTheDatabase() {
        val (name, db) = open()
        SqlChatBackgroundStore(db).set(CHAT, IMAGE, T)
        db.close()

        val reopened = SqlChatBackgroundStore(open(name).second).background(CHAT)

        check(reopened.contentEquals(IMAGE)) { "after reopening: ${reopened?.size} bytes, expected ${IMAGE.size}" }
    }

    /** A biggest-allowed image reads back whole: the 1 MiB cap stays inside SQLCipher's CursorWindow. */
    @Test
    fun aMaximumSizeImageReadsBackWhole() {
        val store = newStore()
        val image = ByteArray(ChatBackgroundStore.MAX_IMAGE_BYTES).also(random::nextBytes)

        store.set(CHAT, image, T)

        val stored = store.background(CHAT)
        check(stored.contentEquals(image)) { "read back ${stored?.size} of ${image.size} bytes" }
    }

    /** Deleting a conversation from the chat list leaves no orphaned background in msgr.db. */
    @Test
    fun deletingTheConversationDeletesItsBackground() {
        val (_, db) = open()
        val store = SqlChatBackgroundStore(db)
        val conversations = ConversationDao(db)
        runBlocking { conversations.upsert(ConversationFixture.conversation(CHAT)) }
        store.set(CHAT, IMAGE, T)
        store.set(OTHER, IMAGE, T)

        runBlocking { conversations.delete(CHAT) }

        val left = store.background(CHAT)
        check(left == null) { "the deleted conversation's background survived: ${left?.size} bytes" }
        check(store.background(OTHER).contentEquals(IMAGE)) { "another conversation's background went too" }
    }

    private companion object {
        const val KEY_BYTES = 32
        const val CHAT = "mara"
        const val OTHER = "other"
        const val T = 1_767_225_600_000L
        val IMAGE = byteArrayOf(-1, -40, -1, -32, 0, 16, 74, 70, 73, 70, 0, 1, 2, 3)
    }
}
