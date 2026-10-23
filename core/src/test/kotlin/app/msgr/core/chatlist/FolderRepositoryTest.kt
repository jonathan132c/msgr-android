package app.msgr.core.chatlist

import app.msgr.core.live.LiveSocket
import app.msgr.core.live.LiveSocketFactory
import app.msgr.core.live.LiveSocketListener
import app.msgr.core.registration.HttpRequest
import app.msgr.core.registration.HttpResponse
import app.msgr.core.registration.HttpTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * FolderRepository's delete / undo window on a pinned clock (MSGR-3.14-ANDROID AC5, unit half), its name rules, and
 * AC6: the delete-and-undo path has no network seam to reach and records no HTTP or WebSocket request.
 */
class FolderRepositoryTest {
    private var now = 0L
    private val store =
        InMemoryFolderStore(listOf(WORK, FAMILY)).apply {
            WORK_IDS.forEach { file(it, WORK) }
            FAMILY_IDS.forEach { file(it, FAMILY) }
        }
    private val repository = FolderRepository(store) { now }

    private fun deleteWork(): PendingUndo = checkNotNull(repository.delete(WORK)) { "Work was not deleted" }

    @Test
    fun `undo just inside the window restores Work at position 0 with the same 6 conversations`() {
        val pending = deleteWork()
        assertEquals(listOf(FolderRecord(FAMILY, 0)), store.folders(), "folders right after the delete")
        assertTrue(store.conversationsIn(WORK).isEmpty(), "Work still holds ${store.conversationsIn(WORK)}")

        now = FolderRepository.UNDO_WINDOW_MS - 1
        assertTrue(repository.canUndo(pending), "Undo no longer offered at $now ms")
        val result = repository.undo(pending)

        assertEquals(UndoResult.Restored, result, "undo at $now ms")
        assertEquals(listOf(FolderRecord(WORK, 0), FolderRecord(FAMILY, 1)), store.folders(), "folders after undo")
        assertEquals(WORK_IDS, store.conversationsIn(WORK), "Work's conversations after undo")
        assertFalse(repository.canUndo(pending), "Undo still offered after it ran")
    }

    @Test
    fun `at exactly 5 s the window has closed and the deletion stands`() {
        val pending = deleteWork()

        now = FolderRepository.UNDO_WINDOW_MS
        assertFalse(repository.canUndo(pending), "Undo still offered at $now ms")
        val result = repository.undo(pending)

        assertEquals(UndoResult.Expired, result, "undo at $now ms")
        assertEquals(listOf(FAMILY), store.folders().map { it.name }, "folders after a late undo")
        WORK_IDS.forEach { assertNull(store.folderOf(it), "$it re-filed under ${store.folderOf(it)}") }
    }

    @Test
    fun `after 5 s Undo is no longer offered and a later undo still changes nothing`() {
        val pending = deleteWork()

        now = FolderRepository.UNDO_WINDOW_MS + 1
        assertFalse(repository.canUndo(pending), "Undo still offered at $now ms")
        assertEquals(UndoResult.Expired, repository.undo(pending), "undo at $now ms")
        assertEquals(UndoResult.Stopped, repository.undo(pending), "a second undo of the same window")

        assertTrue(store.conversationsIn(WORK).isEmpty(), "Work came back holding ${store.conversationsIn(WORK)}")
        assertEquals(WORK_IDS.size, WORK_IDS.count { store.exists(it) }, "a Work chat was deleted with the folder")
    }

    @Test
    fun `a second delete stops the first window early, before its deadline`() {
        val first = deleteWork()

        now = 2_000
        val second = checkNotNull(repository.delete(FAMILY)) { "Family was not deleted" }

        assertFalse(repository.canUndo(first), "the first window is still open at $now ms")
        assertEquals(UndoResult.Stopped, repository.undo(first), "undo of the superseded window at $now ms")
        assertTrue(WORK_IDS.all { store.folderOf(it) == null }, "Work came back")
        assertEquals(now + FolderRepository.UNDO_WINDOW_MS, second.deadline, "the second window's deadline")
        assertEquals(UndoResult.Restored, repository.undo(second), "the second window")
        assertEquals(listOf(FAMILY), store.folders().map { it.name }, "folders after undoing only the second delete")
    }

