package app.msgr.android.ui.stories

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import app.msgr.android.R
import app.msgr.android.ui.theme.MsgrTypography
import app.msgr.android.ui.theme.StoryViewerDimens
import app.msgr.android.ui.theme.pressFill
import app.msgr.android.ui.theme.pressRaised
import app.msgr.core.conversation.MessageLinks
import app.msgr.core.stories.StoredStory
import java.net.URI
import java.net.URISyntaxException

/** Centred text or fit-centred in-memory media; the parent stage owns its description and gesture actions. */
@Composable
internal fun StoryViewerContent(
    story: StoredStory,
    media: StoryViewerMedia,
    modifier: Modifier,
    video: @Composable (Modifier) -> Unit,
) {
    val d = StoryViewerDimens
    val colors = d.colors
    val text = story.text
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        when {
            text != null -> Text(
                text.body,
                modifier = Modifier.padding(horizontal = d.contentSide),
                style = d.textStyle(text.font),
                color = d.storyTextInk,
                textAlign = TextAlign.Center,
                onTextLayout = { StoryViewerProbe.textLayout(text.font, it) },
            )
            media is StoryViewerMedia.Photo -> Image(
                media.bitmap,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().weight(1f).testTag(StoryViewerTags.PHOTO),
            )
            media == StoryViewerMedia.Video -> Box(Modifier.fillMaxWidth().weight(1f)) { video(Modifier.fillMaxSize()) }
            // MSGR-11.184-ANDROID: a photo or video still downloading shows an indicator, not a blank stage.
            media == StoryViewerMedia.Loading -> CircularProgressIndicator(
                modifier = Modifier.size(d.loading),
                color = colors.loadingArc,
                strokeWidth = d.loadingStroke,
                trackColor = colors.loadingTrack,
            )
            media == StoryViewerMedia.Failed -> Text(
                stringResource(R.string.story_viewer_failed),
                style = MsgrTypography.body,
                color = colors.ink,
                modifier = Modifier.testTag(StoryViewerTags.FAILURE),
            )
        }
        story.caption?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.height(d.captionGap))
            Text(
                it,
                style = d.captionStyle,
                // Over a text story's own colour the caption keeps that story's ink; otherwise the theme's.
                color = if (text != null) d.storyCaptionInk else colors.caption,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = d.contentSide),
            )
        }
    }
}

/** Confirm the host before opening the ORIGINAL allowed URL. The chip consumes its own click, never a stage tap. */
@Composable
internal fun StoryViewerLink(url: String, onModal: (Boolean) -> Unit, modifier: Modifier) {
    val host = remember(url) { storyLinkHost(url) } ?: return
    val handler = LocalUriHandler.current
    var confirming by remember(url) { mutableStateOf(false) }
    val currentOnModal by rememberUpdatedState(onModal)
    DisposableEffect(url) {
        onDispose {
            // Expiry can replace the URL or remove the chip without an explicit dialog dismissal.
            if (confirming) currentOnModal(false)
        }
    }
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(StoryViewerDimens.linkRadius)
    val colors = StoryViewerDimens.colors
    TextButton(
        modifier = modifier
            // MSGR-27.2-ANDROID: the chip's fill is a press surface (grows 1dp while held).
            .pressFill(SolidColor(colors.linkFill), shape)
            .border(StoryViewerDimens.linkBorder, colors.linkOutline, shape)
            .testTag(StoryViewerTags.LINK),
        onClick = {
            confirming = true
            onModal(true)
        },
        shape = shape,
        contentPadding = PaddingValues(horizontal = StoryViewerDimens.linkSide),
    ) {
        Text(host, color = colors.ink, style = MsgrTypography.bodyStrong)
    }
    if (confirming) {
        val dismiss = {
            confirming = false
            onModal(false)
        }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.story_viewer_open_host, host)) },
            confirmButton = {
                TextButton(modifier = Modifier.pressRaised(), onClick = {
                    dismiss()
                    // A removed browser or unsupported handler is a local open failure, never a viewer crash.
                    try {
                        handler.openUri(url)
                    } catch (_: IllegalArgumentException) {
                        app.msgr.android.log.MsgrLogger.warn("msgr.stories", "story_link_open_failed")
                    }
                }) { Text(stringResource(R.string.story_viewer_open)) }
            },
            dismissButton = {
                TextButton(onClick = dismiss, modifier = Modifier.pressRaised()) {
                    Text(stringResource(R.string.story_viewer_cancel))
                }
            },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        )
    }
}

/**
 * The chip's host, or null (no chip) for a link that is not an openable https URL. MessageLinks accepts characters
 * java.net.URI refuses (`%zz`, `[`); a contact's story must never crash the viewer, so an unparseable URL is no chip.
 */
internal fun storyLinkHost(url: String): String? {
    if (!MessageLinks.isOpenable(url) || !url.startsWith("https://")) return null
    return try {
        URI(url).host
    } catch (_: URISyntaxException) {
        null
    }
}
