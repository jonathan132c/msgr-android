package app.msgr.core.stories

import org.junit.jupiter.api.Test

/**
 * The custom-story-list store CONTRACT (MSGR-23.8-ANDROID): what any [StoryListStore] must keep — a list reads back
 * with its name and its acis in order, a second put of an id replaces it in place, lists keep the order they were
 * first saved in, and delete removes only its own. :core runs it against [InMemoryStoryListStore]; :app's androidTest
 * runs the SAME methods against the SQLCipher DAO over msgr.db from a JUnit 4 subclass that re-annotates each override.
 */
abstract class StoryListStoreContractTest {
    /** A fresh, empty store. */
    protected abstract fun newStore(): StoryListStore

    @Test
    open fun aFreshStoreHasNoLists() {
        val lists = newStore().lists()
        check(lists.isEmpty()) { "lists in a fresh store: ${lists.size}" }
    }

    @Test
    open fun aListReadsBackWithItsNameAndItsAcisInOrder() {
        val store = newStore()

        store.put(StoryList(ID_A, "Close friends", listOf(MARA, JONAS)))

        val read = store.list(ID_A)
        check(read == StoryList(ID_A, "Close friends", listOf(MARA, JONAS))) { "read back $read" }
        check(read?.name == "Close friends") { "name ${read?.name}" }
        check(read?.acis == listOf(MARA, JONAS)) { "acis ${read?.acis}" }
    }

    @Test
    open fun anUnknownIdReadsAsNull() {
        val read = newStore().also { it.put(StoryList(ID_A, "A", listOf(MARA))) }.list(ID_B)
        check(read == null) { "an unknown id read as $read" }
    }

    @Test
    open fun aSecondPutOfAnIdReplacesItInPlace() {
        val store = newStore()
        store.put(StoryList(ID_A, "First", listOf(MARA)))
        store.put(StoryList(ID_B, "Second", listOf(JONAS)))

        store.put(StoryList(ID_A, "Renamed", listOf(JONAS, MARA)))

        val lists = store.lists()
        check(lists.map { it.id } == listOf(ID_A, ID_B)) { "order after a replace ${lists.map { it.id }}" }
        check(lists.first().name == "Renamed") { "name ${lists.first().name}" }
        check(lists.first().acis == listOf(JONAS, MARA)) { "acis ${lists.first().acis}" }
    }

    @Test
    open fun listsKeepTheOrderTheyWereFirstSavedIn() {
        val store = newStore()
        store.put(StoryList(ID_B, "Zed", listOf(MARA)))
        store.put(StoryList(ID_A, "Ann", listOf(JONAS)))

        val ids = store.lists().map { it.id }

        check(ids == listOf(ID_B, ID_A)) { "order $ids" }
    }

    @Test
    open fun deleteRemovesOnlyItsOwnList() {
        val store = newStore()
        store.put(StoryList(ID_A, "A", listOf(MARA)))
        store.put(StoryList(ID_B, "B", listOf(JONAS)))

        store.delete(ID_A)
        store.delete("not-a-list")

        val ids = store.lists().map { it.id }
        check(ids == listOf(ID_B)) { "lists after the delete $ids" }
    }

    @Test
    open fun anEmptyListAndAnAciWithQuotesSurviveTheCodec() {
        val store = newStore()
        val odd = "aci-with-\"quote\"-and-\\slash"

        store.put(StoryList(ID_A, "Odd", listOf(odd)))
        store.put(StoryList(ID_B, "Empty", emptyList()))

        check(store.list(ID_A)?.acis == listOf(odd)) { "acis ${store.list(ID_A)?.acis}" }
        check(store.list(ID_B)?.acis == emptyList<String>()) { "acis ${store.list(ID_B)?.acis}" }
    }

    private companion object {
        const val ID_A = "11111111-1111-4111-8111-111111111111"
        const val ID_B = "22222222-2222-4222-8222-222222222222"
        const val MARA = "0b000000-0000-4000-8000-00000000000b"
        const val JONAS = "0c000000-0000-4000-8000-00000000000c"
    }
}
