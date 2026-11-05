package app.msgr.core.profile

import org.junit.jupiter.api.Test

/**
 * The nickname-store CONTRACT (MSGR-18.4-ANDROID): what any [NicknameStore] must keep for a local save and an incoming
 * `nicknameSync` to resolve the same way — keyed by the peer's aci, newest timestamp wins, an equal or older change is
 * ignored, and a removal is a stored "" that still blocks older changes. :core runs it against [InMemoryNicknameStore];
 * :app's androidTest runs the SAME methods against SqlNicknameStore over msgr.db from a JUnit 4 subclass that
 * re-annotates each override — shaped like FolderStoreContractTest: `open` camelCase methods and plain `check`s
 * carrying the actual values. A JUnit 4 subclass must re-annotate every NEW method here.
 */
abstract class NicknameStoreContractTest {
    /** A fresh, empty store. */
    protected abstract fun newStore(): NicknameStore

    @Test
    open fun anUnknownPeerHasNoNickname() {
        val stored = newStore().nickname(PEER)
        check(stored == null) { "stored $stored" }
    }

    @Test
    open fun aFirstChangeIsStoredWithItsTimestamp() {
        val store = newStore()

        val applied = store.apply(PEER, "Mars", T)

        check(applied) { "the first change was refused" }
        val stored = store.nickname(PEER)
        check(stored == StoredNickname("Mars", T)) { "stored $stored" }
        check(stored?.shown == "Mars") { "shown ${stored?.shown}" }
    }

    @Test
    open fun anEqualTimestampIsIgnored() {
        val store = newStore().also { it.apply(PEER, "Mars", T) }

        val applied = store.apply(PEER, "Red planet", T)

        check(!applied) { "an equal timestamp was applied" }
        val stored = store.nickname(PEER)
        check(stored == StoredNickname("Mars", T)) { "stored after an equal timestamp $stored" }
    }

    @Test
    open fun anOlderTimestampIsIgnored() {
        val store = newStore().also { it.apply(PEER, "Mars", T) }

        val applied = store.apply(PEER, "Red planet", T - 1)

        check(!applied) { "an older timestamp was applied" }
        val stored = store.nickname(PEER)
        check(stored == StoredNickname("Mars", T)) { "stored after an older timestamp $stored" }
    }

    @Test
    open fun aNewerTimestampReplacesTheNickname() {
        val store = newStore().also { it.apply(PEER, "Mars", T) }

        val applied = store.apply(PEER, "Red planet", T + 1)

        check(applied) { "a newer timestamp was refused" }
        val stored = store.nickname(PEER)
        check(stored == StoredNickname("Red planet", T + 1)) { "stored $stored" }
    }

    @Test
    open fun aRemovalIsStoredAndStillBlocksAnOlderChange() {
        val store = newStore().also { it.apply(PEER, "Mars", T) }

        val removed = store.apply(PEER, "", T + 1)
        val stale = store.apply(PEER, "Mars", T)

        check(removed) { "the removal was refused" }
        check(!stale) { "an older set brought the removed nickname back" }
        val stored = store.nickname(PEER)
        check(stored == StoredNickname("", T + 1)) { "stored $stored" }
        check(stored?.shown == null) { "a removed nickname is still shown: ${stored?.shown}" }
    }

    @Test
    open fun peersAreKeptApart() {
        val store = newStore()

        store.apply(PEER, "Mars", T)
        store.apply(OTHER, "Jo", T - 5)

        check(store.nickname(PEER) == StoredNickname("Mars", T)) { "peer ${store.nickname(PEER)}" }
        check(store.nickname(OTHER) == StoredNickname("Jo", T - 5)) { "other ${store.nickname(OTHER)}" }
    }

    private companion object {
        const val PEER = "0f8c2a4e-6b1d-4f3a-9c7e-2d5b8a1e4f60"
        const val OTHER = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val T = 1_767_225_600_000L
    }
}
