# MSGR-3.17-ANDROID — post-registration onboarding gated on a unique username

## What changed

- `:core` `onboarding/OnboardingRules.kt` — the pure rules: who enters onboarding at launch
  (`entersOnboarding(username, completed)`: no username AND not completed), step order username → profile → contacts,
  `canSkip` (every step but username), and the username availability machine `UsernameCheck`
  (Empty / Invalid / Checking / Available(reservation) / Unavailable / Failed) over `UsernameClient.reserve`. The server
  has no read-only availability route, so "available" is a successful reserve (409 / 422 = unavailable); any edit drops
  the answer, and a reply for text the field no longer holds is ignored.
- `:app` `ui/onboarding/` — `OnboardingGate` (in `MsgrNavHost`'s shell destination, inside `AppLockGate`, composing
  onboarding INSTEAD of the shell, decision latched for the composition), `OnboardingRoute` (controller: debounced
  reserve, Next = confirm then `Settings.setUsername`, profile name published via `ProfileRuntime.publish`, READ_CONTACTS
  asked only by "Find contacts", completion recorded before the shell shows; FLAG_SECURE throughout), three stateless
  screens and `OnboardingTags`.
- Completion is persisted in `DeviceCredentialStore` (msgr.device, Keystore-backed EncryptedSharedPreferences):
  `markOnboardingComplete()` / `onboardingComplete()`; `save()` of a new registration and `clear()` forget it.

Deviation from the plan: the plan named a msgr.db settings key `onboarding_complete`. The flag lives in msgr.device
instead because completion belongs to the registration (a new `save()` must forget it), and because the shared test
fixture `SeededCredentialsRule` writes msgr.device before `FreshMsgrDbRule` wipes msgr.db, so the ~30 existing
MainActivity suites keep landing on the shell by seeding an onboarded account (`SeededCredentialsRule(onboarded = true)`
default) without each suite having to seed msgr.db. The username itself stays in msgr.db's settings (`username`).

Design of record: the claude.ai design page could not be opened from the implementation session (the fetch returned
only the artifact shell, no screens). The screens follow the ticket text and the existing Username/Backups artboard
tokens (field box, primary button, typography); the only new visual values are the four `onboarding*` spacings in
`ui/theme/MsgrDimens.kt`. Layout fidelity to the design page is unproven.

## Proofs and their status

| AC | Proof | Status |
| --- | --- | --- |
| AC1 no username → username step first | `OnboardingFlowTest.aRegisteredAccountWithNoUsernameLaunchesOnTheUsernameStepWithNoSkip`; also `RegistrationE2eTest`, `RegistrationUiTest`, `FlagSecureTest` now land on the username step after registration | green in the focused `make ui-test` run below (`mediumPhoneApi35DebugAndroidTest`, exit 0, selection incl. `OnboardingFlowTest` + `OnboardingScreenTest`) |
| AC2 username set → main, no onboarding | `OnboardingFlowTest.anAccountWhoseUsernameIsSetLaunchesOnTheMainScreenWithNoOnboarding` | green, same run |
| AC3 Next gating, stubbed both ways | JVM `OnboardingRulesTest` (6 tests); `OnboardingFlowTest.nextIsDisabledWhileEmptyOrUnavailableAndEnabledForAnAvailableUsername` (relay: 409 for `taken`, 200 otherwise); `OnboardingScreenTest.theUsernameStepHasNoSkipAndNextFollowsTheCheck` | JVM green; device green, same run |
| AC4 Skip on profile + contacts, only username set | `OnboardingFlowTest.skippingProfileAndContactsCompletesOnboardingWithOnlyTheUsername` (measured ≥ 44dp Skip, relay saw only reserve + confirm, READ_CONTACTS denied, window focus kept); `OnboardingScreenTest` Skip/Find/denied cases over a recording permission requester | green, same run |
| AC5 relaunch after completion → main | In-process: `OnboardingFlowTest.afterSkippingThrough…` and `…afterFillingInTheProfile…` (activity closed, msgr.db closed and reopened, MainActivity launched again; no username traffic after relaunch) — green, same run. Real force-stop: `make force-stop-relaunch` (below) | see "AC5 across a real force-stop" |

## AC5 across a real force-stop

