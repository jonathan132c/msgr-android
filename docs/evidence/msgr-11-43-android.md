# MSGR-11.43-ANDROID — implementation evidence

Ticket: the one review nit left from MSGR-5.8-ANDROID, `ImageViewerState.kt:148`. A cancelled decode could put the
plaintext bitmap back into the decoded cache after `dismiss()` had removed it. When the open message is deleted or
expires, `dismiss()` calls `close()` (which cancels the decode job) and then `decoded.remove(key)` right away. A decode
already running inside `withContext(Dispatchers.IO)` is not interrupted by that cancellation: it finished, called
`decoded.put(key, bitmap)` on IO, and the photo of a message that no longer exists stayed in memory, in the cache the
thumbnails share.

## What changed (first version; superseded by "Review round 1" below)

- `ui/conversation/ImageViewerState.kt`:
  - `load()` no longer writes the cache inside the IO block. The block maps the outcome exactly as before:
    - no stored file → `DownloadFailed`;
    - a null decode → `Unavailable`;
    - `IOException` / `GeneralSecurityException` → logged as `image_viewer_open_failed` and `Unavailable`.
  - The `Ready` bitmap is put into `decoded` after `withContext` returns, on the caller's main-thread context.
    `dismiss()` also runs on the main thread, so the two are ordered. A put that ran first is removed by `dismiss()`.
    Once `dismiss()` has cancelled the job, `withContext` throws `CancellationException` on resuming instead of
    returning, so the put never runs.
  - Two default-valued internal constructor parameters, `store` (the runtime's `EncryptedAttachmentStore`) and
    `decode` (`AttachmentBitmaps::decode`). They exist only so the test can hold a decode inside its IO block.
    `AttachmentController`'s call site is unchanged.
- No other production file changed. The thumbnail path's own late put (`AttachmentController.images`, `decoded.put`
  inside its IO block) is not one of the ticket's listed nits and is left as it was.

One consequence beyond `dismiss()`: a plain `close()` (Back or X) during a decode also cancels it, so that decode no
longer warms the cache either. Before, it put the bitmap even though the viewer was closed. The next open or thumbnail
decodes the photo again. Nothing visible changes. Review round 1 removed this consequence and closed the thumbnail
path too.

## Review round 1

The first version moved the viewer's put after `withContext`, so it ran only when the decode was not cancelled. The
review found two problems:

- **[important]** That also changed `close()`. A decode cancelled by Back or the X no longer warmed the cache. That is
  a behavior change beyond the listed nit.
- **[pre-existing]** The thumbnail loader (`AttachmentController.images`) shares the same cache and key, and puts its
  decode from IO. `dismiss()` never cancels it, so it could put the photo of a gone message back.

What changed:

- New `ui/conversation/DecodedPhotos.kt` wraps the shared `LruCache`. `forget(key)` removes the photo and remembers
  the key. `put` refuses a remembered key. The check, the put and the removal run under one lock, so their order
  holds whatever thread each runs on.
- `ImageViewerState.dismiss()` calls `forget` instead of `remove`. `load()` puts inside its IO block again, as it did
  before this ticket, but through `DecodedPhotos.put`. A decode that finishes after a plain `close()` still warms the
  cache. A decode that finishes after `dismiss()` is refused.
- `AttachmentController` builds its cache as `DecodedPhotos`. Its thumbnail put is unchanged and now goes through the
  same refusal. `closeViewOnce` keeps its plain `remove`, and `release` keeps `evictAll`.

Pre-fix red for the close behavior, phase `repair1-close-warm-red`. The new test was added and run before any
production edit:

```
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ImageViewerCacheRaceTest
```

Result: 3 tests, 1 failed, Gradle exit 1:
`aDecodeFinishingAfterAPlainCloseStillWarmsTheSharedCache` failed with
`java.lang.AssertionError: cached photo after a plain close`.

The thumbnail path was not reproduced through `AttachmentController` itself, because that needs a running messaging
runtime. Instead, `aThumbnailDecodeFinishingAfterDismissNeverPutsThePhotoBackInTheCache` makes the same late put from
IO on the shared cache after a dismissal.

Post-fix checks:

- Phase `repair1-compile` ran
  `./gradlew :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:ktlintCheck :app:detekt -q`.
  It exited 0.
- Phase `repair1-connected-postfix` ran `ImageViewerCacheRaceTest`, `ImageViewerLifecycleTest` and
  `ImageViewerTest`, 15 tests. The process crashed in `ImageViewerLifecycleTest.deletingTheMessageRemovesTheOpenViewer`
  with a Compose `SlotWriter.moveSlotGapTo` `ArrayIndexOutOfBoundsException` while `MainActivity` was being destroyed.
