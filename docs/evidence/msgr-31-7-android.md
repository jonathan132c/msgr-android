# MSGR-31.7-ANDROID — HD option with the server's default

Implementer's evidence. Every command ran from the ticket worktree through the lifecycle wrapper
(`python3 .claude/hooks/test_lifecycle.py run --workspace W --cwd W --mode read --resource device --phase <name> -- ...`).
Only executed receipts establish an acceptance criterion; the lane's gate and acceptance phases re-run them.

## What was read

- The ticket (stories.yaml, MSGR-31.7-ANDROID: tasks, five acceptance criteria) and `design/msgr/CameraSend.dc.html`
  L52-L56 (options row), L82 (`onPill`), L91-L92 (`hdLabel`, `toggleHd`): a 44px-tall pill, `padding 0 12px`, radius 22,
  `font 700 12px 'Hanken Grotesk'`, label "HD", on = `rgba(255,255,255,.95)` / `#0F1315`, off = `rgba(0,0,0,.42)` / white.
- The repo playbook (`CLAUDE.md`: Key Invariants, Review and send, View once, Video capture).
- `scopeForbidden["ANDROID"]`: the MSGR config has no such key, so nothing extra is forbidden.

## Decisions and deviations

- **Standard photo size.** HD off keeps MSGR-5.4's `ImageSanitizer.MAX_EDGE` 4096 (power-of-two inSampleSize), so the
  picker path and MSGR-31.19's capture strip do not change. A typical 4000x3000 phone photo is therefore the SAME size
  with HD on or off; HD differs for photos wider than 4096 px and for every clip over 1280x720. iOS's MSGR-5.5 uses an
  exact 2048 px edge; changing Android's standard size would change the picker send and is a separate ticket. Needs the
  human gate's eye. The tests use a 4352x2448 photo, which tells the two apart.
- **No silent downscale.** `ImageSanitizer.sanitizeOriginal` has no `RETRY_MAX_EDGE` fallback: an OutOfMemoryError is an
  IOException, the send fails visibly and the capture is kept.
- **44dp minimum width.** The artboard's pill is its content wide (about 41dp); `hdMinWidth` holds it to the touch
  target.
