# MSGR-3.22-ANDROID — "Unsupported message" rows: cause, evidence, fix

Report (2026-12-19): on Android, older messages show as "Unsupported message". No message plaintext appears in this
document: only kind names, counts, envelope types, conversation kinds and SYNTHETIC producer shapes (copied from the
sibling repos' contracts, never read from them at test time).

## Cause

**An own-device document this build could not read became a body-less Unsupported row in Note to Self.**

`MessageReceiver.process` decodes the plaintext with `ContentCodec.decode`. A document it cannot read is
`Content.Unsupported`, and `MessageReceiver.onUnsupported` (cdc9b9a, MessageReceiver.kt:621-647) stores a row of kind
`unsupported`, keeping nothing of the document, in `findDirectConversation(source)`. For a document from this account's
OWN aci that conversation is Note to Self. Two producer families land there:

1. The own-device copy of a GROUP text. msgr-ios (MSGR-6.19-IOS "Group sent sync") writes `sentSync` with a `groupId`
   and NO `destinationAci`; msgr-desktop (MSGR-6.20-DESKTOP `groupSentText`) writes kind `groupSentSync`. cdc9b9a's
   `ContentCodec.readSentSync` (ContentCodec.kt:321-330) required `destinationAci`, and `groupSentSync` was no kind at
   all, so both decoded `Unsupported`.
2. The linked-device account-state and initial-state kinds iOS writes to its own devices (`readSync`, `deleteSync`,
   `blockSync`, `folderSync`, `privacySync`, `snapshotRequest`): this build has no reader for them.

Every message a linked iOS or desktop device sends to a group therefore leaves one "Unsupported message" row in the
phone's Note to Self (and the group's own copy of that message never shows as sent).

### What was NOT shown (read before trusting this)

- The report says "every older message in a conversation". The cause above explains Unsupported rows from the
  account's own devices (Note to Self). It was reproduced from the producers' byte shapes, not from the reporter's
  data, which cannot be read here (msgr.db is SQLCipher under a Keystore-wrapped key). That the reporter's rows are
  these is the best-supported reading, not an observed fact; the real-device observation is a pending step in
  docs/manual-tests.md.
- Cause (b) of the ticket (a stored kind this build does not list) is falsified for this build: `MessageKindSqlTest`
  (every `MessageKind` round-trips; writers store `row.kind.sql`; no migration touches `messages.kind`). It cannot rule
  out a row written by a NEWER build then read after a downgrade.
- Cause (a) for a PEER's document: every peer TEXT form (iOS and desktop) decodes to `Text`
  (`PeerDocumentShapesTest`), so a peer text this build rejects was not found. A peer's group envelope carrying a
  reaction/edit/pin/receipt still becomes an Unsupported row in `GroupReceiver.rowOf` (a different thesis; not
  exercised here, not changed here) — it is now at least logged as `content_unsupported_*`.
- The census replays the producers' exact bytes through the real receive path. It proves what this build does with those
  bytes, not that a given peer build sent them.

## Reproduction

Pre-fix (cdc9b9a with only the new test files added), all through `test_lifecycle.py`:

```
core-test-prefix-red: ./gradlew --console=plain :core:test --tests ...PeerDocumentShapesTest
  --tests ...UnreadableArrivalTest --tests ...MessageKindSqlTest --tests ...OwnDeviceSyncReceiveTest
-> BUILD FAILED, 21 tests, 10 failed
```

Per-shape decode table (kind names only):

| shape (producer) | decoded as, pre-fix |
|---|---|
| iOS text: plain, quote, expireTimerSeconds, storyContext, linkPreview, profileKey | Text |
| desktop text: quote + storyContext, blockScreenshotters | Text |
| iOS 1:1 sentSync | SentSync |
| iOS group sentSync (`groupId`, no `destinationAci`) | Unsupported(sentSync) |
| desktop `groupSentSync` | Unsupported(groupSentSync) |
| readSync, deleteSync, blockSync, folderSync, privacySync, snapshotRequest | Unsupported(<kind>) |

