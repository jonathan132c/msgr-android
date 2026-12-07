# MSGR-31.5-ANDROID — Video capture: hold to record, Video mode and the one-minute limit

## Design of record

design/msgr/Camera.dc.html (the Camera artboard's recording state, read as exported; the claude.ai page itself was not
opened): the status chip's `.recdot` (8px, `var(--warn-1)`, `@keyframes rec` 1.0 → .35 over 1.2s ease-in-out, none under
reduced motion) and the JetBrains Mono 13px "00:07 / 01:00"; the shutter's `innerBg: video ? var(--warn-fade) : #fff`,
`innerSize: recording ? 30 : 66`, `innerRadius: recording ? 8 : 33`; labels Take photo / Start recording / Stop
recording; hints "Tap for a photo, hold for video" / "Tap to record" / "Tap to stop. Up to 1 minute.". Every value is in
`CameraDimens`' Recording block with the CSS it came from. Deviations:

- "Recording without sound" (from the ticket, not drawn on the artboard) is a second text in the recording chip.
- The artboard's mode pick stops a recording (`recording: false`); here a mode switch is refused while recording, so
  no capture in progress is discarded (the ticket's rule).
- A Photo-mode hold shows the same recording shutter (warn fade, square) as Video mode; the artboard only draws Video.

## Decisions

- **All timing in :core** (`camera/RecordingRules.kt`): `RecordingController` on an injected clock with four distinct
  `StopReason`s (TAP, HOLD_RELEASE, LIMIT, LIFECYCLE), the one-output rule across a flip, the announcement sequence and
  the timer label; `VideoSpec` holds the FHD / 10 Mbit/s / 60 s numbers :app's Recorder is built from.
- **Recorder** (`ui/camera/CameraRecording.kt`): Quality.FHD with `FallbackStrategy.lowerQualityThan(FHD)` (never
  above 1080p), `setTargetVideoEncodingBitRate(10_000_000)`; 60 s x 10 Mbit/s = 75 MiB < the 100 MiB relay cap.
  VideoCapture is bound beside Preview + ImageCapture; a device that refuses the combination binds the photo pair and a
  recording reports "The video could not be recorded". `asPersistentRecording` (`@OptIn(ExperimentalPersistentRecording)`,
  present in camera-video 1.5.3 — it compiles with allWarningsAsErrors) keeps one recording across the flip's rebind.
- **Security decision — the recorder's temp file.** CameraX's Recorder finalizes MP4 through MediaMuxer, which needs a
  seekable file descriptor: it cannot write into an EncryptedFile stream, and a pipe is not seekable. So a clip is
  recorded into `noBackupFilesDir/captures-rec/<id>.mp4` (app-private, never backed up), streamed into the
  `<id>.video` EncryptedFile in `cacheDir/captures` (same MasterKey as photos, capped at 100 MiB) the moment the
  recording finalizes, and the temp file is deleted whatever happens; `CaptureStore.sweepStale` clears both directories
  at every process start. This follows the voice recording's plaintext precedent (VoiceRecorder's rec.tmp, MSGR-11.22)
  and loosens MSGR-31.3's "never a plaintext temp file" for video only: the plaintext exists only while recording (at
  most one minute, and the Recorder's own `setFileSizeLimit` 99 MiB / `setDurationLimitMillis` 60 s bound it) plus the
  seal. Exposure: a rooted device or a backup-excluded file read during that window. Not done: `Os.memfd_create`
  (API 30+, minSdk is 26). **This widens a never-break invariant**: CLAUDE.md's Key Invariants bullet now names both
  plaintext exceptions (rec.tmp and captures-rec/<id>.mp4); it needs the reviewer's explicit sign-off on the PR.
- **RECORD_AUDIO** was already declared (MSGR-5.4); no manifest permission changed (comments only). It is asked once
  per process, at the first video started in Video mode (`MicPermission.asked`), and that video starts with the answer.
  A Photo-mode hold never shows a dialog mid-press: without the grant it records silently. `withAudioEnabled` is
  reached only through `RecordingAudio.gate` after an explicit `checkSelfPermission` (hence the MissingPermission
  suppression with its reason).
