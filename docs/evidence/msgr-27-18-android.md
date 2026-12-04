# MSGR-27.18-ANDROID — Neutral two-tone fade on secondary controls, received bubbles and tappable cards

## Design of record

`design/msgr/DesignSystem.dc.html` (claude.ai artifact JFYEPyG36XYffcSr2oavRU):
`.theme-root { --neutral-fade: linear-gradient(135deg, var(--neutral-1) 0%, var(--neutral-2) 100%) }`; its token
table names neutral-1/neutral-2 "Secondary control fade, start/end tone". The components panel draws it on the Cancel
button, the unselected Work/Family chips (with their `1px solid var(--line)` border) and the received bubble.
`Main.dc.html` draws it on the chat list header's Camera / More options buttons; `DesktopContactInfo.dc.html` on the
contact's Video / Voice call buttons and its secondary buttons.

| token | dark | light |
| --- | --- | --- |
| neutral1 | #283036 | #FBFCF9 |
| neutral2 | #191F22 | #E3E7DF |

## What changed

- `ui/theme/Colors.kt` / `ColorsLight.kt`: `neutral1`, `neutral2` on `MsgrPalette` + `MsgrColors` getters.
- `ui/theme/NeutralFill.kt` (new): `neutralFillStops`, `neutralFillBrush(palette, direction)` and the composable
  `neutralFillBrush()` — `AccentFillBrush` over the neutral stops, so the 135deg geometry and RTL mirror stay
  `accentFillOffsets`' (no second geometry).
- Moved to the neutral fade (drawn at rest as the `pressFill` press surface): chat list `HeaderButton` (was surface);
  unselected `FolderChip` (was no fill + `pressRaised`; border kept, drawn after the fill); received text and attachment
  bubbles and a received voice-note bubble (surface2; a sent one keeps surface2); `SecondaryButton` (surface2); folder sheets' Cancel and the attachment
  sheet's Cancel (surface2), the attach menu's two buttons (surface), nickname sheet Cancel (surface2) and Remove
  (surface); `AddMembersButton`'s enabled secondary (surface2); the composer's attach button (surface); the contact
  profile's Message/Voice/Video `ActionButton` cards (surface, clip removed so the growth shows); the pinned-message bar
  (surface, clip removed); the chat list's message-request banner (`RequestBanner`, a static `.background` after its
  clip; was surface) and the contact profile's Retry card (`ContactProfileStatus`'s failed-load state; was surface).
  MSGR-11.219-ANDROID documented and pinned these last two (docs/evidence/msgr-11-219-android.md).
- Disabled stays flat: `SecondaryButton` (surface2, dimmed), `ActionButton` (surface, dimmed), `AddMembersButton`
  (surface2), the attach button while recording (surface); each `pressFill(enabled = false)`, which never grows.
  The Group info chips and the Stories header buttons / My Story card take the fade only while enabled; with no
  `onClick` (e.g. the "Coming soon" Poll chip) they stay the flat surface.

## Decisions

- **Call shortcuts** = the contact profile's Message/Voice/Video cards (the design's DesktopContactInfo call buttons are
  the neutral fade). CallScreen's in-call controls are not named by the design as neutral-fade surfaces: unchanged.
- **Disabled stays flat** (AC3) although DesignSystem.dc.html's aria-disabled "Select people to add" shows the fade:
  the ticket's AC wins.
- **Unchanged**: chat-list rows and settings rows (rows keep their fills), the selected chip (accent fade), the
  large-emoji meta pill (a meta line on surface2, MSGR-11.197 — not a control), the reply/edit chips' close button
  (sits inside its surface chip), the avatar tiles, RegistrationLayout's disabled container.
- **Secondary button border**: the shared `SecondaryButton` has no border before or after; the outlined chip is the
  bordered control and keeps it.
