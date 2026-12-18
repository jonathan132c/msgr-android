package app.msgr.android.keys

import app.msgr.core.keys.MsgrPreKeyStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

/**
 * Runs a blocking pre-key [refresh] on Dispatchers.IO, NOT on msgr.db's single-writer [dbDispatcher]: the refresh
 * makes up to three blocking HTTP calls, and holding [dbDispatcher] across them would stall the chat list
 * (ConversationDao shares it). The store is opened on [dbDispatcher] ([openStore] — MsgrDb.withStore, which also
 * adopts the identity) and every call the refresh makes on it hops back there ([dbHoppingStore]), so each store
 * access stays single-writer. [mutex] keeps two triggers from refreshing at once, so the second one finds
 * last_refresh_at fresh and never uploads the same pool twice.
 *
 * MSGR-23.8-ANDROID: [mutex] is the process-wide protocol lock, taken and released wholly on IO, never across a
 * resume onto the caller's dispatcher (MsgrNavHost calls this from a composition effect): a caller whose dispatcher
 * never runs again must not keep every later send waiting on the lock.
 */
// detekt InjectDispatcher: the network leg must run on IO, the store leg on the injected [dbDispatcher].
@Suppress("InjectDispatcher")
internal suspend fun <T> refreshOffDb(
    mutex: Mutex,
    dbDispatcher: CoroutineDispatcher,
    openStore: suspend () -> MsgrPreKeyStore,
    refresh: (MsgrPreKeyStore) -> T,
): T = withContext(Dispatchers.IO) {
    mutex.withLock {
        val store = withContext(dbDispatcher) { openStore() }
        refresh(dbHoppingStore(store, dbDispatcher))
    }
}

/**
 * [real] with every call run on [dbDispatcher]. Kotlin delegation provides concrete JNI-visible methods;
 * passing a java.lang.reflect.Proxy directly to libsignal aborts under Android CheckJNI on primitive returns.
 * The inner proxy still dispatches every store method, including newly added interface methods.
 * Blocking; call it only from a thread that is NOT [dbDispatcher]'s, or it deadlocks. A store exception
 * propagates unwrapped, exactly as a direct call would throw it.
 */
internal fun dbHoppingStore(
    real: MsgrPreKeyStore,
    dbDispatcher: CoroutineDispatcher,
): MsgrPreKeyStore = object : MsgrPreKeyStore by dbHopping(MsgrPreKeyStore::class.java, real, dbDispatcher) {}

/**
 * [real] seen through interface [type] with every call run on [dbDispatcher] — [dbHoppingStore] for any blocking
 * store seam (MSGR-3.6-ANDROID's MessageStore too). Same rule: never call it from [dbDispatcher]'s own thread.
 */
// detekt SpreadOperator: Method.invoke takes the call's arguments as varargs; the copy is a few references per call.
@Suppress("SpreadOperator")
internal fun <T : Any> dbHopping(
    type: Class<T>,
    real: T,
    dbDispatcher: CoroutineDispatcher,
): T {
    val proxy =
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            runBlocking(dbDispatcher) {
                try {
                    method.invoke(real, *args.orEmpty())
                } catch (e: InvocationTargetException) {
                    throw e.targetException
                }
            }
        }
    return checkNotNull(type.cast(proxy)) { "proxy is not a ${type.simpleName}" }
}
