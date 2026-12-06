# MSGR-31.3-ANDROID — Camera screen: viewfinder, controls and photo capture from the chat list

## Design of record

design/msgr/Camera.dc.html (the Camera artboard, read as exported; the claude.ai page itself was not opened). Every
inline value the screen uses is transcribed into `app/src/main/kotlin/app/msgr/android/ui/theme/CameraDimens.kt`
with the CSS it came from. Deliberate deviations, each named there:

- Every pill's touch box is 44dp (AC9), so the zoom chip is 44dp high around the 32dp pills (artboard: 40dp); its
  bottom moves to 204dp so its centre stays where the artboard's is.
- The chip's `backdrop-filter: blur(12px)` is not drawn: Compose cannot blur what lies behind a view. The 42 % black
  fill is.
- The flash description reads "Flash Auto (tap to change)" (the ticket's list), not the artboard's "Flash Auto, tap to
  change".
- The Video pill is present and selectable-looking but inert; MSGR-31.5-ANDROID makes it record.
- Front-lens flash is CameraX's `FLASH_MODE_SCREEN` (source-readiness repair, task 10): `CameraXSession` hands
  ImageCapture an `ImageCapture.ScreenFlash` over the screen's `ScreenFlashLight`; CameraX calls `apply` and waits for
  its completion before the precapture and the capture, and `on()` completes only after the white overlay's draw pass
  reported a frame and the next Choreographer frame started (bounded by CameraX's own `apply` deadline); the window is
  at full brightness while the overlay shows. Front Auto fires in low light as metered from the preview's own frames
  (Camera2 interop capture callback: ISO, exposure time, aperture → core `LowLight`, EV100 < 5). Rear Auto is CameraX's
  `FLASH_MODE_AUTO`. The real-light check stays a pending manual step.

## Decisions

- **Pure rules in :core** (`camera/CameraRules.kt`): initial state, flash cycle and stored key, zoom stops for a lens
  range, nearest checked stop, clamped zoom, screen-flash rule, focus square timer vs lock on an injected clock.
- **Capture seam** (`ui/camera/CameraSession.kt`): CameraX Preview + ImageCapture behind an interface. The photo is
  taken in memory (`OnImageCapturedCallback`) and returned as bytes, which `Capture` writes into the EncryptedFile on
  IO. Source-readiness repair, task 12: the first version used `OutputFileOptions(OutputStream)`, whose saver stages
  the JPEG in a plaintext `CameraX*.tmp` in cacheDir before copying it into the stream — outside the encrypted store
  and outside the launch sweep. The in-memory JPEG's own EXIF block is replaced by an Orientation-only one carrying
  `ImageProxy.rotationDegrees` (core `JpegOrientation`), which the review and ImageSanitizer read to turn it upright;
  front-lens photos are not mirrored. Tests install a fake through `CameraSessions.factory`; CAMERA is answered through
  `CameraPermission.check` (a runtime grant cannot be revoked in-process — the CallPermissions pattern).
- **Capture cache** (`attachments/CaptureStore.kt`): cacheDir/captures, one EncryptedFile per capture on the
  attachments' MasterKey; deleted on Back/Close from the review or a failed capture; swept at every process start in
  `MsgrApp.onCreate` beside VoiceRecorder's sweep (by directory listing, never by decrypting).
- **Per-device settings**: flash key and grid in EncryptedSharedPreferences msgr.settings (committed), not msgr.db,
  so opening the camera never waits on the database (the 500 ms warm start).
- **Navigation**: `chats/camera` and `chats/camera/review/{captureId}`, full screen and edge to edge. MsgrShell's Chats
  destination moved to `ShellCameraWiring.chatListDestination` because the extra callback took MsgrShell past
  detekt's 60-line LongMethod limit.
- **Review** is the ticket's placeholder until MSGR-31.7: the capture with Back (discard, back to camera) and Close.

## Commands and results

Every command ran through the kit's `test_lifecycle.py run … --` wrapper in the worktree.

| Check | Command | Result |
| --- | --- | --- |
| Pre-implementation red, core | `./gradlew :core:test --tests "app.msgr.core.camera.*"` before CameraRules.kt existed | RED: `:core:compileTestKotlin` — Unresolved reference 'CameraState', 'ZoomPills', 'ZoomRange', 'FocusRules', … |
| Core rules (AC1 unit half, AC7) | same, after | green (CameraRulesTest 8, ZoomPillsTest 7) |
| App JVM | `./gradlew :app:testDebugUnitTest --tests …CaptureStoreSweepTest --tests …CaptureSampleSizeTest` | green |
| Lint of touched modules | `./gradlew :app:detekt :app:ktlintCheck :core:detekt :core:ktlintCheck :app:lintDebug` | green |
| Test sources compile | `./gradlew :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin` | green |
| Coverage floors | `./gradlew coverageCheck` (all unit suites) | green: BRANCH 36.23, LINE 33.06, METHOD 34.61 (floors 33 / 27 / 33) |
| Force-stop driver pins with the sixth PROOFS entry | `python3 -m unittest discover -s test -p test_force_stop_settle.py` | green, 28 tests |
| UI schedule / policy pins | `python3 -m unittest discover -s test -p "test_ui_*.py"` | green, 35 tests |
| Instrumented run 1 (AC1, AC3, AC4, AC5, AC8, AC9 + named regressions), finalized by `:app:forceStopRelaunch` | `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=<the six Camera* classes, ChatListScreenTest, HeaderButtonPressGrowthTest, NavShellTest, FlagSecureTest, BlockScreenshotsTest, ChatListMenuModalityTest, ChatListFolderMenuTest>` | RED: `CameraCaptureTest.shutterOpensTheReviewHoldingTheCapturedImage` — `IllegalStateException: State must be at least 'CREATED' to be moved to 'DESTROYED' … route=chats/camera/review/{captureId}` at activity teardown, process crashed after 6/53 |
| AC6 + AC5 launch sweep (same run's finalizer) | `:app:forceStopRelaunch` (scripts/device/force_stop_relaunch.py, AVD Medium_Phone_API_35) | green: all six proofs; CameraPrefsForceStopTest `stage` ended "Process crashed." (the force-stop), `verify` OK (1 test) in a new pid; receipt build/force-stop-relaunch.json |
| Fix for run 1's red | `Capture.write` launches on `Dispatchers.Main.immediate` (NewConversation's documented rule: NavController touched off the main thread leaves the new entry INITIALIZED) | — |
| Instrumented run 2, after the fix | same class list, `-x forceStopRelaunch` | green: 53/53 on mediumPhoneApi35 |
| Final lint + compile after the last edits | `./gradlew :app:detekt :app:ktlintCheck :core:detekt :core:ktlintCheck :app:lintDebug :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :core:compileTestKotlin` | green |
| Source-readiness repair (tasks 10, 12): core rules + JpegOrientation | `./gradlew :core:test --tests "app.msgr.core.camera.*" :core:detekt :core:ktlintCheck` | green (CameraRulesTest incl. LowLight, JpegOrientationTest) |
| Repair: app compile + lint | `./gradlew :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin :app:detekt :app:ktlintCheck :app:lintDebug` | green |
| Repair: front screen flash under a drawn white frame | `./gradlew mediumPhoneApi35DebugAndroidTest -x forceStopRelaunch -P…class=app.msgr.android.CameraCaptureTest` | green 4/4 (incl. front Auto low light: on → capture → off; good light: no overlay) |
| AC6's named proofs (JVM rebuilt store; instrumented seeded store) | `./gradlew :app:testDebugUnitTest --tests …MsgrSettingsStoreTest` (+ the core camera tests, detekt, ktlintCheck, both test-source compiles); `./gradlew mediumPhoneApi35DebugAndroidTest -x forceStopRelaunch -P…class=app.msgr.android.CameraOpenTest` | green: MsgrSettingsStoreTest 4/4 (flash Off + grid on read back through a rebuilt store; defaults Auto/off); CameraOpenTest 4/4 (a store seeded with Flash Off + grid on opens with "Flash Off (tap to change)", the grid overlay and "Hide grid") |

Not recorded: a pre-fix red of the instrumented suites against the unwired `onCamera() = Unit` stub and of the
launch-sweep signal without the MsgrApp line; both would need extra full instrumented builds, and the suites were
written with the wiring. The red of the sweep's SIGNAL is therefore argued, not observed: CameraPrefsForceStopTest's
`verify` asserts the planted file is gone before any camera opens, which nothing but `MsgrApp.onCreate` deletes. The
full lane gate (`make gate`, AC10) is the workflow's step and was not run here.

CameraPrefsForceStopTest and its force_stop_relaunch.py PROOFS entry were later removed from this change: AC6 now
names a JVM rebuilt-store test and an instrumented seeded-store test (both green above), and AC5 names a
startup-sweep unit test (CaptureStoreSweepTest), so no criterion needs the device-exclusive force-stop driver. The
rows above that cite it record runs made before the removal.

## Caveats

- AC5's MediaStore count is one-sided on API 35: without READ_MEDIA_IMAGES the app sees only its own contributions —
  exactly what a camera write to MediaStore would add. The production path holds no ContentResolver insert: captures
  are written only by `CaptureStore`.
- AC2's 500 ms warm start, real flash in low light, the front screen flash on a face, pinch feel, real focus optics,
  the system Photo Picker sheet and the artboard comparison are pending steps in docs/manual-tests.md
  ("MSGR-31.3-ANDROID — Camera warm start under 500 ms").
- Remove animations (no 1dp press growth, no shutter shape animation) is implemented (`CameraStyle`) but has no
  instrumented assertion of its own; it is part of the manual pass.
