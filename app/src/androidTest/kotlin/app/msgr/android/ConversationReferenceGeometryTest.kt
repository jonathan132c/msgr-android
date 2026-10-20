package app.msgr.android

import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// Fixed-pixel boundary inputs use density 1; the Compose adapter converts the unchanged 8dp limit for real screens.
class ConversationReferenceGeometryTest {
    @Test
    fun aReferenceKeepsItsAnchorWhenTheShrunkenViewportCanOnlyShowPartOfIt() {
        assertReferenceGeometry(Reference("h41", 116f), Span(41f, 141f), Span(80f, 257f), 8f, "captured compact layout")
    }

    @Test
    fun aReferenceThatFitsAtItsOriginalAnchorMustNotBeClipped() {
        val failure = assertThrows(AssertionError::class.java) {
            assertReferenceGeometry(Reference("row", 77f), Span(-1f, 99f), Span(0f, 177f), 8f, "avoidable clipping")
        }
        assertTrue(failure.message.orEmpty().contains("not visible"))
    }

    @Test
    fun aReferenceEntirelyOutsideTheViewportStillFails() {
        val failure = assertThrows(AssertionError::class.java) {
            assertReferenceGeometry(Reference("row", 197f), Span(-120f, -20f), Span(0f, 177f), 8f, "entirely hidden")
        }
        assertTrue(failure.message.orEmpty().contains("not visible"))
    }

    @Test
    fun aPartlyVisibleReferenceStillFailsWhenItDriftsBeyondEightDp() {
        val failure = assertThrows(AssertionError::class.java) {
            assertReferenceGeometry(Reference("h41", 116f), Span(32f, 132f), Span(80f, 257f), 8f, "nine pixel drift")
        }
        assertTrue(failure.message.orEmpty().contains("drifted"))
    }
}