Instrumentation runs in the app's process, so no instrumented test can `am force-stop` the app it runs in (and the
same process keeps msgr.device's SharedPreferences cached in memory). `scripts/device/force_stop_relaunch.py`
(`make force-stop-relaunch`) drives it from the host instead, over `OnboardingForceStopTest`'s two halves, each run
only when `-e msgr.forceStop <half>` names it (the gate's managed-device run reports both as assumption skips):

1. `am instrument … -e msgr.forceStop stage` (in the background) — registered, not onboarded, fresh msgr.db;
   MainActivity → username step → `rowan` available (stub relay) → Next → Skip → Skip → "Chats" heading; flag
   recorded; the test publishes its pid, then holds Chats open (bounded 90 s, then it fails loudly).
2. The host reads that pid (`run-as … cat no_backup/…pid`), requires `pidof app.msgr.android` to list it, runs
   `adb shell am force-stop app.msgr.android` while Chats is on screen, and polls `pidof` (bounded 15 s) until empty.
   The stage run must end as "Process crashed" with its test started and never finished — not passed, failed or
   skipped. (A first attempt force-stopped after `stage` had finished: AMS had already torn the process down when
   the instrumentation ended, so `pidof` found nothing to kill. That run was green but did not prove a kill of a
   live app, so the driver now refuses that shape.)
3. `am instrument … -e msgr.forceStop verify` — a new process: pid differs from the staged one; MainActivity shows the
   "Chats" heading, no username step, no pending gate; no `/accounts/username` request; and
   `DeviceCredentialStore.onboardingComplete()` is true when read by THIS process from disk.
4. `pm clear app.msgr.android` whatever the outcome.

The script requires exactly one passing test for `verify` (status code 0 and `OK (1 test)`; an assumption skip, -4,
is a failure), prints each half's raw `am instrument -r` output to stdout, and writes every adb step to
build/force-stop-relaunch.json.

**In the gate (AC repair round 1).** The acceptance check found the run below was implementer-recorded only: the
gate-phase list is the only execution evidence, and the run was not in it. `:app:forceStopRelaunch` (app/build.gradle.kts,
an Exec over this script) now finalizes `mediumPhoneApi35DebugAndroidTest`, the command of the gate's `instrumented`
phase (the engine's trusted gate plan is the primary checkout's, so the proof lives inside an existing phase, as
MSGR-17.3 did for `check`). Every gate run therefore executes the force-stop after the managed-device suite, and the
phase log carries both halves' output: the `stage` block ending in `INSTRUMENTATION_RESULT: shortMsg=Process
crashed.` and the `verify` block with `OK (1 test)`. A red force-stop fails the phase. `make force-stop-relaunch` runs
the same task alone. CI's `connectedDebugAndroidTest` profile is not wired (no AVD there).

Run record (2026-10-31, `make force-stop-relaunch` through the lifecycle wrapper, `--resource device`, exit 0):
AVD Medium_Phone_API_35 booted headless and read-only (`sdk_gphone64_arm64`, API 35), debug + androidTest APKs from
this worktree. Receipt copied to docs/evidence/msgr-3-17-android-force-stop.json:

- `stage`: status `1` (started) only, then `INSTRUMENTATION_RESULT: shortMsg=Process crashed.` — ended by the kill,
  not by the test. Published pid 2721; `pidof app.msgr.android` before the force-stop = `2721`.
- `am force-stop app.msgr.android` exit 0; the next `pidof` exit 1 (no process).
- `verify`: status `0`, `OK (1 test)` — new pid, Chats heading, no username step or pending gate, no
  `/accounts/username` request, `onboardingComplete()` true in the new process.
- `pm clear app.msgr.android` exit 0.

## Pre-fix observation

- `OnboardingRulesTest` and the new instrumented classes reference `app.msgr.core.onboarding` / `ui.onboarding`, which
  do not exist on the fork point: against unchanged code they fail to COMPILE. That is a red, but not a behavioral one.
- AC2's case is expected green against pre-fix code (every registered launch already landed on the shell); it pins the
  non-regression half, not the fix.
- No behavioral pre-fix device run was executed in the implementation session.

## Commands (from the worktree root, through the canonical lifecycle wrapper)

- `./gradlew :core:test -q` (`--resource build`) — green; `OnboardingRulesTest` 6 tests, 0 failures.
- `./gradlew :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin -q` (`--resource build`) — green.
- `./gradlew :core:test :core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck :app:lintDebug
  :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin --continue -q` (`--resource device`) — green
  after fixing the first run's detekt/ktlint findings (ReturnCount, LongParameterList, InjectDispatcher,
  MatchingDeclarationName, MaxLineLength, ktlint filename).
- Device: `make ui-test` (`--resource device`; focused selection maps `ui/onboarding/**` to `*Onboarding*`,
  `*Registration*`, `FlagSecure*` in `scripts/ci/ui-policy.json`). Run record (2026-10-31 23:32 local, after the last
  production/test source edit except OnboardingForceStopTest, whose two halves only run under the force-stop driver):
  receipt build/ui-selection.json `mode: focused`, `exitCode: 0`; managed-device report
  `app/build/outputs/androidTest-results/managedDevice/debug/mediumPhoneApi35/` — 189 tests, 0 failures, 0 errors,
  including all six `OnboardingFlowTest` and all four `OnboardingScreenTest` cases.
- Re-check before hand-off (2026-11-01): `./gradlew :core:test --tests app.msgr.core.onboarding.OnboardingRulesTest
  :core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck :app:lintDebug :app:compileDebugUnitTestKotlin
  :app:compileDebugAndroidTestKotlin --continue` (`--resource device`) — BUILD SUCCESSFUL, exit 0.
- Not re-run here and left to the lane: the full gate (`make gate`) and a `make ui-full` regression sweep.