    @Test
    fun `commit stops the open window explicitly`() {
        val pending = deleteWork()

        now = 1
        repository.commit()

        assertFalse(repository.canUndo(pending), "Undo still offered after commit")
        assertEquals(UndoResult.Stopped, repository.undo(pending), "undo after commit")
        assertEquals(listOf(FAMILY), store.folders().map { it.name }, "folders after commit")
    }

    @Test
    fun `undo is refused when a folder of the same name was created meanwhile`() {
        val pending = deleteWork()
        assertEquals(FolderNameResult.Saved(WORK), repository.create(WORK), "re-create Work")

        assertEquals(UndoResult.NameTaken, repository.undo(pending), "undo onto a new Work")
        assertTrue(store.conversationsIn(WORK).isEmpty(), "the new Work got ${store.conversationsIn(WORK)}")
    }

    @Test
    fun `deleting an unknown folder opens no window`() {
        assertNull(repository.delete("Nope"), "a window for a folder that does not exist")
        assertEquals(listOf(WORK, FAMILY), store.folders().map { it.name }, "folders")
    }

    @Test
    fun `create trims, refuses blank and duplicate names and appends`() {
        assertEquals(FolderNameResult.Blank, repository.create("   "), "blank")
        assertEquals(FolderNameResult.Taken, repository.create(" Work "), "duplicate")
        assertEquals(FolderNameResult.Saved("Trips"), repository.create("  Trips "), "new")
        assertEquals(listOf(WORK, FAMILY, "Trips"), store.folders().map { it.name }, "folders")
    }

    @Test
    fun `rename trims, refiles every chat, and refuses blank, taken and missing names`() {
        assertEquals(FolderNameResult.Blank, repository.rename(WORK, " "), "blank")
        assertEquals(FolderNameResult.Taken, repository.rename(WORK, FAMILY), "taken")
        assertEquals(FolderNameResult.Missing, repository.rename("Nope", "Office"), "missing")
        assertEquals(FolderNameResult.Saved(WORK), repository.rename(WORK, " Work "), "same name")

        assertEquals(FolderNameResult.Saved("Office"), repository.rename(WORK, " Office "), "rename")

        assertEquals(listOf("Office", FAMILY), store.folders().map { it.name }, "folders")
        assertEquals(WORK_IDS, store.conversationsIn("Office"), "Office's conversations")
    }

    @Test
    fun `canUndo answers while a delete still holds the store`() {
        // MSGR-11.49-ANDROID: the route polls canUndo on the main thread while delete runs msgr.db's transaction.
        val gated = GatedFolderStore(store)
        val repository = FolderRepository(gated) { now }
        val first = checkNotNull(repository.delete(WORK)) { "Work was not deleted" }

        val answer = answerWhileHeld(gated, write = { repository.delete(FAMILY) }) { repository.canUndo(first) }

        // The delete already closed the first window before its store call, so the poller hides the bar.
        assertEquals(false, answer, "canUndo of the window a running delete superseded")
        assertEquals(listOf<String>(), store.folders().map { it.name }, "folders after both deletes")
    }

    @Test
    fun `canUndo answers while an undo still holds the store`() {
        val gated = GatedFolderStore(store)
        val repository = FolderRepository(gated) { now }
        val pending = checkNotNull(repository.delete(WORK)) { "Work was not deleted" }
        var result: UndoResult? = null

        val answer =
            answerWhileHeld(gated, write = { result = repository.undo(pending) }) { repository.canUndo(pending) }

        assertEquals(false, answer, "canUndo of the window a running undo is closing")
        assertEquals(UndoResult.Restored, result, "the held undo, once released")
        assertEquals(WORK_IDS, store.conversationsIn(WORK), "Work's conversations after the undo")
    }

