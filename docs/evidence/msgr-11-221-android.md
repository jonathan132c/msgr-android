# MSGR-11.221-ANDROID — the five MSGR-31.3-ANDROID camera review nits: evidence

All five nits are addressed in the diff. None is declined.

The ticket's task strings are cut off at about 200 characters, so each fix was taken from the code at the cited line
and from repo precedent: StoryViewerStatusBarIcons for the bars, BackupsButtons' "alpha before the fill" for the
disabled shutter, and BackupsStatus' announced spinner for the loading state.

## The nits, changes and decisions

1. **`CameraOverlays.kt:105`: the always-dark camera flipped only the status-bar icons.** `CameraStatusBarIcons` now
   captures `isAppearanceLightNavigationBars` as well, sets it to false (light icons), and restores both bars' values
   on dispose. The effect is still keyed on `(view, dark)`, so a live theme switch re-applies it after
   `SystemBarsFollowTheme`. Both call sites (`CameraRoute`, `CameraReviewRoute`) pick this up without any change.
2. **`CameraScreen.kt:322`: the viewfinder said "Tap to focus, hold to lock focus." with no live camera.** The
   description now uses the same `live` flag (`access == Granted`) that gates the tap and long-press `pointerInput`. A
   live viewfinder keeps `camera_viewfinder`. Otherwise it uses the new `camera_viewfinder_inactive`
   ("Viewfinder."). `CameraMessage` still carries the rationale and denied text.
3. **`CameraReviewScreen.kt:116`: `ReviewPhoto.Loading -> Unit` drew a blank black screen.** Loading now composes
   `ReviewLoading`: a centred white `CircularProgressIndicator` with the description "Opening your photo…" (new
   `camera_review_loading`) and tag `CameraTags.REVIEW_LOADING` (`camera.review.loading`). With Remove animations on,
   it shows a still arc (`CameraDimens.REVIEW_LOADING_STILL_ARC`, 0.25) instead of spinning, following the screen's
   existing `CameraStyle.motion`. Failed and Shown are unchanged.
4. **`CameraControls.kt:326`: the shutter looked the same in every state.** `CameraShutter` applies
   `.alpha(DISABLED_CONTENT_ALPHA)` (0.38, the existing `Tokens.kt` value BackupsButtons uses) when it is not enabled.
   The alpha is applied before the border and the disc, so both are dimmed. The caller is unchanged
   (`enabled = access == Granted && !capturing`), so a refused camera and a photo being taken look the same. No new
   token was needed.
5. **`CameraDimens.kt:54`: `zoomBottom` and `zoomPillRadius` were unused.** Both vals are deleted. The zoom block's
   comment keeps the artboard CSS (`bottom:206px`, `border-radius:16px`) and says where each value now comes from:
   `zoomChipBottom` holds the 206, and a pill's radius is its height / 2. `Overlays`' unrelated `zoomBottom`
   parameter in CameraScreen.kt stays.

## Tests

- `app/src/androidTest/.../CameraSystemBarsTest.kt` (new) runs the production `CameraReviewRoute` (its capture id
  names no file, so it shows Failed) inside a `ComponentActivity`. It reads the window's controller state for BOTH
  bars after each composition settles. In the light theme both bars get light icons while the review is shown, and the
  app-wide value comes back when it leaves. A live dark → light switch under `SystemBarsFollowTheme` keeps both bars
  light. The test uses the controller state rather than pixels because a gesture-navigation image draws no
  three-button icons to sample.
- `CameraScreenTest.kt`: `aViewfinderWithNoLiveCameraClaimsNoFocusGesture` checks that a Denied viewfinder's
  description is exactly "Viewfinder." and that a Granted one keeps the full sentence.
  `aDisabledShutterIsDrawnDimmedAndRefusesTaps` captures the shutter and samples its ring pixel (top centre, half the
  4dp border in) and its disc pixel (centre). When live, both are white. When the camera is refused, and while a photo
  is being taken, the shutter is not enabled and both pixels are below half white but still drawn.
- `CameraReviewScreenTest.kt` (new) drives the stateless screen through Loading → Failed → Shown and checks that each
  state shows only its own node. Loading has the announced indicator. Failed never shows the indicator, and Shown
  shows only the image.

