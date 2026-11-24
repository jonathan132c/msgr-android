# MSGR-11.91-ANDROID — nickname identity copy

The effective ticket was read successfully with:

```text
python3 "/Users/jonathan/Github/ocm_mobileapps_ecom_forge/.claude/skills/run-ticket-lane/engine/spec_quality.py" "subprojects/boards/MSGR" "MSGR-11.91-ANDROID" --effective-story
```

Working directory for that read: `/Users/jonathan/Github/ocm_mobileapps_ecom_forge`.
The primary checkout's `CLAUDE.md`, Android and core specialist playbooks were read. No orchestrator file is present.
The instance config is readable and has no `scopeForbidden["ANDROID"]` entry. There is no ticket-specific contract
record to update. All edits are confined to the assigned worktree.

## Implementation

`ContactProfile.nicknameIdentityName` returns the first nonblank, trimmed profile name or username, or null.
Both production routes use it for nickname identity copy. The contact subtitle and safety-number nickname note
are omitted when it is absent. The sheet then says `Nickname` and uses a body ending `They are never told.`;
known identities retain the personalized title and body. The screen no longer falls back to its displayed title
for that copy. A genuinely supplied profile name equal to `Unknown` still counts as a known identity.

The sheet's empty-field preview is passed independently through `nicknamePreviewTitle`, using the existing
`titleWithoutNickname`. Address-book names and `Unknown` remain valid preview titles. Typed text still previews
the trimmed candidate. General title precedence remains nickname → profile name → username → address-book name
→ Unknown. Persistence, sync envelopes, backup title selection, verification, SecureWindow and logging are unchanged.

## Regression coverage added (execution pending)

- `ContactTitleTest`: profile-name precedence, username fallback with null/blank names, trimming, all combinations
  of null/empty/whitespace identity inputs, exclusion of nickname/address-book/number fallbacks, a supplied
  `Unknown` profile name, and unchanged general/preview titles.
- `NicknameIdentityRouteTest`: separate subtitle, sheet-title, sheet-body and safety-note assertions using the real
  SQLCipher store, ProfileDao writes, `rememberContact` and production routes. Fixtures cover profile + username +
  address-book name, username only, address-book only, absent and whitespace-only identity inputs with nickname
  `Mars`; the sheet also opens without a nickname under address-book and Unknown display titles. Preview tests
  exercise route mapping independently of identity copy. Mounted-route changes update subtitle, sheet and safety
  copy. Negative safety tests first show the profile-name note, then the username note, then clear the identity
  and wait for removal on that same mounted route; an initial loading state cannot satisfy that removal proof.
- `NicknameSheetTest`: generic versus personalized copy, separate address-book/Unknown empty-field previews,
  trimmed candidate preview, Cancel/reopen behavior and measured nickname-row/control heights of at least 48dp.
  Existing tests retain prefill, unchanged/blank Save disabling, 33-character clamping, counter, Save and Remove.
- Existing `ContactProfileNicknameTest` remains the save/remove regression across profile, header and chat list.

Asynchronous route assertions use `awaitNode`/`awaitNoNode`, bounded by `ASYNC_TIMEOUT_MS`, with no fixed sleeps.
Instrumentation uses seeded genuine identity keys and the credentials rule's local TLS fixture.

## Actual validation and controller handoff

`git diff --check` passed during implementation. Source/diff review confirmed the copy/preview separation and that
each modified source file remains below the 800-line limit (`strings.xml` has 753 lines).

Per the current IMPLEMENT instruction, this model step did **not** run dependency setup, Gradle builds, unit tests,
instrumentation, lint/detekt/ktlint, source-size tooling, emulators or `test_lifecycle.py`. That instruction supersedes
the approved plan's implementation-phase R/U/D/Q executions. There is no executed pre-fix red, post-fix green,
test count, instrumentation XML, lifecycle receipt or runtime-validation claim from this phase. No background
check/session is pending. Acceptance criteria dependent on the repository gate remain for the controller.

Targeted tests/checks for the controller (not executed here):

- U: `:core:test --tests app.msgr.core.profile.ContactTitleTest`.
- D: `:app:mediumPhoneApi35DebugAndroidTest` with instrumentation classes `NicknameIdentityRouteTest`,
  `ContactProfileNicknameTest`, `NicknameSheetTest`, `SafetyNumberNicknameCopyTest`, `ContactProfileRouteTest`,
  `ContactProfileRouteStatesTest`, `ContactProfileScreenTest` and `SafetyNumberScreenTest`
  (all under `app.msgr.android`).
- Q: `:core:ktlintCheck :core:detekt :app:ktlintCheck :app:detekt :app:lintDebug`.
- The controller owns the complete build/test gate, its required finalizers and source-size check.

Expected artifacts after controller execution: core JUnit XML under `core/build/test-results/test/`, managed-device
XML under `app/build/outputs/androidTest-results/managedDevice/debug/mediumPhoneApi35/`, reports under
`app/build/reports/androidTests/managedDevice/`, and the controller's terminal receipts/static reports. These paths
are expectations, not artifacts generated by this phase.

## Deferred observations remain pending

The original MSGR-18.4 device rerun (including Remove and SafetyNumberNicknameCopyTest), live linked-device sync,
TalkBack and artboard comparison remain pending as recorded in the original evidence and `docs/manual-tests.md`.
These test additions and instructions establish none of those observations. Transport download versus decrypt
failure and timer expiry versus explicit stop are outside this copy fix and have no new proof here.
