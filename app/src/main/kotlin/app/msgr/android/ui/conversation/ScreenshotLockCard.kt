package app.msgr.android.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.accentButtonColors
import app.msgr.android.ui.theme.accentFill
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.screenshotBannerHorizontalPadding
import app.msgr.android.ui.theme.screenshotBannerVerticalPadding
import app.msgr.android.ui.theme.screenshotLockButtonMinHeight
import app.msgr.android.ui.theme.screenshotLockCardCorner
import app.msgr.android.ui.theme.screenshotLockCardGap
import app.msgr.android.ui.theme.screenshotLockCardMaxWidth
import app.msgr.android.ui.theme.screenshotLockCardPadding

/**
 * The lock card (MSGR-33.9-ANDROID, part 5), drawn UNDER the conversation header in place of the message list and the
 * composer while this phone allows screenshots in a chat that requires them blocked: "Screenshots are allowed on this
 * phone", why ([peerTitle] only shares the chat with devices that block screenshots; or the group's admins do), and a
 * button that switches Block screenshots on and unlocks the chat at once. Centred in the space below the header.
 * [lock] [ScreenshotLock.Pending] draws nothing at all: msgr.db has not said yet whether the chat requires it.
 */
@Composable
internal fun ScreenshotLockCard(
    lock: ScreenshotLock,
    peerTitle: String,
    actions: ConversationActions,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize().background(MsgrColors.background), contentAlignment = Alignment.Center) {
        if (lock == ScreenshotLock.Pending) return@Box
        Column(
            modifier =
            Modifier
                .padding(MsgrDimens.screenshotLockCardPadding)
                .widthIn(max = MsgrDimens.screenshotLockCardMaxWidth)
                .fillMaxWidth()
                .background(MsgrColors.surface, RoundedCornerShape(MsgrDimens.screenshotLockCardCorner))
                .padding(MsgrDimens.screenshotLockCardPadding)
                .testTag(ConversationTags.SCREENSHOT_LOCK_CARD),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MsgrDimens.screenshotLockCardGap),
        ) {
            Text(
                text = stringResource(R.string.screenshot_lock_title),
                style = MsgrTypography.bodyStrong,
                color = MsgrColors.text,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text =
                if (lock == ScreenshotLock.Group) {
                    stringResource(R.string.screenshot_lock_group)
                } else {
                    stringResource(R.string.screenshot_lock_direct, peerTitle)
                },
                style = MsgrTypography.caption,
                color = MsgrColors.muted,
                textAlign = TextAlign.Center,
            )
            Button(
                onClick = actions::onTurnOnBlockScreenshots,
                shape = RoundedCornerShape(MsgrDimens.actionButtonCorner),
                colors = accentButtonColors(),
                modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = MsgrDimens.screenshotLockButtonMinHeight)
                    .accentFill(accentFillBrush(), RoundedCornerShape(MsgrDimens.actionButtonCorner))
                    .testTag(ConversationTags.SCREENSHOT_LOCK_BUTTON),
            ) {
                Text(text = stringResource(R.string.screenshot_lock_turn_on), style = MsgrTypography.bodyStrong)
            }
        }
    }
}

/**
 * "<Name> can't read this chat until they turn on Block screenshots." (MSGR-33.9-ANDROID, part 6 (c)): a muted line
 * directly above the composer while any of the peer's devices last reported locked. It never replaces the composer,
 * which stays composed and sends as ever.
 */
@Composable
internal fun ScreenshotPeerBanner(peerTitle: String) {
    Text(
        text = stringResource(R.string.screenshot_peer_locked_banner, peerTitle),
        style = MsgrTypography.caption,
        color = MsgrColors.muted,
        textAlign = TextAlign.Center,
        modifier =
        Modifier
            .fillMaxWidth()
            .background(MsgrColors.surface)
            .padding(
                horizontal = MsgrDimens.screenshotBannerHorizontalPadding,
                vertical = MsgrDimens.screenshotBannerVerticalPadding,
            ).testTag(ConversationTags.SCREENSHOT_BANNER),
    )
}
