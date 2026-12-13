# MSGR-11.259-ANDROID — implementation evidence

Fast follow: the three review nits from MSGR-31.22-ANDROID (the review's photo edits). Two are addressed; one half of the
second is declined with its reason in a source comment.

## Nits and causes

1. **Live Draw replayed every committed stroke per frame.** `EditPreview` drew the photo, every committed stroke and the
   stroke in progress in ONE `Canvas` whose draw block read the growing point list, so each added point invalidated that
   draw and repainted the whole edit list. A frame's cost grew with every point ever drawn.
2. **The ink pens duplicated Stories tokens.** `CameraSendDimens.penInkBlue/penInkPurple` were their own copies of
   #9BD3F5 / #D8B4F5, the dark values of `storiesInkBlue/storiesInkPurple`; `penTintGreen` was its own #2B3A1C.
3. **Accessibility.** (a) The photo had two accessible nodes ("Your photo" on the plain `Image`, "Photo with edits" on the
   overlay), and the overlay's description was present even with no edit. (b) Free crop's frame could only be changed by
   dragging a corner, which TalkBack and Switch Access cannot do.

## Decisions

- Nit 1, addressed: two layers. A committed `Canvas` on its own `graphicsLayer` (photo, committed strokes through
  `PhotoEditPainter.paint`, crop scrim) whose draw block reads only values captured at composition, and, only while Draw is
  on, a live `Canvas` on its own layer holding the stroke gestures: the only draw block reading `live`, the pen width and
  colour, painting just the stroke in progress through the new `PhotoEditPainter.paintStroke` (same plan, clip, scale and
  pen as `paint`; `paint`, the flatten path, is untouched). Each added point re-records the live layer only.
- Nit 2, ink blue and ink purple addressed: they now read `DarkPalette.storiesInkBlue/storiesInkPurple` (the camera is
  always dark, so the pixels are identical). **Tint-green DECLINED**, in a comment at `CameraSendDimens.penTintGreen`: the
  design system's tint-green has been `accentSoft` since MSGR-27.11, and `DarkPalette.accentSoft` is #262E32 (a neutral
  blue-grey) since MSGR-27.14. The swatch is announced "Green" (`camera_edit_colour_green`), so using the token would show a
  grey nearly invisible on a dark photo under a wrong name. The conflict is raised against the design, not fixed by
  changing the pen; `StoriesDimens.kt` is not edited. The artboards (design/msgr/*.dc.html) are not in the worktree, so
  the decline could not be checked against them.
- Nit 3a, addressed: the photo's ONE accessible node is the review's `Image`, described "Photo with edits" once an edit
  exists (`CameraReviewScreen(photoEdited = ...)`, the route passes `!editState.edits.isEmpty`) and "Your photo" otherwise.
  `EditPreview` no longer has a description; its `EDIT_CANVAS` test tag stays (CameraEditDiscardTest, CameraEditBackdropTest
  and `dragAStroke` use it).
- Nit 3b, addressed: `ui/camera/CameraCropAccess.kt` `Modifier.freeCropSemantics` on the `EDIT_CROP_FRAME` box, only for an
  enabled Free frame (the corner drag's own condition, so presets and a frozen send have none): "Crop frame", a state
  description of the four edges in percent and eight custom actions moving one edge in or out by
  `CameraSendDimens.CROP_NUDGE_FRACTION` (0.05) through `CameraEditState.setFreeRect`; each answers false when nothing moved.
  The pure rule is `nudgedEdge` / `CropEdge` (`CropEdge.kt`). The drag layer is unchanged and no hardware-keyboard or D-pad
  path was added (the nit names TalkBack).

## Change

- `app/.../attachments/PhotoEditPainter.kt`: `paintStroke`.
- `app/.../ui/camera/CameraEditCanvas.kt`: the two layers, no description, the frame's semantics.
- `app/.../ui/camera/CameraEditState.kt`: `CameraEditProbe.onPreviewPaint` / `reportPaint` and `PreviewPaint` (debug-only).
- `app/.../ui/camera/CropEdge.kt`, `CameraCropAccess.kt` (new).
- `app/.../ui/camera/CameraReviewScreen.kt`: `photoEdited`; detekt suppressions for the one new field and the route's length.
- `app/.../ui/theme/CameraSendDimens.kt`: ink pens from the Stories tokens, the tint-green decline, `CROP_NUDGE_FRACTION`.
- `app/src/main/res/values/strings_camera_send.xml`: "Crop frame", its state sentence and the eight action labels.
- Tests: JVM `CameraCropNudgeTest` (new), `CameraEditPaletteTest` (token pins, green pen kept); instrumented
  `CameraEditPreviewCostTest` and `CameraEditAccessibilityTest` (new), `CameraEditTestSupport` (`reviewPhotoViaRoute`,
  `seedPhotoCapture`, the probe's `paints`; `CameraEditToolbarTest` now calls them).
- docs: this note, CLAUDE.md's "Photo edits" section and evidence list, docs/manual-tests.md (TalkBack, pending).

Only these production files changed; no `core`, manifest or contract change. `scripts/ci/ui-policy.json` is untouched, so
the new strings are an "unmapped-or-shared" coverage gap in `build/ui-selection.json` (pending, not a failure).

## Pre-fix reds

Wrapper phase `prefix-pin`, `mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=` the two
new classes, against the unchanged single canvas, the constant "Your photo" description, the overlay's "Photo with edits"
and no frame semantics (only the probe report and the shared test support in place): 6 tests, 5 failed.

- `CameraEditPreviewCostTest.aHeldDragRepaintsOnlyTheStrokeInProgressNeverTheCommittedOnes` FAILED: `no draw while the
  finger is down replays a committed stroke: [PreviewPaint(committedStrokes=3, livePoints=1), PreviewPaint(committedStrokes=3,
  livePoints=2), ... PreviewPaint(committedStrokes=3, livePoints=12)]` (all twelve frames replay the three strokes).
- `CameraEditAccessibilityTest.withACropToolOnAndNoEditThePhotoIsOneNodeNamedYourPhoto` FAILED: `Did not expect any node but
  found '1' node that satisfies: (ContentDescription = 'Photo with edits')`; `withDrawOnAndNoStrokeThePhotoIsOneNode...`
  the same.
- `...afterAStrokeThePhotoIsOneNodeNamedPhotoWithEditsAndTakingItBackNamesItYourPhotoAgain` FAILED: `Did not expect any node
  but found '1' node that satisfies: (ContentDescription = 'Your photo')` (two photo nodes).
- `...aFreeCropFrameOffersEightEdgeActionsAndTheyMoveTheFrame` FAILED: `IllegalStateException: Key not present:
  AccessibilityKey: CustomActions`.
- `...aPresetFramesHasNoEdgeActions` passed (a regression guard, not a red).

Nit 2's values are equal before and after, so its red is a MUTANT: `StoriesDimens.kt`'s `INK_BLUE` temporarily set to
0xFF000001 (reverted; `git diff -- StoriesDimens.kt` is empty), run through the wrapper
(`:app:testDebugUnitTest --tests app.msgr.android.ui.camera.CameraEditPaletteTest`):

- Against the pre-fix pens (hard-coded values): `the ink pens follow the Stories ink tokens` FAILED (CameraEditPaletteTest.kt:35),
  4 tests, 1 failed.
- With the fix, same mutant: that case passes and only `each palette colour is the artboard's dark value` fails
  (CameraEditPaletteTest.kt:30), the hex pin, as it should when the token itself moves.

## Post-fix results

- JVM (wrapper phase `postfix-jvm`, `:app:ktlintCheck :app:detekt :app:testDebugUnitTest --tests` CameraEditPaletteTest,
  CameraCropNudgeTest, CameraEditStateTest): BUILD SUCCESSFUL. Earlier lint rounds found and fixed detekt
  LongParameterList (`paintStroke` now takes the `FlattenPlan`; `CameraReviewParts` and `CameraReviewRoute` carry a
  commented suppression), MatchingDeclarationName (`CropEdge` moved to its own file) and MaxLineLength in the palette test,
  and ktlint's unused import and function-signature findings; `:app:lintDebug` (warnings as errors) passed in the same
  invocation as the instrumented run below.
- Instrumented (wrapper phase `postfix-pins`, `:app:lintDebug :app:compileDebugAndroidTestKotlin
  :app:mediumPhoneApi35DebugAndroidTest`, class list CameraEditPreviewCostTest, CameraEditAccessibilityTest,
  CameraEditToolbarTest, CameraEditBackdropTest, CameraEditDiscardTest, CameraEditFlattenTest, CameraSendEditFlowTest,
  CameraReviewScreenTest): 28 tests, 27 passed, 1 failed on the first try. The failure was this test's own measured
  expectation: `the frame's left edge moved right by 5 % of the image: 51.0 px, wanted 54.0` — the crop's rectangle is
  whole source pixels, so 5 % of the 64 px fixture is 3 px (50.6 px on screen). The test now reviews a 1000 x 750 photo
  (`fixtureJpeg(width = 1000, height = 750)`), where the quantization is under 1 px; the production behaviour was right.
  CameraEditPreviewCostTest (the pre-fix red) passed, as did every neighbour: the flatten pixels, the discard and backdrop
  tests (the `EDIT_CANVAS` tag), the toolbar's Square bounds, `CameraSendEditFlowTest` and the stateless screen's defaults.
- Instrumented again (phase `postfix-pins-2`, `:app:ktlintCheck` plus CameraEditAccessibilityTest and
  CameraEditPreviewCostTest): 6 tests, 0 failed.

The three live-drag assertions that were red now hold: no draw during the held drag replays a committed stroke, the live
layer paints (two points or more), and the committed layer repaints once on lift with all four strokes; the live path's
Warn1 pixels and the committed white strokes both show in the captured canvas mid-drag.

## Gate

The full gate (every phase of `.claude/gate-plan.json`, `instrumented` included because the diff touches `app/src/main`
and `app/src/androidTest`) is run by the lane's Gate phase. The TalkBack experience on a real phone is a pending step in
docs/manual-tests.md and is not claimed here.
