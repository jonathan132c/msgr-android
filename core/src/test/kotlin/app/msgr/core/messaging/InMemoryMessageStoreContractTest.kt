package app.msgr.core.messaging

/** The message-store contract against the in-memory store, on the JVM (MSGR-3.6-ANDROID, unit half). */
class InMemoryMessageStoreContractTest : MessageStoreContractTest() {
    override fun newStore(): MessageStore = InMemoryMessageStore()
}
