package app.msgr.android.ui.privacy

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import app.msgr.android.ui.theme.DISABLED_CONTENT_ALPHA
import app.msgr.android.ui.theme.MsgrColors
import app.msgr.android.ui.theme.MsgrDimens
import app.msgr.android.ui.theme.MsgrSwitchColors
import app.msgr.android.ui.theme.MsgrTypography
import java.util.Locale

// The settings rows of the Privacy artboard (MSGR-3.8-ANDROID). Every row is ONE merged semantics node at least 52dp
// tall, so the 44dp touch-target floor holds for the row a test or TalkBack finds by its label.

/**
 * A section header: drawn uppercase at 32dp, but its semantics carry the sentence-case label as a heading, so
 * TalkBack reads "How people reach you" rather than spelling out capitals.
 */
@Composable
internal fun SectionHeader(label: String) {
    Box(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.sectionHeaderHeight)
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .clearAndSetSemantics {
                text = AnnotatedString(label)
                heading()
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = label.uppercase(Locale.getDefault()),
            style = MsgrTypography.sectionHeader,
            color = MsgrColors.muted,
        )
    }
}

/**
 * A label with a muted value on the right and an optional chevron; tappable when [onClick] is set, otherwise a
 * value-only row (its destination is a later ticket). [caption] adds a muted second line under the label. A tappable
 * row with [enabled] false keeps its click action but is semantically disabled and drawn at [DISABLED_CONTENT_ALPHA]
 * (MSGR-11.15-ANDROID), so a row that cannot be used right now looks it.
 */
// detekt LongParameterList: a Compose row API — each parameter is one independent visual input with a default.
@Suppress("LongParameterList")
@Composable
internal fun ValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueStyle: TextStyle = MsgrTypography.body,
    valueColor: Color = MsgrColors.muted,
    chevron: Boolean = false,
    caption: String? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    val interaction =
        if (onClick != null) {
            Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        } else {
            Modifier.semantics(mergeDescendants = true) {}
        }
    Row(
        modifier =
        modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.settingsRowHeight)
            .then(interaction)
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .then(if (caption != null) Modifier.padding(vertical = MsgrDimens.rowCaptionVerticalPadding) else Modifier)
            .alpha(if (enabled) 1f else DISABLED_CONTENT_ALPHA),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.settingsRowGap),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, style = MsgrTypography.body, color = MsgrColors.text)
            if (caption != null) {
                Text(
                    text = caption,
                    style = MsgrTypography.caption,
                    color = MsgrColors.muted,
                    modifier = Modifier.padding(top = MsgrDimens.rowCaptionGap),
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MsgrDimens.rowValueGap),
        ) {
            Text(text = value, style = valueStyle, color = valueColor)
            if (chevron) {
                Icon(
                    imageVector = PrivacyIcons.chevron,
                    contentDescription = null,
                    tint = MsgrColors.muted,
                    modifier = Modifier.size(MsgrDimens.rowChevronSize),
                )
            }
        }
    }
}

/** A label and a chevron that opens another screen (the Settings tab's "Privacy" entry). */
@Composable
internal fun NavRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
        modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.settingsRowHeight)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = MsgrDimens.screenHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = MsgrTypography.body, color = MsgrColors.text)
        Icon(
            imageVector = PrivacyIcons.chevron,
            contentDescription = null,
            tint = MsgrColors.muted,
            modifier = Modifier.size(MsgrDimens.rowChevronSize),
        )
    }
}

/**
 * A [ValueRow] whose tap opens a menu of [options]; picking one calls [onSelect]. Used for "Who can see my number"
 * and "Who can find me by number".
 */