- **Light theme**: neutral1 (#FBFCF9) is within the fade tolerance of the light background (#F7F8F4). Two existing
  tests that read "the pixel changed from the background" moved to a sample the fade tells apart: PressReviewFixesTest
  and HeaderButtonPressGrowthTest read the chip's / Camera button's growth at its end (right) edge; ConversationEmojiBubbleTest's "no fill behind a large emoji" counts
  only samples whose expected fill differs from the background (and requires one).

## Contrast (AC2)

MsgrColorsTest `the neutral fade stops equal their design hexes and text and muted reach 4 point 5 to 1 on both`:
{text, muted} x {neutral1, neutral2} x {dark, light}, each ≥ 4.5:1 (green on the first run — no token changed).

## Tests

- JVM: MsgrColorsTest (AC2 + hex pins), NeutralFillTest (stops, brush = `AccentFillBrush` per direction, RTL brush
  differs, not the accent stops).
- Instrumented NeutralFadeTest: AC1 header/chip/received in both themes, AC4 RTL received, AC3 disabled
  SecondaryButton (flat dimmed surface2 at both samples, no press frame with progress > 0 while held, the pixel past
  its edge the background, no click), AC5 chip (fade, 36dp height, top-edge pixel = border token), SecondaryButton,
  Voice card, pinned bar; negatives: chat row pixel = background, selected chip = accent fade, settings (timer) row
  pixel = surface. PNGs `ac1-*`, `ac3-disabled-*`, `ac4-rtl-received-*`, `ac5-*`.
- Updated expectations (each where the flat fill was pinned): RestoreScreenTest ("Not now" = neutral fade),
  ContactProfileScreenTest (enabled Voice = neutral fade; disabled still the dimmed surface),
  ConversationEmojiBubbleTest and ConversationMessageInkTest (incoming fill = neutral fade),
  HeaderButtonPressGrowthTest (Camera's grown fill = the neutral fade at the sampled pixel), PressReviewFixesTest
  (chip growth read at its end edge).

## Commands and results

Unit: `./gradlew --console=plain :app:testDebugUnitTest --tests …MsgrColorsTest --tests …NeutralFillTest --tests
…AccentFillTest` (through the forge test_lifecycle wrapper) — 27 + 4 + 4 tests, 0 failures.

Unit, release variant: `:app:testReleaseUnitTest` on the same two classes — green.

Lint: `./gradlew --continue :app:detekt :app:ktlintCheck` and `:app:lintDebug` — green. Compile:
`:app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin` — green.

Instrumented (Gradle managed device mediumPhoneApi35, API 35 Medium Phone; `./gradlew mediumPhoneApi35DebugAndroidTest
-Pandroid.testInstrumentationRunnerArguments.class=…` through the forge wrapper, `--resource device`):

1. Post-change, NeutralFadeTest + AccentFadeTest + PressIndicationSweepTest + HeaderButtonPressGrowthTest +
   PressReviewFixesTest + RestoreScreenTest + ContactProfileScreenTest + ConversationEmojiBubbleTest +
   ConversationMessageInkTest + BackupsScreenTest + LightModeWalkthroughTest: 55 tests, 1 failure —
   `light chat list Camera: at rest the pixel past the edge is #FFF5F7F4` (HeaderButtonPressGrowthTest: light neutral1
   at the button's start edge is indistinguishable from the light background). Fixed by reading that button's growth
   past its end edge (where the fade is near neutral2), as PressReviewFixesTest does for the chip.
2. Red proof — flat-fill mutant (`neutralFillBrush()` returning flat `surface2`, what the received bubble and secondary
   button drew before): NeutralFadeTest 5 tests, 3 failures, each the AC's fade assertion —
   `ac1-dark-header top-start (31, 13) #FF1F262A is not the fade's #FF252D32`,
   `ac5-dark-chip top-start (31, 13) #FF1F262A is not the fade's #FF262E33`,
   `ac4-rtl-received-dark top-start (687, 7) #FF1F262A is not the fade's #FF272F35`.
   The AC3 test and the negative guards (rows, selected chip) stay green against it by design: they pin what must NOT
   change. Mutant reverted.
3. Post-revert, NeutralFadeTest + HeaderButtonPressGrowthTest + PressReviewFixesTest: 9 tests, 0 failures.

Not run here: the full gate (the lane's Gate phase) and the focused 82-class selection. `ui-tests.py --plan-only` reports
`test-inventory-needs-policy-update` — pre-existing: AccentFadeTest, PressIndicationSweepTest and others are not
mapped in scripts/ci/ui-policy.json either; NeutralFadeTest is selected as a changed test.
