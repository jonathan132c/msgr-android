# MSGR-11.214-ANDROID — two MSGR-27.2-ANDROID review nits

Fast follow of MSGR-27.2-ANDROID (1dp press growth on every button). Both nits are fixed in the diff; neither is
declined. Nothing else changes.

## Nit 1 — unfilled 44dp header buttons pressed as a circle

Cause: `PressIndicationNode.draw` (PressIndication.kt) picks `CircleShape` when a control is square. The conversation
`HeaderButton` (ConversationScreen.kt), the Calls `CallBackButton` (CallsScreen.kt), and the image viewer's and the
view-once viewer's Close (ImageViewer.kt, ViewOnceViewer.kt) are bare 44x44dp clickables with no press surface, so the
theme's indication drew a 22dp+1 circle; the chat list's `HeaderButton` is `pressFill(surface,
RoundedCornerShape(MsgrDimens.headerButtonCorner))` and pressed as a 14dp+1 rounded square.

Fix: new `Modifier.headerButtonPress(interactions, enabled, onClick)` (ui/theme/HeaderButtonPress.kt) =
`pressRaised(RoundedCornerShape(MsgrDimens.headerButtonCorner), enabled, interactions)` + `clickable(interactions,
MsgrPressIndication, …, Role.Button)`, used at exactly those four sites with a remembered `MutableInteractionSource`.
Feeding the clickable's source to the press surface is the established MSGR-27.2 review-round-1 pattern (`ownsPress`):
the surface owns the press, its key presses and the focus ring, and the indication defers, so no second press is drawn.
The node's circle rule is unchanged (other square icon buttons keep it). Still no clip before the clickable.

Scope decisions: StoriesScreen's header button (storiesButtonSize) is not named by the nit and keeps its circle press.
Hover is kept: a surface-owned press makes MsgrPressIndication skip its mouse-hover fill, so `headerButtonPress` passes
`pressRaised(…, hover = true)` and the surface draws that raised rest fill itself (in the header-corner square) while
its source reports a `HoverInteraction`. Every other `pressRaised`/`pressFill` keeps `hover = false`, so FolderChip,
the Timer row and the rest are unchanged.

Test: instrumented `PressHeaderShapeTest` (both themes, LocalPressProbe): each of the four buttons, held, reports a
settled frame grown exactly 1dp per side with top-start corner `(headerButtonCorner + 1dp)` px, and no circle frame
inside it; the chat list's Camera is the 15dp reference. Its `aMouseOverTheHeaderButtonsDrawsTheRaisedHoverFill`
moves a mouse over each of the four and reads a rendered pixel 4dp inside the left edge: raised while hovered, not
raised once the mouse leaves (acceptance round 1: the first diff had dropped the hover fill). Red with
`headerButtonPress` passing `hover = false`: `conversation header button: hovered pixel #FF0F1315, expected
#FF1F262A`; green with `hover = true` (focused run of PressHeaderShapeTest, PressIndicationTest, PressReviewFixesTest,
PressKeyFeedbackTest, HeaderButtonPressGrowthTest: 13 tests, 0 failures). `HeaderButtonPressGrowthTest` (rendered pixel just outside
the edge) is unchanged and still green, so the growth is not clipped.

- Pre-fix red (unchanged worktree, Medium Phone API 35 managed device): FAILED —
  `dark conversation header button: held corner px (a circle's is 60.625) expected:<39.375> but was:<60.625>`.
- Post-fix: green.

## Nit 2 — Enter, D-pad centre or Space showed no press feedback

Cause: MsgrTheme sets `LocalRippleConfiguration = null`, and `PressFillNode` with no interaction source watched
pointers only (`trackPress`, a `SuspendingPointerInputModifierNode`). A Material button's clickable (and a Box
clickable under a rest-drawn `pressFill`, whose indication defers to the surface) handled the key but nothing drew.

Fix: ui/theme/PressKeys.kt — the pure rule `pressKeyChange(key, type, repeatCount)` (Enter, NumPadEnter,
DirectionCenter, Spacebar; first key down presses, key up releases, auto-repeat and other keys nothing) and
`PressKeyNode`, a `KeyInputModifierNode` that reads them on the PREVIEW pass (the clickable inside consumes them on
the bubbling pass) and never consumes one. `PressFillNode` delegates it and presses exactly when a pointer would
(no source, enabled); a release is always honoured, and focus leaving the control while a key is held releases it.
A source-fed surface (e.g. the four header buttons above) already sees key presses through the clickable's source.

