package app.msgr.core.chatlist

/** The folder-store contract against the in-memory store, on the JVM (MSGR-3.14-ANDROID, unit half). */
class InMemoryFolderStoreContractTest : FolderStoreContractTest() {
    override fun newFixture(): Fixture {
        val store = InMemoryFolderStore(listOf(WORK, FAMILY))
        return Fixture(store, store::file, store::folderOf, store::exists)
    }
}
