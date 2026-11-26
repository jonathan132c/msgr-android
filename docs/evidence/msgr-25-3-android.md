# MSGR-25.3-ANDROID — light theme that follows the device light/dark setting

## What changed

- `ui/theme/Colors.kt`: every token in one immutable `MsgrPalette`; `DarkPalette` = the canvas values byte for byte;
  `LocalMsgrColors`; `MsgrColors.<token>` / `MsgrSwitchColors` are composable getters over the provided palette.
- `ui/theme/ColorsLight.kt`: `LightPalette`, each dark role re-derived for a light surface (no light artboard exists),
  the call-screen and viewer tokens included (light call background, remote tile, label chip, viewer letterbox).
- `ui/theme/Appearance.kt`: `Appearance { System, Light, Dark }`, `resolveDarkTheme(saved, systemDark)` — the one
  owner of the System behaviour (no saved choice = System = the device setting; nothing stores a choice yet, so fresh
  and upgraded installs are the same input), `rememberResolvedDarkTheme`, `paletteFor`.
- `ui/theme/Tokens.kt`: `MsgrTheme(dark = rememberResolvedDarkTheme())` picks the light/dark Material scheme (same ten
  slots) and provides the palette. `ui/theme/SystemBars.kt`: bar icon style follows the resolved mode, live.
- `MainActivity`: resolves once and passes it to `MsgrTheme` and `SystemBarsFollowTheme`.
- `AndroidManifest.xml`: `uiMode` joins MainActivity's `configChanges`, so a device toggle recomposes live instead of
  recreating the activity. Security note: no permission, export or data path changes. `forwardOpenRequest` still runs
  only when `savedInstanceState == null`; a uiMode toggle now neither recreates nor re-forwards.
- `res/values{,-night}/themes.xml` + `colors.xml`: `Theme.Msgr`, light/dark window background (the palette's
  background), replacing the always-dark `@android:style/Theme.Material.NoActionBar` pre-Compose frame.
- Non-composable colour reads hoisted into composition (draw lambdas in ChatFoldersScreen, FolderChip,
  FolderChipMenu, InAppBannerCard, TypingIndicator's shimmer; Composer's ControlStyle; RequestBar's frame;
  StoriesRoute's tint pairs now take a palette).

## No always-dark surface (AC4 repair round)

The acceptance check found the first round's always-dark allowlist (call screen and photo viewer under an
`AlwaysDark` wrapper, the view-once close tint read from `DarkPalette`, the story viewer's black/white literals, the QR
pair read from `DarkPalette`) at odds with AC4, which allows no exception and has no decision amending it. This round
removes the allowlist:

