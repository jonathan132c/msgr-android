package app.msgr.android.ui.profile

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import app.msgr.android.R
import app.msgr.android.ui.privacy.PrivacyIcons
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.PersonAvatar
import app.msgr.android.ui.theme.accentButtonColors
import app.msgr.android.ui.theme.accentFill
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.pressRaised
import app.msgr.core.chatlist.ChatListFormat
import app.msgr.core.profile.ProfileCipher
import app.msgr.core.profile.ProfileField

/**
 * Everything the Profile screen shows; [avatar] is the decoded photo (picked or cached), null for initials. [loading]
 * is true until the published profile has been read, and [unavailable] when it could not be (MSGR-11.24-ANDROID): in
 * both nothing is editable — so a late load never overwrites typed text — and Save is off.
 */
data class ProfileUiState(
    val name: String,
    val about: String,
    val avatar: ImageBitmap? = null,
    val busy: Boolean = false,
    val notice: String? = null,
    val loading: Boolean = false,
    val unavailable: Boolean = false,
    /** MSGR-33.6-ANDROID: the primary device allows screenshots, so the user's own avatar carries the warning dot. */
    val screenshotsAllowed: Boolean = false,
) {
    /** True when the name fits its encrypted bucket. */
    val nameFits: Boolean get() = ProfileCipher.fits(ProfileField.Name, name)

    /** True when the about text fits its encrypted bucket. */
    val aboutFits: Boolean get() = ProfileCipher.fits(ProfileField.About, about)

    /** True when the fields and the photo actions take input: the profile loaded. */
    val editable: Boolean get() = !loading && !unavailable

    /** True when Save does something: loaded, not saving, and a name that fits with an about text that fits. */
    val canSave: Boolean get() = editable && !busy && name.isNotBlank() && nameFits && aboutFits

    /** Flags only: the name and about text never reach a log line. */
    override fun toString(): String {
        val flags = "busy=$busy, loading=$loading, unavailable=$unavailable"
        return "ProfileUiState($flags, avatar=${avatar != null})"
    }
}

/** The user's actions on the Profile screen. */
interface ProfileActions {
    /** The header's back button. */
    fun onBack()

    /** The name field changed. */
    fun onName(value: String)

    /** The about field changed. */
    fun onAbout(value: String)

    /** "Choose photo": opens the system photo picker (no storage permission). */
    fun onChoosePhoto()

    /** "Remove photo". */
    fun onRemovePhoto()

    /** "Save": encrypt and publish. */
    fun onSave()
}

/**
 * Settings → Profile (MSGR-2.8-ANDROID): name, about and photo, which only people holding this account's profile key
 * can read. Stateless: renders [state] and reports taps, so a test drives it with no database or network. Uses only
 * the theme tokens (no artboard exists for it); the photo tile is the chat list's avatar tile.
 */
@Composable
fun ProfileScreen(
    state: ProfileUiState,
    actions: ProfileActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
        modifier
            .fillMaxSize()
            .background(MsgrColors.background)
            .verticalScroll(rememberScrollState())
            .testTag(ProfileTags.ROOT),
    ) {
        Header(onBack = actions::onBack)
        Column(
            modifier = Modifier.padding(horizontal = MsgrDimens.screenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.formSpacing),
        ) {
            Text(text = stringResource(R.string.profile_intro), style = MsgrTypography.body, color = MsgrColors.muted)
            if (state.loading) Status(stringResource(R.string.profile_loading), ProfileTags.LOADING)
            Photo(state, actions)
            Field(
                value = state.name,
                label = stringResource(R.string.profile_name_label),
                error = if (state.nameFits) null else stringResource(R.string.profile_name_too_long),
                onValueChange = actions::onName,
                tag = ProfileTags.NAME,
                enabled = state.editable,
            )
            Field(
                value = state.about,
                label = stringResource(R.string.profile_about_label),
                error = if (state.aboutFits) null else stringResource(R.string.profile_about_too_long),
                onValueChange = actions::onAbout,
                tag = ProfileTags.ABOUT,
                enabled = state.editable,
            )
            state.notice?.let { Status(it, ProfileTags.NOTICE) }
            Button(
                onClick = actions::onSave,
                enabled = state.canSave,
                colors = accentButtonColors(),
                modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = MinTouchTarget)
                    .accentFill(accentFillBrush(), ButtonDefaults.shape, state.canSave)
                    .testTag(ProfileTags.SAVE),
            ) {
                Text(text = stringResource(R.string.profile_save), style = MsgrTypography.bodyStrong)
            }
        }
    }
}

