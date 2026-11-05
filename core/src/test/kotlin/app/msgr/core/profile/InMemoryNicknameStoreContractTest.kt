package app.msgr.core.profile

/** The nickname-store contract against the in-memory store, on the JVM (MSGR-18.4-ANDROID, unit half). */
class InMemoryNicknameStoreContractTest : NicknameStoreContractTest() {
    override fun newStore(): NicknameStore = InMemoryNicknameStore()
}
