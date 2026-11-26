# MSGR-11.188-ANDROID — implementation evidence

Ticket: one review nit left from MSGR-25.3-ANDROID (the light theme following the device). Acceptance: the nit is
addressed in the diff or declined with a reason, the gate passes, and nothing beyond the nit changes. The nit is
addressed; nothing is declined.

## The nit and what changed

| # | Nit | Change |
| --- | --- | --- |
| 1 | `app/src/main/kotlin/app/msgr/android/ui/stories/StoryViewerScreen.kt:129` — light mode text story: dark status-bar icons over a black-scrimmed saturated header. `headerColors(dark = false, overTextStory = true)` returns the dark variant (white chrome, a `Color.Black` scrim at 0.55 painted behind the status bar), but the icon style is set only by `SystemBarsFollowTheme` from the app-wide `dark` flag, so in light mode the clock and battery icons stayed dark over the dark header. Nothing in the viewer overrode it | `StoryViewerDimens.lightStatusBarIcons(dark, overTextStory)` — the pure rule beside `headerColors`, true exactly when that picks the dark variant. New `ui/stories/StoryViewerSystemBars.kt`: `StoryViewerStatusBarIcons(dark, overTextStory)`, a `DisposableEffect(view, dark, lightIcons)` that captures the window's `isAppearanceLightStatusBars`, sets it to `!lightIcons`, and restores the captured value on dispose. `ViewerStage` calls it beside the `headerColors` read with the same two inputs, with a comment citing this ticket |

Why the effect is keyed on `dark` as well: on a live theme switch MainActivity's `SystemBarsFollowTheme` re-runs
`enableEdgeToEdge`, which rewrites the icon appearance. Over a text story `lightIcons` is true in both themes, so a key
on `lightIcons` alone would not re-run and the app-wide value would win. Keyed on `dark`, the viewer's effect is
disposed and re-run in the same apply pass. Compose runs every dispose before any new effect, so the new effect
captures the value `SystemBarsFollowTheme` just wrote and applies the override over it.
`aLiveThemeSwitchUnderAnOpenTextStoryKeepsLightStatusBarIcons` pins this with the production `SystemBarsFollowTheme`
composed above the viewer.

Behavior beyond the nit: none. `SystemBars.kt`, `MainActivity.kt` and `Appearance.kt` are untouched, so the app-wide
rule keeps its single owner. The override applies only while the viewer is composed. In the dark theme, and over a
photo or video in the light theme, it writes the value the app-wide rule already set (light icons in dark, dark icons
in light), so the only observable change is light icons over a light-mode text story.

## Tests

| Test | Layer | Pins |
| --- | --- | --- |
| `MsgrColorsTest.the story viewer's status-bar icons are light exactly when its header chrome is the dark variant` (new) | :app JVM | for all four (dark, overTextStory) combos `lightStatusBarIcons` == (`headerColors` is the dark variant); light-theme photo false, light-theme text story true |
| `StoryViewerStatusBarTest` (new, 3 cases) | instrumented, mediumPhoneApi35 | the window's measured `isAppearanceLightStatusBars` (true = dark icons) after each composition settles: light theme text story → false, photo → true, text again → false, viewer removed → the pre-viewer true; dark theme text/photo/removed → false throughout; with the production `SystemBarsFollowTheme` composed above the viewer, dark → light under a text story stays false, photo → true, back to dark → false, viewer removed in light → true |
| StoryViewerThemeTest, StoryViewerLayoutTest, StoryViewerNavigationTest, StoryViewerReplyTest, ThemeFollowsSystemTest, LightModeFormerlyDarkSurfacesTest (unchanged) | instrumented | the viewer's theme, layout, navigation, reply bar (incl. the stage-recomposition count), system-theme following incl. the status-bar case and live toggle, light surfaces |

The JVM rule test could not be red before the fix because the function did not exist yet. The instrumented red below
is the evidence that the bug existed.

## Commands and results

Every command went through
`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode read --phase <phase> --timeout <s> --resource device -- <command>`
on the macOS host. Emulator: the Gradle managed device `mediumPhoneApi35` (Medium Phone, API 35), as defined in
app/build.gradle.kts.

1. Phase `prefix-red`, with only `StoryViewerStatusBarTest.kt` added and production code at base:
   `./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.StoryViewerStatusBarTest --console=plain -q`.
   Result: `BUILD FAILED`, exit 1, `tests="3" failures="2"`:
   - `lightThemeTextStoryShowsLightStatusBarIconsAndRestoresThemWhenTheViewerLeaves`: `light theme, text story:
     isAppearanceLightStatusBars (dark icons) is true expected:<false> but was:<true>`.
   - `aLiveThemeSwitchUnderAnOpenTextStoryKeepsLightStatusBarIcons`: `switched to light under a text story:
     isAppearanceLightStatusBars (dark icons) is true expected:<false> but was:<true>`.
   - `darkThemeKeepsLightStatusBarIconsForEveryStory` passed, as expected: the dark theme was already correct.
   (The `:app:forceStopRelaunch` finalizer that the instrumented task carries also ran and was green.)
2. Phase `jvm-colors`, after the fix:
   `./gradlew :app:testDebugUnitTest --tests app.msgr.android.ui.theme.MsgrColorsTest :app:compileDebugAndroidTestKotlin --console=plain -q`.
   Result: exit 0.
3. Phase `postfix-green`:
   `./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.StoryViewerStatusBarTest,app.msgr.android.StoryViewerThemeTest,app.msgr.android.StoryViewerLayoutTest,app.msgr.android.StoryViewerNavigationTest,app.msgr.android.ThemeFollowsSystemTest,app.msgr.android.LightModeFormerlyDarkSurfacesTest,app.msgr.android.StoryViewerReplyTest --console=plain -q`.
   Result: exit 0, `tests="27" failures="0" errors="0" skipped="0"`. The forceStopRelaunch finalizer was green.
4. Phase `lint`:
   `./gradlew :app:detekt :app:ktlintCheck :app:lintDebug :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin --console=plain -q`.
   The first run found one ktlint `standard:function-signature` finding in the new test, which was fixed. Re-run
   (phase `lint2`): exit 0. detekt reported nothing, ktlint 0 findings, and Android lint `0 errors, 0 warnings` (its
   only output was three pre-existing Information notes in RegistrationFlowState.kt). Both test source sets compile.
   (:core is untouched.)

The full gate, `./gradlew build check` plus the playbook's other phases, is run by the lane's Gate phase.

## Diff scope

`git status --short` in the worktree lists exactly these files (four modified, three new):

- app/src/main/kotlin/app/msgr/android/ui/theme/StoryViewerDimens.kt — `lightStatusBarIcons`
- app/src/main/kotlin/app/msgr/android/ui/stories/StoryViewerScreen.kt — the call at the nit's site
- app/src/main/kotlin/app/msgr/android/ui/stories/StoryViewerSystemBars.kt (new)
- app/src/test/kotlin/app/msgr/android/ui/theme/MsgrColorsTest.kt — one test
- app/src/androidTest/kotlin/app/msgr/android/StoryViewerStatusBarTest.kt (new)
- docs/evidence/msgr-11-188-android.md (new)
- CLAUDE.md — one sentence in the MSGR-25.3 section
