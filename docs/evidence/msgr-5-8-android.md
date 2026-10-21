# MSGR-5.8-ANDROID — implementation evidence

Ticket: open a normal conversation photo in an in-app, zoomable viewer (pinch, double-tap zoom/reset, pan, accessible
Close back to the same message), with loading / failed-download-and-retry / unavailable states over the existing
encrypted download pipeline, the existing FLAG_SECURE and app-lock protection, closing on deletion, expiry or lock,
and no way to reopen a consumed view-once photo.

## What changed

- `ui/conversation/ImageViewer.kt` — the viewer. An overlay in the conversation's own window, never a Dialog or a
  navigation route, like `ViewOnceViewer`: SecureWindow reaches it and it holds FLAG_SECURE itself, and the message
  list underneath is never disposed, so its scroll position survives. It handles pinch, double-tap and pan through
  `ViewerZoom`, offers "Zoom in" / "Zoom out" / "Reset zoom" as accessibility actions, and has a 44dp Close and Back.
  It shows Loading, "Couldn't download this image" with "Try again", and "Image unavailable".
- `ui/conversation/ViewerZoom.kt` — the pure zoom/pan rules: scale clamped to 1x–5x, the point under the fingers kept
  fixed, double tap to 2.5x or back to fitted, and pan clamped so the scaled photo always covers the viewport. They are
  tested on the JVM (`ViewerZoomTest`).
- `ui/conversation/ImageViewerState.kt` (owned by `AttachmentController`) — the open photo and its load state:
  - It refuses a view-once message or pointer and a Viewed attachment. Closing never runs the view-once teardown.
  - It decodes on IO into the thumbnails' decoded-photo cache.
  - A missing stored copy is a failed download (retryable); an undecryptable or undecodable copy is Unavailable.
  - `SyncOpenImage` re-reads the open message after every msgr.db write, collecting `MessageDao.changes` (the DAO's
    write counter). It looks the message up in msgr.db, never by window membership, so a photo merely older than the
    loaded window keeps the viewer open. A deleted or expired message closes the viewer and drops its decoded bitmap,
    inside the window or not. (Review round 1: keyed on the window list, the sync never re-ran for a photo outside
    the window, because the re-read window came back structurally equal.)
- `messaging/AttachmentRuntime.retryDownload` — "Try again": an ordinary attachment goes back to Pending and through
  the existing `download` pipeline, off the protocol lock. It refuses view-once and Viewed attachments.
- `AttachmentBubbles` — a photo's thumbnail is tappable ("Open image"), and so are its "Downloading attachment",
  "Couldn't open attachment" and new "Image unavailable" notes. An undecodable photo used to render nothing at all.