| Surface | Now |
| --- | --- |
| `ui/call/CallScreen` | `AlwaysDark` removed (the file is back to the base apart from its KDoc); the light palette's call tokens are light (`callBackground` #ECF0ED, `callRemoteTile` #DCEBF5 with #1F5A80 initials, `callLabelChip` white 80 %). |
| `ui/conversation/ImageViewer`, `ViewOnceViewer` | `AlwaysDark` / `DarkPalette.text` removed (both files back to the base); `viewerBackground` is the light background in the light palette. |
| `ui/stories/StoryViewer*`, `StoryReplyBar`, `StoryViewerRoute` | Every colour is `StoryViewerDimens.colors` — `StoryViewerColors(palette)` over the new `MsgrPalette.storyViewerBackground` / `storyViewerInk` (dark: the artboard's black/white with its alphas, byte for byte; light: background/text, header scrim 75 % so dark ink stays legible over a dark photo). The header avatar takes the active palette (`storyAvatarPalette`/`storiesUi` no longer default to `DarkPalette`). Only a text story's body and caption keep `storyTextInk` (white): they sit on the author's own story colour, which is content, not theme. |
| `ui/username/UsernameQrCard`, `ui/safety/SafetyNumberQrCard` | `MsgrColors.qrTile` / `qrModule` from the active palette: dark keeps text tile + onAccent modules as shipped; light is surface tile + text modules — always a light tile with dark modules, so scanners still read it. |
| `*Icons.kt`, `PrivacyRows.kt` ImageVector path fills | `IconMask` (ui/theme/IconMask.kt) — a mask the `Icon` tint replaces; the literal now lives beside the palettes. |
| `res/values/colors.xml` `ic_launcher_background` | Launcher icon resource, not app UI (unchanged). |

## AC4 source search (post-repair, from the worktree root)

Every `MsgrColors.` read resolves through `LocalMsgrColors` (the compiler refuses one outside composition), so the
search is for colour literals, brushes and direct palette/override reads outside the theme definitions (`ui/theme/`):

```
grep -rnE "Color\(0x|Color\.(Black|White)|DarkPalette|LightPalette|AlwaysDark|0x[0-9A-Fa-f]{8}|SolidColor\(" app/src/main/kotlin --exclude-dir=theme
```

Result (8 lines), every one a cursor brush over the active theme: `SolidColor(MsgrColors.accent)` in ChatListScreen,
NicknameSheet, AddMembersSections, UsernameScreen, RestoreScreen, OnboardingComponents and Composer, and
`SolidColor(colors.ink)` (StoryViewerDimens.colors) in StoryReplyBar. No colour literal and no dark-palette read
remains outside `ui/theme/`. A second search for other literal forms
(`Color\.(DarkGray|Gray|LightGray|Red|Blue|Green|Yellow|Cyan|Magenta)|Color\([0-9]|darkColorScheme|colorResource|android\.graphics\.Color|toColorInt`)
finds only StoryViewerScreen's `toColorInt` decoding the story author's chosen background (content).

Tests for the repair: JVM `MsgrColorsTest` — call/viewer/story-viewer/QR backgrounds light in the light palette (red
against the former always-dark values, each under luminance 0.5), their inks ≥ 4.5:1, QR polarity and contrast in both
palettes with the dark pair unchanged, `StoryViewerColors` dark = the artboard values and light legible (incl. the
header over a black photo); `StoriesUiTest` passes its palette. Instrumented `LightModeFormerlyDarkSurfacesTest` —
CallScreen and StoryViewerScreen under `MsgrTheme(dark = false)`: light dominant colour, zero pixels of the old dark
background, ink ≥ 4.5:1, PNGs `ac4-light-call` / `ac4-light-story-viewer`. `StoryViewerThemeTest` builds the tab rows
with `devicePalette()`; `StoryViewerLayoutTest` (no MsgrTheme, so the dark default) passes the viewport colour.

Pre-change: the same app had no theme indirection at all — `object MsgrColors` held 45 static dark `Color(0x…)`
constants read 742 times across 85 files (`grep -rhoE "MsgrColors\.[a-zA-Z0-9]+" app/src/main/kotlin | wc -l`), and
`MsgrTheme` was `darkColorScheme` only, so every screen, sheet and dialog was hard-coded dark.

## Tests

- JVM `MsgrColorsTest` (17): every existing dark pin unchanged against `DarkPalette`; light text 4.5:1 on background,
  surface and surface2; filled pairs 4.5:1; radioRingOff/checkboxOff 3:1 on the light surfaces (MSGR-11.26's rule
  re-verified); the four AC4 repair cases above (replacing the first round's "always-dark tokens equal in both
  palettes"); `paletteFor`. The red half: `the dark tokens on a light
  surface fail the light checks` — dark text, accent and muted on the light surface are below 4.5:1, i.e. the
  pre-change palette cannot pass the light checks.
- JVM `AppearanceResolutionTest` (3): no choice follows the device both ways; System = no choice; Light/Dark override.
- Instrumented `ThemeFollowsSystemTest` (AC1, AC2) and `LightModeWalkthroughTest` (AC3, AC4 screenshots) — see the class
  KDoc. Night mode is driven with `cmd uimode night yes|no` (`SystemNightModeRule`, restoring the device's mode after);
  backgrounds are measured as the dominant pixel colour of a capture and compared with the exact token; AC2 also asserts
  the same MainActivity instance and an unchanged creation count across the toggle. Screenshots: `ac1-system-light`,
  `ac1-system-dark`, `ac2-before-toggle-light`, `ac2-after-toggle-dark`, `ac3-light-{chat-list,conversation,
  contact-profile,settings}`, `ac4-light-bottom-sheet`, `ac4-light-dialog` (PNG, written to the run's
  `additionalTestOutputDir`, else the app's external files dir under `light-theme/`).
- Existing pixel tests now read their expected tokens from `devicePalette()` (the palette the device resolves).

## Commands and results (implementer's targeted runs)

| Command (via the forge test_lifecycle wrapper, worktree root) | Result |
| --- | --- |
| `./gradlew :app:testDebugUnitTest --tests "app.msgr.android.ui.theme.*" --tests …LinkedBodyTest --tests …StoriesUiTest` | green (MsgrColorsTest 14, AppearanceResolutionTest 3) |
| `./gradlew :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin` | BUILD SUCCESSFUL |
| `./gradlew :app:detekt :app:ktlintCheck :app:lintDebug` | green |
| AC4 repair: `./gradlew :app:testDebugUnitTest --tests "app.msgr.android.ui.theme.*" --tests …StoriesUiTest :app:compileDebugAndroidTestKotlin` | green (MsgrColorsTest 17, StoriesUiTest 2); androidTest compiles |
| AC4 repair: `./gradlew :app:detekt :app:ktlintCheck :app:lintDebug` (+ the unit tests above) | green |

Instrumented results: see "Instrumented run" below.

## Not captured

- A pre-change instrumented red for the new emulator tests was not run: the lane does not allow reverting the worktree
  to the fork point. On the fork point `MsgrTheme` had no light scheme and no palette indirection, so the light-token
  equality in AC1/AC3 is unreachable there; the JVM red half above is the recorded pre-fix signal.
- The pre-Compose window frame is a visual check only (pending in docs/manual-tests.md).
