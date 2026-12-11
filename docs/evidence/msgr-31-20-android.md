# MSGR-31.20-ANDROID — View once on the camera's review and send

Design of record: `design/msgr/CameraSend.dc.html` (L52-56 options row, L80 `live(k)`, L82 `onPill`, L89-L94 labels,
note and the My story subtitle). Values are centralized in `app/.../ui/theme/CameraSendDimens.kt` ("View once toggle").

## What changed

- :core `camera/SendSheetRules.kt`: `CaptureSendPlan.viewOnce` (last field, default false; `init` refuses
  `viewOnce && story`), `plan(selection, all, viewOnce)` (a retained My story pick is not live), `offered`, `note`/`SheetNote`.
- :core `messaging/CaptureSend.kt`: the plan is the one signal — upload with `options.copy(viewOnce = plan.viewOnce)`,
  each chat a `MessageKind.ViewOnce` row in state Viewed, no local copy kept; a non-image view-once source is refused
  before any request (`capture_send_view_once_refused`).
- :core `messaging/Outbox.attachmentCaption`: the caption now travels on view-once rows too (ticket task 3). The picker's
  view-once rows have a null body, so their documents are unchanged. This resolves the spec/code mismatch in favour of
  the ticket text — flagged for the human gate (an iOS receiver that keeps a caption would keep text after the photo is
  consumed; this client stores and draws none).
- :core `messaging/ViewOnce.kt` (new): `openable` / `consume`; `AttachmentRuntime.closeViewOnce` delegates to `consume`
  (only from Ready; a second close is a no-op).
- :app: `CameraViewOnceToggle` (new), `CameraSendState` (`viewOnce`, `toggleViewOnce`, `offered`, `isChecked`),
  `CameraReviewScreen` (toggle for a shown photo only, note), `CameraSendSheet`/`CameraSendRows` (My story inert,
  45 %, "Not available for view-once"), strings, `CameraTags.VIEW_ONCE`.

## Deviations from the plan

- The red-first run (plan step 1) was not performed: the shapes and the behaviour were written together, so there is no
  recorded pre-fix red. The tests below assert on behaviour (kind, pointer flag, state, requests), not on compilation;
  the three named mutants were not re-run either. Both are stated as unproven, not claimed.
- AC3's "unit test with ExifInterface": the metadata strip is :app's Bitmap re-encode and androidx ExifInterface cannot
  run in :core, so that clause is proved on the emulator (CameraSendViewOnceFlowTest), as 31.19's CameraSendFlowTest does
  for its own EXIF criterion. The upload, ciphertext and log clauses are :core JVM tests.
- A view-once clip is not representable on the wire (only a single view-once image maps to `MessageKind.ViewOnce` on
  receive), so the toggle is not offered for a clip and `CaptureSend` refuses a non-image view-once source.
- `ui/conversation/AttachmentBubbles.ViewOnceRow` keeps its own `openable` check; only `AttachmentRuntime.closeViewOnce`
  is rewired to `ViewOnce.consume`. `AttachmentRuntime.kt` is unmapped in `ui-policy.json`, so the focused selection does
  not pick ViewOnceViewerTest; it is run explicitly (below).
- No `scopeForbidden` entry exists for ANDROID in the MSGR config; the playbook's own limits were kept (no manifest,
  build script or catalog edit; :core stays android-free; no new plaintext file).

## Not established here

- The unit-coverage floors and the remaining gate phases (r8-store-proxies, detekt-fixture, coverage, the full
  `check` row, app-release-unit) were left to the lane's Gate phase; only the targeted checks above were run.
- TalkBack speech, two real phones, an iOS receiver and the artboard comparison: pending in docs/manual-tests.md.
- The logcat clause is a supplement: the emulator image may not deliver this app's debug log lines, so the :core
  RecordingLogger test (with its non-empty guard) is the sink of record.

## Results

All commands ran from the ticket worktree through `.claude/hooks/test_lifecycle.py run` (build queue).

