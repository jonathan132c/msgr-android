package app.msgr.android.ui.stories

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

/** MSGR-23.18-ANDROID: the My story card's tap split, as the pure rule the route applies. */
class MyStoryActionsTest {
    private val composer: () -> Unit = {}
    private val opened = mutableListOf<String>()
    private val actions = StoriesActions(onMyStory = composer, onOpen = { opened += it })

    @Test
    fun `an active story opens the viewer on my own row from the avatar and leaves the card on the composer`() {
        val routed = myStoryActions(hasActiveStory = true, selfAci = "me", actions = actions)
        assertSame(composer, routed.onMyStory, "the card still opens the composer")
        val openOwn = checkNotNull(routed.onOpenMyStory) { "the avatar has no target of its own" }
        openOwn()
        assertEquals(listOf("me"), opened, "the viewer is asked for my own row")
    }

    @Test
    fun `without an active story the avatar has no target and the card is unchanged`() {
        val routed = myStoryActions(hasActiveStory = false, selfAci = "me", actions = actions)
        assertNull(routed.onOpenMyStory, "no avatar target")
        assertSame(composer, routed.onMyStory, "the card opens the composer")
        assertEquals(emptyList<String>(), opened, "the viewer was not asked")
    }

    @Test
    fun `an unknown account or an unregistered viewer route leaves no avatar target`() {
        assertNull(myStoryActions(true, null, actions).onOpenMyStory, "no self aci")
        assertNull(myStoryActions(true, "me", StoriesActions(onMyStory = composer)).onOpenMyStory, "no viewer route")
        assertSame(composer, myStoryActions(true, null, actions).onMyStory, "the composer stays")
    }
}
