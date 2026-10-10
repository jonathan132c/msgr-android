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
 */
// detekt InjectDispatcher: the network leg must run on IO, the store leg on the injected [dbDispatcher].
@Suppress("InjectDispatcher")
internal suspend fun <T> refreshOffDb(
    mutex: Mutex,
    dbDispatcher: CoroutineDispatcher,
    openStore: suspend () -> MsgrPreKeyStore,
    refresh: (MsgrPreKeyStore) -> T,
): T = mutex.withLock {
    val store = withContext(dbDispatcher) { openStore() }
    withContext(Dispatchers.IO) { refresh(dbHoppingStore(store, dbDispatcher)) }
}

/**
 * [real] with every call run on [dbDispatcher] (a Proxy: SignalProtocolStore is too large to delegate by hand).
 * Blocking; call it only from a thread that is NOT [dbDispatcher]'s, or it deadlocks. A store exception
 * propagates unwrapped, exactly as a direct call would throw it.
 */
// detekt SpreadOperator: Method.invoke takes the call's arguments as varargs; the copy is a few references per call.
@Suppress("SpreadOperator")
internal fun dbHoppingStore(
    real: MsgrPreKeyStore,
    dbDispatcher: CoroutineDispatcher,
): MsgrPreKeyStore = Proxy.newProxyInstance(
    MsgrPreKeyStore::class.java.classLoader,
    arrayOf(MsgrPreKeyStore::class.java),
) { _, method, args ->
    runBlocking(dbDispatcher) {
        try {
            method.invoke(real, *args.orEmpty())
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }
    }
} as MsgrPreKeyStore
