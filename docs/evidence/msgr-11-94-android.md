# MSGR-11.94-ANDROID — banner presentation follow-up

The effective spec addresses three review nits from MSGR-19.1-ANDROID. All three are implemented; none is declined.
Implementation started at `4125ee99762ab250903aa862c9b79c25350252dc`. The effective-story command succeeded, the
primary checkout's playbook and Android specialist were read, and the readable instance config has no
`scopeForbidden.ANDROID` entry. No instance contract references this ticket.

The latest controller gate evidence is preserved under **AC repair — current tree gate receipts** below. It
supersedes the earlier gate's pending status and receipts for acceptance of the implementation tree `a682b4e6…`.

## Changes

| Nit | Implementation |
| --- | --- |
| Edge-to-edge clearance | `InAppBannerHost` pads `safeDrawing`'s Horizontal sides once, outside the 10dp side margin. The 54dp top offset is measured from the frame's edge, as the artboard's (below its 56px status band); the safe top is only a minimum clearance, `max(54dp, safe top)`, never added to it (PR #120 review round 1). The internal `windowInsets` input defaults to the platform value and allows deterministic geometry tests. `InAppBannerDimens.kt` documents that spacing without changing token values. |
| Accessible content | `OpenArea` keeps merged title, localized “now” and body text. The localized “Open <name>” string labels its click action instead of overriding the text with a content description. The polite live region, separate Dismiss button and decorative avatar semantics are retained. |
| Artboard typography | Both title-row texts align by baseline. The banner uses a new Hanken regular `MsgrTypography.bannerBody` at 14sp/18.9sp (1.35), leaving shared `note` typography unchanged. |

The original phone export at `subprojects/boards/MSGR/design/msgr/InAppNotification.dc.html:71` specifies baseline
alignment; line 72 specifies 14px body text, 1.35 line height and a two-line clamp. There is no new design reference.
The behavioral changes are confined to the host/card presentation, the banner typography token and dimension
documentation, focused regression tests, and this evidence document. The diff also carries file-size splits along
existing sections, with callers unchanged: `InAppBannerDimens.kt` and `ContactProfileDimens.kt` out of `MsgrDimens.kt`
(the contact-profile files only gain the matching imports), `ConversationRows.kt` out of `ConversationDao.kt`,
`MessageSql.kt` out of `MessageDao.kt`, `ReceiveParsing.kt` out of `MessageReceiver.kt`, and
`MessageStoreCallContractTest.kt` out of `MessageStoreContractTest.kt`. The controller/state, feed, notifier, delivery and suppression
rules, grouping, navigation, hold/swipe gestures, lifetime, animation and preview selection code are unmodified.

## Added regression coverage (unrun during implementation)

`app/src/androidTest/kotlin/app/msgr/android/InAppBannerPresentationTest.kt` uses the production host/card, bundled
fonts, localized resources, an injected pinned lifetime clock and Compose idling/layout synchronization. Android
accessibility exports are awaited with a bounded condition on the exported text. There are no wall-clock sleeps.

| Test | Assertions |
| --- | --- |
| `edgeToEdgeDefaultInsetsClearTheBanner` | Enables edge-to-edge, waits for platform insets, measures card edges relative to its root and real safeDrawing insets, retaining design spacing. |
| `syntheticInsetsAreAppliedOnce` | Exact measured edges for zero insets, a large top inset, asymmetric sides, RTL and a nonzero bottom inset. Bottom padding does not change the top banner's height. |
| `openActionPreservesVisibleTextAndSeparateDismiss` | Single and grouped content: merged text order without avatar initials, no overriding description, Button role, localized click label, polite live region and separate Dismiss action. Also inspects text, description, class, click label, live region and separate dismissal through UiAutomation's Android accessibility nodes. |
| `previewSecretsStayOutOfTextDescriptionsAndActionLabels` | Uses the production preview-off arrival rule with a secret fixture. Single and grouped generic forms exclude that secret from Compose text/descriptions/action labels and exported Android nodes. |
| `titleAndNowShareABaseline` | Absolute measured first baselines within one physical pixel at font scales 1 and 1.5; the narrow long title must also ellipsize. |
| `bodyUsesArtboardLineHeightAndMeasuredHeight` | Font size/family/weight and 18.9sp line height, measured two-line baseline spacing, and measured text height against an independently specified 14sp/18.9sp reference paragraph. Covers one-line, forced two-line and overflowing bodies, two widths and two font scales, ellipsis and containment inside the card. |

