package app.msgr.android

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.msgr.android.ui.profile.ProfileActions
import app.msgr.android.ui.profile.ProfileScreen
import app.msgr.android.ui.profile.ProfileTags
import app.msgr.android.ui.profile.ProfileUiState
import app.msgr.android.ui.theme.MsgrTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/** The pure Profile screen (MSGR-2.8-ANDROID): fields, initials, the bucket limits and Save. No DB, no network. */
@RunWith(AndroidJUnit4::class)
class ProfileScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = CopyOnWriteArrayList<String>()

    private val actions =
        object : ProfileActions {
            override fun onBack() {
                calls += "back"
            }

            override fun onName(value: String) {
                calls += "name"
            }

            override fun onAbout(value: String) {
                calls += "about"
            }

            override fun onChoosePhoto() {
                calls += "photo"
            }

            override fun onRemovePhoto() {
                calls += "remove"
            }

            override fun onSave() {
                calls += "save"
            }
        }

    @Test
    fun aNameShowsItsInitialsAndSaves() {
        compose.setContent { MsgrTheme { ProfileScreen(ProfileUiState("Ada Lovelace", "Engines"), actions) } }

        compose.onNode(hasText("AL")).assertExists()
        compose.onNode(hasTestTag(ProfileTags.SAVE)).assertIsEnabled().performClick()
        compose.onNode(hasText("Choose photo")).performClick()

        assertEquals("taps", listOf("save", "photo"), calls)
    }

    @Test
    fun aNameOverItsBucketIsFlaggedAndCannotBeSaved() {
        compose.setContent { MsgrTheme { ProfileScreen(ProfileUiState("x".repeat(129), ""), actions) } }

        compose.onNode(hasText("That name is too long")).assertExists()
        compose.onNode(hasTestTag(ProfileTags.SAVE)).assertIsNotEnabled()
    }

    @Test
    fun aBlankNameOrABusyScreenCannotSave() {
        compose.setContent { MsgrTheme { ProfileScreen(ProfileUiState("   ", ""), actions) } }

        compose.onNode(hasTestTag(ProfileTags.SAVE)).assertIsNotEnabled()
    }

    @Test
    fun whileLoadingNothingIsEditableAndSaveIsOff() {
        compose.setContent { MsgrTheme { ProfileScreen(ProfileUiState("", "", loading = true), actions) } }

        compose.onNode(hasTestTag(ProfileTags.LOADING)).assertExists()
        compose.onNode(hasTestTag(ProfileTags.NAME)).assertIsNotEnabled()
        compose.onNode(hasTestTag(ProfileTags.ABOUT)).assertIsNotEnabled()
        compose.onNode(hasTestTag(ProfileTags.SAVE)).assertIsNotEnabled()
    }

    @Test
    fun aFailedLoadSaysSoAndSaveIsOff() {
        val failed = ProfileUiState("", "", notice = "Could not load your profile.", unavailable = true)
        compose.setContent { MsgrTheme { ProfileScreen(failed, actions) } }

        compose.onNode(hasTestTag(ProfileTags.NOTICE)).assertExists()
        compose.onNode(hasTestTag(ProfileTags.LOADING)).assertDoesNotExist()
        compose.onNode(hasTestTag(ProfileTags.NAME)).assertIsNotEnabled()
        compose.onNode(hasTestTag(ProfileTags.SAVE)).assertIsNotEnabled()
    }

    @Test
    fun theIntroSaysTheNumberIsNeverInTheProfile() {
        compose.setContent { MsgrTheme { ProfileScreen(ProfileUiState("Ada", ""), actions) } }

        compose.onNode(hasText("Your phone number is never part of your profile", substring = true)).assertExists()
    }
}