- **Lifecycle**: `StopRecordingOnStop` observes the nav entry's ON_STOP (incoming call, Home, screen lock all arrive
  as ON_STOP) and stops with LIFECYCLE; CameraX's own ON_STOP finalizes with ERROR_SOURCE_INACTIVE, which still counts
  as a kept clip when the file is non-empty. Leaving the camera (`discard`) deletes a recording in progress.
- **Torch**: Flash On while recording on the rear lens (`enableTorch`), re-applied after a flip's rebind, off at stop.
- **Review**: `CameraReviewScreen` shows a clip as "Your video" without decoding it; MSGR-31.7 replaces the placeholder.
- **Build**: `androidx.camera:camera-video` added to the catalog under the existing `cameraX` 1.5.3 pin; it merges no
  permission and no component.

## Pre-change red

A feature ticket with no named regression. The new suites are red by absence against the fork point: they do not
compile (no `RecordingController`, `VideoSpec`, `CameraSession.startRecording`, `RecordingUi`, `MicPermission`). The
behaviour-level boundaries each assertion pins (so a wrong implementation goes red): 59,999 ms still recording vs
60,000 ms LIMIT; "10 seconds left" absent at 49,999 ms, present once from 50,000 ms; LIMIT vs TAP vs HOLD_RELEASE vs
LIFECYCLE asserted apart; a flip keeps `outputs` at 1; `VideoSpec.admits` refuses 10,000,001 bit/s and 2160p; the
100 MiB streaming cap copies exactly its limit and refuses one byte more; denied mic → zero `withAudioEnabled` calls.

## Commands and results (worktree, through the kit's test_lifecycle wrapper)

- `./gradlew --console=plain :core:test --tests=app.msgr.core.camera.*` — green: RecordingControllerTest 14,
  RecordingAnnouncementsTest 5, CameraRulesTest 10 (incl. withMode), ZoomPillsTest, JpegOrientationTest.
- `./gradlew --console=plain :app:testDebugUnitTest --tests=…RecorderSpecTest --tests=…RecordingAudioGateTest
  --tests=…CaptureStoreSweepTest` — green: 3 + 2 + 3 tests, no failures.
- `./gradlew -q :app:compileDebugUnitTestKotlin`, `:app:compileDebugAndroidTestKotlin` — compile.
- `./gradlew -q --continue :core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck :app:lintDebug` — clean.
- `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=` CameraVideoCaptureTest,
  CameraRecordingScreenTest, CameraScreenTest, CameraCaptureTest, CameraOpenTest, CameraCacheTest — 31 tests, 30 green,
  1 red: the Remove-animations case found the shutter still the 66dp disc on the frame after the state change
  (`snap()` applies one frame late, 17dp out read warn #C11F27). Fixed by drawing the target size and corner directly
  with motion off (as MSGR-31.3's shutter did); rerun of CameraRecordingScreenTest + CameraScreenTest: 16/16 green.
- The lane's full gate (gate-plan phases, instrumented through scripts/ci/ui-tests.py) is the workflow's step, not run
  here.

## Review round 1 (PR #165)

- Shutter during the seal: `CameraRecordingFlow` now keeps `finishing` true until the clip is sealed and the review or
  the failure has run. CameraRecordingFlowTest (Robolectric, the seal on a queued dispatcher) was red before the fix
  ("finishing while the clip is sealed"), green after.
- Recorder bounds: `RecorderConfig.outputOptions` sets `setFileSizeLimit(VIDEO_MAX_BYTES - 1 MiB)` and
  `setDurationLimitMillis(VideoSpec.LIMIT_MS)`, so KEPT_ERRORS' limit branches can fire; RecorderSpecTest reads both
  back from the built options.
- `videoTemp` is a path only; `CaptureStore.prepareVideoTemp` creates the directory on IO while the camera route opens.
  CaptureStoreVideoTempTest was red before the fix ("videoTemp created its directory"), green after.
- The plaintext temp file: CLAUDE.md's never-break bullet amended to name both exceptions (see the security decision).

## Not established locally

A real clip with sound, a real incoming call / screen lock, the torch, one real file across a flip and the 60 s limit on
the wall clock are pending steps in docs/manual-tests.md ("MSGR-31.5-ANDROID — Video capture on a real phone").
