# MSGR-31.22-ANDROID — Non-destructive photo edits (Crop and rotate, Draw) flattened on Send

Design of record: `design/msgr/CameraSend.dc.html` (L47-L48 the edit toolbar, L82-L83 `onPill`, L88 the tool list). The
artboard draws ONLY the two toolbar chips; the crop frame, ratio chips, Rotate, pen widths and colours and Undo stroke
are ticket-derived. Every value is centralized in the "Edit tools" block of `app/.../ui/theme/CameraSendDimens.kt`.

## What changed

- :core `camera/PhotoEdits.kt` (new): the open, immutable edit list (`EditEntry`: `Crop`, `Rotate`, `Stroke`; strokes in the
  UPRIGHT SOURCE frame), `CropRatio`, `PenWidth` (fractions of the short edge), `PenColour` (identity only).
  `camera/EditGeometry.kt` (new): `FlattenPlan` — rotated size, integer crop, output size, `toOutput` / `toSource`.
- :app `attachments/PhotoEditPainter` + `CaptureEditFlattener` (new): the ONE painter (preview and send share it) and the
  one flatten (empty edits return the bytes untouched; otherwise an in-memory JPEG, never a file).
  `CaptureMediaStripper.stripPhoto(id, bytes, quality)` (new): sanitize FROM the flattened bytes, check, ONE replace.
  `ImageSanitizer.kt` is untouched (shared, unmapped in ui-policy).
- :app `messaging/CaptureSendPipeline` (new): read, flatten once, strip, replace, encrypt, upload over function seams;
  `CaptureSendResult(outcome, editsCommitted)`; a clip with edits is refused loudly. `AttachmentRuntime.sendCapture`
  takes a REQUIRED `edits` and answers a `CaptureSendResult`; `CaptureSender.send` likewise.
- :app `ui/camera/` `CameraEditState`, `CameraEditTools` (toolbar), `CameraEditPanels`, `CameraEditCanvas`;
  `CameraReviewRoute` offers the tools for `ReviewPhoto.Shown` only and consumes committed edits on a failed send.
  `CameraReviewScreen.kt` shrank (decode helpers to `attachments/CaptureDecoding.kt`, `ui/camera/CameraReviewLoad.kt`).

## Deviations from the plan (stated, not hidden)

