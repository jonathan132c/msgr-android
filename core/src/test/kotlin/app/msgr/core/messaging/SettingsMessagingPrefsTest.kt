package app.msgr.core.messaging

import app.msgr.core.settings.Settings
import app.msgr.core.settings.SettingsStorage
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** The messaging rules read the Privacy screen's read_receipts and typing_indicators from the settings table. */
class SettingsMessagingPrefsTest {
    private class MapStorage(
        initial: Map<String, String?> = emptyMap(),
    ) : SettingsStorage {
        val rows = MutableStateFlow(initial)
        override val values: Flow<Map<String, String?>> = rows

        override suspend fun put(
            key: String,
            value: String,
        ) = rows.update { it + (key to value) }
    }

    /** A table whose database can be closed under the follower: every read after [close] fails, like SQLCipher's. */
    private class ClosableStorage(
        initial: Map<String, String?>,
    ) : SettingsStorage {
        private val rows = MutableStateFlow(initial)
        var closed = false
        val failure = IllegalStateException("attempt to re-open an already-closed object")
        override val values: Flow<Map<String, String?>> = rows.map { if (closed) throw failure else it }

        override suspend fun put(
            key: String,
            value: String,
        ) = rows.update { it + (key to value) }
    }

    /** Unconfined: the follower applies each emission inside the put that caused it, so no wait is needed. */
    @Suppress("InjectDispatcher") // deliberate: Unconfined makes the follower synchronous with each put
    private fun <T> following(block: suspend (CoroutineScope) -> T): T {
        val scope = CoroutineScope(Dispatchers.Unconfined + Job())
        return try {
            runBlocking { block(scope) }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `an empty table sends read receipts and typing indicators`() = following { scope ->
        val prefs = SettingsMessagingPrefs.follow(Settings(MapStorage()), scope)

        assertEquals(true, prefs.readReceipts(), "read receipts default")
        assertEquals(true, prefs.typingIndicators(), "typing indicators default")
    }

    @Test
    fun `stored off values are read from the first call`() = following { scope ->
        val storage = MapStorage(mapOf("read_receipts" to "false", "typing_indicators" to "false"))

        val prefs = SettingsMessagingPrefs.follow(Settings(storage), scope)

        assertEquals(false, prefs.readReceipts(), "stored read receipts")
        assertEquals(false, prefs.typingIndicators(), "stored typing indicators")
    }

    @Test
    fun `turning a toggle off applies to the next read`() = following { scope ->
        val settings = Settings(MapStorage())
        val prefs = SettingsMessagingPrefs.follow(settings, scope)

        settings.setReadReceipts(false)
        settings.setTypingIndicators(false)

        assertEquals(false, prefs.readReceipts(), "read receipts after off")
        assertEquals(false, prefs.typingIndicators(), "typing indicators after off")
    }

    @Suppress("InjectDispatcher") // deliberate: Unconfined makes the follower synchronous with each put
    @Test
    fun `a re-read that fails after the database closed goes to the scope's handler and keeps the last values`() {
        val reported = mutableListOf<Throwable>()
        val scope = CoroutineScope(Dispatchers.Unconfined + Job() + CoroutineExceptionHandler { _, e -> reported += e })
        try {
            val storage = ClosableStorage(mapOf("read_receipts" to "false"))
            val settings = Settings(storage)
            val prefs = runBlocking { SettingsMessagingPrefs.follow(settings, scope) }

            storage.closed = true
            runBlocking { storage.put("typing_indicators", "false") }

            assertEquals(
                listOf(storage.failure.message),
                reported.map { it.message },
                "the failed re-read reached the handler",
            )
            assertEquals(false, prefs.readReceipts(), "read receipts kept")
            assertEquals(true, prefs.typingIndicators(), "typing indicators kept")
        } finally {
            scope.cancel()
        }
    }

    @Suppress("InjectDispatcher") // deliberate: Unconfined makes the follower synchronous with each put
    @Test
    fun `a first read that fails is thrown to the caller`() {
        val scope = CoroutineScope(Dispatchers.Unconfined + Job() + CoroutineExceptionHandler { _, _ -> })
        try {
            val storage = ClosableStorage(emptyMap()).apply { closed = true }

            val thrown =
                assertThrows<IllegalStateException> {
                    runBlocking { SettingsMessagingPrefs.follow(Settings(storage), scope) }
                }

            assertEquals(storage.failure.message, thrown.message, "the first read's failure")
        } finally {
            scope.cancel()
        }
    }
}
