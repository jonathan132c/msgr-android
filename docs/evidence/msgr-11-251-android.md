# MSGR-11.251-ANDROID — implementation evidence

Fast follow: the one review nit from MSGR-31.20-ANDROID, addressed (not declined).

## Nit and cause

`CameraViewOnceToggle.kt` built its surface with `Modifier.pressFill(fill, shape)` and no `enabled`. `toggleable(enabled
= false)` ignores the tap while a send runs, but `pressFill` tracks its own pointer and key presses independently of
`toggleable`, so the disabled toggle's fill still grew 1dp per side while pressed.

## Decision

Addressed in the diff. The call is now `Modifier.pressFill(fill, shape, enabled = enabled)` (the AddMembersOverlays /
BackupsButtons call pattern), with a line comment and the KDoc's `[enabled]` sentence saying why. A disabled fill still
draws at rest (unchanged look). `CameraControls.kt` (cameraButton, always enabled), `CameraDenied.kt`,
`PressIndication.kt` and every token are untouched: they are outside the listed nit.

## Change

- `app/.../ui/camera/CameraViewOnceToggle.kt`: `pressFill(..., enabled = enabled)`; comment + KDoc.
- `app/src/androidTest/.../CameraViewOncePressTest.kt` (new): over the production `CameraReviewScreen` with
  `LocalPressProbe`, the real animator scale pinned by `AnimatorScaleRule`:
  `aDisabledToggleNeverGrowsWhileASendRuns` (precondition: a rest frame drawn by pressFill; held press after a real Send
  tap leaves every surface frame at progress 0 with the drawn rect equal to the node's own box, no raised press, bounds
  unchanged, `viewOnce` still false), `anEnabledToggleStillGrowsOnePxPerSideWhileHeld` (progress 1, grown by
  `GROWTH_DP * density`, back to 0 on release) and `withMotionOffTheToggleIsFlatAndDrawsNoPressFrame` (the untouched flat
  branch). Waits are on the paused clock (`settlePress`), never a sleep.
- docs: this note and CLAUDE.md's "View once" section and docs/evidence list.

## Pre-fix red

New class alone against the unchanged `CameraViewOnceToggle.kt` (lifecycle wrapper, phase `prefix-pin`,
`mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.CameraViewOncePressTest`):
3 tests, 1 failed. `aDisabledToggleNeverGrowsWhileASendRuns` FAILED: `a disabled toggle's fill grew: [... PressFrame(raised=false,
progress=1.0, boundsInRoot=Rect.fromLTRB(932.0, 1323.0, 1048.0, 1439.0), drawn=Rect.fromLTRB(-2.6, -2.6, 118.6, 118.6),
corner=60.375)]` (the five earlier frames at progress 0.0, drawn 0..116). The other two passed.

## Post-fix results

Wrapper phase `postfix-pins`: `./gradlew --continue :app:ktlintCheck :app:detekt :app:lintDebug
:app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:mediumPhoneApi35DebugAndroidTest` with the class
list CameraViewOncePressTest, CameraViewOnceScreenTest, CameraReviewScreenTest, PressIndicationSweepTest: BUILD
SUCCESSFUL, 17 tests on mediumPhoneApi35, 0 failed (the neighbours are unedited, so the toggle's fill/ink pixels, 44dp
bounds, Switch semantics and the inert-while-sending tap are unchanged).

## Gate

Only `CameraViewOnceToggle.kt` changed among production files. The full gate (every phase of `.claude/gate-plan.json`,
instrumented included because the diff touches `app/src/main` and `app/src/androidTest`) is run by the lane's Gate phase.