Nit 5 cannot have a red/green pair, because a test cannot pin a deletion. Its proof is mechanical. One grep per token
over `app/` (`rg -n "zoomPillRadius|CameraDimens\.zoomBottom|val zoomBottom" app`) found only the two declarations
before the change and returns nothing after it. The compile with `allWarningsAsErrors`, plus detekt, ktlint and Android
lint, is green below.

## Results

All runs used the kit's `test_lifecycle.py run` controller in the worktree on macOS, on the Gradle managed device
`mediumPhoneApi35` (Medium Phone, API 35).

### Pre-fix red

Phase `prefix-pins` ran the new tests, plus the new tag and strings only, with no fix in place:

```
./gradlew mediumPhoneApi35DebugAndroidTest -x forceStopRelaunch --console=plain \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.CameraScreenTest,app.msgr.android.CameraReviewScreenTest,app.msgr.android.CameraSystemBarsTest
```

```
CameraScreenTest > aViewfinderWithNoLiveCameraClaimsNoFocusGesture FAILED
  java.lang.AssertionError: refused camera's viewfinder description: Viewfinder. Tap to focus, hold to lock focus.
CameraScreenTest > aDisabledShutterIsDrawnDimmedAndRefusesTaps FAILED
  java.lang.AssertionError: camera refused: ring #FFFFFFFF dimmed below half white
CameraReviewScreenTest > eachPhotoStateShowsItsOwnNodeAndOnlyThat FAILED
  java.lang.AssertionError: Failed: assertExists. Reason: Expected exactly '1' node but could not find any node that
  satisfies: ((TestTag = 'camera.review.loading') && (ContentDescription = 'Opening your photo…' (ignoreCase: false)))
CameraSystemBarsTest > aLiveThemeSwitchUnderTheCameraKeepsLightIconsOnBothBars FAILED
  java.lang.AssertionError: switched to light under the camera review: isAppearanceLightNavigationBars (dark icons)
  is true expected:<false> but was:<true>
CameraSystemBarsTest > lightThemeCameraShowsLightIconsOnBothBarsAndRestoresThemWhenItLeaves FAILED
  java.lang.AssertionError: light theme, camera review shown: isAppearanceLightNavigationBars (dark icons) is true
  expected:<false> but was:<true>
Tests on mediumPhoneApi35 failed: There was 5 failure(s). Finished 15 tests on mediumPhoneApi35
```

The other 10 CameraScreenTest cases passed.

### Post-fix

Phase `postfix-pins` ran with all five fixes applied and exited 0:

```
./gradlew --continue :app:ktlintCheck :app:detekt :app:lintDebug :app:compileDebugUnitTestKotlin \
  :app:compileDebugAndroidTestKotlin :app:mediumPhoneApi35DebugAndroidTest -x forceStopRelaunch --console=plain -q \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.CameraScreenTest,app.msgr.android.CameraReviewScreenTest,app.msgr.android.CameraSystemBarsTest,app.msgr.android.CameraOpenTest,app.msgr.android.CameraCaptureTest,app.msgr.android.CameraPermissionTest,app.msgr.android.CameraCacheTest,app.msgr.android.CameraFlagSecureTest
```

The result was `tests="28" failures="0" errors="0" skipped="0"`
(`app/build/outputs/androidTest-results/managedDevice/debug/mediumPhoneApi35/`). That covers the five pins and the
whole unedited camera suite: CameraOpenTest, CameraCaptureTest, CameraPermissionTest, CameraCacheTest,
CameraFlagSecureTest and the other CameraScreenTest cases. ktlint, detekt and Android lint (warnings as errors) were
clean.

## Lane gate (AC2)

The delivery lane's Gate phase runs the full `.claude/gate-plan.json` gate on the final revision: `check`,
`r8-store-proxies`, `detekt-fixture`, `core-unit`, `app-unit`, `app-release-unit`, `coverage`, and `instrumented`.
`instrumented` is required, because the diff touches `app/src/main` and `app/src/androidTest`. The lane records that
gate's receipts. Only the targeted runs above were made here.

The production diff covers only the five nit sites, plus one test tag, two strings and one CameraDimens value. No manifest, Gradle, palette
or :core file changes.
