package app.msgr.android.ui.stories

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.msgr.android.R
import app.msgr.android.ui.theme.DISABLED_CONTENT_ALPHA
import app.msgr.android.ui.theme.MinTouchTarget
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.StoryComposeDimens
import app.msgr.android.ui.theme.accentFillBrush
import app.msgr.android.ui.theme.pressFill
import app.msgr.core.content.StoryFont
import app.msgr.core.stories.Audience
import app.msgr.core.stories.SendToRow
import app.msgr.core.stories.StoryComposeRules
import app.msgr.core.stories.StoryComposeTab
import app.msgr.core.stories.StoryLinkError

/** What the New story screen draws (MSGR-23.8-ANDROID), as plain values. */
internal data class StoryComposeUi(
    val tab: StoryComposeTab,
    val text: String,
    val swatchHex: String,
    val font: StoryFont,
    val link: String?,
    val photo: ImageBitmap?,
    val hasMedia: Boolean,
    val caption: String,
    val rows: List<SendToRow>,
    val selected: Audience,
    val posting: Boolean,
    val failed: Boolean,
    val videoTooLong: Boolean,
    val canPost: Boolean,
    val confirmingDiscard: Boolean,
)

/** What its controls do. */
// detekt TooManyFunctions: one door per control on the artboard, so the stateless screen never holds the state itself.
@Suppress("TooManyFunctions")
internal interface StoryComposeActions {
    fun onCancel()

    fun onDiscard()

    fun onKeepEditing()

    fun onTab(tab: StoryComposeTab)

    fun onText(text: String)

    fun onFont()

    fun onSetLink(input: String): StoryLinkError?

    fun onRemoveLink()

    fun onSwatch(hex: String)

    fun onCaption(caption: String)

    fun onPickMedia()

    fun onAudience(audience: Audience)

    fun onNewList()

    fun onPost()
}

/**
 * The New story screen (MSGR-23.8-ANDROID, design/msgr/StoryCompose.dc.html): header with Cancel and the Text / Photo /
 * Video tabs, the 440 dp canvas, the six background swatches, the "Send to" card and the Post footer. Stateless; every
 * value is [StoryComposeDimens]'. [videoPreview] draws the picked clip in the Video tab's canvas.
 */
@Composable
internal fun StoryComposeScreen(
    ui: StoryComposeUi,
    actions: StoryComposeActions,
    videoPreview: @Composable () -> Unit = {},
) {
    BoxWithConstraints(Modifier.fillMaxSize().background(MsgrColors.background).testTag(StoryComposeTags.SCREEN)) {
        val available = maxHeight
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState()),
        ) {
            Column(
                Modifier.fillMaxWidth().heightIn(min = available),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    StoryComposeHeader(ui.tab, actions)
                    StoryComposeCanvas(ui, actions, videoPreview)
                    if (ui.tab == StoryComposeTab.Text) Swatches(ui.swatchHex, actions::onSwatch)
                    SendToCard(ui.rows, ui.selected, actions)
                }
                StoryComposeFooter(ui, actions)
            }
        }
        if (ui.confirmingDiscard) DiscardDialog(actions::onDiscard, actions::onKeepEditing)
    }
}

@Composable
private fun StoryComposeHeader(
    tab: StoryComposeTab,
    actions: StoryComposeActions,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = StoryComposeDimens.headerHeight)
            .padding(horizontal = StoryComposeDimens.headerSide),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val cancel = stringResource(R.string.story_compose_cancel)
        Box(
            Modifier
                .size(StoryComposeDimens.cancelSize)
                .semantics {
                    contentDescription = cancel
                    role = Role.Button
                }
                .clickable(onClick = actions::onCancel)
                .testTag(StoryComposeTags.CANCEL),
            contentAlignment = Alignment.Center,
        ) {
            Icon(StoryComposeIcons.close, contentDescription = null, tint = MsgrColors.text)
        }
        Row(
            Modifier
                .background(MsgrColors.surface, RoundedCornerShape(StoryComposeDimens.tabsRadius))
                .padding(StoryComposeDimens.tabsPadding)
                .selectableGroup(),
        ) {
            StoryComposeTab.entries.forEach { entry ->
                Tab(entry, selected = entry == tab) { actions.onTab(entry) }
            }
        }
        Spacer(Modifier.width(StoryComposeDimens.cancelSize))
    }
}

@Composable
private fun Tab(
    tab: StoryComposeTab,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val label =
        stringResource(
            when (tab) {
                StoryComposeTab.Text -> R.string.story_compose_tab_text
                StoryComposeTab.Photo -> R.string.story_compose_tab_photo
                StoryComposeTab.Video -> R.string.story_compose_tab_video
            },
        )
    val shape = RoundedCornerShape(StoryComposeDimens.tabSelectedRadius)
    Box(
        Modifier
            .heightIn(min = MinTouchTarget)
            .background(if (selected) MsgrColors.raised else MsgrColors.surface, shape)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(
                horizontal = StoryComposeDimens.tabPaddingHorizontal,
                vertical = StoryComposeDimens.tabPaddingVertical,
            )
            .testTag(StoryComposeTags.tab(tab.token)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = StoryComposeDimens.tabStyle,
            color = if (selected) MsgrColors.text else MsgrColors.muted,
        )
    }
}

