package app.msgr.core.stories

/** MSGR-23.2-ANDROID: [StoryStoreContractTest] over [InMemoryStoryStore]; :app runs the same contract over msgr.db. */
class InMemoryStoryStoreContractTest : StoryStoreContractTest() {
    override fun newStore(): StoryStore = InMemoryStoryStore()
}
