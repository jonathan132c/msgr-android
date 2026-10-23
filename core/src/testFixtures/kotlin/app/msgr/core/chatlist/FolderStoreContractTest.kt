package app.msgr.core.chatlist

import org.junit.jupiter.api.Test

/**
 * The folder-store CONTRACT (MSGR-3.14-ANDROID): what any [FolderStore] must keep for FolderRepository's delete, undo
 * and rename to hold. :core runs it against [InMemoryFolderStore]; :app's androidTest runs the SAME methods against
 * the SQL store over msgr.db from a JUnit 4 subclass that re-annotates each override — shaped like
 * GroupStoreContractTest: `open` camelCase methods and plain `check`s carrying the actual values. A JUnit 4 subclass
 * must re-annotate every NEW method here.
 */
abstract class FolderStoreContractTest {
    /** A store plus the seams the contract needs to seed and read conversations. */
    class Fixture(
        val store: FolderStore,
        /** Creates (or re-files) conversation `id` under `folder` (null = un-filed). */
        val file: (id: String, folder: String?) -> Unit,
        /** Conversation `id`'s folder, null when un-filed. */
        val folderOf: (id: String) -> String?,
        /** True when conversation `id` exists. */
        val exists: (id: String) -> Boolean,
    )

    /** A fresh store holding exactly the folders Work (position 0) and Family (1) — msgr.db's seed — and no chats. */
    protected abstract fun newFixture(): Fixture

    private fun seeded(): Fixture = newFixture().apply {
        WORK_IDS.forEach { file(it, WORK) }
        FAMILY_IDS.forEach { file(it, FAMILY) }
        file(LOOSE, null)
    }

    private fun Fixture.names(): List<String> = store.folders().map { it.name }

    @Test
    open fun startsWithTheSeededFoldersInOrder() {
        val fixture = newFixture()
        val folders = fixture.store.folders()
        check(folders == listOf(FolderRecord(WORK, 0), FolderRecord(FAMILY, 1))) { "folders $folders" }
    }

    @Test
    open fun deleteCapturesPositionAndIdsUnfilesThemAndCompacts() {
        val fixture = seeded()

        val deleted = fixture.store.deleteFolder(WORK)

        check(deleted == DeletedFolder(WORK, 0, WORK_IDS)) { "deleted $deleted" }
        val folders = fixture.store.folders()
        check(folders == listOf(FolderRecord(FAMILY, 0))) { "folders after delete $folders" }
        WORK_IDS.forEach { id ->
            check(fixture.exists(id)) { "conversation $id was deleted with its folder" }
            check(fixture.folderOf(id) == null) { "conversation $id still filed under ${fixture.folderOf(id)}" }
        }
        FAMILY_IDS.forEach { id -> check(fixture.folderOf(id) == FAMILY) { "$id moved to ${fixture.folderOf(id)}" } }
        check(fixture.store.conversationsIn(WORK).isEmpty()) { "still in Work ${fixture.store.conversationsIn(WORK)}" }
    }

    @Test
    open fun deletingAnUnknownFolderChangesNothing() {
        val fixture = seeded()

        val deleted = fixture.store.deleteFolder("Nope")

        check(deleted == null) { "deleted $deleted" }
        check(fixture.names() == listOf(WORK, FAMILY)) { "folders ${fixture.names()}" }
        check(fixture.store.conversationsIn(WORK) == WORK_IDS) { "Work holds ${fixture.store.conversationsIn(WORK)}" }
    }

    @Test
    open fun restorePutsTheFolderBackWhereItWasWithExactlyItsChats() {
        val fixture = seeded()
        val deleted = checkNotNull(fixture.store.deleteFolder(WORK)) { "Work was not deleted" }
        // A chat un-filed by the delete that the user files elsewhere meanwhile is still put back: "exactly the
        // conversations it held at delete time".
        fixture.file(WORK_IDS.first(), FAMILY)

        val restored = fixture.store.restoreFolder(deleted)

        check(restored) { "restore refused" }
        val folders = fixture.store.folders()
        check(folders == listOf(FolderRecord(WORK, 0), FolderRecord(FAMILY, 1))) { "folders after restore $folders" }
        check(fixture.store.conversationsIn(WORK) == WORK_IDS) { "Work holds ${fixture.store.conversationsIn(WORK)}" }
        check(fixture.folderOf(LOOSE) == null) { "the un-filed chat was filed under ${fixture.folderOf(LOOSE)}" }
        check(fixture.store.conversationsIn(FAMILY) == FAMILY_IDS) { "Family ${fixture.store.conversationsIn(FAMILY)}" }
    }

    @Test
    open fun restoreOfTheLastFolderGoesBackToTheEnd() {
        val fixture = seeded()
        val deleted = checkNotNull(fixture.store.deleteFolder(FAMILY)) { "Family was not deleted" }
        check(deleted.position == 1) { "Family's position ${deleted.position}" }

        check(fixture.store.restoreFolder(deleted)) { "restore refused" }

        check(fixture.names() == listOf(WORK, FAMILY)) { "folders ${fixture.names()}" }
    }

    @Test
    open fun restoreIsRefusedWhenTheNameWasTakenAgain() {
        val fixture = seeded()
        val deleted = checkNotNull(fixture.store.deleteFolder(WORK)) { "Work was not deleted" }
        check(fixture.store.createFolder(WORK)) { "could not re-create Work" }

        val restored = fixture.store.restoreFolder(deleted)

        check(!restored) { "restore merged into the new Work" }
        check(fixture.store.conversationsIn(WORK).isEmpty()) { "new Work holds ${fixture.store.conversationsIn(WORK)}" }
        check(fixture.names() == listOf(FAMILY, WORK)) { "folders ${fixture.names()}" }
    }

    @Test
    open fun renameKeepsThePositionAndRefilesEveryChat() {
        val fixture = seeded()

        val renamed = fixture.store.renameFolder(WORK, "Office")

        check(renamed) { "rename refused" }
        val folders = fixture.store.folders()
        check(folders == listOf(FolderRecord("Office", 0), FolderRecord(FAMILY, 1))) { "folders $folders" }
        check(fixture.store.conversationsIn("Office") == WORK_IDS) { "Office ${fixture.store.conversationsIn("Office")}" }
        check(fixture.store.conversationsIn(WORK).isEmpty()) { "Work still ${fixture.store.conversationsIn(WORK)}" }
    }

    @Test
    open fun renameOntoAnExistingNameIsRefused() {
        val fixture = seeded()

        val renamed = fixture.store.renameFolder(WORK, FAMILY)

        check(!renamed) { "rename merged Work into Family" }
        check(fixture.store.conversationsIn(WORK) == WORK_IDS) { "Work ${fixture.store.conversationsIn(WORK)}" }
        check(fixture.names() == listOf(WORK, FAMILY)) { "folders ${fixture.names()}" }
    }

    @Test
    open fun createAppendsAndRefusesADuplicate() {
        val fixture = seeded()

        check(fixture.store.createFolder("Trips")) { "create refused" }
        check(!fixture.store.createFolder("Trips")) { "a second Trips was created" }

        check(fixture.names() == listOf(WORK, FAMILY, "Trips")) { "folders ${fixture.names()}" }
    }

    /** Names and ids shared with the :app subclass. */
    companion object {
        const val WORK = "Work"
        const val FAMILY = "Family"
        val WORK_IDS = (1..6).map { "work-$it" }.toSet()
        val FAMILY_IDS = (1..3).map { "family-$it" }.toSet()
        const val LOOSE = "loose"
    }
}
