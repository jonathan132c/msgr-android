package app.msgr.core.screenshots

import org.junit.jupiter.api.Test

/**
 * The screenshot-policy-store CONTRACT (MSGR-33.9-ANDROID): what any [ScreenshotPolicyStore] must keep for a local
 * toggle, a received screenshotPolicy and a received screenshotLock to resolve the same way — each direction of each
 * chat its own newest-wins requirement (an equal or older document is stale and changes nothing, not even the stored
 * timestamp), each peer device its own newest lock report, and the lock state this device last sent. :core runs it
 * against [InMemoryScreenshotPolicyStore]; :app's androidTest runs the SAME methods against SqlScreenshotPolicyStore
 * over msgr.db from a JUnit 4 subclass that re-annotates each override (the NicknameStoreContractTest shape: `open`
 * camelCase methods and plain `check`s carrying the actual values).
 */
abstract class ScreenshotPolicyStoreContractTest {
    /** A fresh, empty store. */
    protected abstract fun newStore(): ScreenshotPolicyStore

    @Test
    open fun anUnknownChatRequiresNothingAndHasNoReports() {
        val store = newStore()

        check(!store.mine(PEER) && !store.theirs(PEER)) { "requirements ${store.mine(PEER)} ${store.theirs(PEER)}" }
        check(store.requirement(PEER, RequirementDirection.Mine) == null) { "a requirement was stored from nothing" }
        check(!store.peerReportsLocked(PEER)) { "a peer reported locked from nothing" }
        check(store.lastSentLock(PEER) == null) { "a lock state was sent from nothing: ${store.lastSentLock(PEER)}" }
    }

    @Test
    open fun aNewerDocumentChangesTheRequirementAndAnOlderOneDoesNot() {
        val store = newStore()

        val first = store.applyRequirement(PEER, RequirementDirection.Theirs, true, T)
        val stale = store.applyRequirement(PEER, RequirementDirection.Theirs, false, T - 1)
        val newer = store.applyRequirement(PEER, RequirementDirection.Theirs, false, T + 1)

        check(first == RequirementApplied.Changed) { "first document: $first" }
        check(stale == RequirementApplied.Stale) { "an older document: $stale" }
        check(newer == RequirementApplied.Changed) { "a newer opposite document: $newer" }
        check(!store.theirs(PEER)) { "the newest document did not win" }
    }

    @Test
    open fun anEqualTimestampIsStale() {
        val store = newStore().also { it.applyRequirement(PEER, RequirementDirection.Theirs, true, T) }

        val applied = store.applyRequirement(PEER, RequirementDirection.Theirs, false, T)

        check(applied == RequirementApplied.Stale) { "an equal timestamp: $applied" }
        check(store.theirs(PEER)) { "an equal timestamp replaced the stored requirement" }
    }

    @Test
    open fun aNewerDocumentWithTheSameValueIsUnchangedAndAFirstFalseIsToo() {
        val store = newStore()

        val firstFalse = store.applyRequirement(PEER, RequirementDirection.Theirs, false, T)
        store.applyRequirement(OTHER, RequirementDirection.Theirs, true, T)
        val sameAgain = store.applyRequirement(OTHER, RequirementDirection.Theirs, true, T + 5)

        check(firstFalse == RequirementApplied.Unchanged) { "a first false: $firstFalse" }
        check(sameAgain == RequirementApplied.Unchanged) { "the same value at a newer time: $sameAgain" }
        val firstFalseAt = store.requirement(PEER, RequirementDirection.Theirs)?.updatedAt
        val sameAgainAt = store.requirement(OTHER, RequirementDirection.Theirs)?.updatedAt
        check(firstFalseAt == T) { "a first false kept no timestamp: $firstFalseAt" }
        check(sameAgainAt == T + 5) { "an unchanged newer document kept no timestamp: $sameAgainAt" }
    }

    @Test
    open fun theTwoDirectionsAndTwoChatsAreIndependent() {
        val store = newStore()

        store.applyRequirement(PEER, RequirementDirection.Theirs, true, T)
        store.applyRequirement(PEER, RequirementDirection.Mine, true, T - 100)

        check(store.theirs(PEER) && store.mine(PEER)) { "both directions: ${store.theirs(PEER)} ${store.mine(PEER)}" }
        store.applyRequirement(PEER, RequirementDirection.Theirs, false, T + 1)
        check(!store.theirs(PEER) && store.mine(PEER)) { "their change touched mine: ${store.mine(PEER)}" }
        check(!store.theirs(OTHER) && !store.mine(OTHER)) { "another chat changed" }
    }

    @Test
    open fun eachPeerDeviceKeepsItsOwnNewestLockReport() {
        val store = newStore()

        val first = store.applyLockReport(PEER, 1, true, T)
        val older = store.applyLockReport(PEER, 1, false, T - 1)
        val equal = store.applyLockReport(PEER, 1, false, T)

        check(first && !older && !equal) { "first=$first older=$older equal=$equal" }
        check(store.peerReportsLocked(PEER)) { "the newest report (locked) was lost" }
        check(store.applyLockReport(PEER, 1, false, T + 1)) { "a newer report was refused" }
        check(!store.peerReportsLocked(PEER)) { "a newer unlock left the peer locked" }
    }

    @Test
    open fun anyLockedDeviceKeepsThePeerLocked() {
        val store = newStore()
        store.applyLockReport(PEER, 1, false, T)

        store.applyLockReport(PEER, 2, true, T)
        check(store.peerReportsLocked(PEER)) { "device 2 locked while device 1 is not: not locked" }

        store.applyLockReport(PEER, 1, false, T + 1)
        check(store.peerReportsLocked(PEER)) { "device 1's newer unlock cleared device 2's lock" }
        store.applyLockReport(PEER, 2, false, T + 1)
        check(!store.peerReportsLocked(PEER)) { "every device unlocked, still locked" }
        check(!store.peerReportsLocked(OTHER)) { "another chat's peer is locked" }
    }

    @Test
    open fun theLastSentLockIsRememberedPerPeer() {
        val store = newStore()

        store.recordSentLock(PEER, true)
        check(store.lastSentLock(PEER) == true) { "sent true read back ${store.lastSentLock(PEER)}" }
        store.recordSentLock(PEER, false)
        check(store.lastSentLock(PEER) == false) { "sent false read back ${store.lastSentLock(PEER)}" }
        check(store.lastSentLock(OTHER) == null) { "another peer's state: ${store.lastSentLock(OTHER)}" }
    }

    protected companion object {
        const val PEER = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val OTHER = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val T = 1_800_000_000_000L
    }
}