- Phase `repair1-connected-rerun` ran the same command with no code change. Result: 15 of 15 passed,
  `BUILD SUCCESSFUL`, Gradle exit 0. The lifecycle runner exited 125 because the emulator was still shutting down.
  The teardown crash did not come back, and its cause was not found.

### Review round 1, AC2 — repeated runs with `ImageViewerCacheRaceTest` in them

The review's second AC2 point: the only repeated run that included the new test
(`verify:ac2:gmd-image-viewer-suites-3x`) failed once, in `ImageViewerLifecycleTest.expiryRemovesTheOpenViewerAndItsPhoto`
with `IllegalArgumentException: performMeasureAndLayout called during measure layout`, and was never rerun green.

All runs below are the round-1 code above, on the Gradle managed device, through the lifecycle runner, using
`build/msgr-11-43/gmd3x.sh` (gitignored). Each run is
`./gradlew mediumPhoneApi35DebugAndroidTest --rerun -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ImageViewerCacheRaceTest,app.msgr.android.ImageViewerLifecycleTest,app.msgr.android.ImageViewerTest`,
15 tests. The script copies each run's managed-device results (JUnit XML, per-test logcat) aside, so a failing run's
trace survives the next run.

| Phase | Runs | Green | Red |
| --- | --- | --- | --- |
| `repair2-compile-gmd3x-b` | 3 | 2 | run 2: `ImageViewerLifecycleTest.deletingAPhotoOutsideTheLoadedWindowRemovesTheOpenViewer`, `CalledFromWrongThreadException: Only the original thread that created a view hierarchy can touch its views. Expected: main Calling: DefaultDispatcher-worker-4` |
| `repair2-capture-wrong-thread` | 6 | 6 | none |
| `repair2-capture-wrong-thread-2` (stop at first red) | 4 | 3 | run 4: `ImageViewerLifecycleTest.newerMessagesPushingThePhotoOutOfTheLoadedWindowKeepTheViewerOpen`, `performMeasureAndLayout called during measure layout` |

So 11 of 13 runs were green, and `ImageViewerCacheRaceTest` passed 5/5 in all 13. The phase `repair2-compile-gmd3x-b`
first ran `./gradlew :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:ktlintCheck :app:detekt -q`,
which exited 0.

What the captured trace shows, and what it does not:

- The red in run 4 is at `ImageViewerLifecycleTest.kt:146`, the `awaitNode` in `pushThePhotoOutOfTheWindow` while 250 rows
  are being inserted. A main-thread draw (`AndroidComposeView.dispatchDraw` → `measureAndLayout`, run from Espresso's
  idle loop) found a measure/layout pass already in progress on the same view. Together with the run-2
  `CalledFromWrongThreadException` from a `DefaultDispatcher` worker, this points to view or layout work reaching the
  conversation screen off the main thread. The logcat shows no stack from that other thread, so the code that does it
  was not found.
- Every red was in `ImageViewerLifecycleTest`, a MSGR-5.8 class, in tests that drive msgr.db writes while the viewer is
  open. None was in `ImageViewerCacheRaceTest`, and none was at a line this ticket changes. The same family was already
  seen before this ticket: MSGR-5.8's evidence (docs/evidence/msgr-5-8-android.md, run 4) records
  `expiryRemovesTheOpenViewerAndItsPhoto` crashing with "Detected multithreaded access to SnapshotStateObserver".
- The earlier green 3x receipts left out `ImageViewerCacheRaceTest`, and 13 runs cannot show whether including it changes
  the failure rate (2 in 13 here, 0 in 6 without it). The cause is unproven. No code was changed on a guess. A
  `bash test/flake_hunt.sh` pass over `ImageViewerLifecycleTest`, with a thread dump on failure, is the follow-up that
  could name it.

## Tests