- **Synthesized bold.** The bundled Hanken stops at 600; the artboard's 700 is synthesized (as View once's mono 700).
- **No analytics module.** The codebase has none (only Media3's `AnalyticsListener`), so the "recorded analytics and
  logs" clause is met by the recording `Logger` handed to `sendCapture`; a failing send proves it is wired. A logcat
  read was not added: the emulator image may not deliver debug lines, so the injected sink is the sink of record.
- **HD with My story.** The strip runs in place before the story post, so an HD send also posts original-size bytes to
  My story. HD with View once is allowed.
- **Seeding race.** The stored default is read off the main thread after the review opens; a Send tapped before the
  read lands goes with HD off (visible in the toggle). `seedHd` never overrides a tap or a send under way. Until
  MSGR-11.254-ANDROID the read itself ran on Main (`MsgrSettingsStore.load` hops only for the first open); it now runs
  on IO, see docs/evidence/msgr-11-254-android.md.
- **Contract.** `contracts/msgr-31-7-android.yaml` is a consumer-only record (no `exposes`, no `dependsOn`: the server's
  `/v1/config` publishes no record).

## Red first

1. :core, with `HdDefaults` stubbed (`refresh()` returns the fetched value or false and never writes the cache;
   `resolve` ignored the cache) — phase `core-unit-red`,
   `./gradlew --console=plain :core:test --tests app.msgr.core.config.HdDefaultsTest --tests app.msgr.core.config.ConfigClientTest --tests app.msgr.core.attachments.CaptureQualityTest --tests app.msgr.core.camera.SendSheetRulesTest`:
   29 tests, 6 failed, all in HdDefaultsTest — `an earlier fetch of true then a later launch whose fetch fails gives true
   from the cache` (HdDefaultsTest.kt:74), `stub on gives true and stores it` (:48), `stub off gives false and stores
   false` (:57), `every failure boundary keeps a cached true` (:94), `a later successful false replaces a cached true`
   (:105), `the one default rule is fetched, else cached, else off` (:123). ConfigClientTest, CaptureQualityTest and
   SendSheetRulesTest were green (their code was real plumbing).
2. :app JVM, with `CaptureMediaStripper.photoEdge(Original)` mutated to return `MAX_EDGE` (a stripper that ignores the
   quality) — phase `app-unit-red`, `./gradlew --console=plain :app:testDebugUnitTest --tests app.msgr.android.ui.camera.CameraHdDefaultTest --tests ...CameraSendStateTest --tests ...MsgrSettingsStoreTest`:
   23 tests, 1 failed — `CameraHdDefaultTest > AC1 config on starts HD on and sends the original resolution`
   (CameraHdDefaultTest.kt:77, the photo's inSampleSize was 2, not 1). The mutant was reverted.
3. Not run red, said plainly: the instrumented pre-fix reds (CameraSendHdFlowTest against a stripper that ignores the
   quality; CameraHdScreenTest against the pre-change screen, which has no "High quality off" node by construction;
   CameraHdDefaultLaunchTest with the `MsgrApp` observer line removed) were not executed before the fix — the device
   queue was occupied and the byte-level truth is the same fact AC1(e)/(f) pinned above on the JVM.

## Green

| Phase | Command | Result |
| --- | --- | --- |
| core-unit (targeted) | `:core:test --tests ...HdDefaultsTest ...ConfigClientTest ...CaptureQualityTest ...SendSheetRulesTest` | BUILD SUCCESSFUL |
| app-unit (targeted) | `:app:testDebugUnitTest --tests ...CameraHdDefaultTest ...CameraSendStateTest ...MsgrSettingsStoreTest ...CaptureStoreSendTempTest` | BUILD SUCCESSFUL |
| compile tests | `:app:compileDebugAndroidTestKotlin`, `:app:compileDebugUnitTestKotlin`, `:core:compileTestKotlin` | no errors |
| lint | `:core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck :app:lintDebug` | green (core and app detekt, ktlint incl. the androidTest set, Android lint) |
| core (wider) | `:core:test --tests ...HdDefaultsTest ...ConfigClientTest ...CaptureQualityTest ...SendSheetRulesTest ...StandardVideoSizeTest ...CaptureSendTest` | BUILD SUCCESSFUL |
| uiScheduleCheck | `uiScheduleCheck` (the ui-policy.json edit) | 35 tests OK |
| instrumented (targeted) | `mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=` CameraHdScreenTest, CameraSendHdFlowTest, CameraHdDefaultLaunchTest, CameraSendFlowTest, CameraSendMetadataTest, CameraViewOnceScreenTest, CameraReviewScreenTest, CameraSendScreenTest | 41 tests: 39 passed, 2 failed |
| instrumented (rerun) | the same runner, CameraSendHdFlowTest + CameraHdDefaultLaunchTest | 6 tests, 0 failed |

The two failures of the first targeted run were bugs in the new tests' own assertions, not in the product, and were
fixed before the rerun: CameraHdDefaultLaunchTest looked for the credential's value, but OkHttp's `Headers.toString`
redacts it (`authorization: ██`) — the request WAS authenticated, so the test now checks the header's presence; and
CameraSendHdFlowTest's non-vacuity guard looked for a line ending in `capture_strip_failed`, but the sink records
`tag/event/ExceptionType` (`msgr.attachments/capture_strip_failed/IOException`), which is what the guard now matches.
The first run already showed the launch signal arriving (a GET /v1/config reached the relay with the credential) and
every HD photo/clip assertion — 4352x2448 and 1920x1080 at original size, 2176x1224 and 1280x720 with HD off, no
metadata, three named upload/digest/decrypt steps, an empty capture directory afterwards — green.

## Not done by the implementing run

- The full gate (`.claude/gate-plan.json`: check, r8-store-proxies, detekt-fixture, the whole core/app/release unit
  suites, coverage, and the repo wrapper `scripts/ci/ui-tests.py --mode focused`) is the lane's phase, not run here.
  The `instrumented` phase will record `unmapped-or-shared` gaps (AttachmentRuntime.kt, ImageSanitizer.kt, MsgrApp.kt and
  MsgrSettingsStore.kt are shared files with no ui-policy mapping), as MSGR-31.20's run did.
- `CameraHdDefaultLaunchTest` depends on ProcessLifecycleOwner's ON_START firing for its launch; the 700 ms stop delay
  between tests could in principle make it miss a start. It waits on the relay's own record, bounded, never a sleep.
- Pending in docs/manual-tests.md: TalkBack speech, a real phone sending an over-4096 px photo and a FHD clip with HD on,
  a live MSGR-31.1-SERVER `/v1/config`, and the artboard comparison.
