# MSGR-27.11-ANDROID — Blue accent palette and two-tone fade on accent fills

## Design of record

`design/msgr/DesignSystem.dc.html` (claude.ai artifact JFYEPyG36XYffcSr2oavRU). Its `.theme-root` blocks give the
tokens; `--accent-fade: linear-gradient(135deg, var(--accent-1) 0%, var(--accent-2) 100%)` is the fill.

| token | dark | light |
| --- | --- | --- |
| accent | #7DBDF8 | #185A98 |
| accent1 | #A3D1FA | #8CC4F7 |
| accent2 | #509BE6 | #4C99E6 |
| onAccent | #061A2E | #04213D |
| onAccentMuted | #0E2A47 | #0E2A47 |
| accentSoft | #14263A | #E1EFFC |
| accentHover | #C4E4FF | #154F86 |

## What changed

- `ui/theme/Colors.kt` / `ColorsLight.kt`: the blue family above as `MsgrPalette` tokens (+ `MsgrColors` getters).
  The old green soft tints and alphas are no longer literals: `avatarTile`, `timerSelectedRow` (so `tierSelected`,
  `addMembersPill`) and the stories `storiesTintGreen` are `accentSoft`; `quoteOnAccent` is onAccent at 0x1F;
  `chipMenuRing` is the flat accent at 0x73. `MsgrSwitchColors.trackOn` is gone (an on track is the fade).
