package app.msgr.android.messaging

import android.content.SharedPreferences
import app.msgr.android.device.MapPreferences
import app.msgr.android.device.MsgrSettingsStore
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Collections
import java.util.concurrent.Executors

/**
 * MSGR-11.254-ANDROID: the stored HD default is read on the IO dispatcher, never on the thread that asked.
 * SeedHdDefault asks from a Main-dispatched LaunchedEffect, and the read (EncryptedSharedPreferences: Keystore key
 * decryption) is blocking work. The encrypted file cannot open on the JVM, so the store is built over an in-memory
 * SharedPreferences that records the thread of every read.
 */
class MediaConfigHdDefaultTest {
    private val readers: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private fun recordingStore(stored: Map<String, Any?> = mapOf(HD_KEY to true)): MsgrSettingsStore {
        val map = MapPreferences(stored.toMutableMap())
        val prefs =
            object : SharedPreferences by map {
                override fun contains(key: String): Boolean {
                    readers += Thread.currentThread().name
                    return map.contains(key)
                }

                override fun getBoolean(
                    key: String,
                    defValue: Boolean,
                ): Boolean {
                    readers += Thread.currentThread().name
                    return map.getBoolean(key, defValue)
                }
            }
        return MsgrSettingsStore(prefs)
    }

    @Test
    fun `the stored HD default is read on the io dispatcher, never the caller's thread`() {
        val io = Executors.newSingleThreadExecutor { Thread(it, IO_THREAD) }
        try {
            val caller = Thread.currentThread().name
            val answer =
                runBlocking {
                    MediaConfigSync.hdDefault(io = io.asCoroutineDispatcher()) { recordingStore() }
                }

            assertTrue(answer, "the stored true")
            assertTrue(readers.isNotEmpty(), "the stored value was read")
            // The coroutine debug agent appends " @coroutine#N" to a thread's name while a coroutine runs on it.
            assertTrue(
                readers.all { it.startsWith(IO_THREAD) },
                "the threads that read the settings: ${readers.toList()} (the caller was $caller)",
            )
        } finally {
            io.shutdownNow()
        }
    }

    @Test
    fun `the production default dispatcher is IO`() {
        val caller = Thread.currentThread().name

        runBlocking { MediaConfigSync.hdDefault { recordingStore() } }

        assertTrue(readers.isNotEmpty(), "the stored value was read")
        assertTrue(
            readers.all { it.startsWith("DefaultDispatcher-worker") },
            "the threads that read the settings: ${readers.toList()} (the caller was $caller)",
        )
    }

    @Test
    fun `the value contract is unchanged`() {
        val io = Executors.newSingleThreadExecutor()
        try {
            val dispatcher = io.asCoroutineDispatcher()
            val absent = runBlocking { MediaConfigSync.hdDefault(dispatcher) { recordingStore(emptyMap()) } }
            val on = runBlocking { MediaConfigSync.hdDefault(dispatcher) { recordingStore(mapOf(HD_KEY to true)) } }
            val off = runBlocking { MediaConfigSync.hdDefault(dispatcher) { recordingStore(mapOf(HD_KEY to false)) } }

            assertEquals(false, absent, "nothing stored reads off")
            assertEquals(true, on, "a stored true")
            assertEquals(false, off, "a stored false")
        } finally {
            io.shutdownNow()
        }
    }

    private companion object {
        const val IO_THREAD = "hd-default-io"
        const val HD_KEY = "media.hdDefault"
    }
}