| AC | Command | Result |
| --- | --- | --- |
| AC1 (rules, receive side, open once) / AC3 (one upload, two ciphertexts, same pointer, sink) | `./gradlew --console=plain :core:test --tests=app.msgr.core.messaging.CaptureSendViewOnceTest --tests=app.msgr.core.camera.SendSheetRulesTest --tests=app.msgr.core.attachments.AttachmentCaptionTest --tests=app.msgr.core.messaging.CaptureSendTest --tests=app.msgr.core.messaging.CaptureSendLogTest` (phase core-unit) | BUILD SUCCESSFUL: CaptureSendViewOnceTest 6/6, SendSheetRulesTest 12/12, AttachmentCaptionTest 4/4, CaptureSendTest 11/11 (R1/R3 regression), CaptureSendLogTest 1/1; `core/build/test-results/test/TEST-*.xml` |

| AC1 (state rules) | `./gradlew --console=plain :app:testDebugUnitTest --tests=app.msgr.android.ui.camera.CameraSendStateTest` (with `:app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin`, phase app-unit) | CameraSendStateTest 7/7, unit and androidTest sources compile; `app/build/test-results/testDebugUnitTest/TEST-app.msgr.android.ui.camera.CameraSendStateTest.xml` |
| Regression R6/R7/R8/R9 | `./gradlew --console=plain :core:test --tests=...GroupAttachmentSendTest --tests=...GroupAttachmentReceiveTest --tests=...ContentSchemaVectorsTest --tests=...BackupArchiveTest --tests=...TwoPartyMessagingTest --tests=...AttachmentDownloaderTest` (phase core-unit) | BUILD SUCCESSFUL |
| AC1 (My story inert, 45 %, note) / AC2 (toggle, ink, bounds, switch) / AC3 (device mirror, EXIF, logcat) | `python3 scripts/ci/ui-tests.py --mode focused --receipt build/ui-selection.json -- ./gradlew mediumPhoneApi35DebugAndroidTest --console=plain` (phase instrumented; selection lists CameraViewOnceScreenTest and CameraSendViewOnceFlowTest, among 52 classes; the receipt records `test-inventory-needs-policy-update` and `unmapped-or-shared` gaps, so the full suite stays pending for the lane) | BUILD SUCCESSFUL in 9m 59s; "Finished 264 tests on mediumPhoneApi35", 264 passed, 0 failed, 0 skipped, and the `:app:forceStopRelaunch` finalizer green (`build/force-stop-relaunch.json`); CameraViewOnceScreenTest 10/10, CameraSendViewOnceFlowTest 1/1; `app/build/outputs/androidTest-results/managedDevice/debug/mediumPhoneApi35/TEST-mediumPhoneApi35-_app-.xml`, `build/ui-selection.json`. A first run of the same command stopped at CameraDiscardTest (`performMeasureAndLayout called during measure layout` inside the test's own `awaitNode`, and the run ended there); the identical command re-run (the lifecycle first reset a stale managed-device count) passed that class, so it is recorded as an unreproduced failure, not explained |
| Regression R4 (picker view-once + viewer, through the rewired `closeViewOnce`) | `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ViewOnceViewerTest --console=plain` (phase instrumented) | "Tests 2/2 completed. (0 skipped) (0 failed)" |
| Lint (playbook) | `./gradlew --console=plain --continue :core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck :app:lintDebug` (phase check) | BUILD SUCCESSFUL (a first run found three ktlint line-wrap findings and one 120-column KDoc line; fixed and re-run green) |

Test-to-criterion map (CaptureSendViewOnceTest): two chats -> one upload-url, one object PUT, two distinct ciphertexts,
one pointer with `viewOnce`, the caption, sender rows ViewOnce/Viewed, no `keepCopy`; "opens once" -> receiver row
ViewOnce/Pending -> download -> Ready -> `ViewOnce.consume` -> Viewed, second open not openable, no new request;
download 503 -> Pending vs altered object -> Failed, neither openable or consumed; My story -> `CaptureSendPlan`
refuses and `SendSheetRules.plan` ignores the retained pick; clip -> refused before any request, named log line; log
sink -> non-empty, no caption, aci, conversation id or image bytes, and both refusal events named.
