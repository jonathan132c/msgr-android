# MSGR-23.11-ANDROID — story viewer

## Status

Implementation is present. The implementer ran the host-side checks on 2026-11-19 and the eleven instrumented
classes on 2026-11-24 (see below). The RED proof of the entry regression and the full gate were NOT run by the
implementer; they belong to the controller's focused gate. This document does not claim any acceptance criterion as passed.

## Executed checks (implementer, 2026-11-19)

All through the kit's `test_lifecycle.py run` wrapper with `--cwd` at the ticket worktree.

| Command | Result |
| --- | --- |
| `./gradlew :core:test --tests 'app.msgr.core.stories.*' --tests 'app.msgr.core.attachments.*' --tests 'app.msgr.core.messaging.StoryReceiveTest'` | BUILD SUCCESSFUL; no `<failure>`/`<error>` in `core/build/test-results/test` (StoryViewerTest 6, StoryPlaybackTest 3, StoryViewerPrivacyTest 1, StoryMediaDownloadTest 4, AttachmentDownloaderTest 9, InMemoryStoryStoreContractTest 7 cases, plus the existing story/attachment classes) |
| `./gradlew :app:testDebugUnitTest --tests 'app.msgr.android.ui.stories.*' --tests 'app.msgr.android.ui.nav.*'` | BUILD SUCCESSFUL |
| `./gradlew :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin` | BUILD SUCCESSFUL (after the fixes below; Media3 1.6.1 resolved from Google Maven) |
| `./gradlew :core:ktlintCheck :core:detekt :core:compileTestKotlin :app:ktlintCheck :app:detekt :app:lintDebug :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin` | exit 0 |

After that run, two small edits were made: StoryViewerRoute remembers one `EncryptedStoryStore` per open viewer
(StoryVideoPlayer keys its player on the store), and StoryMediaRuntime's once-per-process staging sweep moved from
`store()` into `load()` (IO) so `store()` does no disk work in composition. A second implementer pass the same day
re-verified them (lifecycle receipts, all `exitCode: 0`, `outcome: completed`):

| Command | Result |
| --- | --- |
| `./gradlew :core:ktlintCheck :core:detekt :core:compileTestKotlin :app:ktlintCheck :app:detekt :app:lintDebug :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin` | exit 0 |
| `./gradlew :core:test --tests 'app.msgr.core.stories.*' --tests 'app.msgr.core.attachments.*' --tests app.msgr.core.messaging.StoryReceiveTest :app:testDebugUnitTest --tests 'app.msgr.android.ui.stories.*' --tests 'app.msgr.android.ui.nav.*'` | exit 0 |
| `./gradlew :app:lintRelease :app:assembleRelease` | exit 0 (Media3 survives R8 minification; release lint clean) |
| `contract_gate.py … MSGR-23.11-ANDROID --worktree … --json` | `breaking: false`, `severity: safe` (structural only) |

Re-verified unchanged on 2026-11-23 (implementer resume; no source edits). Gradle printed BUILD SUCCESSFUL for both
commands. The lifecycle wrapper exited 125 after Gradle finished only because it could not write its receipt into the
missing `build/evidence/` directory:

| Command | Result |
| --- | --- |
| `./gradlew :core:ktlintCheck :core:detekt :core:compileTestFixturesKotlin :core:compileTestKotlin :app:ktlintCheck :app:detekt :app:lintDebug :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin` | BUILD SUCCESSFUL |
| `./gradlew :core:test --tests 'app.msgr.core.stories.*' --tests 'app.msgr.core.attachments.*' --tests app.msgr.core.messaging.StoryReceiveTest :app:testDebugUnitTest --tests 'app.msgr.android.ui.stories.*' --tests 'app.msgr.android.ui.nav.*'` | BUILD SUCCESSFUL; no `<failure>`/`<error>` in either module's results |
| kit `source_size.py`-equivalent line count over app/ and core/ Kotlin | no file at or above 700 lines |
| `contract_gate.py … MSGR-23.11-ANDROID --worktree … --json` | `breaking: false`, `severity: safe` (structural only) |

Fixes made while running them:

- androidTest did not compile: `performSemanticsAction(SemanticsActions.CustomActions)` is not valid for a
  `List<CustomAccessibilityAction>` key. StoryViewerAccessibilityTest and StoryViewedPersistenceTest now read the
  stage's CustomActions and invoke the named action on the UI thread (ImageViewerTest's pattern) and assert it was
  handled. StoryViewerNavigationTest's system Back no longer uses Espresso (not a dependency); the viewer test base
  now uses `createAndroidComposeRule<ComponentActivity>()` and dispatches `onBackPressedDispatcher.onBackPressed()`.
- Android lint: `StaticFieldLeak` — StoryMediaRuntime cached an `EncryptedStoryStore` (holds the application
  Context) in an object field; it now keeps only a once-per-process "swept" flag and builds the store per load.
  `UseKtx` — `String.toUri()` in StoryVideoDataSource and `String.toColorInt()` in StoryViewerScreen.
- detekt/ktlint: long lines, magic HTTP status numbers (now the named `PERMANENT` set, as the pre-change
  AttachmentDownloader had), a `var` that could be `val`, and ktlint wrapping (applied with `ktlintFormat`, which
  changed only this ticket's files).

## Design summary

The production entry is Stories row → encoded `stories/view/{rowId}` → StoryViewerRoute → StoryViewerScreen. It holds
SecureWindow independently of block_screenshots; the shell removes tab chrome and lets the viewer handle insets once.
Go to chat resolves person ACI to the direct conversation ID, or group ID to the group's conversation. Close, Back,
downward swipe and explicit chat navigation stop playback without emitting natural completion.

Core StoryViewer captures New then Viewed order and chronological story identities. Entry chooses first unviewed,
otherwise first. Viewed emissions update flags without recapturing order; incoming stories do not lengthen a session.
Frame duration drives text/photo/failure playback. Hold, manual pause, modal controls and lifecycle are independent;
wall-clock expiry runs even with pause/reduced motion. Reduced motion fixes the current bar at half and suppresses
automatic advancement, including video natural end. Progress is drawing only, with no semantics node. The stage
owns its description/custom actions; chrome and the host-confirmed link are separate accessible siblings.

AttachmentPointerDownloader is the shared MSGR-5.4 download/integrity/decrypt path. The chat adapter preserves
Ready/Failed/Pending behavior; stories create no message or attachment-table rows. StoryMediaRuntime streams decrypted
bytes into an EncryptedFile stage and checks validity on the database writer before renaming. Stage and final
basenames match, preserving encrypted-file associated data. Network/bulk file work stays off the database writer.
Photo decoding is sampled and memory-only. Video seeks stream through a fixed scratch buffer from encrypted input.

Media3 1.6.1 is pinned in the catalog (Apache-2.0, Google Maven). App-only exoplayer/ui; no session service, HTTP
module, native decoder extension, new repository or permission. Repositories, target 17, warnings-as-errors and gate
definitions are unchanged. The merged manifest and release minification are for the controller's gate to exercise.

The approved plan's bundled MP4 is implemented as StoryVideoFixture: a short AVC/AAC tone clip generated in memory
with platform encoders and a fixture-only MP4 muxer, so no binary of unknown provenance is committed. Media3 tests
await ready, first rendered frame, audio-position advancement, end and release. Audible output is a real-device
observation.

## Device run (implementer, 2026-11-24)

`./gradlew :app:mediumPhoneApi35DebugAndroidTest -x forceStopRelaunch -Pandroid.testInstrumentationRunnerArguments.class=<the
eleven classes below>` (Gradle Managed Device, API 35; the unrelated force-stop finalizer excluded). It ran
StoryViewerEntryRegressionTest, StoryViewerNavigationTest, StoryViewerPlaybackTest, StoryViewerExpiryTest,
StoryViewerAccessibilityTest, StoryViewerLayoutTest, StoryViewerMediaTest, StoryVideoPlaybackTest,
StoryViewedPersistenceTest, StoryMediaLifecycleTest and SqlStoryStoreContractTest.

- First run: 36/39 passed. Three failed:
  - Go to chat through MainActivity: `setCurrentState must be called on the main thread`. The lookup
    coroutine resumed off the main thread under the test's continuation interceptor. Fixed by launching it on
    `Dispatchers.Main.immediate`, the repo's convention for navigation after a lookup (CallsRoute, AddMembersRoute).
  - The entry test's natural completion under animator scale 1: the clock was auto-advancing, and with per-frame
    playback it never went idle, so all the stories played in virtual time before the first assertion. This was a test
    sequencing defect. The test now holds the clock before the row tap and advances frames until each signal holds.
  - The paused video's progress moved 0.032 → 0.038 after the `paused` event. The player keeps settling its audio
    position for a few ms after pausing. The route now freezes the video bar while playback is not running.
- After the fixes, all 39 of 39 passed (receipt `build/evidence/story-device-all.json`, `exitCode: 0`). App
  ktlintCheck, detekt, lintDebug, compileDebugUnitTestKotlin, compileDebugAndroidTestKotlin and the
  `app.msgr.android.ui.stories.*` JVM tests also exited 0.

## Review round 1 repair, attempt 2 (2026-11-24)

- Pre-fix red (attempt 1's focused instrumented gate, lifecycle run 558ca3a1): one failure,
  `StoryViewerMediaTest.aVerifiedPhotoIsDescribedWithItsCaptionAndUsesFiveSecondPlayback`: `assertExists` found no
  node with description "Third" after `step(5000)`. Fail-fast stopped the run at 207/228.
- Best reading, not reproduced locally because the device queue never admitted the single-class rerun: the review's
  per-frame-recomposition fix moved `StoryViewerProbe.frame` from a composition `SideEffect` to a `snapshotFlow`.
  The probe can now report progress in the frame where it is written, which removes the one frame of slack that the
  exact 5,000 ms held-clock step relied on. The advance then lands in the step's last frame, and its recomposition
  needs one more frame. Production playback is unchanged.
- Repair: the photo test and `StoryViewerPlaybackTest`'s second-story case now bracket the boundary like the
  corrupt-photo case: still on the story at 4,800 ms, and on the next story 300 ms later.
- Post-fix: `:core:compileTestKotlin :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin` exited 0.
  The targeted device run of the Media/Playback/Expiry classes never left the device queue and was stopped, so the
  device result comes from the controller's gate.

## Review round 2 repair: capped photo read (2026-11-24)

- Finding: `StoryMediaRuntime.photo()` read the whole decrypted file with `readBytes()` before any size check, so an
  oversized photo story could throw OutOfMemoryError past `Messaging.guarded` (which catches only Exception).
- Pre-fix red: `StoryPhotoBytesTest` run against a `read` that was `input.readBytes()` (the pre-fix behaviour) via
  `./gradlew :app:testDebugUnitTest --tests app.msgr.android.attachments.StoryPhotoBytesTest`: 4 tests, 2 failed
  (the cap+1 and over-cap cases).
- Fix: `attachments/StoryPhotoBytes` caps the read at 16 MiB (`AttachmentPointer.MAX_GIF_BYTES`). It stops at cap+1
  and pre-sizes the buffer from the pointer size. `photo()` refuses a pointer size above the cap before reading. It
  still decrypts once and decodes bounds and pixels from those bytes, and an OOM decode returns null.
- Post-fix: the same test passed 4 of 4. `:app:detekt :app:lintDebug :app:compileDebugUnitTestKotlin
  :app:compileDebugAndroidTestKotlin` exited 0.
- Follow-up (2026-11-25): only the decode caught OutOfMemoryError; the read (and its `toByteArray` copy) did not.
  Pre-fix red: the new case `running out of memory while reading is null` (an InputStream whose `read` throws
  OutOfMemoryError) failed with `OutOfMemoryError: simulated` escaping `StoryPhotoBytes.read`. Fix: `read` returns
  null on OutOfMemoryError, and `photo()` wraps the whole read plus decode in one `catch (OutOfMemoryError)`.
  Post-fix: `StoryPhotoBytesTest` 5 of 5, `:app:compileDebugUnitTestKotlin detekt` exited 0.

## Pending (controller)

- The RED run of StoryViewerEntryRegressionTest against the base, the contract gate's publish step and the focused gate.