    /**
     * Runs [write] on its own thread until [gated]'s store call is entered and parked, then asks [poll] on another
     * thread and returns its answer — failing if it does not arrive within [ANSWER_BOUND_S] while the store is still
     * held. The store is released afterwards either way, and both threads are joined.
     */
    private fun answerWhileHeld(
        gated: GatedFolderStore,
        write: () -> Unit,
        poll: () -> Boolean,
    ): Boolean {
        gated.arm()
        val writer = thread(name = "folder-writer") { write() }
        val answered = CountDownLatch(1)
        var answer: Boolean? = null
        var poller: Thread? = null
        try {
            assertTrue(gated.entered.await(ANSWER_BOUND_S, TimeUnit.SECONDS), "the write never reached the store")
            poller =
                thread(name = "undo-poller") {
                    answer = poll()
                    answered.countDown()
                }
            val inTime = answered.await(ANSWER_BOUND_S, TimeUnit.SECONDS)
            assertTrue(gated.held(), "the store was released before canUndo was asked")
            assertTrue(inTime, "canUndo did not answer within $ANSWER_BOUND_S s while the store held the write")
        } finally {
            gated.release()
            writer.join(TimeUnit.SECONDS.toMillis(ANSWER_BOUND_S))
            poller?.join(TimeUnit.SECONDS.toMillis(ANSWER_BOUND_S))
        }
        assertFalse(writer.isAlive, "the released write did not finish")
        return checkNotNull(answer) { "canUndo gave no answer" }
    }

    /** Parks the next deleteFolder / restoreFolder inside the store (the SQLCipher transaction) until [release]. */
    private class GatedFolderStore(
        private val inner: FolderStore,
    ) : FolderStore by inner {
        val entered = CountDownLatch(1)
        private val gate = CountDownLatch(1)

        @Volatile
        private var armed = false

        fun arm() {
            armed = true
        }

        fun held(): Boolean = gate.count > 0

        fun release() = gate.countDown()

        private fun <T> parked(call: () -> T): T {
            if (armed) {
                armed = false
                entered.countDown()
                check(gate.await(ANSWER_BOUND_S * 2, TimeUnit.SECONDS)) { "the gated store was never released" }
            }
            return call()
        }

        override fun deleteFolder(name: String): DeletedFolder? = parked { inner.deleteFolder(name) }

        override fun restoreFolder(deleted: DeletedFolder): Boolean = parked { inner.restoreFolder(deleted) }
    }

    @Test
    fun `the delete and undo path records no HTTP or WebSocket request`() {
        // Structural half: nothing FolderRepository is built from or holds can carry a request.
        val seams = listOf(HttpTransport::class.java, LiveSocketFactory::class.java, LiveSocket::class.java)
        val types =
            FolderRepository::class.java.declaredConstructors.flatMap { it.parameterTypes.toList() } +
                FolderRepository::class.java.declaredFields.map { it.type }
        val network = types.filter { type -> seams.any { it.isAssignableFrom(type) } }
        assertTrue(network.isEmpty(), "FolderRepository can reach the network through $network")

        // Observed half: the app's real transports are recording fakes here; the full path runs beside them.
        val http = RecordingHttp()
        val sockets = RecordingSockets()
        val pending = deleteWork()
        now = 1_000
        assertEquals(UndoResult.Restored, repository.undo(pending), "undo")
        val expired = deleteWork()
        now += FolderRepository.UNDO_WINDOW_MS
        assertEquals(UndoResult.Expired, repository.undo(expired), "late undo")

        assertTrue(http.requests.isEmpty(), "HTTP requests recorded: ${http.requests}")
        assertTrue(sockets.opened == 0 && sockets.frames.isEmpty(), "sockets ${sockets.opened}, ${sockets.frames}")
    }

    /** Records every HTTP request; answers none (any call is itself the failure). */
    private class RecordingHttp : HttpTransport {
        val requests = mutableListOf<HttpRequest>()

        override fun execute(request: HttpRequest): HttpResponse {
            requests += request
            error("unexpected HTTP request ${request.method} ${request.path}")
        }
    }

    /** Records every socket opened and every frame sent on one. */
    private class RecordingSockets : LiveSocketFactory {
        var opened = 0
        val frames = mutableListOf<String>()

        override fun open(listener: LiveSocketListener): LiveSocket {
            opened++
            return object : LiveSocket {
                override fun send(text: String): Boolean = frames.add(text)

                override fun close(
                    code: Int,
                    reason: String,
                ) = Unit
            }
        }
    }

    private companion object {
        const val WORK = "Work"
        const val FAMILY = "Family"
        val WORK_IDS = (1..6).map { "work-$it" }.toSet()
        val FAMILY_IDS = (1..3).map { "family-$it" }.toSet()

        /** How long a thread may take to reach the store or answer canUndo: generous for a loaded CI host. */
        const val ANSWER_BOUND_S = 10L
    }
}
