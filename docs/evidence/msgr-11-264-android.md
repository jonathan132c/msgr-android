# MSGR-11.264-ANDROID — implementation evidence

Fast follow: the three review nits from MSGR-31.23-ANDROID (Add text). All three are addressed; none is declined.

## Nits and resolution

1. **The text field's tokens copied the message field's.** `CameraSendDimens.textInk/textFieldHeight/textFieldRadius/
   textFieldPadding` were their own literals equal to `fieldInk/fieldHeight/fieldRadius/fieldPadding`. They are now
   references, plus `textHint = fieldHint`; `textFieldStyle` stays the display face on purpose (the item itself is drawn
   in it), said in the block comment.
2. **The entry field showed no placeholder.** `TextEntryField`'s decoration box draws `camera_edit_text_hint`
   ("Add text…") in `textFieldStyle` / `textHint` while `state.selectedValue` is empty, as `CameraReviewScreen`'s message
   field does with its hint.
3. **The text item's accessibility node was smaller than 44dp.** It was exactly the glyph box (a one-letter item is
   narrow and about 6 % of the photo's short edge tall). `TextLayer` now renders each item through a private
   `TextItemNode`: an outer box of at least `CameraSendDimens.textItemMinTarget` (= `MinTouchTarget`, 44dp) per axis,
   centred on the glyph box, carrying the description, selected state and click (the click only when the layer is
   enabled, as before); the inner box is the glyph box at its exact size and keeps the selection outline. Neither box
   takes pointer input, so `textGestures` / `hitText` (glyphs plus `textHitSlop`) are untouched and the padding is
   semantic only. The inner box carries the test-only tag `CameraTags.EDIT_TEXT_GLYPHS` (a bare test tag is not an
   accessibility node; asserted below). One `TextLayer` serves the photo and the clip, so both are covered.

## Change

- `app/.../ui/theme/CameraSendDimens.kt`: the aliases, `textHint`, `textItemMinTarget`.
- `app/.../ui/camera/CameraTextOverlay.kt`: the hint; `TextItemNode`.
- `app/.../ui/camera/CameraTags.kt`: `EDIT_TEXT_GLYPHS`. `app/src/main/res/values/strings_camera_send.xml`: the hint.
- Tests: JVM `CameraTextTokensTest` (new); instrumented `CameraTextAccessibilityTest` (new).
- docs: this note, CLAUDE.md, docs/manual-tests.md (TalkBack, pending).

No `core`, manifest, build-script or contract change. `scripts/ci/ui-policy.json` is untouched, so the new string is an
"unmapped-or-shared" gap in `build/ui-selection.json` (pending, not a failure), as in MSGR-11.259.

## Tests

- `CameraTextTokensTest` pins each alias to its message-field token and `textFieldStyle != fieldStyle`. The values are
  equal before and after the change, so it is green against the old copies too; it pins the REFERENCE only against a
  mutant (raising a message-field token must move the text field's). The mutant red was not run in this round.
- `CameraTextAccessibilityTest` (rule chain of `CameraTextGestureTest`): hint present and inside the field's measured
  bounds; hint gone after typing (waits on the edit probe) and back after clearing; for the narrow item "i" the node is
  at least 44dp on both axes (`assertWidthIsAtLeast` / `assertHeightIsAtLeast`), the glyph box is under 44dp on both axes,
  strictly smaller than the node and centred on it within 1px; the item is still exactly one described node and the
  glyph box has no click action or description; the node's `OnClick` still reopens the field. Pre-fix, the hint,
  44dp and glyph-box cases are red (no hint node, glyph-sized node, no `EDIT_TEXT_GLYPHS` node); the one-node and
  OnClick cases are regression guards. The pre-fix instrumented run was not made.

## Results

Run in the worktree through `test_lifecycle.py` (macOS host):

- `compile-tests`: `:app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin` green.
- `postfix-jvm`: `:app:ktlintCheck :app:detekt :app:testDebugUnitTest --tests CameraTextTokensTest --tests
  CameraEditPaletteTest` green.
- `postfix-static`: `:app:lintDebug :app:compileDebugAndroidTestKotlin` green.
- `postfix-instrumented` (`:app:mediumPhoneApi35DebugAndroidTest`, class filter `CameraTextAccessibilityTest` +
  `CameraTextGestureTest`): "Finished 10 tests on mediumPhoneApi35", 0 failed, 0 skipped. (The task also finalizes with the
  force-stop relaunch proofs, all green.) The wider camera regression classes (CameraTextDiscardTest, CameraTextToolbarTest,
  CameraEditAccessibilityTest, the send flows) were not run locally; the lane gate's focused `Camera*` selection runs them.

## Gate

The lane's Gate phase runs `.claude/gate-plan.json`; `instrumented` is required because the diff touches app/src/main and
app/src/androidTest. Its receipts, not these local runs, establish the gate. TalkBack on a real phone is a pending step in
docs/manual-tests.md.