These are structural and layout tests. Their existence does not establish a test pass or an observed TalkBack
utterance. The expected pre-fix failures are the missing safe-area offset, overriding description/unlabeled action,
unequal baselines and 19.6sp body style; none has been executed or recorded as a behavioral red in this phase.

## Validation handoff (implementation phase)

Per the IMPLEMENT invocation, dependency setup, builds, tests and `test_lifecycle.py` execution belong to the
controller. **No build, lint, JVM test or instrumented test ran in this model step.** There are no lifecycle receipts,
JUnit results, pre-fix reds or post-fix greens from this phase. The full gate and AC2 gate-pass requirement remain
pending the controller's execution. Static diff review is separate from these proofs.

`git diff --check` completed with exit 0 after the implementation. This checks tracked-diff whitespace; it is not a
build, style-tool or behavioral test result. The new test file is 459 lines; `MsgrDimens.kt` gained no lines.

The approved targeted commands below remain for the controller to run through its lifecycle wrapper from the kit
root, with `--cwd` pointing to this worktree; these commands are listed for handoff, not as executed evidence:

```text
STYLE (build resource, 1200s):
./gradlew :app:detekt :app:ktlintCheck :app:lintDebug :app:compileDebugAndroidTestKotlin --console=plain

JVM (build resource, 900s):
./gradlew :app:testDebugUnitTest --tests app.msgr.android.notify.InAppBannerGateTest --tests app.msgr.android.notify.InAppBannerStateTest --tests app.msgr.android.notify.NotificationGateTest --console=plain

PRESENTATION (device resource, 1800s):
./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.InAppBannerPresentationTest --console=plain

REGRESSION (device resource, 1800s):
./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.InAppBannerFlowTest,app.msgr.android.InAppBannerMuteTest,app.msgr.android.InAppBannerTimerTest,app.msgr.android.InAppBannerPrivacyTest,app.msgr.android.NotificationPreviewTest,app.msgr.android.NotificationRedactionTest,app.msgr.android.NotificationStartupTest --console=plain
```

Device proofs require API 35 and the local relay/peer fixtures; no production service is involved. Retain terminal
lifecycle receipts, JVM/device JUnit results, lint/style reports and the managed-device forceStopRelaunch finalizer
receipt. New `InAppBanner*` tests match the existing UI policy. Shared `Type.kt` may select the full UI suite in the
controller gate; the policy has not been weakened. The workflow owns the complete `./gradlew build check` gate and
debug/release assembly validation, as well as staging and committing these edits.

## Gate repair — nonlinear font scaling

The controller reported `instrumented` failing in `bodyUsesArtboardLineHeightAndMeasuredHeight` at font scale 1.5
and width 260dp: expected baseline spacing 65.362495px, measured 78px. The existing lifecycle stdout and device
logcat confirm that assertion. The phase command is
`python3 scripts/ci/ui-tests.py --mode focused --receipt build/ui-selection.json -- ./gradlew mediumPhoneApi35DebugAndroidTest --console=plain`.

The assertion converted 18.9sp directly to pixels. Compose preserves the line-height/font-size ratio during
nonlinear font scaling, so the expected spacing must be the scaled 14sp font size multiplied by 1.35. The installed
API 35 font-scale table maps 14sp to 22dp and 18.9sp to 24.9dp at scale 1.5. On the managed device's 420dpi display,
the ratio-based expectation is 22 × 2.625 × 1.35 = 77.9625px, explaining the measured 78px and the old 65.362495px
expectation. These table and device values were inspected read-only; they are not new execution evidence.

Only the baseline-spacing oracle and its explanation changed in the test. The one-pixel tolerance, both font
scales and widths, exact 14sp/18.9sp style assertions, independent reference-paragraph height, ellipsis, two-line
limit and containment assertions remain. No production behavior changed in this repair.

Per the GATE-REPAIR invocation, no setup, build, test or lifecycle command ran in this model step. The failure was
read from existing artifacts, not reproduced here, and the repair has no new passing result. The controller must
rerun the instrumented phase; the full gate remains pending.

## Gate repair — Android accessibility export

The controller reported `instrumented` failing in `openActionPreservesVisibleTextAndSeparateDismiss` with
`ComposeTimeoutException` after 10,000ms. The existing device logcat locates the timeout at `awaitExportedText`
(`InAppBannerPresentationTest.kt:396`), called from `assertExportedAccessibility`, after the Compose semantics
assertions. The failing lifecycle run is `f359af1edb09426599f40e536c701ec6`; its stdout and the managed-device
logcat were read without rerunning the phase.

