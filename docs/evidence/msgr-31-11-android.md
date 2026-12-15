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
  pre-key refresh before Send and bound the send's own signals by `PREKEY_SETTLE_MS` (45 s). Not reproduced locally.
  After the change, `mediumPhoneApi35DebugAndroidTest` over `CameraChatListEntryTest`, `CameraStoriesEntryTest` and
  `CameraConversationSendFlowTest` ran 9/9 green.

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
  After the change, the class and `CameraStoriesEntryTest` ran 9/9 green.

- **Repair round 5.** Commit 38d3d101 answers the review's AC1 thread and the ui-policy nit, so no source changed
  this round. The previous gate's `instrumented` phase stopped at 170 of 385 tests with 0 failed, which is an
  interrupted run and not a red test. On the round-4 tree, re-run through the build queue,
  `-Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.CameraStoriesEntryTest` ran 3/3 green
  (`sendPostsOneStoryAndReturnsToTheStoriesTab` 14.1 s, within its 45 s bound), and `CameraTextAccessibilityTest`
  ran 6/6 green. The original round-1 red was not reproduced.

## Status

The instrumented runs need the Gradle managed device `mediumPhoneApi35`, which the build queue serialises (one android
unit). The original implementation step could not take that unit, so its pre-change reds are not claimed; the review
rounds above record the runs made since. The lane gate's `instrumented` phase (focused mode, selected through the
`scripts/ci/ui-policy.json` entry) runs them too. Real-device checks (a second phone seeing the story, TalkBack, the
artboard comparison) are pending in docs/manual-tests.md.
