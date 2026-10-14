package app.msgr.core.messaging

/** The reactions/edits/pins/requests/blocks store contract against the in-memory store (MSGR-5.6-ANDROID). */
class InMemoryMessageActionStoreContractTest : MessageActionStoreContractTest() {
    override fun newStore(): MessageStore = InMemoryMessageStore()
}
