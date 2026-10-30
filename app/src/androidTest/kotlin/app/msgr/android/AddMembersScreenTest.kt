package app.msgr.android

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.AddMembersFixture.AMIR
import app.msgr.android.AddMembersFixture.BEA
import app.msgr.android.AddMembersFixture.BLOCKED
import app.msgr.android.AddMembersFixture.CHEN
import app.msgr.android.AddMembersFixture.DAD
import app.msgr.android.AddMembersFixture.JONAS
import app.msgr.android.AddMembersFixture.MARA
import app.msgr.android.AddMembersFixture.PRIYA
import app.msgr.android.AddMembersFixture.REQUEST
import app.msgr.android.AddMembersFixture.SELF
import app.msgr.android.AddMembersFixture.SOFIA
import app.msgr.android.ui.group.AddMembersTags
import app.msgr.android.ui.theme.MsgrTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Add members (MSGR-6.4-ANDROID AC2-AC5, AC7's contacts clause) on the AddMembers artboard's people, through
 * [app.msgr.android.ui.group.AddMembersContent] and its stateless screen: Recent chats newest first with Priya
 * checked, disabled and untoggleable; the chips and the button's labels; one selection across both tabs; local search
 * over names and usernames with no call into the add or roster seams (the only ones that reach the network); and the
 * Contacts tab without READ_CONTACTS. No number is ever drawn. No DB, no network.
 */
@RunWith(AndroidJUnit4::class)
class AddMembersScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = AddMembersFixture.Calls()

    private fun show(contactsGranted: Boolean = true) {
        compose.setContent { MsgrTheme { AddMembersFixture.Content(calls, contactsGranted) } }
    }

    private fun row(aci: String) = compose.onNodeWithTag(AddMembersTags.row(aci))

    private fun top(aci: String) = row(aci).getUnclippedBoundsInRoot().top

    /**
     * [aci]'s row, scrolled into view first: on a short screen (CI's 320x640dp emulator) the lazy list composes only
     * the rows in view, so a row below the fold has no node until the list scrolls to it (MSGR-17.7-ANDROID).
     */
    private fun shown(aci: String): SemanticsNodeInteraction {
        compose.onNodeWithTag(AddMembersTags.LIST).performScrollToNode(hasTestTag(AddMembersTags.row(aci)))
        return row(aci)
    }

    /**
     * The open tab lists [acis] in this order, top to bottom, on any screen height: by the LazyColumn's own keys (its
     * IndexForKey, so rows outside the viewport count too), and by measured tops among the rows composed right now.
     */
    private fun assertTopToBottom(
        label: String,
        acis: List<String>,
    ) {
        val indexForKey =
            compose.onNodeWithTag(AddMembersTags.LIST).fetchSemanticsNode().config[SemanticsProperties.IndexForKey]
        val indices = acis.map(indexForKey)
        assertTrue("$label: a row is missing from the list: ${acis.zip(indices)}", indices.none { it < 0 })
        assertEquals("$label by list position: ${acis.zip(indices)}", indices.sorted(), indices)
        assertEquals("$label: two rows share a position: $indices", indices.size, indices.distinct().size)
        val composed =
            acis.filter { aci ->
                compose.onAllNodes(hasTestTag(AddMembersTags.row(aci))).fetchSemanticsNodes().isNotEmpty()
            }
        val tops = composed.map(::top)
        assertTrue("$label: fewer than two rows composed: $composed", composed.size >= 2)
        assertEquals("$label by measured top: ${composed.zip(tops)}", tops.sorted(), tops)
    }

    /** Every text and content description on screen, merged and unmerged. */
    private fun allText(): List<String> = listOf(false, true).flatMap { unmerged ->
        compose.onAllNodes(hasTestTag(AddMembersTags.ROOT), useUnmergedTree = unmerged)
            .fetchSemanticsNodes()
            .flatMap { root ->
                generateSequence(listOf(root)) { level -> level.flatMap { it.children }.ifEmpty { null } }.flatten()
            }.flatMap { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                    node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                    listOfNotNull(node.config.getOrNull(SemanticsProperties.EditableText)?.text)
            }
    }

    private fun assertNoNumbers() {
        val texts = allText()
        AddMembersFixture.numbers.forEach { number ->
            assertTrue("$number is on screen", texts.none { it.contains(number) || it.contains(number.drop(1)) })
        }
        val digits = Regex("""\+?\d[\d ()\-]{5,}""")
        val shaped = texts.filter { digits.containsMatchIn(it) }
        assertTrue("a number-shaped text: $shaped", shaped.isEmpty())
    }

    @Test
    fun recentChatsListMaraDadJonasNewestFirstAndPriyaIsAlreadyInThisGroupAndCannotBeToggled() {
        show()

        compose.onNode(hasText("Add members")).assertExists()
        compose.onNodeWithTag(AddMembersTags.SUBTITLE).assertExists()
        compose.onNode(hasText("Tenants Union · 2 members")).assertExists()
        assertTopToBottom("rows top to bottom", listOf(MARA, DAD, JONAS, PRIYA, SOFIA))
        compose.onNode(hasTestTag(AddMembersTags.row(MARA)) and hasText("Messaged today")).assertExists()
        shown(JONAS)
        compose.onNode(hasTestTag(AddMembersTags.row(JONAS)) and hasText("Messaged yesterday")).assertExists()
        shown(SOFIA)
        compose.onNode(hasTestTag(AddMembersTags.row(SOFIA)) and hasText("Messaged last week")).assertExists()
        listOf(BLOCKED, REQUEST, SELF).forEach { row(it).assertDoesNotExist() }

        val priya = shown(PRIYA)
        priya.assertIsOn().assertIsNotEnabled()
        compose.onNode(hasTestTag(AddMembersTags.row(PRIYA)) and hasText("Already in this group")).assertExists()
        priya.performClick()
        compose.waitForIdle()

        row(PRIYA).assertIsOn()
        compose.onNodeWithContentDescription("Remove Priya").assertDoesNotExist()
        compose.onNodeWithTag(AddMembersTags.CHIPS).assertDoesNotExist()
        compose.onNode(hasTestTag(AddMembersTags.ADD) and hasText("Select people to add")).assertIsNotEnabled()
    }

    @Test
    fun everyRowIsAtLeast64dpTall() {
        show()

        listOf(MARA, DAD, JONAS, PRIYA).forEach { aci ->
            shown(aci).assertHeightIsAtLeast(64.dp)
            val height = row(aci).getUnclippedBoundsInRoot().let { it.bottom - it.top }
            // The same half-dp tolerance assertHeightIsAtLeast allows for pixel rounding (64dp measured 63.99998dp).
            assertTrue("row $aci is $height tall", height >= 64.dp - 0.5.dp)
        }
    }

    @Test
    fun selectingMaraAndJonasShowsTheirChipsAndAdd2PeopleAndNoneIsSelectPeopleToAddDisabled() {
        show()

        compose.onNode(hasTestTag(AddMembersTags.ADD) and hasText("Select people to add")).assertIsNotEnabled()

        row(MARA).performClick()
        compose.onNode(hasTestTag(AddMembersTags.ADD) and hasText("Add 1 person")).assertIsEnabled()
        row(JONAS).performClick()

        compose.onNodeWithContentDescription("Remove Mara").assertExists()
        compose.onNodeWithContentDescription("Remove Jonas").assertExists()
        compose.onNode(hasTestTag(AddMembersTags.ADD) and hasText("Add 2 people")).assertIsEnabled()
        row(MARA).assertIsOn()
        row(JONAS).assertIsOn()
        compose.onNodeWithTag(AddMembersTags.chip(MARA)).assertHeightIsAtLeast(44.dp)

        compose.onNodeWithContentDescription("Remove Mara").performClick()
        compose.onNodeWithContentDescription("Remove Jonas").performClick()

        row(MARA).assertIsOff()
        compose.onNodeWithTag(AddMembersTags.CHIPS).assertDoesNotExist()
        compose.onNode(hasTestTag(AddMembersTags.ADD) and hasText("Select people to add")).assertIsNotEnabled()
    }

    @Test
    fun jonasSelectedUnderRecentChatsIsAlreadyCheckedUnderContacts() {
        show()

        row(JONAS).performClick()
        compose.onNodeWithTag(AddMembersTags.TAB_CONTACTS).performClick()
        compose.waitForIdle()

        // MSGR-17.7-ANDROID: Contacts opens at its top, not scrolled to where Recent chats was (Mara). Measured against
        // the list's own top edge; before the repair Amir's row was not even composed on a 320x640dp screen.
        val list = compose.onNodeWithTag(AddMembersTags.LIST).getUnclippedBoundsInRoot()
        val amir = top(AMIR)
        assertTrue(
            "Contacts opened scrolled: Amir at ${amir.value}dp, the list at ${list.top.value}dp",
            (amir - list.top).value in -1f..1f,
        )
        assertNoNumbers()

        shown(JONAS).assertIsOn()
        compose.onNode(hasTestTag(AddMembersTags.row(JONAS)) and hasText("In your contacts")).assertExists()
        shown(MARA).assertIsOff()
        shown(PRIYA).assertIsOn().assertIsNotEnabled()
        assertTopToBottom("contacts top to bottom", listOf(AMIR, BEA, CHEN, JONAS, MARA, PRIYA))
        row(BLOCKED).assertDoesNotExist()
        compose.onNodeWithTag(AddMembersTags.LIST).performScrollToNode(hasTestTag(AddMembersTags.CONTACTS_NOTE))
        compose.onNodeWithTag(AddMembersTags.CONTACTS_NOTE).assertExists()
        assertNoNumbers()
    }

    @Test
    fun jonFiltersBothListsByNameOrUsernameOnThisDeviceWithNoRequest() {
        show()

        compose.onNodeWithTag(AddMembersTags.SEARCH).performTextInput("jon")
        compose.waitForIdle()

        row(JONAS).assertExists()
        listOf(MARA, DAD, PRIYA, SOFIA).forEach { row(it).assertDoesNotExist() }
        compose.onNodeWithTag(AddMembersTags.TAB_CONTACTS).performClick()
        compose.waitForIdle()
        row(JONAS).assertExists()
        row(BEA).assertExists()
        listOf(AMIR, CHEN, MARA, PRIYA).forEach { row(it).assertDoesNotExist() }
        compose.onNodeWithTag(AddMembersTags.SEARCH).performTextInput("zz")
        compose.waitForIdle()
        compose.onNode(hasText("No one matches \"jonzz\"")).assertExists()

        assertEquals("add calls while searching", 0, calls.adds.size)
        assertEquals("roster reads while searching", 0, calls.rereads.size)
    }

    @Test
    fun withoutTheContactsPermissionTheContactsTabShowsFindContactsAndNeverANumber() {
        show(contactsGranted = false)

        compose.onNodeWithTag(AddMembersTags.TAB_CONTACTS).performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(AddMembersTags.FIND_CONTACTS).assertExists().assertHeightIsAtLeast(44.dp)
        compose.onNode(hasText("Find contacts")).assertExists()
        compose.onNodeWithTag(AddMembersTags.LIST).assertDoesNotExist()
        listOf(AMIR, BEA, CHEN).forEach { row(it).assertDoesNotExist() }
        assertNoNumbers()

        compose.onNodeWithTag(AddMembersTags.FIND_CONTACTS).performClick()
        compose.waitForIdle()
        assertEquals("Find contacts taps", 1, calls.findContacts.size)
    }
}