The Android assertion expected the clickable node's own text to equal the newline-joined merged Compose text.
Android receives Compose's unmerged accessibility tree: the Open group owns the click action, its Text descendants
carry the title, localized “now” and body, and a synthetic child may carry its role. The screen reader groups those
descendants; the clickable node need not contain their concatenated text.

The test now retains the exported hierarchy and awaits the localized Open action with exactly the expected text
sequence in that action's subtree. It also requires that group to be screen-reader-focusable, contain the Button
role and have no overriding descriptions. The existing action-label, polite live-region, decorative-initials and
separate Dismiss assertions remain, with an added assertion that Dismiss is outside the Open subtree. Single,
grouped and preview-secret cases still use the same bounded wait and all existing Compose assertions. No
production behavior or timeout changed.

Per this GATE-REPAIR invocation, no setup, build, test or lifecycle command ran in the model step. This repair is
unverified until the controller reruns the instrumented phase command recorded above. Static `git diff --check`
passed; no passing build or test result is claimed.

## AC repair — identify the completed repository gate command

AC2 was blocked because the acceptance handoff omitted argv for every successful gate phase. The existing
controller artifacts identify the missing command; no application or test change is needed for this evidence gap.
The earlier pending statements describe their respective model steps. The following controller receipt supplies
the later completed `./gradlew build check` execution evidence.