Test: instrumented `PressKeyFeedbackTest` (keyboard input mode, requestFocus, performKeyInput; touch mode restored
after each test): a `pressRaised` TextButton and a `pressFill` PrimaryButton — per key (Enter, D-pad centre, Space) a
settled 1dp-grown press frame on key down, the TextButton's interior pixel turning raised and back, the fill at rest
after key up, exactly one click per press; focus moving away while Enter is held releases the press with no click.
App JVM `PressKeysTest` pins the pure rule.

- Pre-fix red (the `PressKeyNode` delegation removed, Medium Phone API 35): all three FAILED —
  `Key code: 283467841536 PrimaryButton settled progress expected:<1.0> but was:<0.0>`,
  `held PrimaryButton settled progress expected:<1.0> but was:<0.0>`, and
  `no press frame inside Rect.fromLTRB(63.0, 69.0, 240.0, 174.0) (raised=true) among 0 recorded`.
- Post-fix: green.

## No other behavior change

Focused run, Medium Phone API 35 managed device, through the kit's test_lifecycle wrapper (`--resource device`):
`./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=` PressKeyFeedbackTest,
PressHeaderShapeTest, PressIndicationTest, PressReviewFixesTest, PressIndicationSweepTest, HeaderButtonPressGrowthTest,
ChatListMotionObserverTest — 17 tests, 0 failures. PressIndicationSweepTest needed no expectation change (it does not
enumerate the four buttons). App JVM `:app:testDebugUnitTest --tests PressKeysTest --tests PressGrowthTest`: 12 tests,
0 failures. Lint: `:app:detekt :app:ktlintCheck :app:lintDebug :app:compileDebugUnitTestKotlin
:app:compileDebugAndroidTestKotlin` green.

### ReturnToCallBannerTest (review round 1, AC2)

The review's focused instrumented receipt and its standalone rerun, both on PR head dbcc6ee8 and run one after the
other on the shared Medium Phone API 35 device, each failed one case:
`ReturnToCallBannerTest > theBannerFollowsTabsAndBackgroundAndReturnsToTheSameCallWithoutANewOffer` —
`ComposeTimeoutException: Condition still not satisfied after 10000 ms` (one of the test's `ASYNC_TIMEOUT_MS`
waits; the log does not name which). The other 346 tests of the selection passed.

What this diff changes on the banner's path: `ReturnToCallBanner` (ui/nav/ShellCallsWiring.kt) is a source-less
`pressFill`, so of this diff it only gains the delegated `PressKeyNode` (reads Enter/D-pad centre/Space on the preview
pass, never consumes; no key event is sent by the test) and the `hovered` draw branch, which is always false for it
(`collect()` returns before reading a source, and `hover` defaults to false). Neither runs a wait, changes layout or
semantics, or touches navigation, the call runtime or FLAG_SECURE, which is what the test's waits observe.

Re-runs on this tree (origin/main merged in, aeeff3ac + the round-2 nit fix), Medium Phone API 35, through the kit's
lifecycle wrapper (`--resource device`), the test task forced with `--rerun` so Gradle cannot report a cached result:
`./gradlew :app:mediumPhoneApi35DebugAndroidTest --rerun -x :app:forceStopRelaunch
-Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ReturnToCallBannerTest`, three times in a row —
3/3 green each time (3 tests, 0 failures); round 2's standalone run of the same class was also 3 tests, 0 failures.
Without `--rerun` the task reports UP-TO-DATE and runs nothing, so an unforced repeat is not evidence.

Decision: no source or test change for it. The failure did not reproduce on this tree, nothing in the diff reaches the
conditions the test waits on, and a 10 s `ASYNC_TIMEOUT_MS` timeout on a loaded device is the flake class that
constant's own KDoc records (RegistrationTestSupport.kt). A base-branch run was not made here: the repair may write only
inside this worktree, so no second checkout of main exists to run it against. The full focused phase on this tree is
the Gate step's to run.

The full lane gate (all `.claude/gate-plan.json` phases) is run by the lane's Gate phase.
