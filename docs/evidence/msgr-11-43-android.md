# MSGR-11.43-ANDROID — implementation evidence

Ticket: the one review nit left from MSGR-5.8-ANDROID, `ImageViewerState.kt:148`. A cancelled decode could put the
plaintext bitmap back into the decoded cache after `dismiss()` had removed it. When the open message is deleted or
expires, `dismiss()` calls `close()` (which cancels the decode job) and then `decoded.remove(key)` right away. A decode
already running inside `withContext(Dispatchers.IO)` is not interrupted by that cancellation: it finished, called
`decoded.put(key, bitmap)` on IO, and the photo of a message that no longer exists stayed in memory, in the cache the
thumbnails share.

## What changed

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
decodes the photo again. Nothing visible changes.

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