- `ImageViewerCacheRaceTest` (new, instrumented, JUnit 4). It builds `ImageViewerState` directly with a
  `Dispatchers.Main.immediate` scope on its own `Job`, a real `EncryptedAttachmentStore` holding the photo's file, and a
  `decode` seam that signals a latch when it starts and waits for a release latch. Every wait is bounded and on its own
  signal: the decode-started latch, then joining the viewer's job. No test waits a fixed time.
  - `aDecodeFinishingAfterDismissNeverPutsThePhotoBackInTheCache`:
    1. Open the viewer on the main thread.
    2. Wait for the decode to start.
    3. `sync(null)` on the main thread (the message is gone, so `dismiss()` runs).
    4. Release the decode and join the viewer's job.
    5. Assert the viewer is closed and the cache has no entry for the photo.
  - `aDecodeNobodyDismissedStillFillsTheSharedCache` (control): the same, without the dismissal. The viewer shows
    `Ready`, and the cache holds that same bitmap. This pins that live decodes still fill the cache the thumbnails read.
  - Review round 1:
    - `aDecodeFinishingAfterAPlainCloseStillWarmsTheSharedCache`: `close()` mid-decode, and the finished decode still
      warms the cache.
    - `aThumbnailDecodeFinishingAfterDismissNeverPutsThePhotoBackInTheCache`: after a dismissal, a late put from IO on the
      shared cache, as `AttachmentController.images` makes it, is refused.
    - `aThumbnailOfAPhotoNobodyDismissedStillFillsTheSharedCache` (control): a thumbnail put of a live photo is cached.

## Emulator

| Property | Value |
| --- | --- |
| AVD | Medium_Phone_API_35, booted headless and wiped by each run (`emulator -avd Medium_Phone_API_35 -wipe-data -no-window -no-snapshot-save -no-boot-anim -no-audio`) |
| OS | Android 15, API 35 |
| Build fingerprint | `google/sdk_gphone64_arm64/emu64a:15/AE3A.240806.036/12592187:user/release-keys` |
| /data | 5.8G, 10% used after the wipe |
| Host | macOS, Apple silicon |

## Commands and results

All runs went through the canonical lifecycle runner
(`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode read --phase <phase> --timeout <s> --resource device -- <command>`).
Device runs used a script under the gitignored `build/`. It boots the AVD, waits for `sys.boot_completed`, runs the
command below, kills the AVD and exits with Gradle's status.

The lifecycle runner reports 125 when the emulator is still shutting down as the command ends, as it did for
MSGR-3.13 and MSGR-5.8. In that case the Gradle result is the one that counts.

### 1. Pre-fix — RED

Phase `connected-race-prefix-red`. The seams and the new test were in place, with `decoded.put` still inside the IO
block (the code as reviewed):

```
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ImageViewerCacheRaceTest
```

Result: `BUILD FAILED`, Gradle exit 1. 2 tests ran, and 1 failed:

| Test | Result |
| --- | --- |
| aDecodeFinishingAfterDismissNeverPutsThePhotoBackInTheCache | failed: `cached photo after dismiss (was androidx.compose.ui.graphics.AndroidImageBitmap@54e8f89) expected null, but was:<…AndroidImageBitmap@54e8f89>` |
| aDecodeNobodyDismissedStillFillsTheSharedCache | passed |

The defect is reproduced: the decode finished after `dismiss()` and put the bitmap back.

### 2. Post-fix — the race test and the image-viewer suites

Phase `connected-race-postfix`, after the put moved to the main-thread resume:

```
./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ImageViewerCacheRaceTest,app.msgr.android.ImageViewerLifecycleTest,app.msgr.android.ImageViewerTest
```

Result: 12 tests, 0 failed, 0 skipped, `BUILD SUCCESSFUL`, Gradle exit 0:

| Suite | Passed | What it pins |
| --- | --- | --- |
| ImageViewerCacheRaceTest | 2/2 | the fix, and that undismissed decodes still fill the cache |
| ImageViewerLifecycleTest | 6/6 | expiry (ExpiryWorker on its own clock) and deletion close the viewer, also for a photo outside the window; newer messages do not; the app lock closes it; view-once never opens in it |
| ImageViewerTest | 4/4 | thumbnail → viewer, measured zoom/pan/reset, Close back to the same message, Back and long-press, failed download → Try again → loading → photo, Unavailable without retry |

### 3. JVM and the gate

Phase `gate-11-43`:

```
./gradlew :app:testDebugUnitTest --tests "app.msgr.android.ui.conversation.ViewerZoomTest"
./gradlew build check
```

Results:

- `ViewerZoomTest`: `BUILD SUCCESSFUL`, exit 0.
- `./gradlew build check`: `BUILD SUCCESSFUL`, exit 0, lifecycle exit 0. This covers both modules' compile, the
  :core JUnit 5 tests, the :app JVM tests, Android lint with warnings as errors, detekt, ktlint, and the debug and
  release APKs.

Before the device runs, phase `compile-11-43` ran
`./gradlew :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:ktlintCheck :app:detekt -q`,
which exited 0.