Receive path from the own tablet (device 2 of the phone's account), pre-fix (`UnreadableArrivalTest`):

```
readSync / deleteSync / blockSync / privacySync / snapshotRequest -> Unsupported, one `unsupported` row in Note to Self
iOS group sentSync, desktop groupSentSync                          -> Unsupported, one `unsupported` row in Note to Self,
                                                                      group conversation: no row
```

From a peer, the same unreadable shapes store one `unsupported` row in that peer's conversation (unchanged contract).
A garbage ciphertext is a different boundary: `DecryptFailed`, no row at all (`UnreadableArrivalTest`).

Stored kind counts (AC1): `UnsupportedArrivalReproTest` (instrumented, the real SQLCipher msgr.db) serves three own-device
documents and an iOS-shaped peer text, reads ONLY kinds and counts (never a body) after arrival and again after
msgr.db is closed and reopened. By the JVM census it should be red pre-fix (three `unsupported` rows) and `{text: 1}`
both times post-fix; that has NOT been observed on a device. See "Instrumented run".

## Fix

- `Content.GroupSentSync`; `ContentCodec` reads iOS's form and desktop's `groupSentSync` (`KIND_GROUP_SENT_SYNC`). A
  `groupId` present but unsafe, a missing `timestamp` or non-object `content` is Unsupported as a whole.
- `OwnSyncInbound` (extracted from `MessageReceiver`, which got shorter, for the size cap): a group copy of a TEXT from
  the own aci goes to `GroupInbound.onGroupSentSync`; `GroupReceiver` stores an outgoing, sent row in that group only for
  a group on record, not left, with this account an active member. Otherwise Ignored, nothing created.
- Any other own-aci document this build cannot read is `Ignored` + `own_sync_unreadable_ignored` (the story exception's
  sibling). A PEER's unreadable document still stores one Unsupported row.
- Diagnostics: `content_unsupported_<kind>` beside `content_unsupported`, the kind from a CLOSED set
  (`UnsupportedKinds`: a known wire name, `none`, `unknown`, `readable`), never the peer's own string.
- Contract: docs/content-schema.md "Group sent sync" + vectors `sent-sync-group`, `-ios`, `-desktop`
  (`ContentSchemaVectorsTest`). The instance declares no contract record for this ticket, so none was added.

## Recoverability

Rows already stored as Unsupported **cannot be recovered by any later build**: `onUnsupported` (and
`GroupReceiver.rowOf`) keep no body and nothing of the document, so there is nothing to re-read. Under this cause the
existing Note to Self rows cannot be told apart from a peer's unreadable rows (same kind, same absence of body), so
they are NOT deleted by this change.

## Decision: is an unreadable document kept? — NO, not in this ticket

Keeping it (encrypted inside msgr.db) would let a later build re-read it, but it needs a new forward-only migration
(0026) plus `DELETE_STEPS`, `ExpiryWorker`, backup-scan exclusion, `MessageStore` seam + in-memory + `MessageDao` +
contract-test changes and a re-decode pass, and it would store bytes chosen by strangers. This fix makes the named
shapes readable or keeps them out of the message table instead. A follow-up ticket may revisit it.

## Tests and commands

All via `python3 .claude/hooks/test_lifecycle.py run --workspace WT --cwd WT ...`:

- pre-fix red (above): 10 of 21 failed — the two group-copy decode cases, the two group-copy store cases, the
  own-readSync/snapshotRequest case, the diagnostics case, the unknown-group case, the non-text copy case and the census
  table, and a content-replay case later dropped (the 1:1 sentSync dedups by envelope guid only; the group copy does
  the same); the peer pins, `MessageKindSqlTest` and the decrypt-failure case stayed green.
- post-fix (`core-test-postfix`): BUILD SUCCESSFUL, all of the above green.
- mutant (`core-test-mutant`): routing `Content.GroupSentSync` to `Ignored` in `MessageReceiver.dispatch` turns the
  two group-copy store tests and the census table red (3 failed of 10), reverted afterwards.
- `core-unit` (`./gradlew :core:test`, whole suite incl. ContentSchemaVectorsTest, TwoPartyMessagingTest,
  SelfSyncSendTest, NicknameSyncReceiveTest, StoryReceiveTest, groups tests): BUILD SUCCESSFUL.
- lint: `:core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck`, tests compiled
  `:app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin`: BUILD SUCCESSFUL.

## Instrumented run

NOT RUN by the implementing step. `UnsupportedArrivalReproTest` compiles (`:app:compileDebugAndroidTestKotlin`) and
passes ktlint/detekt, but the `instrumented` wrapper phase waited for a test slot ("1/1 android units held" by another
session) and was stopped after a few minutes rather than hold the lane for up to an hour. So the on-device kind counts
(pre-fix three `unsupported` rows; post-fix `{text: 1}` before and after the reopen) are NOT established by a run: the
test's assertions state what is expected, and the gate's `instrumented` phase, which runs because app/src/androidTest
changed, is its first execution. The JVM census and regression tests above are what was actually run.

## Pending

The reporter's real device after updating: docs/manual-tests.md "MSGR-3.22-ANDROID". Local checks cannot establish it.