/** A caption screen readers announce: the loading line and the save / load notice. */
@Composable
private fun Status(
    text: String,
    tag: String,
) {
    Text(
        text = text,
        style = MsgrTypography.caption,
        color = MsgrColors.muted,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(tag),
    )
}

@Composable
private fun Photo(
    state: ProfileUiState,
    actions: ProfileActions,
) {
    val description = stringResource(R.string.profile_photo)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.formSpacing),
    ) {
        // MSGR-33.6-ANDROID: the shared PersonAvatar; the user's own avatar shows what peers see.
        PersonAvatar(
            size = MsgrDimens.avatarSize,
            screenshotsAllowed = state.screenshotsAllowed,
            modifier = Modifier.testTag(ProfileTags.AVATAR),
        ) {
            Box(
                modifier =
                Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(MsgrDimens.avatarCorner))
                    .background(MsgrColors.avatarTile),
                contentAlignment = Alignment.Center,
            ) {
                val avatar = state.avatar
                if (avatar != null) {
                    Image(
                        bitmap = avatar,
                        contentDescription = description,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(
                        text = ChatListFormat.initials(state.name),
                        style = MsgrTypography.initials,
                        color = MsgrColors.text,
                    )
                }
            }
        }
        Column {
            TextButton(
                onClick = actions::onChoosePhoto,
                enabled = state.editable,
                modifier = Modifier.heightIn(min = MinTouchTarget).pressRaised(enabled = state.editable),
            ) {
                PhotoAction(R.string.profile_photo_choose, if (state.editable) MsgrColors.accent else MsgrColors.muted)
            }
            if (state.avatar != null) {
                TextButton(
                    onClick = actions::onRemovePhoto,
                    enabled = state.editable,
                    modifier = Modifier.heightIn(min = MinTouchTarget).pressRaised(enabled = state.editable),
                ) {
                    PhotoAction(R.string.profile_photo_remove, MsgrColors.muted)
                }
            }
        }
    }
}

@Composable
private fun PhotoAction(
    label: Int,
    color: Color,
) {
    Text(text = stringResource(label), style = MsgrTypography.body, color = color)
}

// detekt LongParameterList: a Compose field API — each parameter is one independent visual input.
@Suppress("LongParameterList")
@Composable
private fun Field(
    value: String,
    label: String,
    error: String?,
    onValueChange: (String) -> Unit,
    tag: String,
    enabled: Boolean,
) {
    Column {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            label = { Text(label) },
            isError = error != null,
            textStyle = MsgrTypography.body,
            modifier = Modifier.fillMaxWidth().testTag(tag),
        )
        error?.let { Text(text = it, style = MsgrTypography.caption, color = MsgrColors.warn) }
    }
}

@Composable
private fun Header(onBack: () -> Unit) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .height(MsgrDimens.settingsHeaderHeight)
            .padding(horizontal = MsgrDimens.settingsHeaderHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.settingsHeaderGap),
    ) {
        Box(
            modifier =
            Modifier
                .size(MsgrDimens.backButtonSize)
                .clickable(role = Role.Button, onClick = onBack)
                .testTag(ProfileTags.BACK),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = PrivacyIcons.back,
                contentDescription = stringResource(R.string.profile_back),
                tint = MsgrColors.text,
                modifier = Modifier.size(MsgrDimens.backGlyphSize),
            )
        }
        Text(
            text = stringResource(R.string.profile_title),
            style = MsgrTypography.screenTitle,
            color = MsgrColors.text,
            modifier = Modifier.semantics { heading() },
        )
    }
}