// detekt LongParameterList: a Compose row API — each parameter is one independent visual input.
@Suppress("LongParameterList")
@Composable
internal fun <T> ChooserRow(
    label: String,
    selected: T,
    options: List<Pair<T, String>>,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    caption: String? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        ValueRow(
            label = label,
            value = options.firstOrNull { it.first == selected }?.second.orEmpty(),
            caption = caption,
            onClick = { expanded = true },
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = MsgrColors.surface2,
        ) {
            options.forEach { (option, text) ->
                DropdownMenuItem(
                    text = { Text(text = text, style = MsgrTypography.body, color = MsgrColors.text) },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

/**
 * A label and the artboard's 48x28 switch. The whole 52dp row is the toggle (Role.Switch), so the touch target and
 * the node TalkBack announces are the row, not the small track. While [enabled] is false the label and switch are
 * drawn at [DISABLED_CONTENT_ALPHA] (MSGR-11.15-ANDROID); the touch target and semantics are unchanged. [caption]
 * adds a muted second line under the label with [ValueRow]'s caption treatment (MSGR-20.4-ANDROID's In-app sounds).
 */
// detekt LongParameterList: a Compose row API — each parameter is one independent visual input with a default.
@Suppress("LongParameterList")
@Composable
internal fun SwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    caption: String? = null,
) {
    Row(
        modifier =
        modifier
            .fillMaxWidth()
            .heightIn(min = MsgrDimens.settingsRowHeight)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = MsgrDimens.screenHorizontalPadding)
            .then(if (caption != null) Modifier.padding(vertical = MsgrDimens.rowCaptionVerticalPadding) else Modifier)
            .alpha(if (enabled) 1f else DISABLED_CONTENT_ALPHA),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MsgrDimens.settingsRowGap),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, style = MsgrTypography.body, color = MsgrColors.text)
            if (caption != null) {
                Text(
                    text = caption,
                    style = MsgrTypography.caption,
                    color = MsgrColors.muted,
                    modifier = Modifier.padding(top = MsgrDimens.rowCaptionGap),
                )
            }
        }
        Box(
            modifier = Modifier.size(MsgrDimens.switchTouchWidth, MsgrDimens.switchTouchHeight),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier =
                Modifier
                    .size(MsgrDimens.switchTrackWidth, MsgrDimens.switchTrackHeight)
                    .background(if (checked) MsgrSwitchColors.trackOn else MsgrSwitchColors.trackOff, CircleShape)
                    .padding(MsgrDimens.switchTrackPadding),
                contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Box(
                    modifier =
                    Modifier
                        .size(MsgrDimens.switchKnobSize)
                        .background(if (checked) MsgrSwitchColors.knobOn else MsgrSwitchColors.knobOff, CircleShape),
                )
            }
        }
    }
}

/**
 * A muted one-line notice (an unavailable screen lock, a failed registration-lock call), pinned below the scrolling
 * rows so it is always on screen right under the Device and Account rows that raise it (MSGR-11.15-ANDROID).
 */
@Composable
internal fun PrivacyNotice(text: String) {
    Text(
        text = text,
        style = MsgrTypography.caption,
        color = MsgrColors.muted,
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MsgrDimens.screenHorizontalPadding, vertical = MsgrDimens.rowCaptionVerticalPadding)
            // Polite live region: TalkBack announces the notice when it appears; it is pinned below the scrolling rows,
            // so it is always visible too.
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(PrivacyTags.NOTICE),
    )
}

/** The Privacy artboard's glyphs (24-unit viewport, 1.8 stroke), tinted by the Icon's color like ChatListIcons. */
internal object PrivacyIcons {
    /** The header's back chevron. */
    val back: ImageVector = stroke("back", MsgrDimens.backGlyphSize, "M15 5l-7 7 7 7")

    /** A row's trailing chevron. */
    val chevron: ImageVector = stroke("row_chevron", MsgrDimens.rowChevronSize, "M9 5l7 7-7 7")

    private const val UNITS = 24f
    private const val STROKE = 1.8f

    private fun stroke(
        name: String,
        size: Dp,
        path: String,
    ): ImageVector = ImageVector
        .Builder(name, size, size, UNITS, UNITS)
        .addPath(
            pathData = addPathNodes(path),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = STROKE,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()
}
