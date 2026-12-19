# MSGR-11.278-ANDROID — implementation evidence

Fast follow: the four review nits from MSGR-31.9-ANDROID (Blur faces). All four are addressed; none is declined. The
full nit texts are in the verify findings (`subprojects/boards/MSGR/impl/verify/msgr-31-9-android/findings.json`).

## Nits, causes and decisions

1. **The flatten can raise the peak above the two-bitmap budget.** `CaptureEditFlattener.renderBitmap` made a keeping
   `BlurPatches()`, so every area's patch stayed alive until the whole flatten was done: peak = upright + output + the SUM
   of the patches. Fix (the reviewer's own): cut, draw and recycle one patch at a time. `BlurPatches(keep = false)`
   (requires `cutOnDraw`) and `drawArea(canvas, paint, upright, rect)`; with `keep` it is exactly the old
   `patch(...)?.draw(...)`, without it the patch is cut, drawn and recycled in a `finally` and never cached.
   `PhotoEditPainter.paintScaled` draws each area through `drawArea` (same order). Only the flatten passes
   `keep = false`: the recycle is safe only on a SOFTWARE bitmap Canvas (`Canvas(flat)`), which rasterises at
   `drawBitmap`; the preview's hardware display list still never sees a recycled patch ("evicted patches are dropped,
   never recycled"). Residual: one patch covering most of an original-size frame is still one bitmap above two (plus its
   transient IntArray), the reviewer's own target; an `OutOfMemoryError` stays an `IOException`.
