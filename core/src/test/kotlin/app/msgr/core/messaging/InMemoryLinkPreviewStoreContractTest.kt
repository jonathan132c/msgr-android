package app.msgr.core.messaging

/** The link-preview store contract against the in-memory store, on the JVM (MSGR-5.12-ANDROID, unit half). */
class InMemoryLinkPreviewStoreContractTest : LinkPreviewStoreContractTest() {
    override fun newStore(): MessageStore = InMemoryMessageStore()
}
