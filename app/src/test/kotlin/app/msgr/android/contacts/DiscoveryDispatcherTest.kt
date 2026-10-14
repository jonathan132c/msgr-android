package app.msgr.android.contacts

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The paced discovery run sleeps its thread between lookups, so it gets its own (MSGR-11.24-ANDROID): a daemon named
 * thread, never one of the shared Dispatchers.IO workers.
 */
class DiscoveryDispatcherTest {
    @Test
    fun `the run executes on its own daemon thread, not the shared IO pool`() {
        val dispatcher = discoveryDispatcher()

        val (name, daemon) =
            runBlocking { withContext(dispatcher) { Thread.currentThread().let { it.name to it.isDaemon } } }

        // Coroutine debug mode appends " @coroutine#N" to the thread name, so compare the thread's own part.
        assertEquals(DISCOVERY_THREAD, name.substringBefore(" @"), "thread name")
        assertTrue(daemon, "daemon: $daemon")
    }

    @Test
    fun `one thread serves every task, so a sleeping run never fans out`() {
        val dispatcher = discoveryDispatcher()

        val threads = runBlocking { List(3) { withContext(dispatcher) { Thread.currentThread() } }.toSet() }

        assertEquals(1, threads.size, "threads: ${threads.map { it.name }}")
    }
}
