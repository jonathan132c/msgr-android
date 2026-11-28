package app.msgr.android

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.device.AppearanceMirror
import app.msgr.android.ui.appearance.AppearanceRoute
import app.msgr.android.ui.appearance.AppearanceTags
import app.msgr.android.ui.theme.Appearance
import app.msgr.android.ui.theme.MsgrTheme
import app.msgr.android.ui.theme.rememberSavedAppearance
import app.msgr.core.settings.AppearanceSetting
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.Collections

/**
 * MSGR-25.2-ANDROID review round 1, the two start states: (1) the theme's FIRST composition already carries the saved
 * choice, from [AppearanceMirror], before msgr.db answers — it used to be null, drawn in the device palette, then
 * flipped; (2) the Appearance screen over a msgr.db that cannot be opened shows System selected (what the app is
 * themed as), not a nothing-selected loading state forever — and (MSGR-11.199-ANDROID) its rows disabled, since no pick
 * can be stored.
 */
@RunWith(AndroidJUnit4::class)
class AppearanceStartStateTest {
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(FreshMsgrDbRule()).around(compose)

    @Test
    fun theFirstCompositionCarriesTheMirroredChoiceBeforeMsgrDbAnswers() {
        AppearanceMirror.write(targetContext(), AppearanceSetting.Dark)
        val seen = Collections.synchronizedList(mutableListOf<Appearance?>())
        compose.setContent { seen += rememberSavedAppearance() }

        compose.waitUntil(ASYNC_TIMEOUT_MS) { seen.lastOrNull() == Appearance.System }
        assertEquals("first composition's appearance (all seen: $seen)", Appearance.Dark, seen.first())
        // The fresh msgr.db holds no row (System): the mirror follows it for the next launch.
        compose.waitUntil(ASYNC_TIMEOUT_MS) { AppearanceMirror.read(targetContext()) == AppearanceSetting.System }
    }

    @Test
    fun aMsgrDbThatCannotBeOpenedShowsSystemSelected() {
        compose.setContent { MsgrTheme(dark = false) { AppearanceRoute(onBack = {}, open = { null }) } }

        // The failed open's own signal: System drawn selected (the still-opening state selects nothing).
        compose.awaitNode(hasTestTag(AppearanceTags.option(Appearance.System)) and isSelected())
        // MSGR-11.199-ANDROID: no pick can be stored, so no row may look tappable (a tap used to do nothing silently).
        Appearance.entries.forEach { choice ->
            val row = compose.onNode(hasTestTag(AppearanceTags.option(choice)))
            row.assertIsNotEnabled()
            if (choice == Appearance.System) row.assertIsSelected() else row.assertIsNotSelected()
        }
    }
}
