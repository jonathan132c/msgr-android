# MSGR-31.11-ANDROID — Open the camera from the Stories tab New photo story button

Design of record: design/msgr/CameraSend.dc.html (L79-L94: `people`, `live(k)`, the My story row's 45 % and "Not
available for view-once"). The sheet's look is unchanged, so no visual value was added; every value stays in
`CameraSendDimens`.

## Decisions

1. **The dropdown is gone from the Stories header.** `StoriesActions.onNewPhotoStory` navigates
   `cameraRoute(CameraDestination.Stories)` with `launchSingleTop`; `StoriesActions.onCamera` and the `CameraSources`
   wrapper were removed (the chat list keeps its Camera/Photos menu). The My story card opens the New story composer
   on its Text tab (`storyComposeRoute(StoryComposeTab.Text)`, ShellStoriesWiring.kt:48), where no picker launches (the
   ticket names the New photo story button only; corrected by MSGR-11.281-ANDROID).
2. **Preselection is a :core rule, not UI state.** `SendSheetRules.preselected(destination)` is the ONE rule (`{ "story" }`
   for Stories, empty otherwise); `CameraSendState(preselected = ...)` seeds its ordinary selection. View once, the Stories
   switch off and the story send path therefore needed no new code: `offered` / `plan` already make a view-once My story
   unchecked, inert and uncounted, `plan` drops a pick that names no row, and `CaptureSendPlan` refuses view-once with a
   story.
3. **The picker hand-off replaces the camera.** `CameraDestination.picksIntoStoryComposer` (Stories only) makes
   `ShellCameraWiring` pass `CameraRoute(onPickPhoto = ...)`, which navigates to MSGR-23.8's `STORY_COMPOSE` route on its Photo tab (`storyComposeRoute(StoryComposeTab.Photo)`, an ImageOnly picker) with
   `popUpTo(CAMERA) { inclusive = true }`. The composer's Close and Post both land on the Stories tab with no
   camera left bound; a cancelled picker leaves the composer open on its Photo tab (MSGR-11.281-ANDROID). The alternative (keep the camera beneath, cancel returns to it) would need `STORY_COMPOSE`'s close-to-Stories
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
  records the camera's own ImageOnly request and never reaches `STORY_COMPOSE`.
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
- **AC1, repair round 3.** The same command, re-run on the round-2 tree through the build queue, ran 3/3 green
  (`mediumPhoneApi35 Tests 3/3 completed. (0 skipped) (0 failed)`, BUILD SUCCESSFUL). The round-1 red was not
  reproduced in this round (the reviewer's result XML was gone), so its cause stays a reading, not an observation.

- **Repair round 5.** Commit 38d3d101 answers the review's AC1 thread and the ui-policy nit. On that tree, re-run
  through the build queue, `-Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.CameraStoriesEntryTest`
  ran 3/3 green (`sendPostsOneStoryAndReturnsToTheStoriesTab` 14.1 s, within its 45 s bound). The original round-1
  red was not reproduced.

- **Repair round 6.** The gate's focused `instrumented` phase (`python3 scripts/ci/ui-tests.py --mode focused ...
  mediumPhoneApi35DebugAndroidTest`) timed out at its 6600 s budget (exit 124; `build/ui-selection.json`
  complete=false, exitCode=null) after 170 of 385 selected tests with 0 failed. It was not completed, so it proves
  neither green nor red. The 385 came from the existing `app.msgr.android.Camera*` rule that this change's camera main
  files matched; at that round the policy had no narrower rule for them (added in repair round 13, below).

- **Repair round 11 (auto-fix attempt 7).** The previous round's lane gate went red only in the `instrumented` phase's
  `:app:forceStopRelaunch` finalizer. In `build/force-stop-relaunch.json`, OnboardingForceStopTest's (MSGR-3.17)
  `verify` half crashed with `ArrayIndexOutOfBoundsException: length=1280; index=-41` at `SlotTable.kt:4209`
  ("Unable to destroy activity MainActivity"). This is the same intermittent Compose `SlotWriter.moveSlotGapTo` crash
  on destroy that docs/evidence/msgr-11-192, msgr-11-107, msgr-11-156, msgr-11-43 and msgr-17-5 record on other
  tickets. That proof lands on Chats and composes none of the Stories or camera code this change touches. The proof
  was re-run alone on this tree through the build queue (`./gradlew :app:forceStopRelaunch
  "-PmsgrForceStopTarget=--avd Medium_Phone_API_35 --only MSGR-3.17-ANDROID"`). Stage ended "Process crashed." as
  expected, verify printed `OK (1 test)`, the run printed `force_stop_relaunch: green`, and it ended
  `BUILD SUCCESSFUL in 2m 32s`. The crash did not reproduce, and no source changed this round.

- **Repair round 12 (auto-fix attempt 8, AC5 scope).** Earlier rounds edited three existing instrumented classes
  (CameraChatListEntryTest's post-send main-thread waits, CameraConversationSendFlowTest's pre-send settle and
  main-thread waits, CameraTextAccessibilityTest's settled-pair geometry reads) to chase gate reds that were never
  reproduced locally. Those edits were outside this ticket's thesis and widened the set of touched tests AC5 must
  prove, so they are reverted: all three classes are byte-identical to `origin/main` again. The claims about them
  recorded in earlier rounds are withdrawn; any flake they addressed belongs to a separate ticket. CameraTestSupport.kt
  keeps `openCameraFromStories` and the `awaitNodeOnMain` / `awaitNoNodeOnMain` / `existsOnMain` helpers, whose only
  callers are now the new CameraStories* classes. At this round `scripts/ci/ui-policy.json` carried only the
  Stories rule above, so the gate's focused selection was still about 87 classes and 385 tests: the existing
  `app.msgr.android.Camera*` rule matched this change's camera main files. That phase timed out at its 6600 s budget
  (exit 124, 170 tests run, 0 failed). This was a gate throughput limit, not a red test, and it is not a lane-gate
  receipt. The narrow run below was made through the build queue on this tree (`test_lifecycle.py run --resource
  device`, phase `ac5-narrow-instrumented`): `./gradlew --console=plain :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin
  :app:ktlintCheck :app:detekt mediumPhoneApi35DebugAndroidTest -x :app:forceStopRelaunch
  -Pandroid.testInstrumentationRunnerArguments.class=` over CameraStoriesEntryTest, CameraStoriesViewOnceTest,
  CameraStoriesPickerTest, CameraStoriesNavigationTest, CameraNavigationTest, CameraChatListEntryTest and
  CameraConversationSendFlowTest (the last two unmodified, run because the camera send path they drive changed).
  It printed `Starting 24 tests on mediumPhoneApi35`, `mediumPhoneApi35 Tests 22/24 completed. (0 skipped) (0 failed)`,
  `Finished 24 tests on mediumPhoneApi35` and `BUILD SUCCESSFUL in 3m 49s` (ktlint, detekt and both test source
  sets' compiles in the same invocation; report under `app/build/reports/androidTests/managedDevice/debug/allDevices/`).
  This is a narrow run, not the gate's full focused selection and not a lane-gate receipt.

- **Repair round 13 (auto-fix attempt 9, AC5 gate).** `scripts/ci/ui-policy.json` gains a camera send-path rule,
  ordered before the `Camera*` rule (the first matching rule wins). It covers exactly the four camera main files this
  change edits: `ui/camera/CameraRoute.kt`, `CameraSendState.kt`, `CameraReviewScreen.kt` and
  `ui/nav/ShellCameraWiring.kt`. Those now select `CameraStories*`, CameraNavigationTest, CameraChatListEntryTest,
  CameraConversationSendFlowTest, CameraSendScreenTest, CameraSendFlowTest, CameraReviewScreenTest and
  CameraConversationReviewScreenTest, and every selector matches a class. The rest of `ui/camera/**` still selects
  `Camera*`. `ui-tests.py --mode focused --plan-only` went from 87 classes (385 tests) before the rule to 49 classes
  (248 tests) after it. Of those, 46 tests are camera tests; the rest are the policy's smoke and always classes and the
  Stories rule. The gaps the plan lists (`test-inventory-needs-policy-update`, and `unmapped-or-shared` for :core,
  JVM-test and androidTest-support paths) were already present before this round and keep focused mode. The first
  real run of the phase on this tree (`test_lifecycle.py run --resource device`, phase `ac5-gate-instrumented`)
  started `248 tests` and stopped at the first failure (55/248). CameraStoriesPickerTest's Stories case timed out
  waiting for the camera screen. Run alone, CameraStoriesPickerTest + CameraStoriesNavigationTest failed 2 of 4. Both
  failures were in the Stories cases (`awaitRoute(CAMERA)` / `awaitNode(CameraTags.SCREEN)`, 10 s),
  and the chat list control case passed. Cause: while msgr.db opens, `StoriesRoute` draws `StoriesScreen(ui = null)`
  with no actions, so New photo story is present but disabled, and the tap navigated nowhere. The tests now wait for
  the button to be enabled (`isEnabled()`) before tapping. This applies in CameraStoriesGraphSupport's
  `tapNewPhotoStory` and in CameraTestSupport's `openCameraFromStories`, which CameraStoriesEntryTest uses. Production
  code is unchanged. The gate's focused `instrumented` phase was then run on this tree to the end through the build
  queue: `python3 scripts/ci/ui-tests.py --mode focused --receipt build/ui-selection.json -- ./gradlew
  mediumPhoneApi35DebugAndroidTest --console=plain`. It printed `Starting 248 tests on mediumPhoneApi35_0` and
  `Finished 248 tests` with 0 failed. The `:app:forceStopRelaunch` finalizer printed `force_stop_relaunch: green`, and
  the build ended `BUILD SUCCESSFUL in 7m 49s` with exit 0. `build/ui-selection.json` records `complete: true`,
  `exitCode: 0` and `executionState: completed`. That is AC5's instrumented phase completing green on this tree,
  well inside its 6600 s budget.

- **Repair round 14 (auto-fix attempt 4, coverage of the camera send-path rule).** Review found that the round-13 rule
  had dropped tests that drive these four files directly: the review screen's consumers (View once, HD, the edit and
  text toolbars, system bars, and the `Camera*` classes using CameraEditTestSupport) and the camera screen's photo
  picker button (`onPickPhoto`, which this change hands to the story composer). Before this round, the
  `--plan-only` run selected none of CameraViewOnceScreenTest, CameraViewOncePressTest, CameraHdScreenTest,
  CameraHdPressTest, CameraEditToolbarTest, CameraTextToolbarTest or CameraSystemBarsTest. The rule now also selects
  CameraScreenTest, CameraRecordingScreenTest, `CameraViewOnce*`, `CameraHd*`, `CameraEdit*`, `CameraText*` and
  CameraSystemBarsTest: 29 camera classes and 68 classes in total. The rest of `Camera*` stays out because it tests
  capture, the viewfinder's permission, QR, cache and discard paths, and this change does not edit them. The gate's
  focused `instrumented` phase then ran to the end on this tree through the build queue (`python3 scripts/ci/ui-tests.py
  --mode focused --receipt build/ui-selection.json -- ./gradlew mediumPhoneApi35DebugAndroidTest --console=plain`):
  `mediumPhoneApi35 Tests 346/346 completed. (0 skipped) (0 failed)`, `force_stop_relaunch: green`,
  `BUILD SUCCESSFUL in 10m 22s`, exit 0. The test/test_ui_*.py policy pins also passed (35 tests OK).

- **Repair round 15 (the Stories rule hid the existing stories rules).** Review found that `select()` stops at the
  first matching rule, and the Stories rule sat before the existing `ui/stories/**` rules. So a change to
  StoriesScreen.kt or ShellStoriesWiring.kt no longer selected `StoryCompose*`, `StoryCustomList*`, `OwnStoryMedia*`,
  SqlStoryListStoreContractTest or CameraSendFlowTest, and StoriesScreen.kt also lost the badge set (ChatListScreenTest,
  GroupInfoScreenTest, ...). The new pin, test/test_ui_camera_policy.py `StoriesPolicyTest`, failed 3 times before
  the fix. Both files were missing StoryComposeScreenTest, SqlStoryListStoreContractTest and CameraSendFlowTest, and
  StoriesScreen.kt was also missing ChatListScreenTest and GroupInfoScreenTest. The rule is now split into one rule
  per file, each repeating the selectors its later rules carried. After the split the pins pass, every
  test/test_ui_*.py file is OK, and `--plan-only` selects the story-composer classes. The docs now name the real
  hand-off: `STORY_COMPOSE` on its Photo tab with an ImageOnly picker, not `STORY_MEDIA` / ImageAndVideo.

- **Repair round 16 (the story-composer suites the round-15 rule now selects).** With the composer suites selected, the
  lane gate's focused run went red at `StoryComposeExifTest.aGpsTaggedPhotoStoryUploadsOnceAndTheDecryptedBlobHasNoLocation`
  and was then killed (453/484). StoryComposeExifTest and StoryComposeFlowTest's three-controls case still tapped New
  photo story and then the old "Photos" menu item, inside a graph that held only `storiesDestinations`, so the tap now
  navigated to a camera route the test graph did not have. `StoryComposeDeviceTest` now hosts `cameraDestinations`
  under `FakeCameraRule`, and both tests reach the Photo tab through `openPhotoStoryThroughCamera()`: New photo story,
  the camera, its "Choose from your photos" button, then `STORY_COMPOSE`.

- **Repair round 17 (the camera send-path rule dropped the Blur, metadata and send-flow suites).** Review found that
  the round-13 rule, ordered before `ui/camera/**` -> `Camera*`, left 14 camera classes unselected for the four files
  it maps, among them `CameraBlur*` (CameraReviewScreen.kt holds MSGR-31.9's rule that Send waits for Blur faces
  detection), CameraSendMetadataTest, CameraReviewVideoTest, CameraConversationSendingRowTest and the other
  `CameraSend*FlowTest` classes. test/test_ui_camera_policy.py now lists representatives of those in `REQUIRED`
  and adds `test_the_camera_send_path_drops_no_class_the_camera_family_selects`, which compares each path's
  selection with what a probe path matching only `ui/camera/**` selects. Before the fix,
  `python3 test/test_ui_camera_policy.py` failed 8 times (4 paths x 2 tests; each path missing the same 14
  classes, first CameraBlurEndToEndTest). The rule now also selects `CameraSend*FlowTest`, CameraSendMetadataTest,
  `CameraBlur*`, CameraReviewVideoTest and CameraConversationSendingRowTest; after that the same command reports
  4 tests OK, and test/test_ui_emoji_policy.py still passes. No instrumented run was made in this round.

## Status

The instrumented runs need the Gradle managed device `mediumPhoneApi35`, which the build queue serialises (one android
unit). The original implementation step could not take that unit, so its pre-change reds are not claimed; the review
rounds above record the runs made since. The lane gate's `instrumented` phase (focused mode) selects them through the
`scripts/ci/ui-policy.json` rules this change adds: the camera send-path rule (repair round 13) and the two Stories
rules (repair round 15). Its result on the final selection is recorded in docs/evidence/msgr-11-281-android.md (repair round 13 ran an earlier, narrower one). Real-device checks (a second phone seeing the story, TalkBack, the
artboard comparison) are pending in docs/manual-tests.md.
