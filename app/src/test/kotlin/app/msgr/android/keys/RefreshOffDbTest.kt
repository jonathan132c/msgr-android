package app.msgr.android.keys

import app.msgr.core.keys.MsgrPreKeyStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

/**
 * PreKeySync's refresh must not hold msgr.db's single-writer dispatcher across the blocking HTTP calls
 * (MSGR-3.4-ANDROID review): the chat list's ConversationDao shares that dispatcher. Pure JVM: the store is a
 * recording fake and the "HTTP call" is a latch the test releases.
 */
class RefreshOffDbTest {
    private val db: ExecutorCoroutineDispatcher =
        Executors.newSingleThreadExecutor { Thread(it, DB_THREAD) }.asCoroutineDispatcher()

    @AfterEach
    fun closeDb() = db.close()

    @Test
    fun `a DB call completes while the refresh is blocked in its network call`() {
        val inNetwork = CountDownLatch(1)
        val release = CountDownLatch(1)
        runBlocking {
            val refresh =
                async(Dispatchers.IO) {
                    refreshOffDb(Mutex(), db, { withContext(db) { recordingStore() } }) { store ->
                        store.readMeta("last_refresh_at")
                        inNetwork.countDown()
                        // Stands in for the blocking OkHttp PUT /keys; bounded so a regression fails, not hangs.
                        release.await(LATCH_SECONDS, TimeUnit.SECONDS)
                    }
                }
            assertTrue(inNetwork.await(LATCH_SECONDS, TimeUnit.SECONDS), "refresh never reached its network call")
            // What ConversationDao.onDb does: hop onto the single-writer dispatcher for one query.
            val query = async(Dispatchers.IO) { withContext(db) { "chat-list-query" } }
            val dbCall = withTimeoutOrNull(DB_CALL_TIMEOUT_MS) { query.await() }
            release.countDown()
            assertEquals("chat-list-query", dbCall, "DB call while the network call was blocked: $dbCall")
            assertEquals(true, refresh.await(), "refresh result")
        }
    }

    @Test
    fun `every store call runs on the DB dispatcher and the network work does not`() {
        val storeThreads = Collections.synchronizedList(mutableListOf<String>())
        var refreshThread = ""
        runBlocking {
            refreshOffDb(Mutex(), db, { withContext(db) { recordingStore(storeThreads) } }) { store ->
                refreshThread = Thread.currentThread().name.substringBefore(" @")
                store.readMeta("a")
                store.writeMeta("a", "1")
                store.removeMeta("a")
            }
        }
        assertEquals(listOf(DB_THREAD, DB_THREAD, DB_THREAD), storeThreads.toList(), "store threads: $storeThreads")
        assertTrue(refreshThread != DB_THREAD, "network work ran on: $refreshThread")
    }

    @Test
    fun `a store exception surfaces unwrapped`() {
        val failing = proxyStore { _, _ -> throw IllegalStateException("disk full") }
        val thrown =
            assertThrows<IllegalStateException> {
                runBlocking { refreshOffDb(Mutex(), db, { failing }) { store -> store.readMeta("a") } }
            }
        assertEquals("disk full", thrown.message, "message: ${thrown.message}")
    }

    @Test
    fun `two concurrent triggers never run their refreshes at the same time`() {
        val mutex = Mutex()
        val firstIn = CountDownLatch(1)
        val secondIn = CountDownLatch(1)
        runBlocking {
            val first =
                async(Dispatchers.IO) {
                    refreshOffDb(mutex, db, { withContext(db) { recordingStore() } }) {
                        firstIn.countDown()
                        // True only if the second refresh got in while this one was still running.
                        secondIn.await(OVERLAP_WINDOW_MS, TimeUnit.MILLISECONDS)
                    }
                }
            assertTrue(firstIn.await(LATCH_SECONDS, TimeUnit.SECONDS), "first refresh never started")
            val second =
                async(Dispatchers.IO) {
                    refreshOffDb(mutex, db, { withContext(db) { recordingStore() } }) { secondIn.countDown() }
                }
            val overlapped = first.await()
            second.await()
            assertEquals(false, overlapped, "second refresh ran inside the first: $overlapped")
        }
    }

    /**
     * MSGR-23.8-ANDROID: the lock is the process-wide protocol lock, and one caller (MsgrNavHost's
     * OpenProtocolDatabase) is a composition effect. Under a compose test rule with a queued effect dispatcher, that
     * dispatcher is never driven again once the test ends; a lock released only after resuming onto it stayed held
     * for the rest of the process, and a later class's send (CameraSendEditFlowTest) waited 90 s for it. The release
     * must not depend on the caller's dispatcher ever running again.
     */
    @Test
    fun `the lock is released even when the caller's dispatcher never runs again`() {
        val mutex = Mutex()
        // A dispatcher that only queues: the test runs its first task (the caller's start) and never another.
        val queued = LinkedBlockingQueue<Runnable>()
        val stranded =
            object : CoroutineDispatcher() {
                override fun dispatch(
                    context: CoroutineContext,
                    block: Runnable,
                ) {
                    queued.add(block)
                }
            }
        CoroutineScope(stranded).launch { refreshOffDb(mutex, db, { withContext(db) { recordingStore() } }) { } }
        checkNotNull(queued.poll(LATCH_SECONDS, TimeUnit.SECONDS)) { "the caller never started" }.run()
        val next = runBlocking { withTimeoutOrNull(DB_CALL_TIMEOUT_MS) { mutex.withLock { "next" } } }
        assertEquals("next", next, "the next lock holder after a stranded caller: $next")
    }

    private fun recordingStore(
        threads: MutableList<String> = mutableListOf(),
    ): MsgrPreKeyStore = proxyStore { name, _ ->
        threads += Thread.currentThread().name.substringBefore(" @")
        if (name == "readMeta") null else Unit
    }

    private fun proxyStore(answer: (String, Array<out Any?>?) -> Any?): MsgrPreKeyStore = Proxy.newProxyInstance(
        MsgrPreKeyStore::class.java.classLoader,
        arrayOf(MsgrPreKeyStore::class.java),
    ) { _, method, args -> answer(method.name, args) } as MsgrPreKeyStore

    private companion object {
        const val DB_THREAD = "msgr-db-test"
        const val LATCH_SECONDS = 10L
        const val DB_CALL_TIMEOUT_MS = 2_000L
        const val OVERLAP_WINDOW_MS = 500L
    }
}