- Preset crops are a FIXED centred frame (the largest centred rectangle of the ratio); only Free has draggable corner
  handles. The plan's "ratio-locked handles for presets" was not built: it would add a second drag model for no
  acceptance criterion. A user who wants a different region picks Free (seeded from the preset's rectangle).
- The swipe-to-discard detector is not re-keyed on the tool: the route's `onAskDiscard` refuses while a tool is on, and
  the Draw canvas consumes its drags first. The behaviour (a downward Draw stroke never asks "Discard photo?") is the
  same and is pinned by CameraEditDiscardTest.
- Stateless-screen toolbar cases were folded into route cases (`CameraReviewRoute` over a seeded capture in a plain
  activity, with a recording `CaptureSender`), because the route is where the video/photo rule and the sender live.
- R12 (My story reads the flattened bytes) is argued, not separately pinned: `StoryMediaInput.Capture(id)` reads the
  same stored capture the strip replaced; no story assertion was added to CameraSendEditFlowTest (`StoryPublishing`
  has no fake seam here).
- `AttachmentRuntime.kt` is 516 lines (was 485): over the 500-line warning, under the 800-line gate. The pipeline moved
  the strip out, but the `CaptureSend` assembly stays in the runtime because it uses the runtime's private seams.
- `scopeForbidden` has no ANDROID entry in the MSGR config, so none applied; no manifest, build script, catalog or
  `.claude` edit.

## Not established here

- The unit-coverage floors, r8-store-proxies, detekt-fixture, the release unit run and the full instrumented selection
  were left to the lane's Gate phase (AC7 is established only by that executed receipt).
- TalkBack, a real phone, the finger-drawing feel and the artboard comparison: pending in docs/manual-tests.md.
- The ticket's AC2 says "Back tapped, then the camera is shown". The review's back chevron (Retake) does that. System
  Back asks "Discard photo?" and Discard lands on the chat list (MSGR-31.19's unchanged CameraDiscardTest); that was not
  changed. If "Back" was meant as system Back landing on the camera, it conflicts with a shipped AC and needs a human.
- tint-green (#2B3A1C) is very dark on a dark photo; kept as the ticket names it, with a 45 % white rim on the swatch.

## Results

All commands ran from the ticket worktree through `.claude/hooks/test_lifecycle.py run` (build queue; `--resource device`,
the only form the guard admitted for Gradle).

| AC | Command | Result |
| --- | --- | --- |
| AC1 / AC5 (edit list, geometry) | `./gradlew --console=plain :core:test --tests=app.msgr.core.camera.PhotoEditsTest --tests=app.msgr.core.camera.EditGeometryTest` (phase core-unit) | BUILD SUCCESSFUL; `core/build/test-results/test/TEST-app.msgr.core.camera.*.xml` |
| AC5 palette, AC6 pipeline, state | `./gradlew --console=plain :app:testDebugUnitTest --tests=app.msgr.android.messaging.CaptureSendPipelineTest --tests=app.msgr.android.ui.camera.CameraEditStateTest --tests=app.msgr.android.ui.camera.CameraEditPaletteTest --tests=app.msgr.android.ui.camera.CaptureSampleSizeTest` (phase app-unit) | BUILD SUCCESSFUL (8 pipeline cases, state, palette, the moved CaptureSampleSizeTest); the release run of the first three is in the lint row |
| AC2 / AC3 / AC4 (+ R1, R4, R5, R6, R2) | `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=<CameraEditToolbarTest, CameraEditDiscardTest, CameraSendEditFlowTest, CameraEditFlattenTest, CameraDiscardTest, CameraSendFlowTest, CameraSendHdFlowTest, CameraSendViewOnceFlowTest, CameraReviewScreenTest>` (phase instrumented) | 35 tests, 34 passed, 1 failed: CameraSendHdFlowTest `aFailingHdSendReachesTheSameSinkSoItsEmptinessIsNotVacuous` read the strip-failure event under the old log tag (`msgr.attachments`); the pipeline logged it under `msgr.capture`. Fixed (the pipeline uses the runtime's tag) and re-run green in the next row |
| the fix above, with the mutants below applied | `...class=<CameraEditToolbarTest, CameraEditDiscardTest, CameraSendEditFlowTest, CameraSendHdFlowTest>` | 17 tests, exactly the two mutant-red cases red (below), CameraSendHdFlowTest 5/5 green |
| Lint (playbook) | `./gradlew --continue :core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck :app:lintDebug` + compile of the unit and androidTest sources | three rounds of findings fixed (max line length, a magic number, throws count, ktlint body-expression, `UseKtx` and `ModifierFactoryExtensionFunction` in the painter and canvas); the last row below is the final run |

### Pre-fix reds (mutants of the production code; each restored afterwards)

No base-checkout run was made: the new tests reference types that do not exist on the base (`CameraEditProbe`,
`PhotoEdits`, `CaptureSender`'s `edits`), so they do not compile there. The reds below are mutants of the finished code.

| Mutant | Result |
| --- | --- |
| (b) pipeline strips before it flattens | CaptureSendPipelineTest: 4 red (order list, the flatten-failure and strip-failure byte identity, the retry) |
| (c) pipeline flattens twice | CaptureSendPipelineTest: 3 red (order list, strip-failure case, retry) |
| (d') pipeline marks the edits committed before the strip | CaptureSendPipelineTest: 1 red (`a strip that fails before the replace ... nothing committed`) |
| (a) `runCapture` hands the pipeline `PhotoEdits.None` | CameraSendEditFlowTest `editsMadeThenSendArriveAsTheFlattenedImageWithNoExif`: "the delivered size is the plan's expected:<(900, 900)> but was:<(900, 1200)>" |
| (e) the route sends `PhotoEdits.None` | CameraEditToolbarTest `aSquareCropReachesTheSenderOnSend`: "expected:<Square> but was:<null>" |
| (f) swipe-to-discard detector left on in Draw mode (the route's guard AND the canvas's `consume()` removed) | NOT red: CameraEditDiscardTest `aDownwardStrokeInDrawModeDrawsAndNeverAsksToDiscard` stayed green. Compose's own arbitration already hands the drag to the canvas (the child's slop-crossing change is consumed, so the parent's vertical-drag detector cancels). The route's guard and the explicit consume are therefore defence in depth; the test pins the observable behaviour (a downward Draw stroke is a stroke and asks nothing) but not those two lines |

### Final runs on the finished code (all mutants restored)

| Command | Result |
| --- | --- |
| `./gradlew --continue :core:test --tests=...PhotoEditsTest --tests=...EditGeometryTest :app:testDebugUnitTest (CaptureSendPipelineTest, CameraEditStateTest, CameraEditPaletteTest, CaptureSampleSizeTest) :app:testReleaseUnitTest (the first three) :app:compileDebugAndroidTestKotlin :core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck :app:lintDebug uiScheduleCheck` (phase lint) | BUILD SUCCESSFUL in 2m 50s; `uiScheduleCheck` ran its 35 stdlib tests (incl. the ui-policy mapping) green |
| `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=<the nine classes above>` (phase instrumented) | "Tests 35/35 completed. (0 skipped) (0 failed)": CameraEditToolbarTest 6, CameraEditDiscardTest 4, CameraSendEditFlowTest 2, CameraEditFlattenTest 8, CameraDiscardTest 6, CameraSendFlowTest 2, CameraSendHdFlowTest 5, CameraSendViewOnceFlowTest 1, CameraReviewScreenTest 1 |

### Review round 2: the original photo under the edit panels

`CameraEditOverlay` now paints the opaque backdrop across the whole overlay BEFORE `padding(bottom = reserved)`. Before,
`EditPreview` drew it after the padding, so the panels' strip showed the unedited original. CameraEditBackdropTest samples
the middle of Draw's 8dp row gap over a tall solid-green photo.

| Command | Result |
| --- | --- |
| `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.CameraEditBackdropTest` with the pre-fix order (`.padding(bottom = reserved).drawBehind { ... }`), then restored | red: "the strip under the panels: #1DC83C is within 14 of #1EC83C" |
| the same command on the fix | 1/1 green |
| `./gradlew :app:compileDebugAndroidTestKotlin :app:compileDebugUnitTestKotlin :app:ktlintCheck :app:detekt` | green |

AC7 (the lane gate over the whole tree, coverage floors, r8-store-proxies, detekt-fixture, the focused instrumented
selection through `scripts/ci/ui-tests.py`) is established only by the lane's executed Gate receipt, not by these rows.
