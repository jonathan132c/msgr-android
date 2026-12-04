package app.msgr.android.ui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// The verified badge (MSGR-30.2-ANDROID), ported from the Main artboard (design/msgr/Main.dc.html, the verified
// contact's avatar):
//   <svg width="18" height="18" viewBox="0 0 24 24"
//     style="position:absolute; right:-5px; bottom:-5px; overflow:visible">
//     <path d="M10.49 1.74Q12.00 0.80 …Z" fill="url(#vfade)" stroke="var(--bg)" stroke-width="3"
//       paint-order="stroke"/>
//     <path d="M7.6 12.3l3 3 5.8-6.2" fill="none" stroke="var(--on-accent)" stroke-width="2.4" stroke-linecap="round"
//       stroke-linejoin="round"/>
//   </svg>
// on a 48px avatar tile, with #vfade = accent-1 → accent-2 from (0,0) to (1,1). Split out of MsgrDimens.kt for the
// file-size cap (StoriesDimens.kt's pattern): extension properties of the same MsgrDimens object, so this file is the
// only place the badge's values live.

/** The badge on the 48dp chat-list avatar: 18dp, its bottom-end 5dp outside the avatar's edge. */
val MsgrDimens.verifiedBadgeSize: Dp get() = BADGE
val MsgrDimens.verifiedBadgeOffset: Dp get() = OFFSET

/** The badge on a tile of [tile] edge (contact pickers): the artboard's 18/48 size and 5/48 overhang, scaled. */
fun MsgrDimens.verifiedBadgeSizeOn(tile: Dp): Dp = tile * (BADGE / AVATAR)

fun MsgrDimens.verifiedBadgeOffsetOn(tile: Dp): Dp = tile * (OFFSET / AVATAR)

/** The artboard's 24-unit viewBox; the ring and check strokes are fractions of it, so they scale with the badge. */
internal const val VERIFIED_BADGE_UNITS = 24f

/** The ring in the background colour: a 3-unit stroke painted under the fill, so 1.5 units show outside the seal. */
internal const val VERIFIED_BADGE_RING = 3f

/** The on-accent checkmark: 2.4 units, round caps and joins. */
internal const val VERIFIED_BADGE_CHECK = 2.4f

/** The ten-lobe scalloped seal, verbatim from the artboard. */
internal const val VERIFIED_BADGE_SEAL =
    "M10.49 1.74Q12.00 0.80 13.51 1.74Q15.03 2.68 16.81 2.81Q18.58 2.94 19.26 4.59Q19.93 6.24 21.29 7.39" +
        "Q22.65 8.54 22.23 10.27Q21.80 12.00 22.23 13.73Q22.65 15.46 21.29 16.61Q19.93 17.76 19.26 19.41" +
        "Q18.58 21.06 16.81 21.19Q15.03 21.32 13.51 22.26Q12.00 23.20 10.49 22.26Q8.97 21.32 7.19 21.19" +
        "Q5.42 21.06 4.74 19.41Q4.07 17.76 2.71 16.61Q1.35 15.46 1.77 13.73Q2.20 12.00 1.77 10.27" +
        "Q1.35 8.54 2.71 7.39Q4.07 6.24 4.74 4.59Q5.42 2.94 7.19 2.81Q8.97 2.68 10.49 1.74Z"

/** The checkmark, verbatim from the artboard. */
internal const val VERIFIED_BADGE_TICK = "M7.6 12.3l3 3 5.8-6.2"

private val BADGE = 18.dp
private val OFFSET = 5.dp
private val AVATAR = 48.dp
