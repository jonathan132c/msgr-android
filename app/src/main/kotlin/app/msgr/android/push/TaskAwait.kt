package app.msgr.android.push

import com.google.android.gms.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Suspends until this Play-services [Task] completes (MSGR-3.7-ANDROID: FirebaseMessaging.getInstance().token):
 * its result, or its exception rethrown — a cancelled task throws [TaskCancelledException]. Hand-written rather than
 * kotlinx-coroutines-play-services, to add no dependency for one call.
 */
internal suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    // A direct executor: the continuation resumes on its own dispatcher anyway, so there is no reason to hop through
    // the main thread (Play services' default listener thread).
    addOnCompleteListener(Runnable::run) { task ->
        when {
            task.isCanceled -> continuation.resumeWithException(TaskCancelledException())
            task.isSuccessful -> continuation.resume(task.result)
            else -> continuation.resumeWithException(task.exception ?: TaskCancelledException())
        }
    }
}

/** A Play-services task that was cancelled, or failed without saying why. */
internal class TaskCancelledException : Exception("task cancelled")
