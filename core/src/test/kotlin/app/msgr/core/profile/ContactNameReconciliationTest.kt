package app.msgr.core.profile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * MSGR-11.62-ANDROID (review nit on MSGR-2.11-ANDROID): an address-book entry deleted from the book is not matched by
 * the next discovery run, so [ProfileStore.recordDiscovered] is never called for it.
 * [ProfileStore.clearContactNamesExcept] after a complete run is what stops the deleted name titling the contact;
 * [InMemoryProfileStore] is the shape the SQLCipher ProfileDao must match (ProfileDaoTest runs the same scenarios on
 * the device).
 */
class ContactNameReconciliationTest {
    private val store = InMemoryProfileStore()

    @Test
    fun `a contact whose address-book entry was deleted is no longer titled by its old name`() {
        store.recordDiscovered(ADA, ADA_NUMBER, "Ada (book)", T0)
        assertEquals("Ada (book)", store.contact(ADA)?.title, "title before the entry was deleted")

        // The next complete run no longer sees Ada's entry, but still matches Bob.
        store.recordDiscovered(BOB, BOB_NUMBER, "Bob (book)", T1)
        store.clearContactNamesExcept(setOf(BOB))

        val ada = store.contact(ADA)
        assertNull(ada?.contactName, "deleted entry's name kept: ${ada?.contactName}")
        // MSGR-18.4-ANDROID: the next fallback is "Unknown", never the number the store still keeps.
        assertEquals(ContactTitle.UNKNOWN, ada?.title, "title after the entry was deleted")
        assertEquals(ADA_NUMBER, ada?.e164, "number kept")
        assertEquals("Bob (book)", store.contact(BOB)?.title, "a name still in the book")
    }

    @Test
    fun `an emptied address book clears every name and nothing else`() {
        store.recordDiscovered(ADA, ADA_NUMBER, "Ada (book)", T0)
        store.recordUsername(ADA, "ada.07")
        store.recordUsername(BOB, "bob.42")
        store.setContactProfile(CAROL, "Carol", null, null, T0)

        store.clearContactNamesExcept(emptySet())

        assertNull(store.contact(ADA)?.contactName, "name kept: ${store.contact(ADA)?.contactName}")
        assertEquals("ada.07", store.contact(ADA)?.title, "username title")
        assertEquals(ADA_NUMBER, store.contact(ADA)?.e164, "number kept")
        assertEquals("bob.42", store.contact(BOB)?.title, "a username-only contact is untouched")
        assertEquals("Carol", store.contact(CAROL)?.title, "a profile-named contact is untouched")
        assertNull(store.contact(DAN), "a contact nobody knew about was created: ${store.contact(DAN)}")
    }

    private companion object {
        const val ADA = "7c9e2b4d-1a3f-4e5b-8c6d-0f1e2a3b4c5d"
        const val BOB = "9d8c7b6a-5f4e-4d3c-8b2a-1f0e9d8c7b6a"
        const val CAROL = "2a1f6c0e-8d4b-4c3a-9e7f-5b6a1d2c3e4f"
        const val DAN = "3b2a1f0e-9d8c-4b7a-8f6e-5d4c3b2a1f0e"
        const val ADA_NUMBER = "+15555550100"
        const val BOB_NUMBER = "+15555550101"
        const val T0 = 1_000L
        const val T1 = 2_000L
    }
}