| Evidence | Recorded value |
| --- | --- |
| Reviewed tree before this documentation repair | `6850e13213e66f37ad260000fd5fd86ca6bb38af` (the dependency output's source-readiness tree) |
| Gate phase argv | `["./gradlew", "build", "check", "--console=plain"]` |
| Effective lifecycle command | `./gradlew build check --console=plain --no-daemon --max-workers=4` |
| Working directory | `.` |
| Terminal result | `executionStarted: true`, `complete: true`, `outcome: completed`, `exitCode: 0` |
| Lifecycle run | `c2dfee63239a4d28a1ac767f51bf6b38` |
| Gate execution | `a2ddf801b88a4789b13e26da3de38657` |
| Input fingerprint | `b5cd66e0f3cd0c4e264e3c5a60657c7a89b3b2d3b382433741751954b2437a16` |
| Journal link | MSGR `impl/journal.jsonl`, sequence `169726`, `2026-11-08T22:52:37+00:00`, ticket `MSGR-11.94-ANDROID`, same lifecycle run, completed, exit 0 |

The JSON contents of `/tmp/codex-repo-gate-b557vi16/1.json` are preserved in
[the check receipt](msgr-11-94-android-receipts/check.receipt.json). Its `gateScope.argv` explicitly identifies
`./gradlew build check`; its manifest and execution IDs bind it to the controller's gate. The matching
[lifecycle run metadata](msgr-11-94-android-receipts/check.run.json) preserves the effective command, command key,
input fingerprint and workspace. The run metadata's `stage: running` is launch/progress metadata; completion is
established by the terminal receipt, also confirmed by the original lifecycle `result.json`.

The controller's existing `android-msgr-11-94-android.gate-execution.json` is closed at cursor 5 and lists
`/tmp/codex-repo-gate-b557vi16/1.json` as its `check` result, with the same execution ID, manifest ID and input
fingerprint. The acceptance handoff's journal sequence `169726` names this same lifecycle run. Before editing,
`git diff --cached 6850e13213e66f37ad260000fd5fd86ca6bb38af --stat` and `git diff --stat` both produced no diff:
the tracked index and working files matched the reviewed tree. This is a tree comparison, not a new gate run.

The existing run's stdout ends with:

```text
> Task :app:check
> Task :app:build

BUILD SUCCESSFUL in 1m 25s
149 actionable tasks: 8 executed, 1 from cache, 140 up-to-date
```

This repair changes only this document and the preserved evidence JSON. Production code and regression assertions
are unchanged. No setup, build, test or lifecycle command ran during this AC-REPAIR step. The receipt proves the
controller's earlier run on the reviewed tree; it is not a claimed run on the tree containing this documentation
repair. The controller owns the subsequent gate on the final tree. No new behavioral test is added for an omitted
command in the evidence handoff, and no previous assertion or acceptance criterion is weakened.

Static validation in this step: both preserved JSON objects were parsed and compared with their source artifacts;
all keys and values match. `git diff --check` completed with exit 0. These checks do not execute the repository gate.

## Gate repair — unresolved force-stop staging crash

Blocking cause: the controller's `instrumented` phase exited 1 because its `:app:forceStopRelaunch` finalizer
failed. `OnboardingForceStopTest.stage` crashed before publishing `msgr-3-17-force-stop.pid`; the retained stack
reports `ArrayIndexOutOfBoundsException: length=2560; index=-701` in `SlotWriter.moveSlotGapTo`, reached through
`CompositionImpl.dispose` during activity destruction. No owned check or session is pending from this model step.

The failure was read from lifecycle run `e6dd0895a8354498b7fb026ec55594da`'s `stdout.log` and the worktree's
`build/force-stop-relaunch.json`. The phase command remains:

```text
python3 scripts/ci/ui-tests.py --mode focused --receipt build/ui-selection.json -- ./gradlew mediumPhoneApi35DebugAndroidTest --console=plain
```

The managed-device test task was `UP-TO-DATE` in this run; that is not a new execution of the presentation tests.
The force-stop driver keeps only the last 3,000 characters when staging exits before publishing its PID. The
retained trace has no application frame identifying the source, and an earlier staging failure may have been
discarded. Existing evidence in `msgr-8-9-android.md` records the same disposal stack in
`OnboardingForceStopTest.verify`; `msgr-11-43-android.md` records it in an image-viewer lifecycle test. Those
observations do not establish the cause of this run or prove that this run would pass on retry.

No production or test change is justified by the available trace. This repair remains incomplete: the controller
needs to rerun the failing force-stop proof with the complete staging instrumentation output and device logcat
retained, then identify the first failure before disposal. A focused diagnostic command is:

```text
python3 scripts/device/force_stop_relaunch.py --avd Medium_Phone_API_35 --only MSGR-3.17-ANDROID --receipt build/force-stop-relaunch.json
```

Per this GATE-REPAIR invocation, setup, builds, tests and lifecycle execution are reserved for the controller.
None ran here; no new red reproduction or passing result is claimed. Only this evidence document changed.

## AC repair — current tree gate receipts

The remaining AC2 mismatch is missing command and tree-binding evidence in the acceptance handoff. The controller
completed all five gate phases on tree `a682b4e61318db8536736cf193484746dc68a0f0`, the tree supplied to that round.
Its receipts contain the argv omitted from that handoff. They are historical for the merged change set: the
instrumented receipt's `uiSelection.changedPaths` lists only the eight banner/typography/doc paths, not the
file-size splits named under **Changes**, and the PR #120 review round 1 repair below changed the host after it. They
do not show that tree's successors gated; the controller's gate on the final tree is the binding evidence.
The older `check.receipt.json` above remains historical too.

The controller's [tree proof](msgr-11-94-android-receipts/gate-a682b4e6/proof.json) records that exact `tree`, ticket,
the five required phase commands, and the content-addressed artifacts containing their completed results. Its
manifest ID is `53886fe02e89a1e4078c522612a882d5246bb1c215cd33dc153de4d996ce143a`; its execution ID is
`8fd3cdc25bc7431faeea2d5f03406302`. Every receipt below has those same IDs and input fingerprint
`1e9dbc56761bb4d095a3dddb1041374959f2ee06b85556fef469e8213408c7d2`. The matching
[execution record](msgr-11-94-android-receipts/gate-a682b4e6/execution.json) is `closed`, with cursor 5 and all five
result paths under `/tmp/codex-repo-gate-4z4dp2hv/`. Each receipt records `executionStarted: true`, `complete: true`,
`outcome: completed`, and `exitCode: 0` in this worktree.

| Completed phase / receipt | Recorded `gateScope.argv` | Lifecycle run |
| --- | --- | --- |
| [file-size](msgr-11-94-android-receipts/gate-a682b4e6/file-size.receipt.json) | `python3 <kit>/.claude/templates/quality/source_size.py --root .` | `27dffe25160a4e40aa5d808534a314f3` |
| [check](msgr-11-94-android-receipts/gate-a682b4e6/check.receipt.json) | `./gradlew build check --console=plain` | `5f2181525356465fac2271ba42855f7f` |
| [r8-store-proxies](msgr-11-94-android-receipts/gate-a682b4e6/r8-store-proxies.receipt.json) | `python3 scripts/gate/r8-store-proxies.py` | `3571a14e27db4855bc669f4c7f347446` |
| [detekt-fixture](msgr-11-94-android-receipts/gate-a682b4e6/detekt-fixture.receipt.json) | `bash scripts/gate/detekt-fixture.sh` | `0f53986fa6124167823d2690afc274db` |
| [instrumented](msgr-11-94-android-receipts/gate-a682b4e6/instrumented.receipt.json) | `python3 scripts/ci/ui-tests.py --mode focused --receipt build/ui-selection.json -- ./gradlew mediumPhoneApi35DebugAndroidTest --console=plain` | `58cf94cf3a2d41f7882e2d43535d2423` |

The original tree proof is at MSGR
`impl/local-ci/proofs/e40734d75e49dcc55f226fb7f3d14e4b47ca04cdc720cc1ace0f2edff9ae8c68/a682b4e61318db8536736cf193484746dc68a0f0.json`.
All preserved JSON values match their controller sources; formatting was added for review. The proof's artifact
paths and SHA-256 values identify the original controller bytes, rather than these formatted copies. In phase
order, the original artifact hashes are:

```text
file-size:        3e9da5aa461c0f01adfa397b46f9e4e81db0bef9ed5afeaee643d5c52997579a
check:            61d4e8ed8fa72b20c8375ac3ecb770e504e5ee6a59cde5199fb26fd55ef334a0
r8-store-proxies: e10c1e4c69d19b7f3bbb246848fbceff34de37640f71d8f28fdbd5a6d1e0059b
detekt-fixture:   b6c5c61da15ddb263eaddc68816b2736e1393531f8af1e060e07a172a35193d4
instrumented:     445048cbde34024e18ecbc2fc5df613c07d4666fe55f42e0be953011a04faf8f
```

MSGR journal sequences `170171` and `170180` confirm the check and instrumented lifecycle runs above, both completed
with exit 0, under gate input SHA `8116ecb65d8d03ac5eda98b308d892013e36cb51ebd5db0184f5622b852c70b9`. The check
run's retained stdout ends `BUILD SUCCESSFUL in 22s`; the instrumented stdout ends with a green force-stop receipt
and `BUILD SUCCESSFUL in 2m 19s`. That later completed gate supersedes the earlier force-stop failure as the current
gate result; it does not diagnose the earlier crash or establish a fresh execution of tasks marked `UP-TO-DATE`.

Before editing, `git diff --cached a682b4e61318db8536736cf193484746dc68a0f0 --stat` and `git diff --stat` were both
empty, confirming the tracked index and working files matched the proof's tree. This round changes only this
document and preserved controller evidence. Application behavior and all test assertions remain as reviewed.
No behavioral test is added for this evidence-only gap. No setup, build, test or lifecycle command ran in this
model step. The controller owns the next gate and its binding to the tree containing these evidence additions.

## Review repair — PR #120 round 1

- **Banner top offset (important).** Pre-fix red, with only `assertPlacement` changed to expect
  `root.top + max(54dp, safe top)`: `./gradlew :app:mediumPhoneApi35DebugAndroidTest
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.InAppBannerPresentationTest` failed
  `edgeToEdgeDefaultInsetsClearTheBanner` (`expected:<142.0> but was:<205.0>`: the 63px status bar added on top of
  54dp) and `syntheticInsetsAreAppliedOnce` (`expected:<180.0> but was:<322.0>` for a 180px safe top). The host now
  pads only the horizontal safe sides and gives the card `max(MsgrDimens.bannerTop, safe top)` as its top padding.
- **Duplicate `Cursor.stringOrNull`.** `ConversationDao`'s private companion copy is removed; it imports
  `ConversationRows.stringOrNull`, now the only copy.
- **Stale receipts.** The **AC repair — current tree gate receipts** claim is narrowed above; the receipts are not
  regenerated by this repair.
- **Absolute host paths.** In the receipts and this document, the worktree is written repo-relative (`.`, or the path
  below it), the kit checkout as `<kit>`, the lifecycle log directory as `<test-lifecycle>` and the interpreter as
  `python3`. The receipts' other values are unchanged; the proof's SHA-256 values still name the original controller
  bytes, which these redacted copies no longer reproduce.

## Still pending

MSGR-19.1's real-device feel, physical hold behavior, real Remove animations, real lock-screen behavior, actual
TalkBack speech and visual artboard comparison remain pending in `docs/manual-tests.md`. A later observation must
record the device, Android/TalkBack versions, tested commit and actual outcomes using that phone/peer procedure.
Neither this procedure nor a fixture, semantics assertion or emulator result completes those observations.

No avatar transport-download or decrypt-failure evidence is added: the card reads an already decoded cache entry,
and the existing relay regressions exercise successful delivery. Those failure paths are outside this follow-up.