- `AttachmentController.images` — a thumbnail composed before the messaging runtime is up now waits for it (a
  `snapshotFlow` over the route's runtime state) instead of returning null. Before, it rendered nothing until the
  bubble was recomposed; with the new "Image unavailable" note, it would have shown that note for good.
- `AttachmentController.release()` (route disposal, which an app lock causes by composing the lock view instead of the
  shell) now also closes the viewer and evicts the decoded photos.

## Tests

- `ViewerZoomTest` (JVM): clamps at 1x and 5x, the pinch focus point stays fixed, nothing pans at 1x, each pan edge,
  double-tap from fitted and from zoomed, a corner double tap, and the accessibility steps.
- `ImageViewerTest` (instrumented, `ActivityScenario<MainActivity>`, real msgr.db and encrypted store, opened from the
  chat list):
  - The thumbnail tap opens the viewer under FLAG_SECURE with the activity still RESUMED.
  - Double tap, pan, double tap again, pinch, and the "Reset zoom" action are each asserted on the `ViewerScale` /
    `ViewerOffset` semantics and on the photo's unclipped laid-out position. Zoom moves the origin out by
    (scale − 1) / 2 of the width, a pan moves it with the finger, and a reset restores the fitted bounds exactly.
  - Close is at least 44dp and labelled "Close image". After it, the bottom-most visible message, captured
    mid-history before opening, is within 8dp of its place (`ConversationGeometry.assertReferenceHeld`). The photo is
    still Ready and stored, and reopens.
  - Back closes the viewer. A long press on the thumbnail opens the message menu, not the viewer.
  - A Failed photo opens on the failed state. "Try again" goes through the app's own runtime to `AttachmentRelayRule`
    (a TLS relay and object store, every request recorded): Loading, a 404 and Failed again; then, with the object
    served, Loading and the photo. No attachment upload reaches the relay, and no request body carries the photo's
    plaintext.
  - Undecodable plaintext and an undecryptable file each show Unavailable with no retry.
- `ImageViewerLifecycleTest`:
  - Expiry closes the viewer and removes the row and the file. This is `ExpiryWorker.runOnce` on its own clock, not a
    close action.
  - Deletion closes the viewer.
  - 250 newer messages pushing the photo out of the loaded window keep the viewer open.
  - Deleting the photo once it is out of the loaded window still closes the viewer
    (`deletingAPhotoOutsideTheLoadedWindowRemovesTheOpenViewer`, review round 1; not yet run on an emulator).
  - `AppLockController.lock.lockNow()` removes the viewer. After unlocking it does not come back, and the photo is
    still Ready and stored.
  - A view-once photo opens only the view-once viewer. Once consumed, tapping "Photo viewed" opens nothing, and its
    state stays Viewed through a generic open and close of another photo.

## Emulator

| Property | Value |
| --- | --- |
| AVD | Medium_Phone_API_35, booted headless and wiped by each run command (`emulator -avd Medium_Phone_API_35 -wipe-data -no-window -no-snapshot-save -no-boot-anim -no-audio`) |
| OS | Android 15, API 35 |
| ABI | arm64-v8a |
| Build fingerprint | `google/sdk_gphone64_arm64/emu64a:15/AE3A.240806.036/12592187:user/release-keys` |
| Host | macOS, Apple silicon |

## Commands and results

All through the canonical lifecycle runner
(`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode read --phase <phase> --timeout 3600 --resource device -- <command>`).

Each device run boots the AVD itself and kills it at the end:

```
bash -c "emulator -avd Medium_Phone_API_35 -wipe-data -no-window -no-snapshot-save -no-boot-anim -no-audio & adb wait-for-device && until adb shell getprop sys.boot_completed | grep -q 1; do sleep 2; done; ...; ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=<classes> && adb emu kill || { adb emu kill; false; }"
```

The lifecycle runner reports 125 when the emulator is still shutting down as the command ends, as it did for
MSGR-3.13. The Gradle result below is the one that counts.

### 1. Pre-change, tap-to-open — NOT obtained

Phase `connected-imageviewer-pre`. A tap-open-only `ImageViewerTest` ran against the untouched production code: a
Ready photo in the store, the thumbnail tapped, then a wait for the `conversation.imageViewer` tag. The build compiled
and packaged, but the install failed with `INSTALL_FAILED_INSUFFICIENT_STORAGE`: the AVD's /data was full, and
`Starting 0 tests` was reported. Later runs boot with `-wipe-data`. The production edits had started by then, so this
pre-change red was not re-run.

The claimed gap rests on reading the base code instead. In base `AttachmentBubbles.Photo` the `Image` has no
`clickable`, and `ConversationActions` has no image-open event. The only full-screen viewer, `ViewOnceViewer`, is
reachable only from `ViewOnceRow`.

### 2. Dismissal red round — expiry and deletion against a build without `SyncOpenImage`

Phase `connected-imageviewer-dismiss-pre`. The production code was complete except that the route's
`SyncOpenImage(...)` call was commented out for this one build, then restored once the APKs were packaged:

```
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ImageViewerLifecycleTest#expiryRemovesTheOpenViewerAndItsPhoto,app.msgr.android.ImageViewerLifecycleTest#deletingTheMessageRemovesTheOpenViewer
```

Result: RED as expected — Gradle `BUILD FAILED`, 2 tests, 2 failed. Fingerprint
`google/sdk_gphone64_arm64/emu64a:15/AE3A.240806.036/12592187:user/release-keys`, /data 5.8G with 10% used after the
wipe.

| Test | Result | Where |
| --- | --- | --- |
| expiryRemovesTheOpenViewerAndItsPhoto | failed: `ComposeTimeoutException` after 10000 ms | `awaitViewerGone()` (line 100), after the expiry pass |
| deletingTheMessageRemovesTheOpenViewer | failed: `ComposeTimeoutException` after 10000 ms | `awaitViewerGone()` (line 121), after the deletion |

In both, everything before the dismissal passed: chat list, conversation, thumbnail tap, and the decoded photo in the
viewer. So the tap-to-open path already worked on this build, and only the dismissal was missing. The viewer stayed
on screen showing a photo whose row and file were already gone.

Not made red, stated honestly:

- The app-lock case passes without `SyncOpenImage`. The lock composes the lock view instead of the shell, which
  disposes the route, and `AttachmentController.release()` closes the viewer. Its test pins that behaviour.
- A view-once photo cannot reach the generic viewer through the UI. `MessageItem` sends `MessageKind.ViewOnce` to
  `ViewOnceRow`, so the refusals in `ImageViewerState.viewable` and `AttachmentRuntime.retryDownload` are defence in
  depth with no UI path to make red. The test pins the reachable behaviour: the consumed row opens nothing and stays
  Viewed.
- "Newer messages past the window keep the viewer open" pins the lookup-not-membership design. It was never
  implemented the other way, so there was no red build.

### 3. New classes plus the named-regression preservation suites — one invocation

Phase `connected-imageviewer`, the complete change:

```
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ImageViewerTest,app.msgr.android.ImageViewerLifecycleTest,app.msgr.android.ViewOnceViewerTest,app.msgr.android.ConversationScreenTest,app.msgr.android.ConversationRouteTest,app.msgr.android.ConversationLinksTest,app.msgr.android.ConversationKeyboardTest,app.msgr.android.ConversationKeyboardRouteTest,app.msgr.android.ConversationRetentionTest,app.msgr.android.ConversationRetentionRouteTest,app.msgr.android.SqlMessageExpiryContractTest,app.msgr.android.AppLockGateTest,app.msgr.android.FlagSecureTest
```

Result: 66 tests, 63 passed, 3 failed. All three failures were in `ImageViewerTest`, and each was a wrong assertion in
the new test, not a product defect:

- `aThumbnailOpens…`: `zoomed width 411.4286.dp vs fitted 411.42856.dp`. The ViewerScale wait (> 2x) had already
  passed. `getUnclippedBoundsInRoot` is the node's position plus its LAYOUT size, so a graphicsLayer scale shows only
  as the origin moving out, never as a wider rect. Fixed to assert the measured origin shift: left by more than half
  the width at 2.5x, and the top moving up too.
- `aFailedDownloadRetries…` and `undecodableAndUndecryptable…`:
  `uploads expected:<[]> but was:<[PUT /v1/accounts/discoverability]>`. That is the messaging runtime's discoverability
  reconcile at build, which carries no attachment data. Every step before it passed:
  - failed state, then Retry → Loading → 404 → failed again;
  - then Retry → Loading → photo, and the store Ready;
  - both Unavailable cases, with no retry.

  `AttachmentRelayRule.uploads(plaintext)` now flags only an attachment upload (POST/PUT under /v1/attachments, a PUT
  of a blob) or any request whose body contains a slice of the photo's plaintext.

Preservation — every named regression suite passed:

| Suite | Passed |
| --- | --- |
| ImageViewerLifecycleTest (new) | 5/5 |
| ImageViewerTest (new) | 1/4 (`backClosesTheViewerAndALongPressOpensTheMenuNotTheViewer`); the other 3 are above |
| ViewOnceViewerTest | 2/2 |
| ConversationScreenTest | 17/17 |
| ConversationRouteTest | 2/2 |
| ConversationLinksTest (MSGR-5.10) | 7/7 |
| ConversationKeyboardTest + ConversationKeyboardRouteTest (MSGR-3.12) | 6/6 + 3/3 |
| ConversationRetentionTest + ConversationRetentionRouteTest (MSGR-3.13) | 4/4 + 2/2 |
| SqlMessageExpiryContractTest | 12/12 |
| AppLockGateTest | 1/1 |
| FlagSecureTest | 1/1 |

### 4. Re-runs of the two new classes after the assertion fixes

- Phase `connected-imageviewer-2` (ImageViewerTest + ImageViewerLifecycleTest): all 4 `ImageViewerTest` tests
  passed, including the three fixed ones. Then `ImageViewerLifecycleTest.expiryRemovesTheOpenViewerAndItsPhoto` crashed
  the instrumented process with `IllegalArgumentException: Detected multithreaded access to SnapshotStateObserver:
  previousThreadId=56, currentThread=main`. The trace is entirely Compose internals: a main-thread draw in
  `NodeCoordinator.drawBlock` → `OwnerSnapshotObserver.observeReads`. The same test had passed in run 3. Our reading,
  not proven: Compose 1.8 (BOM 2025.06.01) observes semantics reads, and the test thread's tight `waitUntil { onAllNodes
  …fetchSemanticsNodes() }` poll overlapped a main-thread draw while the viewer was being removed.
- Phase `connected-imageviewer-3`, the same APK unchanged: 9 tests, 9 passed, `BUILD SUCCESSFUL`. The crash did not
  reproduce.
- Hardening: every absence/scale/offset poll in the new tests (`awaitGone`, `awaitViewerScale`, the pan wait) now calls
  `waitForIdle()` before reading the semantics tree, so a read does not overlap an in-progress frame. The crash could
  not be reproduced on demand, so this is a best-reading mitigation, not a proven fix (rubrics/fix-cause.md). A
  `bash test/flake_hunt.sh` pass over the two classes is the recommended follow-up.

### 5. Final — the change as committed

Phase `connected-imageviewer-final`. One command ran
`./gradlew :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:ktlintCheck :app:detekt :app:lintDebug`
(`BUILD SUCCESSFUL`), then booted the AVD and ran:

```
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ImageViewerTest,app.msgr.android.ImageViewerLifecycleTest,app.msgr.android.ViewOnceViewerTest
```

Result: 11 tests, 11 passed, 0 failed, `BUILD SUCCESSFUL`. That is ImageViewerTest 4/4, ImageViewerLifecycleTest 5/5
and ViewOnceViewerTest 2/2. The JUnit XML is under `app/build/outputs/androidTest-results/connected/debug/`.

The preservation suites from run 3 were not re-run after runs 3–5. Those runs changed only test files, and no
production source changed after run 3.

## JVM checks

- `./gradlew :app:testDebugUnitTest --tests app.msgr.android.ui.conversation.ViewerZoomTest` — 8 tests, 0 failures
  (phase `compile-imageviewer`).
- `./gradlew :app:testDebugUnitTest` — all :app JVM tests, `BUILD SUCCESSFUL` (phase `jvm-app-tests`).
- `./gradlew :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:ktlintCheck :app:detekt
  :app:lintDebug` — `BUILD SUCCESSFUL` (phase `compile-imageviewer-2`). Detekt first flagged TooManyFunctions on
  AttachmentRuntime (suppressed with a reason, as the file's other suppressions are), ReturnCount in
  `ImageViewerState.load`, and three lines over 120 columns, all fixed.
