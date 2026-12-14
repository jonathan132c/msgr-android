# MSGR-31.23-ANDROID — Add text on a photo and on a clip

Design of record: `design/msgr/CameraSend.dc.html` (read: L47-L48 the toolbar chips, L83 the tool list incl. `['text', 'Add text', 'Aa']`,
the `onPill` colours). The artboard draws ONLY the "Aa" chip; the text item's look, the entry field and the limits are
derived from the ticket and live in `CameraSendDimens` (the "Add text" block) and `core/.../camera/EditText.kt`.
"Blur faces" is another ticket's and is not built.

## Decisions

- Text is an `EditEntry.Text` in the same open edit list; its `position` is the item's centre in the UPRIGHT SOURCE frame, so
  a crop or turn never moves it off its content. Text stays upright in the output after a turn.
- ONE painter: `PhotoEditPainter.paintTexts` (+ `textBounds`) draws for the photo preview, the photo flatten and the video
  burn-in overlay. `EditTextFace` maps `TextFont.Display` to the bundled Bricolage 700; a missing font is a loud IOException.
- A clip takes text only. The burn (`VideoTextBurner`, Media3 Transformer + `OverlayEffect`) runs BEFORE the metadata strip
  (`VideoRemuxer`), so the burn's container is cleaned and requireClean runs on the delivered bytes. It reuses the existing
  `<id>.send.mp4` slot (still three plaintext exceptions; CLAUDE.md amended). Deviation from the plan: no `Presentation` in
  the burn (the overlay is sized from the frame Transformer hands it via `configure`, so it needs no size up front); the
  strip scales a clip over the standard size, as before.
- Back while the entry field is open closes only the field; the next Back asks "Discard photo?/video?".
- A tap selects an item (reopens the field); a gesture that starts on an item grabs it (selected, field unchanged), and a
  drag moves and a pinch resizes the SELECTED item, which is outlined in the preview only.
- Review round 1: the 80-char cut (`TextSizing.clip`, never splitting a surrogate pair) runs BEFORE the blank check in
  `typeText` and `editedText`; the face loads on IO; text has its own preview layer; an over-wide line is drawn smaller
  to fit `MAX_WIDTH_FRACTION` of the width; items expose `selected` and an `onClick` action.

## Commands (all through test_lifecycle.py, cwd = the worktree)

Executed while implementing (all green):

- `./gradlew --console=plain :core:test --tests=app.msgr.core.camera.PhotoEditsTextTest --tests=app.msgr.core.camera.PhotoEditsTest --tests=app.msgr.core.camera.EditGeometryTest`: BUILD SUCCESSFUL.
- `./gradlew :app:compileDebugKotlin :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin` (-Werror): compiles.
- `./gradlew :app:testDebugUnitTest --tests=...CaptureSendPipelineTest --tests=...CameraEditStateTest --tests=...CameraSendStateTest`: passed.
- `./gradlew :app:detekt :app:ktlintCheck :core:detekt :core:ktlintCheck`: BUILD SUCCESSFUL.

Written but NOT run locally (the shared device/build queue was saturated; the lane's `instrumented` phase runs them):
CameraTextToolbarTest, CameraEditToolbarTest, CameraTextGestureTest, CameraTextDiscardTest, CameraSendTextFlowTest,
CameraSendVideoTextFlowTest, CameraEditFlattenTest. The Transformer overlay geometry (frame size from
`TextureOverlay.configure`, upright output for a rotated clip) is unproven until CameraSendVideoTextFlowTest runs.
The mutant reds (a `movedText` that returns `this`; a painter that skips Text) were not recorded.

## Pre-fix reds

- CaptureSendPipelineTest `a video with text only is burned once...`: against the old pipeline (a video with any edits is
  refused) the outcome is Failed with calls `[isVideo, log:capture_strip_failed]`.
- CameraEditToolbarTest `aClipShowsOnlyAddText`: before the chip exists the `Add text` lookup finds no node.

## Manifest

The merged release manifest's uses-permission set must be unchanged by media3-transformer/effect (neither declares a
permission): checked with `./gradlew :app:processReleaseMainManifest` and read from
`app/build/intermediates/merged_manifest/release/processReleaseMainManifest/AndroidManifest.xml`.

## Pending

Real-camera portrait clips, TalkBack and the artboard comparison are pending steps in `docs/manual-tests.md`.
Drag and pinch have no TalkBack alternative (the item exposes a description, its selected state and a click action).