2. **A superseded or cancelled preview prepare keeps blurring and can put back a dropped patch.** `prepare` is now
   `suspend`: a `generation` bumped under the lock by every prepare and by `release()`, `ensureActive()` and a generation
   re-check before each cut, and a store only when still active and current; an unstored cut is recycled (never cached or
   drawn). The `EditPreview` call site `withContext(work) { patches.prepare(...) }` compiles unchanged. Accepted
   residual (review round 1 nit, stated in `prepare`'s KDoc): the check is per rect, so a cut already started finishes
   its blur before the prepare stops; a one-area prepare superseded mid-cut still pays for that blur and may briefly
   overlap the newer prepare's cut on `Dispatchers.Default`. Interrupting inside the blur would need a cancellation hook
   in :core's `BoxBlur` (shared with the flatten), left out of this fast follow.
3. **No feedback when detection succeeds but finds no faces.** `CameraEditState.blurNoFaces` (`detected(gen, emptyList())`);
   null stays `blurFailed` (failure or timeout), never both; both cleared by `toggleBlur()` and `commitConsumed()`.
   `BlurFailedLine` became `BlurNoticeLine(text, tag, modifier)` (same style, padding, polite live region, position);
   `camera_edit_blur_none` and `CameraTags.EDIT_BLUR_NONE`. The line stays until Blur faces is turned off or the edits are
   consumed (it does not clear on a drag, like the failed line). The Send hold (`detecting`) is untouched.
4. **Blur-area nodes sit above the text layer, and "Remove blur" is offered while another tool is on.** `BlurLayer` passes
   state to `BlurAreaNode` only when `interactive` (the touch gestures' own condition: Blur faces on, no tool, no send),
   and `EditPreview` composes `BlurLayer` BEFORE `TextLayer`, so a text item's node is a later sibling and wins
   explore-by-touch over an overlapping area. Visual side effect: the dashed outlines now draw under a selected text
   item's own outline (inherent in the reviewer's fix).

## Test seams

`BlurPatches` internal accounting of held patches/bytes (peaks under the existing lock; a patch's bytes are read once at
construction because a recycled bitmap answers 0), an internal `onCut: (NormRect) -> Unit` constructor hook (production
never passes it), and the debug-only `BlurPatchesProbe.onRelease(peakHeld, peakHeldBytes)` behind `BuildConfig.DEBUG`
like `CameraEditProbe`.

## Tests

- JVM `CaptureEditFlattenerBlurPeakTest` (Robolectric native, noisy 160x120 JPEG built in-test, four areas):
  `peakHeld == 1` and `peakHeldBytes ==` the largest single patch (less than the sum); a one-at-a-time flatten paints
  the same pixels as the keeping painter. The probe case is assume-skipped in the release unit run.
- JVM `BlurPatchesPrepareTest`: a superseded prepare stores nothing and cuts no further rect; a cancelled prepare cuts 1
  rect and stores none; a prepare still cutting at `release()` stores nothing; an uninterrupted prepare cuts and stores
  each rect once; without `keep` nothing is cached. Interleavings use bounded latches (10 s) through `onCut`.
- JVM `CameraBlurStateTest`: empty -> `blurNoFaces` and not `blurFailed`; null -> `blurFailed` and not `blurNoFaces`;
  faces and a stale generation's empty answer -> neither; `toggleBlur` off and `commitConsumed` clear it.
- JVM `PhotoEditPainterBlurTest`: the three `prepare` calls wrapped in `runBlocking` (suspend now); every pixel case
  unchanged.
- Instrumented `CameraBlurOverlayTest`: `aDetectionWithNoFacesSaysSo` (literal text, polite live region, no failed
  node, placed below the chip with the side margins, cleared when the switch is turned off),
  `aTimedOutDetectionIsTheFailedLineNotNoFaces`, and absence assertions added to the failed and explicit-stop cases.
- Instrumented `CameraBlurTextAccessTest` (new, selected by ui-policy's `Camera*`): no "Remove blur" `OnClick` on
  `EDIT_BLUR_AREA` while Text, Draw or Crop is on; back with every tool off; the text item's centre lies inside the
  area and its node is later than the area's in the unmerged `EDIT_CANVAS` subtree, with its own click.

## Reds (not run in this round)

No pre-fix or mutant red was observed locally. The seam-first split planned for nits 1 and 2 (a first commit with only
the observation seams) was not made: the lane makes ONE commit, so the production fix and its seams landed together, and
the instrumented pre-fix runs for nits 3 and 4 were not made (the managed-device slot was held by another lane for the
whole round). Expected reds, to be confirmed by the gate or a later round: at f055eb0 `aDetectionWithNoFacesSaysSo`
times out waiting for the no-faces text (its text is literal, so it compiles there), and `CameraBlurTextAccessTest`
sees "Remove blur" on `EDIT_BLUR_AREA` with Text, Draw or Crop on and the text item's node before the area's. Mutants to
run: `renderBitmap` back to `BlurPatches()` (peak 4, not 1), the generation check removed (superseded prepare stores),
`blurNoFaces` never set, `BlurLayer` back to `if (enabled)`.

## Results (local, worktree, through `test_lifecycle.py`)

- `:app:testDebugUnitTest` for `BlurPatchesPrepareTest` (6), `PhotoEditPainterBlurTest`, `CaptureEditFlattenerBlurPeakTest`
  (2) and `CameraBlurStateTest` (16): BUILD SUCCESSFUL. A first run was red on the peak test (8,448 expected, 30,624 seen):
  a recycled bitmap answers `allocationByteCount` 0, so the accounting subtracted nothing; `Patch.bytes` now records it at
  construction (a real bug in the first accounting, caught by the test).
- `:app:ktlintCheck :app:detekt :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin`: green after fixing
  five over-long lines in main and two in test (detekt's 120 limit) and one ktlint body-expression wrap.
- `:app:lintDebug`: green (warnings as errors, the new string used).
- Instrumented phase, repair round 2 (head 9170c36 plus the staged `BlurPatches.kt` KDoc and this file), the gate's
  command unfiltered: `python3 scripts/ci/ui-tests.py --mode focused --receipt build/ui-selection.json -- ./gradlew
  mediumPhoneApi35DebugAndroidTest --console=plain` exited 0: "Finished 392 tests", 0 failed, 0 skipped, then
  `:app:forceStopRelaunch` green (build/force-stop-relaunch.json), BUILD SUCCESSFUL in 10m 23s. The receipt reads
  `complete` true, `exitCode` 0, `actualExitCode` 0, `firstFailure` null, `failureInventoryComplete` true. Round 1's
  red receipt (`exitCode` 1, `actualExitCode` -9, first failure `RegistrationUiTest >
  aRateLimitedResendDisablesResendCodeAndShowsTryAgainIn`, a registration test this diff does not touch) did not
  recur; it was not reproduced and its cause is unproven (a flake or the run being killed is the reading, not a
  finding).
- Not run locally: `app-release-unit`, `coverage` and the other gate phases. The lane's gate runs them.

TalkBack explore-by-touch is a pending step in docs/manual-tests.md. `scripts/ci/ui-policy.json` is untouched, so
`res/values/strings_camera_send.xml` is an "unmapped-or-shared" coverage gap in `build/ui-selection.json` (as in
MSGR-11.264), not a failure.
