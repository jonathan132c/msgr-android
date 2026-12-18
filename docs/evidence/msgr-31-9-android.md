# MSGR-31.9-ANDROID — On-device face blur and the complete four-tool edit toolbar

Design read: design/msgr/CameraSend.dc.html (the whole file; the blur area is L42, the tool list L83, the chip state L88,
the chip look `onPill`). Playbook read: CLAUDE.md (Photo edits, Add text, Review and send, Camera capture), the
`android-app-engineer`, `core-protocol-engineer` and `build-gate-engineer` agents.

## Decisions

- **Rectangle, not the artboard's circle.** L42 draws a 120px circle (`border-radius:50%`) with
  `outline:1.5px dashed rgba(255,255,255,.7); outline-offset:4px`. AC1 requires that the pixels inside each face
  RECTANGLE differ and the pixels outside are unchanged. An ellipse inscribed in the rectangle leaves its corners
  unchanged; one circumscribed changes pixels outside it. Only a rectangular area satisfies both clauses, so the area is
  the detector's rectangle and the outline keeps the artboard's style (1.5dp dashed, white .7, 4dp offset, values in
  `CameraSendDimens`' Blur faces block). A reviewer may still ask for the circle.
- **Blur is a toggle apart from the tool.** The artboard keeps `blur` and `tool` as separate state (`pressed = s.blur`
  for the blur chip, `s.tool === t[0]` for the others), so Blur faces is NOT an `EditTool`; Crop, Draw and Text work
  with it on. Turning it off removes every blur area (the artboard's `blurOn = false` shows none). The drag/tap gestures
  run only while it is on and no other tool is.
- **Blur under strokes and text.** The patch is drawn right after the photo, before strokes and text, so ink and captions
  stay crisp and only the photo's pixels are hidden.
- **Strength.** `BlurRules.STRENGTH` = 0.2 of the area's short side as the box-blur radius (three passes, approximately
  Gaussian), at least 2 px; the patch is cut from the area widened by the radius so its edge averages real neighbours.
- **"Pixels inside differ" is read as "the region is altered".** A flat-coloured pixel can stay equal after any blur, so
  the instrumented proof asserts a mean per-channel difference above `BLUR_MIN_MEAN` and at least 90 % of the area's
  pixels changed, on the PRE-JPEG bitmap (`CaptureEditFlattener.renderBitmap`), so JPEG blocking cannot bleed over an
  edge; "outside unchanged" is EXACT ARGB equality outside the areas outset by 1 px.
- **Bundled model.** `com.google.mlkit:face-detection` 16.1.7 (catalog `mlkitFace`), never
  `play-services-mlkit-face-detection`, whose model Play services downloads at runtime (and which would merge a
  `com.google.mlkit.vision.DEPENDENCIES` meta-data). The JVM `FaceDetectorDependencyTest` reads the merged manifest,
  the catalog and the class path in the debug and the release unit-test variants.
- **Telemetry exposure.** Bundled ML Kit can schedule its own datatransport usage upload later through JobScheduler,
  outside any test window; the proxy tap proves no request during detection and send but cannot prove a deferred upload
  never happens, and traffic of the Play services process is invisible to an in-app tap. This is the exposure the barcode
  precedent accepted; it is noted in CLAUDE.md and could be raised as a privacy follow-up.

## What was run, and what it showed

Everything below was run in the ticket worktree through the lifecycle wrapper.

| Check | Command | Result |
| --- | --- | --- |
| :core unit suite incl. PhotoEditsBlurTest (7), FaceBlurRulesTest (8), BoxBlurTest (7) | `./gradlew --console=plain :core:test` (`--resource build`) | BUILD SUCCESSFUL |
| App + tests compile | `./gradlew --console=plain :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin` | BUILD SUCCESSFUL (the face artifact resolved from google()) |
| :app debug unit suite (the whole suite) incl. CameraBlurStateTest (12), PhotoEditPainterBlurTest (5, Robolectric native pixels), FaceDetectorDependencyTest (3, merged manifest + catalog + class load) | `./gradlew --console=plain --continue :app:testDebugUnitTest detekt ktlintCheck` | `:app:testDebugUnitTest` passed, no failure or skip in the three new classes |
| :app release unit suite (FaceDetectorDependencyTest runs in the release variant too) | `./gradlew --console=plain --continue detekt ktlintCheck :app:testReleaseUnitTest :app:lintDebug` | `:app:testReleaseUnitTest` and `:app:lintDebug` passed; ktlintCheck passed in both modules after the fixes below |
| detekt | the same commands | the first run named seven findings in the new main code (a four-term condition, PhotoEditPainter's eleventh function, an injected-dispatcher default, a swallowed timeout, four over-long lines) and four over-long test lines; all fixed, re-run recorded below |

The first ktlint run named three body-expression findings, a file named for its one object and one import order; fixed.
Re-run after the fixes: `./gradlew --console=plain detekt ktlintCheck :app:compileDebugAndroidTestKotlin` — BUILD
SUCCESSFUL (detekt and ktlint clean in both modules, the instrumented sources compile).

## Gate repair 1: the fixture held a third face

The lane gate's `instrumented` phase went red at CameraBlurEndToEndTest.kt:102
(`waitUntil { probe.latest.blurs.size == 2 }`, ComposeTimeoutException after 60000 ms); run alone, it and
CameraBlurFlattenTest.kt:62 failed the same way. A one-off probe of the real detector on mediumPhoneApi35 over the raw
asset (ACCURATE, default min face size 0.1) answered THREE boxes: the woman (398,304-519,465), the man (755,245-868,394)
and the boy crouching in the background (224,472-252,509). The production detector was right; the fixture was not
"a photo with two faces" (AC1). `CameraSendFixtures.twoFacesJpeg()` now paints the boy's head (190,440-278,530) a flat
colour and re-encodes it; the committed asset, its sha256 and `twoFacesTruth` are unchanged.

## Not run here (pending)

- The instrumented classes (CameraBlurFlattenTest, CameraBlurNoNetworkTest, CameraBlurOverlayTest, CameraEditToolbarTest,
  CameraBlurSendFlowTest, CameraBlurEndToEndTest, CameraEditDiscardTest) compile but were not executed: the shared test
  queue held its one android slot for the whole session, so no Gradle Managed Device ran. They need
  `mediumPhoneApi35DebugAndroidTest`.
- The fixture `app/src/androidTest/assets/two-faces.jpg` is committed (CC0 Commons photo, EXIF stripped, origin and sha256 in
  docs/third-party.md), but never ran through ML Kit here: its two annotated boxes (`CameraSendFixtures.twoFacesTruth`)
  were read off the picture by eye, and the first device run may need them or the 0.3 overlap bound adjusted. The
  dragged area in CameraBlurFlattenTest (the woman's lace top) was likewise chosen by eye.
- Baseline greens of the existing camera suites and the mutant reds (painter ignores Blur, unclipped blur, solid outline,
  non-consuming drag, no-op removeBlur, Blur missing or exclusive, catalog swapped, a finder that opens a URL, a send
  that drops the edits) were not recorded for the same reason.
- TalkBack, a real phone's faces, the artboard comparison and the APK-size delta are in docs/manual-tests.md.

## Review round 1 (PR #206)

- Important (Send while detection is in flight): pre-fix red — a JVM probe wiring CameraSendState and CameraEditState as
  the route does, Blur faces on, `begin` before the detector answered: a plan was returned and the late answer dropped
  ("sent with blurOn=true and areas=[]"). Fix: `CameraEditState.detecting` holds Send (`CameraSendState.holdWhile` /
  `held`; the button reads "Finding faces…" with its ring); `FaceFinder.find` answers null on a failure or timeout, which
  answers the generation, keeps the switch on for dragged areas and shows "Faces could not be found…" (polite live
  region, `CameraTags.EDIT_BLUR_FAILED`). Pinned by CameraBlurSendHoldTest.
- Nits: the preview's BlurPatches never cut inside a draw (`cutOnDraw = false`; `prepare` on Dispatchers.Default, each
  area drawn once ready), drops removed areas' patches and is released on dispose (PhotoEditPainterBlurTest); a blurred
  area's node and tap target are at least 44dp about its centre, and the live drag outline is normalised
  (BlurOverlayGeometryTest).
- Run: those JVM classes plus CameraBlurStateTest/CameraSendStateTest, ktlintCheck, detekt, lintDebug and
  compileDebugAndroidTestKotlin, green. The instrumented blur classes were not run in this round.

## Review round 2 (PR #206)

- Important (the detection-failed line under the status bar and behind the top row): the line sat 12dp from the top of
  the edge-to-edge capture area, under the status bar, and the top row (54dp + 44dp chips, composed after it) covered
  the 54-98dp band. Pre-fix red: BlurOverlayGeometryTest's new pin, "blurFailedTop = 12.0.dp, the top row ends at
  98.0.dp". Fix: `blurFailedTop = topRowTop + toolSize + 12.dp` (110dp) and `blurFailedSideMargin = topRowSide` on both
  sides; tag and live region unchanged. CameraBlurOverlayTest's `theFailedLineSitsBelowTheTopRowAndInsideTheSideMargins`
  measures it on the production route (a failing finder): top at or below the Blur faces chip, side margins kept.
- Run: BlurOverlayGeometryTest (green after the fix), ktlintCheck, compileDebugAndroidTestKotlin. The instrumented case
  runs in the lane's instrumented phase.
