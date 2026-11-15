# MSGR-23.11-ANDROID — Story viewer: evidence

The full-screen story viewer per design/msgr/StoryViewer.dc.html (the "Story viewer" artboard), route
`stories/view/{rowId}` opened from a Stories-tab row. Host: macOS, JDK 17-23, Gradle 8.11.1 (`--offline`).

## Decisions

- **Order cut at open.** The viewer walks the Stories tab's order (StoryFormat: New, then Viewed, newest first) as it
  stood when it opened, so a row that moves to Viewed while it plays does not reorder the walk. Each row's live stories
  play oldest first ("1 of n" is the oldest); a row opens at its first unviewed story, else its first.
- **Time is frame time.** A `withFrameMillis` loop adds frame time to the current story only while it plays — not
  while the Pause button is on, a press is held, the menu or the link dialog is open, its media is loading, or the
  animator duration scale is 0. The two stops are separate state (`pausedByButton`, `held`) from the timer's advance;
  expiry is a third, separate path (`recut` against the route's clock), so an expired story is SKIPPED, never closed by
  the timer. While not playing the route re-reads its clock every 250 ms, so expiry still applies.
- **Viewed is local only.** `StoryViewerSession` marks every newly shown story through one callback; the route binds it
  to `StoryDao.markViewedAsync` on a process scope. The viewer has no transport parameter at all; its only network seam
  is the media fetcher, which a text story never reaches.
- **Media.** A photo/video story goes through MSGR-5.4's :core `AttachmentDownloader` (digest BEFORE decrypt) via
  `StoryMediaFetcher`, over a synthetic one-attachment row `story-<aci>_<timestamp>` whose state stays in memory (a story
  has no attachments row). The sink is an EncryptedFile (device MasterKey, EncryptedAttachmentStore's scheme) at
  `StoryFiles.fileFor`'s path, so StoryExpiry and the Stories switch delete it and no plaintext touches disk. A download
  failure and a decrypt failure stay distinct (`StoryMediaOutcome.DownloadFailed` / `DecryptFailed`, told apart by
  whether the object GET answered 2xx) though both render "Couldn't load this story" and move on after 5 s. A video plays
  through Media3 ExoPlayer from the decrypted bytes in memory (`ByteArrayDataSource`), sound on, its bar filling over
  the player's reported duration.
- **Accessibility.** One stage node carries the description (the story text, or "Photo"/"Video" plus the caption) and
  the "Previous story"/"Next story" custom actions; the drawn text, caption and bars are `hideFromAccessibility`, so
  TalkBack reads the story once and never focuses a bar.
- **Always dark, full bleed.** The route is in the shell's full-screen set (no tab bar) and edge to edge like the call
  (no Scaffold insets); every value is in `ui/theme/StoryViewerDimens.kt`, quoting the artboard's inline styles.
- **Reply bar band.** The artboard's 96 dp band below the stage is left empty and inert: the reply/react actions and
  their storyContext / story-reaction vectors belong to the reply/react ticket.
- **Dependency.** androidx.media3 `media3-exoplayer` 1.5.1 (Apache-2.0, Google Maven; merges no permission or
  component), in gradle/libs.versions.toml and app/build.gradle.kts with its reason.
- **AC1 reading.** AC1's "a tap on the left third shows 1 of 3" is checked from the opened state (2 of 3 → 1 of 3); a
  left tap after "3 of 3" goes back to "2 of 3", the previous-story rule. The 5000 ms advance is asserted as still "2 of
  3" at 4,900 ms and "3 of 3" one frame past 5,000 ms (the frame that starts the timer counts from itself).
- **Contract.** No wire or stored format changes (no migration; `stories.viewed` shipped in 0018). The local viewed
  state is declared in contracts/msgr-23-11-android.yaml with its producer (StoryDao.markViewed via the viewer) and
  consumers (StoryFormat.sections, the viewer's start rule).

## Pre-change reds

- **StoriesScreenTest row pin (flipped on purpose).** At the fork point (d9f78cdb) MSGR-23.2 pinned every row as NOT
  clickable ("rows open nothing until the viewer registers its route"). This ticket registers the route, so that pin is
  inverted: each row now exposes a click action and a tap reports its key. This is the ticket's intent, not a weakened
  test. Every other new test is structurally red at the fork point (no viewer, route or rules exist there).
- **AC3 mutant.** With `StoryViewerSession` not calling `markViewed` (mutant, then reverted),
  `./gradlew --offline -q :app:testDebugUnitTest --tests app.msgr.android.ui.stories.StoryViewerViewedTest` →
  "2 tests completed, 2 failed" (BUILD FAILED). Restored: 2/2 green.

## Post-change results (this implementer's runs)

- `./gradlew --offline :app:compileDebugKotlin` — green.
- `./gradlew --offline :app:compileDebugAndroidTestKotlin :app:testDebugUnitTest --tests …StoryViewerRulesTest --tests
  …StoryViewerViewedTest --tests …StoryViewerMediaTest` — green: StoryViewerRulesTest 12/12, StoryViewerMediaTest 3/3
  (flipped ciphertext byte → DecryptFailed with the sink never opened and the temp file gone; blob 404 →
  DownloadFailed), StoryViewerViewedTest 2/2 (zero relay requests).
- Instrumented (`mediumPhoneApi35DebugAndroidTest`): StoryViewerScreenTest (AC1, AC4, AC7, AC9 route half),
  StoryViewerFlowTest (AC2, AC9, AC10 over MainActivity), StoryViewerExpiryTest (AC6), StoryViewerMediaFailureTest (AC5
  on device: middle ciphertext byte flipped, no file under filesDir/stories holds the plaintext), StoriesScreenTest.
  The full gate `./gradlew build check` stays the lane's gate receipt.

## The instrumented phase's red (repair, PR #116)

- **What was red.** gantry/local-ci's `instrumented` phase exited 1 on 1e3c10ab (the ticket commit, before the base
  merge): "Starting 0 tests on mediumPhoneApi35_0 … Finished 0 tests", then "Test run failed to complete.
  Instrumentation run failed due to Process crashed." and `:app:mediumPhoneApi35DebugAndroidTest FAILED`. No test
  class ran, so no test of this ticket failed. The `:app:forceStopRelaunch` proofs that finalized that same Gradle run
  used the same two APKs (`assembleDebug` UP-TO-DATE, `assembleDebugAndroidTest` from that build) on a different
  emulator (its own `--avd Medium_Phone_API_35`, not the managed `mediumPhoneApi35_0`), and each `verify` half started
  MsgrApp and MsgrTestRunner from those APKs and passed ("OK (1 test)", three times). So those APKs' startup path does
  not crash every time; the red is tied to that one managed-device launch. That run kept no logcat, so the crash's
  stack, and so its cause, is NOT established — it is recorded here as unproven, not as a flake.
- **Reruns on the current head (2a89bd40, the base merge).** The lane's own `instrumented` phase, the focused selection
  of 35 classes including all five above: "Starting 191 tests … Finished 191 tests", 0 failed, 0 skipped, the three
  force-stop-relaunch proofs green, BUILD SUCCESSFUL in 5m 39s (exit 0). This repair's device run of the five
  story classes alone, through the lifecycle wrapper:
  `./gradlew mediumPhoneApi35DebugAndroidTest --console=plain
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.StoryViewerScreenTest,app.msgr.android.StoryViewerFlowTest,app.msgr.android.StoryViewerExpiryTest,app.msgr.android.StoryViewerMediaFailureTest,app.msgr.android.StoriesScreenTest`
  → "Starting 18 tests … Finished 18 tests", tests=18 failures=0 errors=0 skipped=0 (StoryViewerScreenTest 9,
  StoryViewerFlowTest 3, StoryViewerExpiryTest 1, StoryViewerMediaFailureTest 1, StoriesScreenTest 4), then the
  finalizing `:app:forceStopRelaunch` green for all three proofs, BUILD SUCCESSFUL in 5m 1s (exit 0).
- **Third repair's attempt to reproduce it (still 2a89bd40).** The red run's exact command, every one of its 35
  `-Pandroid.testInstrumentationRunnerArguments.class=` classes and its `--no-parallel --max-workers=4
  -Pandroid.experimental.androidTest.numManagedDeviceShards=1` flags, through the lifecycle wrapper on the device queue:
  "Starting 191 tests … Finished 191 tests", 0 failed, 0 skipped, the three force-stop-relaunch proofs green, BUILD
  SUCCESSFUL in 6m 29s (exit 0). The red is still not reproduced.
- **What the remaining record narrows it to.** "Starting 0 tests" means the process died before AndroidJUnitRunner
  reported a test count. So it died in MsgrApp.onCreate, in MsgrTestRunner.onCreate, or while the runner scanned the
  35 classes, before any test body ran. None of those three is code this ticket changed: the ticket adds no startup
  work, no Application or runner change, and no static initializer in a test class. The red run's own logcat was not
  kept. The only one left on disk (`adb.021.logcat.aborted.txt`, from the second repair's green five-class run at 03:01) shows lowmemorykiller
  "low watermark is breached" kills while the instrumentation process was starting, so this emulator image does start
  under memory pressure. It is not the red run's log and does not prove the cause.
- No source change answers the red: no failing assertion, crash stack or reproducing run exists to fix against, and a
  change made without one would be a guess. Should the startup crash come back, keep that run's logcat; its
  "FATAL EXCEPTION" or lowmemorykiller line names the cause.

## Fifth repair: the link dialog pauses on its own flag (review thread PRRT_kwDOU_Np6c63eCvG)

- **Cause.** One `overlay` flag in StoryViewerRoute fed both the More options menu (`menuOpen = overlay`) and the
  pause, and StoryViewerScreen wired the link chip's `onDialog` to `actions.onMenu`. A chip tap therefore opened the
  "Go to chat" menu together with the "Open <host>?" dialog, and dismissing the menu cleared the pause while the dialog
  still showed, so the story played (and could advance) under it.
- **Fix.** `StoryViewerActions.onDialog` is the dialog's own callback; the route holds `menuOpen` and `dialogOpen`
  apart, passes only `menuOpen` to the menu, and pauses on `menuOpen || dialogOpen`. StoryLinkChip reports the dialog
  closed if it leaves composition while asking, so a story that moves on never stays paused.
- **Pre-fix red.** New StoryViewerFlowTest case `theLinkChipOpensOnlyItsDialogWhichHoldsTheStoryUntilCancelled` (a
  link on Mara's second story; tap the chip, assert the dialog and no GO_TO_CHAT node, hold across 5 s, Cancel, resume),
  alone through the lifecycle wrapper on mediumPhoneApi35 before the source change: failures=1, "Did not expect any
  node but found '1' node that satisfies: (TestTag = 'story-viewer.go-to-chat')" at StoryViewerFlowTest.kt:128.
- **Post-fix.** `./gradlew :app:mediumPhoneApi35DebugAndroidTest
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.StoryViewerFlowTest,app.msgr.android.StoryViewerScreenTest`
  through the lifecycle wrapper: tests=13 failures=0 errors=0 skipped=0 (StoryViewerFlowTest 4 incl. the new case,
  StoryViewerScreenTest 9), the finalizing `:app:forceStopRelaunch` green. Then `:app:compileDebugUnitTestKotlin
  :app:compileDebugAndroidTestKotlin :app:detekt` exit 0.

## Current repair: the force-stop finalizer (2026-11-14)

The feedback's latest `instrumented` failure is different from the older zero-test startup crash above. The stored
PR #116 receipt `3fafa0217a1a464d80905206897de577` is for `89f3f56b`, after the link-dialog fix. Its lifecycle log
`4b5ae471d1ff4877989dde506e184512/stdout.log` reports "Starting 192 tests" and "Finished 192 tests", with 0 failed,
then `:app:forceStopRelaunch FAILED`: the stage ended before publishing its pid, inside Compose measure/layout.
The next receipt, `f66811dd3ffe407aae12a1500d383f24`, reused those managed-device test results but ran the finalizer
again. Its lifecycle log `2cdd794cf70d4b8b9c26a55b9ef62ea0/stdout.log:171` records NoteToSelfForceStopTest's verify
process crashing at activity destruction with `ArrayIndexOutOfBoundsException: length=640; index=-41` in
`SlotWriter.moveSlotGapTo`, then exits 1 at `:app:forceStopRelaunch`. These are stored logs, not runs of this repair.

Both OnboardingForceStopTest and NoteToSelfForceStopTest used `createEmptyComposeRule()` (pre-edit lines 47 and 50).
They now queue effect resumptions with `StandardTestDispatcher`, following PrivacyFlagSecureTest's existing
main-test-clock confinement pattern. This targets background state resumptions overlapping main-thread layout or
composition disposal; that causal explanation remains **unproven**. Onboarding's footer scrolls now use bounded
gesture/clock steps until the button's measured bounds are inside the viewport, since Compose 1.8.3's
`performScrollTo` can loop before queued scroll effects run. The force-stop, stored-state and zero-resend assertions
are retained. No viewer behavior, gate selection or success criteria changed.

No setup, build, lint, test compilation or device test ran in this model step: the controller owns those checks.
The targeted finalizer command for the controller is `./gradlew :app:forceStopRelaunch --console=plain`; the touched
module also needs `:app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:ktlintCheck :app:detekt`,
followed by the controller's instrumented gate. No local red or green is claimed for this repair.

## Pending on a real phone

Video with sound, gesture feel, TalkBack and the artboard comparison: docs/manual-tests.md, "MSGR-23.11-ANDROID".
