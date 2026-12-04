# MSGR-27.9-ANDROID — Brighter red with a two-tone fade on destructive actions

## Design of record

The ticket names `design/msgr/DesignSystem.dc.html` (claude.ai artifact JFYEPyG36XYffcSr2oavRU). Its exported
`.theme-root` blocks still carry the older coral warn set (dark --warn #FFB199, --on-warn #2A120A, --warn-soft
#3A1F18, --warn-tint #2A1A14; light #B93A10 / #FFFFFF / #FCE4DA / #FDEBE3) and no warn fade. The same export's
`design/msgr/Main.dc.html` carries exactly the ticket's values, so it is the reference used:

```
--warn:#FF6B6B --on-warn:#FFFFFF --warn-soft:#3A1A1C --warn-tint:#2A1517            (dark)
--warn:#C81E28 --on-warn:#FFFFFF --warn-soft:#FDE3E4 --warn-tint:#FDECEC            (light)
--warn-1:#DE2D35 --warn-2:#B01820
--warn-fade:linear-gradient(135deg,var(--warn-1) 0%,var(--warn-2) 100%)
```

No layout changed anywhere; every value lives in `ui/theme/` (Colors.kt, ColorsLight.kt, WarnFill.kt, Tokens.kt).

## What changed

- `ui/theme/Colors.kt` / `ColorsLight.kt`: warn, onWarn, warnSoft, warnTint, warn1, warn2 per theme (+ `MsgrColors`
  getters).
- Naming decision: the existing `warnSurface` (Username / Backups warning cards) and `destructiveSurface` (Leave
  group, Block) are the roles the old design system named --warn-tint (#2A1A14 = warnSurface) and --warn-soft
  (#3A1F18 = destructiveSurface). They are now derived getters, `warnSurface = warnTint` and
  `destructiveSurface = warnSoft`, instead of two more literals beside the new tokens. This also keeps the light
  filled-pair pin honest: the new light warn #C81E28 on the old light destructiveSurface #FADAD3 computes ~4.37:1 (under
  4.5); on warnSoft #FDE3E4 it is ~4.7:1. Dark values move by a few units (#2A1A14 → #2A1517, #3A1F18 → #3A1A1C).
- `ui/theme/Tokens.kt`: Material `onError = onWarn` in both schemes (`error = warn` was already mapped).
- `ui/theme/WarnFill.kt` (new): `warnFillStops(palette)` = [warn1, warn2] and `warnFillBrush()` = AccentFill.kt's
  `AccentFillBrush` with those stops, so the 135deg geometry and RTL mirroring are `accentFillOffsets`' (no new brush
  class, AccentFill.kt untouched).
- Fill sites (the complete inventory of flat warn fills in `app/src/main`, see AC4): CallScreen Leave and Decline
  pills, FolderSheets' Delete folder confirmation, and BackupsScreen's checked acknowledgement box (its tick moved from
  warnSurface to onWarn, as task 3 asks for icons on the fill). The acknowledgement box is not named by the ticket; it
  is converted because it is a flat warn fill and AC4 says none may remain.
- Press indication (task 4): Pill and SheetButton already draw their fill through `pressFill` (MSGR-27.2), so the
  fade inherits the shared 1dp growth; WarnFadeTest checks the Leave pill's press frame.
- Kept flat (task 3 / AC3): every warn text and icon on a normal background, incl. the folder menu's Delete folder
  (`FolderChipMenu` still passes `MsgrColors.warn`, so its `color == MsgrColors.warn` bodyStrong rule still holds).
- "Hand raised tag": does not exist on Android. `grep -rli -E "hand.?raise|raised.?hand|raise_hand|handRaise"
  app/src core/src` returns nothing (CallScreen's KDoc says the artboard's group-only Raise hand chrome was left out).

## AC2 — contrast (JVM, WarnFillTest)

White and onWarn on warn1 (~4.6:1) and warn2, flat warn on background, surface, warnSurface and destructiveSurface,
both themes, each ≥ 4.5:1 with the ratio in the message; plus the failure boundary (white on the old dark coral
#FFB199 < 4.5).

Mutant red: `DarkPalette.warn1` temporarily set to the old 0xFFFFB199, then

```
./gradlew --console=plain :app:testDebugUnitTest --tests app.msgr.android.ui.theme.WarnFillTest
WarnFillTest > every warn family token equals its design system hex in both themes() FAILED
WarnFillTest > white on both fade stops and flat warn on the background reach 4 point 5 to 1() FAILED
WarnFillTest > the fade runs from warn1 to warn2, the same in both themes() FAILED
6 tests completed, 3 failed
```

Restored: `:app:testDebugUnitTest --tests MsgrColorsTest --tests WarnFillTest --tests AccentFillTest` BUILD SUCCESSFUL
(MsgrColorsTest's ten-token count unchanged; its light filled-pair pins pass against the new light warn).

## AC1 / AC3 / task 4 — instrumented (WarnFadeTest, Gradle managed device mediumPhoneApi35, API 35)

WarnFadeTest renders the stateless CallScreen (connected: Leave; incoming: Decline), DeleteFolderSheet and
FolderChipMenu under `MsgrTheme(dark = true/false)`, and the Leave pill again under an RTL layout direction. For each
fade button it samples the top-start and bottom-end sides (half the height in from the side, a fifth of the height in
from the edge) against the fade computed from warn1/warn2 at that pixel, requires each sample to be nearer its own
stop, extrapolates the corner colours from the two samples (AccentFadeTest's recipe: the rounded corners themselves
are clipped) and checks them against #DE2D35 / #B01820, and requires a white label pixel. The folder menu's Delete
folder item must have ≥ 40 pixels exactly the theme's flat warn and no pixel of either fade stop. The held Leave pill's
press frame must be grown 1dp per side at settled progress. PNGs `ac1-leave-*`, `ac1-decline-*`, `ac1-rtl-leave-*`,
`ac1-delete-folder-*`, `ac3-folder-menu-delete-*` via `saveScreenshot`.

Pre-fix red (tokens landed, `warnFillBrush()` temporarily returning `SolidColor(MsgrColors.warn)` — exactly the flat
fill every call site drew before the switch):

```
./gradlew --console=plain mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.WarnFadeTest
WarnFadeTest > underRightToLeftTheLeavePillsFadeIsMirroredSoWarn1StaysAtTheTopStart FAILED
  dark RTL Leave top-start (140,27) #FFFF6B6B is not the warn fade's #FFD1272F
WarnFadeTest > theLeaveAndDeclinePillsAreTheWarnFadeWithWhiteTextInBothThemes FAILED
  dark Leave top-start (68,27) #FFFF6B6B is not the warn fade's #FFD1272F
WarnFadeTest > theDeleteFolderConfirmationIsTheWarnFadeWithWhiteTextInBothThemes FAILED
  dark Delete folder confirmation top-start (68,27) #FFFF6B6B is not the warn fade's #FFDA2B33
Tests 5/5 completed. (0 skipped) (3 failed)
```

The press test and the folder-menu test passed in that run: the press surface was already shared (MSGR-27.2), and
the menu draws the flat warn token, whose value is pinned (and was red before the token change) by WarnFillTest.

Post-change, the same device with the named regressions:

```
./gradlew --console=plain mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=\
app.msgr.android.WarnFadeTest,app.msgr.android.AccentFadeTest,app.msgr.android.CallScreenTest,\
app.msgr.android.BackupsScreenTest,app.msgr.android.ChatListFolderMenuTest,app.msgr.android.PressIndicationSweepTest,\
app.msgr.android.LightModeFormerlyDarkSurfacesTest,app.msgr.android.ContactProfileScreenTest,\
app.msgr.android.ChatFoldersScreenTest
Finished 63 tests on mediumPhoneApi35_0 — 63/63 completed (0 skipped) (0 failed)
force_stop_relaunch: green (build/force-stop-relaunch.json)
BUILD SUCCESSFUL in 8m 40s
```

## AC4 — source search

Before the change (fork point), the flat warn fills in `app/src/main`:

```
$ grep -rn "SolidColor(MsgrColors.warn)" app/src/main
ui/chatlist/FolderSheets.kt:61:        SheetButton(confirm, SolidColor(MsgrColors.warn), MsgrColors.onWarn, onConfirm)
ui/call/CallScreen.kt:239:        Pill(stringResource(R.string.call_leave), SolidColor(MsgrColors.warn), MsgrColors.onWarn, ...)
ui/call/CallScreen.kt:247:        Pill(stringResource(R.string.call_decline), SolidColor(MsgrColors.warn), MsgrColors.onWarn, ...)
$ grep -rn -E 'background\(.*MsgrColors\.warn' app/src/main     (the flat-warn hit)
ui/backups/BackupsScreen.kt:405:                .background(if (checked) MsgrColors.warn else Color.Transparent, box)
```

After:

```
$ grep -rn "SolidColor(MsgrColors.warn)" app/src/main
(no output)
$ grep -rn -E 'background\(.*MsgrColors\.warn' app/src/main
ui/backups/BackupsScreen.kt:396:            .background(MsgrColors.warnSurface, RoundedCornerShape(MsgrDimens.acknowledgeCorner))
ui/username/UsernameScreen.kt:336:            .background(MsgrColors.warnSurface, RoundedCornerShape(MsgrDimens.warnCardCorner))
$ grep -rn -E '(SolidColor|background|containerColor|pressFill|drawRect|drawRoundRect|drawCircle)\(?[^/]*\.warn\b' app/src/main
(no output)
```

The two remaining hits are the warning cards' warnSurface (the warn tint behind warn text), not a flat warn fill.

## Pending

The real-phone look of the fade (both themes) is not observed here; the emulator pixel proofs above are the
acceptance evidence.
