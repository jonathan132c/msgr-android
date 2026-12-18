# MSGR-31.11-ANDROID — Open the camera from the Stories tab New photo story button

Design of record: design/msgr/CameraSend.dc.html (L79-L94: `people`, `live(k)`, the My story row's 45 % and "Not
available for view-once"). The sheet's look is unchanged, so no visual value was added; every value stays in
`CameraSendDimens`.

## Decisions

1. **The dropdown is gone from the Stories header.** `StoriesActions.onNewPhotoStory` navigates
   `cameraRoute(CameraDestination.Stories)` with `launchSingleTop`; `StoriesActions.onCamera` and the `CameraSources`
   wrapper were removed (the chat list keeps its Camera/Photos menu). The My story card still opens the composer's
   picker directly (the ticket names the New photo story button only).
2. **Preselection is a :core rule, not UI state.** `SendSheetRules.preselected(destination)` is the ONE rule (`{ "story" }`
   for Stories, empty otherwise); `CameraSendState(preselected = ...)` seeds its ordinary selection. View once, the Stories
   switch off and the story send path therefore needed no new code: `offered` / `plan` already make a view-once My story
   unchecked, inert and uncounted, `plan` drops a pick that names no row, and `CaptureSendPlan` refuses view-once with a
   story.
3. **The picker hand-off replaces the camera.** `CameraDestination.picksIntoStoryComposer` (Stories only) makes
   `ShellCameraWiring` pass `CameraRoute(onPickPhoto = ...)`, which navigates to the existing `STORY_MEDIA` route with
   `popUpTo(CAMERA) { inclusive = true }`. The composer's Close/cancel and Post both land on the Stories tab with no
   camera left bound. The alternative (keep the camera beneath, cancel returns to it) would need `STORY_MEDIA`'s `onPosted`
   to pop the camera too; the ticket only requires that the composer's picker opens, so the simpler back behaviour was
   chosen. A reviewer who prefers the other can change the one `popUpTo`.
4. **No new route.** One camera route, three tokens; `CameraNavigationTest` and `CameraStoriesNavigationTest` pin it.
5. **File size.** `CameraRoute.kt` (544 lines) and `CameraReviewScreen.kt` (524) grew by a few lines only; the rules
   live in :core and the wiring files.

## Commands (run in the worktree through the lifecycle wrapper)

```
python3 .claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode read --phase core-unit \
  --timeout 1800 --resource device -- ./gradlew --console=plain :core:test \
  --tests=app.msgr.core.camera.SendSheetRulesTest --tests=app.msgr.core.camera.CameraDestinationTest \
  --tests=app.msgr.core.messaging.CaptureSendStoriesEntryTest
python3 .claude/hooks/test_lifecycle.py run ... --phase app-unit ... -- ./gradlew --console=plain \
  :app:testDebugUnitTest --tests=app.msgr.android.ui.camera.CameraSendStateTest
python3 .claude/hooks/test_lifecycle.py run ... --phase instrumented --resource device -- ./gradlew \
  mediumPhoneApi35DebugAndroidTest --console=plain \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.<Class>
```

## Results

- JVM, post-change: `SendSheetRulesTest`, `CameraDestinationTest`, `CaptureSendStoriesEntryTest` (core) and
  `CameraSendStateTest` (app) are green (BUILD SUCCESSFUL; XML under `core/build/test-results/test/` and
  `app/build/test-results/testDebugUnitTest/`). After that run only formatting changed (one ktlint line break in
  `SendSheetRules.preselected`, KDoc line wraps, a detekt `@Suppress("LongParameterList")` on `CameraRoute`).
- Lint: `:core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck` green. Test compile: `:app:compileDebugAndroidTestKotlin
  :app:compileDebugUnitTestKotlin :core:compileTestKotlin` green.
- Instrumented classes added: `CameraStoriesEntryTest` (AC1), `CameraStoriesViewOnceTest` (AC2),
  `CameraStoriesPickerTest` (AC3), `CameraStoriesNavigationTest` (AC4). They use only tags, strings and seams that exist
  on the base, so their pre-fix reds are: AC1/AC4 — the New photo story tap opens the Camera/Photos menu, the camera
  never appears; AC2 — the precondition "My story On / Send to 1" fails (nothing preselected); AC3 — the Stories camera
  records the camera's own ImageOnly request and never reaches `STORY_MEDIA`.
- Pre-fix red runs and post-fix instrumented runs: see the status line below.

## Mutant reds (JVM) — designed, NOT yet executed

The mutants below are what the new JVM tests are written to catch; they were not run in this step (the build queue was
saturated), so no red is claimed. Run each against the new tests before relying on them:

1. `SendSheetRules.preselected` returning `emptySet()` turns the SendSheetRulesTest Stories cases, the CameraSendStateTest
   Stories cases and CaptureSendStoriesEntryTest's first case red.
2. `CameraDestination.picksIntoStoryComposer` returning false turns CameraDestinationTest red.
3. `CameraSendState` ignoring `preselected` turns the CameraSendStateTest Stories cases red.

## Review round 1 (PR #196)

- **AC1 instrumented red.** Two direct runs of `CameraStoriesEntryTest` failed
  `sendPostsOneStoryAndReturnsToTheStoriesTab` with a ComposeTimeoutException in `awaitNode(heading("Stories"))` (10 s)
  after Send. Reading of the cause (not reproduced in this round, so not claimed as proven): a story-only plan has no
  chat row to close on, so `CaptureSend` answers only once `StoryPublishing.post` has stripped, uploaded and sent the
  story to every audience peer; that per-peer send takes the protocol lock the launch's pre-key pool generation holds
  (measured past 10 s on the emulator, docs/evidence/msgr-28-3-android.md). The test now settles the launch's pre-key
  refresh (`awaitSharePreKeyRefresh`) before Send and waits on the post's own end — the Stories heading or the sheet's
  `SEND_ERROR` line, which fails the test by name — within `STORY_POST_TIMEOUT_MS` (45 s). Production code is unchanged.
- **AC1, repair round 2.** With only the settle before Send, `./gradlew --console=plain mediumPhoneApi35DebugAndroidTest
  -x :app:forceStopRelaunch -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.CameraStoriesEntryTest`
  was still red, 2 of 3: `newPhotoStoryOpensTheCameraInOneTapWithNoPhotosMenu` and
  `sendPostsOneStoryAndReturnsToTheStoriesTab` timed out (10 s) in `openCameraFromStories`'s
  `awaitNode(hasTestTag(CameraTags.SCREEN))` (CameraTestSupport.kt:354) — the camera opened under the launch's pre-key
  pool generation too, before the settle was reached. The class now settles that refresh (`openCamera()`:
  `awaitSharePreKeyRefresh`, then `openCameraFromStories`) before the camera opens in every case. After the change the
  same command ran 3/3 green.
- **ui-policy nit.** ShellStoriesWiring.kt / StoriesScreen.kt now select `CameraStories*` and `CameraNavigationTest`
  instead of the whole `Camera*` suite (plus `Stories*`, `MyStory*`, PressRowSweepTest as before).
- **The same wait in the sibling send tests.** The round-1 gate's 363-test `instrumented` run failed only
  `CameraChatListEntryTest.sendAsksWhoUntilAChatIsPickedThenSendsToItAndReturnsToTheChatList` at its 10 s
  `awaitNode(heading("Chats"))` after Send, with the send still in flight at teardown: the same protocol-lock wait.
  It, and `CameraConversationSendFlowTest`'s send (whose outbox PUT takes the same lock), now settle the launch's
  pre-key refresh before Send. Not reproduced locally. (Repair round 6 restored the original 10 s post-send bounds;
  see below. The "9/9 green" first recorded here had no receipt and is superseded by round 6's run.)

- **AC1, repair round 3.** The same command, re-run on the round-2 tree through the build queue, ran 3/3 green
  (`mediumPhoneApi35 Tests 3/3 completed. (0 skipped) (0 failed)`, BUILD SUCCESSFUL). The round-1 red was not
  reproduced in this round (the reviewer's result XML was gone), so its cause stays a reading, not an observation.

- **Gate red, repair round 4.** The focused `instrumented` phase stopped at its first failure,
  `CameraTextAccessibilityTest > anEmptyTextFieldShowsTheAddTextHintInsideThePill` (MSGR-11.264, merged from main).
  The class run alone on the branch tree was red the same way: `the hint Rect.fromLTRB(74.0, 394.0, 330.0, 457.0)
  lies inside the field Rect.fromLTRB(32.0, 1187.0, 1048.0, 1303.0)`. The review sits under `imePadding()`, and the
  test read the field's bounds while the keyboard's inset animation was still moving it, then read the hint's bounds
  after the field had settled. The test now awaits the geometry (bounded by `ASYNC_TIMEOUT_MS`) before asserting. Its
  centring sibling reads two bounds while the keyboard hides, so it awaits the same way. No production code changed.
  After the change, the class and `CameraStoriesEntryTest` were run together (no receipt kept; see round 6).

- **Repair round 5.** Commit 38d3d101 answers the review's AC1 thread and the ui-policy nit, so no source changed
  this round. The previous gate's `instrumented` phase stopped at 170 of 385 tests with 0 failed, which is an
  interrupted run and not a red test. On the round-4 tree, re-run through the build queue,
  `-Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.CameraStoriesEntryTest` ran 3/3 green
  (`sendPostsOneStoryAndReturnsToTheStoriesTab` 14.1 s, within its 45 s bound), and `CameraTextAccessibilityTest`
  ran 6/6 green. The original round-1 red was not reproduced.

- **Repair round 6.** The gate's focused `instrumented` phase (`python3 scripts/ci/ui-tests.py --mode focused ...
  mediumPhoneApi35DebugAndroidTest`) timed out at its 6600 s budget (exit 124; `build/ui-selection.json`
  complete=false, exitCode=null) after 170 of 385 selected tests with 0 failed. It was not completed, so it proves
  neither green nor red. The 385 come from the existing `app.msgr.android.Camera*` rule that this change's camera main
  files match; the policy is unchanged. The post-send waits in `CameraChatListEntryTest` (the Chats heading, one
  submitted message) and `CameraConversationSendFlowTest` (the first message PUT) are back to their original 10 s
  bounds (`awaitNode` / `ASYNC_TIMEOUT_MS`) after the pre-key settle; no measured send duration backed 45 s.
  Receipt pending: `./gradlew --console=plain mediumPhoneApi35DebugAndroidTest -x :app:forceStopRelaunch
  -Pandroid.testInstrumentationRunnerArguments.class=` over CameraChatListEntryTest, CameraConversationSendFlowTest,
  CameraTextAccessibilityTest, CameraStoriesEntryTest, CameraStoriesNavigationTest, CameraStoriesPickerTest and
  CameraStoriesViewOnceTest was queued through the build queue but never got the android unit this round, so no result
  is claimed.

- **Repair round 7.** The ui-policy nit is answered by 38d3d101 (`scripts/ci/ui-policy.json` lines 135-147: the
  Stories files select `CameraStories*` and `CameraNavigationTest`, not `Camera*`). The post-send waits are
  `ASYNC_TIMEOUT_MS` / `awaitNode` again (CameraChatListEntryTest 99-101, CameraConversationSendFlowTest 130, 139,
  177); `PREKEY_SETTLE_MS` bounds only the pre-send settle in ShareTestSupport.kt. The gate's focused run selected 87
  classes (the existing `Camera*` rule matches this change's camera main files) and hit its 6600 s timeout: a
  throughput limit, not a red test. The narrow command above, plus `CameraNavigationTest`, ran on the round-6 tree:
  `mediumPhoneApi35 Tests 29/29`, 1 failed — `CameraTextAccessibilityTest > anEmptyTextFieldShowsTheAddTextHintInsideThePill`:
  `the hint Rect.fromLTRB(74.0, 394.0, 330.0, 457.0) lies inside the field Rect.fromLTRB(32.0, 1057.0, 1048.0, 1173.0)`.
  Round 4's wait passed, but the test then read the field and the hint again, and each fetch waits for idle, so the two
  reads came from different keyboard-inset frames (a hint 63 px high centred in a 116 px field puts that field at
  y 368, not 1057; the hint is inside the field's decoration box by construction). The test, and its centring sibling,
  now assert on the read that satisfied the wait: both nodes read until two consecutive reads agree (bounded by
  `ASYNC_TIMEOUT_MS`). No production code changed. After the change, the class alone
  (`-Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.CameraTextAccessibilityTest`) ran
  `mediumPhoneApi35 Tests 6/6 completed. (0 skipped) (0 failed)`, BUILD SUCCESSFUL; the other 23 tests of the narrow
  run were green before the change and their files are untouched.

- **Repair round 8.** The round-7 gate's focused `instrumented` phase failed fast at test 24 of 385:
  `CameraChatListEntryTest > sendAsksWhoUntilAChatIsPickedThenSendsToItAndReturnsToTheChatList` threw
  `IllegalArgumentException: Detected multithreaded access to SnapshotStateObserver: previousThreadId=79),
  currentThread=main` from a main-thread draw, surfaced through `awaitNode(heading("Chats"))` at line 99 (the wait
  just after Send). The trace is Compose internals only: the test thread's semantics read (Compose 1.8 observes it)
  overlapped a main-thread draw while the send navigated away — the family MSGR-5.8 recorded for the image viewer.
  It was not reproduced locally, so the cause is our reading, not proven. The post-send navigation waits in
  `CameraChatListEntryTest`, `CameraConversationSendFlowTest` and `CameraStoriesEntryTest` now read the semantics
  tree on the main thread (`awaitNodeOnMain` / `awaitNoNodeOnMain` / `existsOnMain` in CameraTestSupport.kt, walking
  the activity window's compose roots inside `runOnUiThread`), so no test-thread read can overlap a draw there. The
  assertions are unchanged. No production code changed. A 15/15 green run of four of the classes was recorded here
  without a kept receipt; round 9 below supersedes it.

- **Repair round 9 (AC5 receipt).** No source changed beyond round 8's test helpers. No post-send wait in the Camera
  tests uses `PREKEY_SETTLE_MS` (it bounds only the pre-send `awaitSharePreKeyRefresh()`). The ui-policy nit stays
  answered by 38d3d101 (`scripts/ci/ui-policy.json` lines 135-147). The gate's full focused selection is about 87
  classes and 385 tests, because the existing `app.msgr.android.Camera*` rule (lines 112-134) matches this change's
  camera main files (`ui/camera/CameraRoute.kt`, `CameraReviewScreen.kt`, `CameraSendState.kt`,
  `ui/nav/ShellCameraWiring.kt`), and `ui-tests.py` `select()` takes the first matching rule. That selection does not fit
  the 6600 s budget (the earlier gate stopped at 170 of 385 with 0 failed), which is a throughput limit, not a red test.
  The policy is unchanged. The AC5 proof for the tests this change touches or adds is the narrow run, made through the
  build queue on this tree (`test_lifecycle.py run --resource device`):
  `./gradlew --console=plain mediumPhoneApi35DebugAndroidTest -x :app:forceStopRelaunch
  -Pandroid.testInstrumentationRunnerArguments.class=` over CameraChatListEntryTest, CameraConversationSendFlowTest,
  CameraTextAccessibilityTest, CameraStoriesEntryTest, CameraStoriesNavigationTest, CameraStoriesPickerTest,
  CameraStoriesViewOnceTest and CameraNavigationTest. It printed `mediumPhoneApi35 Tests 29/29 completed. (0 skipped)
  (0 failed)`, `Finished 29 tests on mediumPhoneApi35` and `BUILD SUCCESSFUL in 2m 38s` (report under
  `app/build/reports/androidTests/managedDevice/debug/allDevices/`). Before it, `:app:compileDebugAndroidTestKotlin
  :app:compileDebugUnitTestKotlin :app:ktlintCheck :app:detekt` and `:core:compileTestKotlin
  :app:compileReleaseUnitTestKotlin` passed.

- **Repair round 10 (auto-fix attempt 6).** CameraChatListEntryTest called `relay.mailbox.awaitSharePreKeyRefresh()`
  twice in a row before Send. The duplicate call and its comment were removed, and the MSGR-11.261 call and comment
  were kept. Then this run went through the build queue (`test_lifecycle.py run --resource device`) on this tree:
  `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=` over
  CameraChatListEntryTest, CameraConversationSendFlowTest, CameraTextAccessibilityTest, CameraStoriesEntryTest,
  CameraStoriesViewOnceTest, CameraStoriesPickerTest and CameraStoriesNavigationTest. It printed `mediumPhoneApi35_0
  Tests 25/25 completed. (0 skipped) (0 failed)`. Its `:app:forceStopRelaunch` finalizer printed
  `force_stop_relaunch: green`, and the run ended `BUILD SUCCESSFUL in 5m 54s` with exit 0. This is a narrow run and
  not the gate's full focused selection. It is not a lane-gate receipt, and that selection's 6600 s budget is still
  unmeasured on this tree. The changed JVM tests (`:core:test` for CameraDestinationTest, SendSheetRulesTest and
  CaptureSendStoriesEntryTest, plus `:app:testDebugUnitTest` for CameraSendStateTest) ended `BUILD SUCCESSFUL`.
  A re-run of only the three existing classes this change modifies, through the build queue on the same tree
  (`./gradlew mediumPhoneApi35DebugAndroidTest --console=plain
  -Pandroid.testInstrumentationRunnerArguments.class=` CameraChatListEntryTest, CameraConversationSendFlowTest,
  CameraTextAccessibilityTest), printed `Finished 13 tests on mediumPhoneApi35_0` with `(0 failed)`,
  `force_stop_relaunch: green` and `BUILD SUCCESSFUL in 10m 19s`, exit 0. `ui-tests.py --mode focused --plan-only`
  on this tree selects 87 classes: the existing `app.msgr.android.Camera*` rule (`scripts/ci/ui-policy.json` lines
  112-134) matches this change's camera main files. That selection is unchanged here.

- **Repair round 11 (auto-fix attempt 7).** Round 10's lane gate went red only in the `instrumented` phase's
  `:app:forceStopRelaunch` finalizer. In `build/force-stop-relaunch.json`, OnboardingForceStopTest's (MSGR-3.17)
  `verify` half crashed with `ArrayIndexOutOfBoundsException: length=1280; index=-41` at `SlotTable.kt:4209`
  ("Unable to destroy activity MainActivity"). This is the same intermittent Compose `SlotWriter.moveSlotGapTo` crash
  on destroy that docs/evidence/msgr-11-192, msgr-11-107, msgr-11-156, msgr-11-43 and msgr-17-5 record on other
  tickets. That proof lands on Chats and composes none of the Stories or camera code this change touches. The proof
  was re-run alone on this tree through the build queue (`./gradlew :app:forceStopRelaunch
  "-PmsgrForceStopTarget=--avd Medium_Phone_API_35 --only MSGR-3.17-ANDROID"`). Stage ended "Process crashed." as
  expected, verify printed `OK (1 test)`, the run printed `force_stop_relaunch: green`, and it ended
  `BUILD SUCCESSFUL in 2m 32s`. The crash did not reproduce, and no source changed this round.

## Status

The instrumented runs need the Gradle managed device `mediumPhoneApi35`, which the build queue serialises (one android
unit). The original implementation step could not take that unit, so its pre-change reds are not claimed; the review
rounds above record the runs made since. The lane gate's `instrumented` phase (focused mode, selected through the
`scripts/ci/ui-policy.json` entry) runs them too. Real-device checks (a second phone seeing the story, TalkBack, the
artboard comparison) are pending in docs/manual-tests.md.
