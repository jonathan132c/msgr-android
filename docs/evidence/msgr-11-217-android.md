# MSGR-11.217-ANDROID — the MSGR-27.9 review nit on the backups acknowledgement box: evidence

The one nit is addressed in the diff (not declined).

## The nit

The ticket's task text is cut off at "so the border blende". The full finding comes from the MSGR-27.9-ANDROID
verify findings (`BackupsScreen.kt:409`, severity nit):

> Before this diff the checked box was filled with flat `MsgrColors.warn` and bordered with `MsgrColors.warn`, so the
> border blended into the fill. The diff changes the checked fill to `warnFillBrush()` (#DE2D35 to #B01820) but keeps
> `.border(MsgrDimens.checkboxBorder, MsgrColors.warn, box)`. The same diff also changes the dark warn to #FF6B6B, a
> much lighter coral than either fade stop. So in dark mode a checked box shows a bright ring around a darker
> gradient, and in light mode a #C81E28 ring sits around the fade. WarnFadeTest only covers Leave, Decline and the
> Delete folder button, so no test pins this box. One fix is to draw the border only while unchecked, or to stroke the
> border with the fade brush when checked.

## Change

- `app/.../ui/backups/BackupsScreen.kt` (`Acknowledgement`): when the box is checked, its border uses the same
  `warnFillBrush()` as its fill (`Modifier.border(width, Brush, shape)`). When unchecked it stays
  `SolidColor(MsgrColors.warn)`. The checked box is again one surface up to its edge, as before MSGR-27.9, and the
  border mirrors in RTL because it shares the fill's brush. The box's size, the 2dp stroke, the shape, the tick and the
  label are unchanged.
- `app/.../ui/backups/BackupsTags.kt`: `ACKNOWLEDGE_BOX` (`backups.acknowledge.box`) on the checkbox `Box`. This is a
  semantics-only test tag. `ACKNOWLEDGE` sits on the whole row, and the row's label is flat warn on purpose, so the
  row's pixels cannot tell the ring apart from the label.

## Decision

The fix strokes the border with the fade. It does not use the other option, drawing the border only while unchecked.
The change is one expression: the modifier chain stays the same in both states, and only the colour of the checked
ring changes. That matches how the box looked before MSGR-27.9, when the fill and the border used the same paint.
Either option satisfies AC1.

## Tests

`app/src/androidTest/.../WarnFadeTest.kt` has two new cases. They compose the stateless `BackupsScreen` at the key
step and read the pixels of the captured `ACKNOWLEDGE_BOX`:

- `theCheckedAcknowledgementBoxIsTheWarnFadeToItsEdgeWithNoFlatWarnRing` runs in dark and light themes, LTR and RTL.
  - Dark theme: no pixel is within ±6 of the flat warn #FF6B6B. Light theme: this count is skipped, because #C81E28
    falls inside the fade's own middle.
  - The middle of each edge's stroke (top, bottom, left, right, half the 2dp stroke in) matches the fade computed
    from the tokens at that pixel (±8).
  - The fill's top-start and bottom-end samples match the fade, and the corners extrapolated from them match warn1
    and warn2 (`assertCorners`). These are mirrored in RTL.
- `theUncheckedAcknowledgementBoxKeepsItsFlatWarnBorderAndNoFade` runs in dark and light themes. Each edge's stroke
  is the flat warn, and no pixel is near either fade stop.

The existing WarnFadeTest and BackupsScreenTest cases were not edited.

## Results

These runs used the kit's `test_lifecycle.py run` controller in the worktree on macOS, on the Gradle managed device
`mediumPhoneApi35` (Medium Phone, API 35).

### Pre-fix red

Phase `ack-box-red` ran the new tests and the tag against the unchanged `.border(…, MsgrColors.warn, box)`:

```
./gradlew --continue :app:mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.WarnFadeTest \
  -x forceStopRelaunch --console=plain
```

```
WarnFadeTest > theCheckedAcknowledgementBoxIsTheWarnFadeToItsEdgeWithNoFlatWarnRing[mediumPhoneApi35] FAILED
  java.lang.AssertionError: dark-rtl checked acknowledgement box: pixels of the flat warn #FFFF6B6B (a ring)
  expected:<0> but was:<1064>
mediumPhoneApi35 Tests 7/7 completed. (0 skipped) (1 failed)
```

The other six passed: the unchecked-box guard and the five MSGR-27.9 cases. The checked case stops at its first
failing assertion (dark, RTL), so the light-theme edge-sample assertions were never reached before the fix. They are
proved green after the fix but were not shown red.

### Post-fix

Phase `ack-box-green` ran with the fix applied and exited 0:

```
./gradlew --continue :app:ktlintCheck :app:detekt :app:lintDebug :app:compileDebugUnitTestKotlin \
  :app:compileDebugAndroidTestKotlin :app:mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.WarnFadeTest,app.msgr.android.BackupsScreenTest \
  -x forceStopRelaunch --console=plain
```

`Finished 17 tests on mediumPhoneApi35`, 0 failed. That covers WarnFadeTest's 7 cases (both new ones in dark, light
and RTL) and BackupsScreenTest's 10 cases, none of which were edited: the acknowledgement gate, the step copy,
FLAG_SECURE, the tier radio group and the dimmed fill. ktlint, detekt and Android lint (warnings as errors) were all
clean. Report: `app/build/reports/androidTests/managedDevice/debug/allDevices/index.html`.

## Lane gate (AC2)

The delivery lane's Gate phase runs the full `.claude/gate-plan.json` gate on the final revision: `check`,
`r8-store-proxies`, `detekt-fixture`, `core-unit`, `app-unit`, `app-release-unit`, `coverage`, and `instrumented`.
`instrumented` is required, because the diff touches `app/src/main` and `app/src/androidTest`. The lane records that
gate's receipts. Only the targeted runs above were made here.

The production diff is the border expression with its comment in `BackupsScreen.kt`, plus one test tag. It changes
no dimension, palette, string, manifest or Gradle file.