/** The six swatches as one radio group; each is a 44 dp target around the artboard's 32 dp tile. */
@Composable
private fun Swatches(
    selectedHex: String,
    onSelect: (String) -> Unit,
) {
    val label = stringResource(R.string.story_compose_background)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = StoryComposeDimens.swatchTop)
            .selectableGroup()
            .semantics { contentDescription = label }
            .testTag(StoryComposeTags.SWATCHES),
        horizontalArrangement = Arrangement.Center,
    ) {
        StoryComposeRules.SWATCHES.forEach { swatch ->
            Swatch(swatch.name, swatch.hex, selected = swatch.hex == selectedHex) { onSelect(swatch.hex) }
        }
    }
}

@Composable
private fun Swatch(
    name: String,
    hex: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val label = swatchLabel(name)
    val ring = MsgrColors.accent
    val gap = MsgrColors.background
    Box(
        Modifier
            .size(MinTouchTarget)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .semantics { contentDescription = label }
            .testTag(StoryComposeTags.swatch(name)),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(StoryComposeDimens.swatchSize)
                .swatchRing(selected, ring, gap)
                .background(parseHex(hex), RoundedCornerShape(StoryComposeDimens.swatchRadius)),
        )
    }
}

@Composable
private fun swatchLabel(name: String): String = stringResource(
    when (name) {
        "Moss" -> R.string.story_compose_swatch_moss
        "Ocean" -> R.string.story_compose_swatch_ocean
        "Plum" -> R.string.story_compose_swatch_plum
        "Clay" -> R.string.story_compose_swatch_clay
        "Ink" -> R.string.story_compose_swatch_ink
        else -> R.string.story_compose_swatch_rose
    },
)

@Composable
private fun StoryComposeFooter(
    ui: StoryComposeUi,
    actions: StoryComposeActions,
) {
    Column {
        if (ui.failed) {
            Text(
                stringResource(R.string.story_compose_post_failed),
                style = StoryComposeDimens.footerStyle,
                color = MsgrColors.warn,
                modifier = Modifier
                    .padding(horizontal = StoryComposeDimens.cardMargin, vertical = StoryComposeDimens.cardHeaderBottom)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag(StoryComposeTags.POST_FAILED),
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(
                    start = StoryComposeDimens.canvasMargin,
                    end = StoryComposeDimens.canvasMargin,
                    top = StoryComposeDimens.cardTop,
                    bottom = StoryComposeDimens.footerBottom,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(StoryComposeDimens.footerGap),
        ) {
            Text(
                stringResource(R.string.story_compose_footer),
                style = StoryComposeDimens.footerStyle,
                color = MsgrColors.muted,
                modifier = Modifier.weight(1f),
            )
            PostButton(ui.canPost, ui.posting, actions::onPost)
        }
    }
}

/** Post: 48 dp, the shared accent fade, the arrow after the label; a progress ring while posting. */
@Composable
private fun PostButton(
    enabled: Boolean,
    posting: Boolean,
    onPost: () -> Unit,
) {
    val label = stringResource(R.string.story_compose_post)
    val shape = RoundedCornerShape(StoryComposeDimens.postRadius)
    Row(
        Modifier
            .height(StoryComposeDimens.postHeight)
            .alpha(if (enabled || posting) 1f else DISABLED_CONTENT_ALPHA)
            .pressFill(accentFillBrush(), shape, enabled = enabled)
            .clickable(enabled = enabled, role = Role.Button, onClick = onPost)
            .padding(horizontal = StoryComposeDimens.postSide)
            .testTag(StoryComposeTags.POST),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(StoryComposeDimens.postGap),
    ) {
        if (posting) {
            val description = stringResource(R.string.story_compose_posting)
            CircularProgressIndicator(
                Modifier.size(StoryComposeDimens.postGlyph).semantics { contentDescription = description },
                color = MsgrColors.onAccent,
                strokeWidth = 2.dp,
            )
        }
        Text(label, style = StoryComposeDimens.postStyle, color = MsgrColors.onAccent, textAlign = TextAlign.Center)
        Icon(StoryComposeIcons.arrow, contentDescription = null, tint = MsgrColors.onAccent)
    }
}

/** The card's rows: My story, each custom list, each group, then "New custom list". */
@Composable
private fun SendToCard(
    rows: List<SendToRow>,
    selected: Audience,
    actions: StoryComposeActions,
) {
    Column(
        Modifier
            .padding(
                start = StoryComposeDimens.cardMargin,
                end = StoryComposeDimens.cardMargin,
                top = StoryComposeDimens.cardTop,
            )
            .fillMaxWidth()
            .background(MsgrColors.surface, RoundedCornerShape(StoryComposeDimens.cardRadius))
            .testTag(StoryComposeTags.SEND_TO),
    ) {
        Text(
            stringResource(R.string.story_compose_send_to).uppercase(),
            style = StoryComposeDimens.cardHeaderStyle,
            color = MsgrColors.muted,
            modifier = Modifier.padding(
                start = StoryComposeDimens.cardHeaderSide,
                end = StoryComposeDimens.cardHeaderSide,
                top = StoryComposeDimens.cardHeaderTop,
                bottom = StoryComposeDimens.cardHeaderBottom,
            ),
        )
        Column(Modifier.selectableGroup()) {
            rows.forEach { row ->
                AudienceRow(row, selected = row.audience == selected) { actions.onAudience(row.audience) }
            }
        }
        NewListRow(actions::onNewList)
    }
}
