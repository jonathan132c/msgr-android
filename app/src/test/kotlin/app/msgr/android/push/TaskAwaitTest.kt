package app.msgr.android.push

import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException

/** MSGR-3.7-ANDROID: the Task bridge PushSync reads the FCM token through resumes with the result or the failure. */
class TaskAwaitTest {
    @Test
    fun `a task that succeeds later resumes with its result`() {
        val source = TaskCompletionSource<String>()

        val token =
            runBlocking {
                val waiting = async { source.task.await() }
                source.setResult("token-1")
                waiting.await()
            }

        assertEquals("token-1", token, "awaited result")
    }

    @Test
    fun `a failed task rethrows its exception`() {
        val source = TaskCompletionSource<String>()
        source.setException(IOException("no network"))

        val error = assertThrows<IOException> { runBlocking { source.task.await() } }

        assertEquals("no network", error.message, "rethrown exception")
    }

    @Test
    fun `a cancelled task throws TaskCancelledException`() {
        // Tasks.forCanceled, not a CancellationTokenSource: the token path needs the main Looper, absent on the JVM.
        val cancelled = Tasks.forCanceled<String>()

        assertThrows<TaskCancelledException> { runBlocking { cancelled.await() } }
    }
}
