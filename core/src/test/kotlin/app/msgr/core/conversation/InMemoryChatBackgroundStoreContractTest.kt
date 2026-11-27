package app.msgr.core.conversation

/** The chat-background store contract against the in-memory store, on the JVM (MSGR-29.1-ANDROID, unit half). */
class InMemoryChatBackgroundStoreContractTest : ChatBackgroundStoreContractTest() {
    override fun newStore(): ChatBackgroundStore = InMemoryChatBackgroundStore()
}
