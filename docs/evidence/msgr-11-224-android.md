# MSGR-11.224-ANDROID — the three MSGR-31.5-ANDROID review nits: evidence

All three nits are addressed in the diff. None is declined.

The ticket's cited locations are out of date (`CLAUDE.md:12`, `CameraRecordingControls.kt:1122` / `:1104`; the
file has 276 lines on main). Each nit was mapped to the only code or text that matches its description.

## The nits, changes and decisions

1. **CLAUDE.md — RECORD_AUDIO's stated purpose missed the camera's mic use.** The project-layout manifest line and
   the Key Invariants permissions bullet named only MSGR-5.4's voice messages. Both now also name MSGR-31.5's use:
   the mic is asked for once, at the first Video-mode video (CameraRoute's `askMic` / `onMicAnswered`). It is open only
   while `CameraVideo` records, and a refusal records a silent clip that reads "Recording without sound". Both
   statements point to the existing `## Video capture (MSGR-31.5-ANDROID)` section. No manifest change.
2. **`CameraRecordingControls.kt` `CameraShutter` — keyboard/D-pad focus and activation were lost when `clickable()`
   was replaced by `pointerInput` + `semantics`.** A new private `Modifier.shutterKeys(enabled, onActivate)` adds
   `onKeyEvent` before `focusable(enabled)`. A key-up of D-pad centre, Enter, NumPad Enter or Space calls
   `onShutter` while the shutter is enabled; these are the keys `clickable()` answered. Activation happens on key up,
   so one press is one photo. No indication is added, which matches the removed `indication = null`. The
   `pointerInput` gesture and the `semantics` block (role, label, `onClick`, `disabled`) are unchanged. A disabled
   shutter is not focusable.
3. **`CameraRecordingControls.kt` `shutterGestures` — the Photo disc could stay shrunk.** The gesture set
   `pressed = true` on down and reset it only at the gesture's normal ends. If `enabled` or `video` (the pointerInput
   keys) flipped mid-press, the coroutine was cancelled and skipped both resets. The loop is now
   `shutterGestureLoop`, and `shutterGestures` wraps it in `try { … } finally { onPressed(false) }`. On the normal
   paths the extra `false` does nothing.

## Tests

`app/src/androidTest/.../CameraRecordingScreenTest.kt` now has three cases that compose the internal
`CameraShutter` alone: Photo mode, motion off, on a black backdrop, with `enabled` driven by a `mutableStateOf`.

- `aFocusedShutterTakesOnePhotoPerDpadCentreOrEnterPress`: keyboard input mode, `requestFocus` → `assertIsFocused`,
  then one D-pad centre press → exactly 1 `onShutter`, and one Enter press → exactly 2.
- `aDisabledShutterTakesNoFocus`: a disabled shutter's node has no `RequestFocus` action, and no photo is taken.
- `aPhotoPressCancelledByTheShutterTurningOffLeavesTheDiscAtRest`: a measured pixel 31dp from the centre, which is
  inside the 66dp resting disc and outside the 58dp pressed disc. It is white at rest and black after
  `down(center)`. After `enabled` flips to false mid-press, it must read the dimmed white disc again (red > 0.25).

Nit 1 is a prose-only change, so no test can be red for it. The diff hunks in CLAUDE.md are its evidence.

## Results

All runs used the kit's `test_lifecycle.py run` controller in the worktree on macOS, on the Gradle managed device
`mediumPhoneApi35` (Medium Phone, API 35).

### Pre-fix red

Phase `prefix-pins` ran with the new tests in place and no production change:

```
./gradlew :app:mediumPhoneApi35DebugAndroidTest -x forceStopRelaunch --console=plain -q \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.CameraRecordingScreenTest
```

```
CameraRecordingScreenTest > aFocusedShutterTakesOnePhotoPerDpadCentreOrEnterPress FAILED
  java.lang.AssertionError: Failed to perform action RequestFocus, the node is missing [RequestFocus]
  Node #112 at (l=21.0, t=21.0, r=242.0, b=242.0)px, Tag: 'camera.shutter'
CameraRecordingScreenTest > aPhotoPressCancelledByTheShutterTurningOffLeavesTheDiscAtRest FAILED
  java.lang.AssertionError: disc back at rest (dimmed white) 31dp out, got Color(0.0, 0.0, 0.0, 1.0, sRGB IEC61966-2.1)
```

The other 7 cases passed. That includes `aDisabledShutterTakesNoFocus`, a boundary that holds both before and after
the fix, and the six MSGR-31.5 cases.

### Post-fix

Phase `postfix-pins` ran with all three fixes applied and exited 0:

```
./gradlew --continue :app:ktlintCheck :app:detekt :app:lintDebug :app:compileDebugUnitTestKotlin \
  :app:compileDebugAndroidTestKotlin :app:mediumPhoneApi35DebugAndroidTest -x forceStopRelaunch --console=plain -q \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.CameraRecordingScreenTest,app.msgr.android.CameraScreenTest,app.msgr.android.CameraVideoCaptureTest,app.msgr.android.CameraCaptureTest,app.msgr.android.CameraQrShutterTest,app.msgr.android.CameraOpenTest,app.msgr.android.CameraPermissionTest,app.msgr.android.CameraFlagSecureTest,app.msgr.android.PressKeyFeedbackTest
```

The result was `tests="41" failures="0" errors="0" skipped="0"`
(`app/build/outputs/androidTest-results/managedDevice/debug/mediumPhoneApi35/`). That covers the three new cases and
the unedited camera suites: CameraScreenTest (including MSGR-11.221's disabled-shutter pixels), CameraVideoCaptureTest
(taps, Photo-mode hold, flip), CameraCaptureTest, CameraQrShutterTest, CameraOpenTest, CameraPermissionTest and
CameraFlagSecureTest. PressKeyFeedbackTest also ran, because it changes the device's input mode. ktlint, detekt and
Android lint (warnings as errors) were clean. An earlier attempt failed detekt's CyclomaticComplexMethod on
`CameraShutter` (15). Moving the key handling into `shutterKeys` fixed it.

## Lane gate (AC2)

The delivery lane's Gate phase runs the full `.claude/gate-plan.json` gate on the final revision. `instrumented` is
required, because the diff touches `app/src/main` and `app/src/androidTest`. The lane records that gate's receipts.
Only the targeted runs above were made here.

The production diff has three parts: `CameraRecordingControls.kt` (the key/focus modifier, the `finally`, and KDoc),
plus CLAUDE.md prose. No manifest, Gradle, string, token or :core file changes. CameraControls.kt, CameraRoute.kt and
CameraRecording.kt are untouched.