- `ui/theme/AccentFill.kt` (new): the ONE fade — `accentFillStops`, `accentFillOffsets` (CSS 135deg geometry: the
  line through the centre whose ends put the top-start corner at exactly 0 % and the bottom-end corner at 100 %,
  mirrored under RTL), `AccentFillBrush` (size-aware `ShaderBrush`), `accentFillBrush(progress)` (stops lerped from
  the surface for MSGR-21.1's sent-bubble entrance), `accentFillOr`, `accentButtonColors` + `Modifier.accentFill`
  (Material buttons: transparent container over the fade, disabled keeps its flat colours, size untouched) and
  `MsgrSwitchVisual` (the Privacy switch drawing, now shared).
- Fill sites moved to the fade: shared Backups/Restore `PrimaryButton`, every accent Material button (registration,
  app lock x2, New group, Find contacts, Profile save, Safety number scan, Username, request Accept, safety-number
  Accept), the New-message FAB (fade drawn as the 56dp content so the elevation shadow stays beneath), unread badge,
  selected folder chip, new-messages pill, sent text/attachment bubbles, voice play button, composer send/mic,
  attachment-sheet Send, folder/nickname sheet Save, Add-members primary, call Answer, return-to-call banner, stories
  "+" badge, username QR card, checked boxes (Add members + New group, now the same drawn box), the selected timer
  radio, and every on switch (Privacy rows, group invite approval, view-once — the two Material `Switch`es became
  the shared drawn switch on their already-toggleable rows).
- Kept flat (AC4/AC6): the voice waveform's played bars (3dp wide, `MsgrDimens.waveformBarWidth`), the in-app
  banner's timer line (`MsgrDimens.bannerTimerHeight`), and every text, icon, link, ring, active-tab, cursor and
  focus-outline use.

## Decisions

- **"Old fade and soft variants"** = the derived green tints the app shipped (avatarTile, timerSelectedRow,
  storiesTintGreen, quote/ring alphas, the old onAccent/onAccentMuted). They now derive from the blue family.
- **#4A6A00** never existed in this codebase; the shipped light accent was `0xFF3F6B00`. The AC3 search covers both.
- **Post button**: out of scope. The ticket says Android has no story composer yet and that MSGR-23.8-ANDROID builds
  its Post button. AC1's primary button is "any screen's PrimaryButton", and AccentFadeTest proves it on the shared
  Backups/Restore `PrimaryButton`, which that Post button must reuse.
- QR polarity: dark-mode modules are now navy (#061A2E) on the light text tile — still dark on light.

## AC3 — source search (no green value)

```
grep -rn -i -E 'C8F169|3F6B00|4A6A00|2B3A1C|1F2A14|2E3D0A|111A00|D9E8C2|E3EFD0|EAF3DB' app/src core/src
```
Result: no output (exit 1).

## AC4 — remaining flat-accent fills

```
grep -rn -E 'background\([^)]*MsgrColors\.accent\b|containerColor = MsgrColors\.accent|MsgrColors\.accent else|checkedColor|checkedTrackColor|drawRect\(accent' app/src/main
```
Every remaining hit is classified:
- fills, all ≤4dp progress/timer: `VoiceBubble.kt` waveform played bars (3dp), `InAppBannerCard.kt` timer line.
- progress indicators coloured with the flat accent (each ≤4dp; none is a filled surface): `FindContactsScreen.kt`
  `LinearProgressIndicator` (Material's 4dp track), and the `CircularProgressIndicator` spinners in
  `SafetyNumberScreen.kt`, `SharePickerSheet.kt` and `BackupsStatus.kt` (Material's 4dp stroke).
- Re-run on the final tree (also `grep -rn -E '[a-z]\.accent\b' app/src/main/kotlin/app/msgr/android/ui
  --exclude-dir=theme`): every other hit is `Text`/`Icon` ink, a `cursorBrush`, a `.border(...)` ring or outline, the
  shell's selected tab (`MsgrNavHost.kt` selectedIcon/TextColor), the quote rule's lerp inside a sent bubble, or an
  outlined button's `contentColor`.
- not fills (AC6 flat uses): text/icon tints (ChatRow time, ContactProfileScreen, PrivacyScreen, ProfileScreen,
  GroupInfoSections member initials, CallTiles initials, AttachmentBubbles view-once ink, BackupsScreen tier label,
  SafetyNumberScreen match icon), borders/rings/focus outlines (NicknameSheet focused field, CodeScreen active box,
  StoriesAvatar ring, CallTiles speaking ring, BackupsScreen selected tier border, TimerScreen radio ring).

## Tests

- JVM `MsgrColorsTest`: both palettes' accent family = spec hex (AC6), the derived tints follow it (AC3), the AC2
  matrix (onAccent/onAccentMuted on accent1 and accent2, accent on background, ≥4.5:1, both themes — all pass with
  the specified hexes, so no spec defect), the old white light ink failing on the fade (AC2 boundary), and
  `materialColorScheme(palette).primary == accent`, `.onPrimary == onAccent` (AC6).
- JVM `AccentFillTest`: stops, entrance lerp endpoints, LTR corner fractions 0/1 at top-left/bottom-right and the 45deg
  direction, RTL mirrored (top-right 0, bottom-left 1, top-left not 0).
- Instrumented `AccentFadeTest` (new): primary button / sent bubble / unread badge in dark and light — top-start and
  bottom-end side samples equal to the fade computed from the tokens and nearer their own stop (AC1); onAccent label,
  onAccentMuted timestamp; RTL mirrored (AC5); shared primary 52dp and a converted Material button MinTouchTarget tall
  and full width, still drawing the fade (AC5); link, active tab and key-field outline exactly the flat accent with no
  stop pixel (AC6). PNGs `ac1-*`, `ac5-rtl-*`, `ac6-*` via `saveScreenshot`.
- Acceptance repair round 1 (AC1 corners, AC5 touch target): `AccentFadeTest.assertFade` also extrapolates the
  corner colours from the rendered pixels alone. A 135deg fade's colour is linear in (x + y) from the top-start
  corner, mirrored under RTL. The two fill samples fix that line per channel. At 0 it must equal accent1, and at
  w + h (the bottom-end corner) accent2, within 8 per channel. The rounded corners are clipped, so they cannot be read
  directly. This runs for the primary button, sent bubble and unread badge in both themes, and for the RTL cases. New
  instrumented `AccentFadeTouchTargetTest` checks, in both themes, that the shared primary (52dp), registration, the
  New-message FAB (56dp), request Accept, safety-number Accept, Profile Save and Find contacts Allow keep their layout
  height constant. It also checks their touch height with `assertTouchHeightIsEqualTo(max(height, 48dp))`, which reads
  the semantics node's touch bounds, i.e. 48dp for the 44dp Material buttons. The FAB's touch width is checked at
  56dp. Padding stays covered by `convertedButtonsKeepTheirMeasuredSizeAndTouchTarget`.
- Updated for the fade: `RestoreScreenTest`, `BackupsScreenTest`, `ConversationNewestArrivalTest`,
  `ConversationEmojiBubbleTest`, `ConversationMessageInkTest` (fill expected = the fade at the sampled pixel,
  `ButtonTestSupport.fadeArgb`); `ChatListTypingTest` comments.

## Commands and results

- `./gradlew :app:testDebugUnitTest --tests 'app.msgr.android.ui.theme.*'` — green.
- `./gradlew :app:detekt :app:ktlintCheck :app:lintDebug :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin` — green.
- Pre-fix red (observed, 2026-12-01, mutant run then restored): the working tree was temporarily set back to the
  shipped greens (`DarkPalette.accent = 0xFFC8F169`, `LightPalette.accent = 0xFF3F6B00`), `accentFillStops` to the
  single flat accent (the pre-change fill), and `accentFillOffsets`' RTL branch to the LTR line (an unmirrored fade).
  `./gradlew --console=plain :app:testDebugUnitTest --tests 'app.msgr.android.ui.theme.*'` → 39 tests, 6 failed,
  BUILD FAILED: AccentFillTest `the fade runs from accent1 to accent2 in both themes` (:15), `an entering fill starts
  from the flat surface and ends on the fade` (:23), `right to left the line is mirrored…` (:40); MsgrColorsTest
  `every accent family token equals its design system hex in both themes` (:214), `every dark palette value equals
  its canvas hex byte for byte` (:76), `…equals the Color built from its canvas hex` (:84). The mutants were then
  reverted (the files match the staged tree again) and the same command is green (below). The instrumented
  corner-sample reds stay reasoned: on one flat accent both samples are equal, so they cannot be nearer opposite stops.
- `./gradlew :app:testDebugUnitTest` and `:app:testReleaseUnitTest` (whole app JVM suites) — green.
- `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.RestoreScreenTest`
  — 4/4 green (the shared primary's fill pixel equals the computed fade), force-stop finalizer green.
- `... class=app.msgr.android.AccentFadeTest` (first run) — 5/6 green: AC1 primary/bubble/badge both themes, AC5 RTL,
  ink and measured sizes, AC6 link and active tab. The key-field outline case was red because it sampled inside the
  field's padding (the tag sits after `.padding`, background pixel #FF0F1315); repaired to sample the outline on the
  root capture at the padding's width out from the tagged bounds.
- `... class=AccentFadeTest,BackupsScreenTest,ConversationEmojiBubbleTest,ConversationMessageInkTest,ConversationNewestArrivalTest`
  after the repair — 38 tests, 0 failures, 0 errors (exit 0), force-stop finalizer green.
- Repair round 1: `./gradlew :app:compileDebugAndroidTestKotlin ktlintCheck` passed.
  `mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.AccentFadeTest,app.msgr.android.AccentFadeTouchTargetTest`
  finished 7 tests on mediumPhoneApi35_0 with 0 failed and 0 skipped. That run was stopped by the session's
  background time limit during the unrelated `:app:forceStopRelaunch` finalizer, after both force-stop proofs had
  printed OK.
- After the mutant revert (2026-12-01): `./gradlew --console=plain :app:testDebugUnitTest --tests 'app.msgr.android.ui.theme.*'
  :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:detekt :app:ktlintCheck :app:lintDebug`
  — BUILD SUCCESSFUL. AC3 grep re-run on the final tree: no output.
- The full instrumented phase is the lane gate's.

The real-device visual check is pending in docs/manual-tests.md.
