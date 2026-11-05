# MSGR-18.4-ANDROID — private nicknames, synced to the account's own devices

Every command ran from this worktree through the kit's queue wrapper
(`test_lifecycle.py run --workspace MSGR --cwd <worktree> --mode mutate --phase implement --resource build|device`).
JVM: JDK 17 toolchain, no emulator. Device: Gradle managed device `mediumPhoneApi35`.

## Pre-change reds

- AC1, AC4, AC5, AC6 (NicknameSyncCodecTest, NicknameSyncSendTest, NicknameSyncReceiveTest, NicknameLoggingTest,
  NicknameRulesTest, InMemoryNicknameStoreContractTest) and AC2/AC3 (ContactProfileNicknameTest, NicknameSheetTest,
  SqlNicknameStoreContractTest) name types and tags that did not exist before the change (`Content.NicknameSync`,
  `MessageSender.syncNickname`, `NicknameStore`, `NicknameRules`, `ContactProfileTags.NICKNAME*`): against the
  pre-change code they do not compile, i.e. red. Before the change a `nicknameSync` document decoded as
  `Content.Unsupported("nicknameSync")` (ContentCodec's `readKind` else-branch) and was stored as an
  "Unsupported message" row.
- Receive path, a targeted mutant: with `EnvelopeType.SYNC` removed from MessageReceiver's either-form branch
  (`preKeyMessage`), `./gradlew :core:test --tests app.msgr.core.messaging.NicknameSyncReceiveTest` went red, 4 of 4
  (`results ==>` / `equal timestamp ==>`): a sibling's first `sync` envelope is a PreKeySignalMessage and was read as
  a SignalMessage, so it never decrypted. Restored; green.
- AC6, the pinning power of the log test (it is green by construction after a correct change): a deliberate mutant
  `logger?.info(TAG, "nickname_saved_$nickname")` in `Nicknames.change` made
  `./gradlew :core:test --tests app.msgr.core.messaging.NicknameLoggingTest` red:
  `AssertionFailedError: a log line carries the nickname: 'msgr.nickname nickname_saved_Mars'`. Reverted; green.

## Post-change results (JVM, :core)

`./gradlew :core:test --tests …NicknameSyncCodecTest --tests …ContentSchemaVectorsTest --tests …ContentCodecTest
--tests …NicknameRulesTest --tests …InMemoryNicknameStoreContractTest --tests …ContactTitleTest
--tests …NicknameSyncSendTest --tests …NicknameSyncReceiveTest --tests …NicknameLoggingTest --tests …SelfSyncSendTest
--tests …MsgrMigrationsTest` — all green (9 / 8 / 28 / 6 / 7 / 7 / 5 / 4 / 2 / 13 / 20 tests, 0 failures).
`./gradlew :core:check` (all 893 :core tests, detekt, ktlint) — green after the deliberate test updates below.

- AC1: both ticket vectors encode byte for byte (also as docs/content-schema.md vectors `nickname-sync-set` 122 bytes
  and `nickname-sync-remove` 118 bytes, both padded to 160) and decode to the same peer, timestamp and nickname
  ("" = removed); a document missing any of v, kind, timestamp, peerAci, nickname, or nulling any field, is
  Unsupported; an uppercase/malformed peerAci, a 33-character or untrimmed nickname is Unsupported; 32 emoji (64
  UTF-16 units) are accepted.
- AC4: with GET /devices listing devices 1 and 2, one save → exactly one PUT /messages/{ownAci} batch, one envelope
  for device 2 typed `sync`, which device 2 decrypts to `Content.NicknameSync(T, peer, "Mars")`; no request path names
  the peer's aci; no request body carries the plaintext. With no linked device the save is local and sends nothing.
- AC5: from the own aci's sibling → applied (`NicknameUpdated`); the same document from another account → Ignored, store
  unchanged; equal and older timestamps → Ignored; newer → applied.
- AC6: one capturing logger across save, refused and unchanged saves, sync fan-out, sibling receive, stale receive and
  removal: no line contains "Mars" or the peer's aci.

## Deliberate expectation changes (the binding displayed-name rule)

The effective spec's precedence (nickname → profile name → username → Unknown; never an aci or phone number) replaced
the old number and aci fallbacks. Tests that pinned them were updated, not silenced:
ContactTitleTest (rewritten), ContactNameReconciliationTest (deleted address-book name → "Unknown"), ProfileSyncTest
(number-only contact → "Unknown"), SchemaMigratorTest + MsgrMigrationsTest (0017 nicknames), app JVM
FindContactsUiStateTest (new signature), instrumented ProfileDaoTest (every number/aci title → "Unknown").

Deviation from the plan, preferring the playbook: the address-book name (MSGR-2.11) stays in the rule, just before
"Unknown". The repo's READ_CONTACTS invariant promises that name titles a match with no profile name or username, and
it is neither an aci nor a phone number. Find contacts keeps showing a match's number as its own row detail (it is
not one of the spec's surfaces).

## Decisions recorded

- Backups: a direct conversation is archived under `archiveTitleNow` = profile name → username → Unknown — never the
  nickname (local/own-devices only) nor the address-book name. A restore re-derives the title from this device's
  tables (ConversationDao.withLocalTitle), so a restored device with the nicknames table shows the nickname again.
- The "Your safety number with <name> has changed" row and every other surface render the conversation's stored title
  at draw time (MessageBubble/SafetyNumberGate, CallRuntime.title, MessageNotifier, rememberContactTitles), and
  ProfileDao retitles that row on every applied nickname change (save, remove, incoming sync) — no insert-time copy.
- Group member rows of a member with no direct conversation keep their existing fallback (unchanged by this ticket).
- The design of record (claude.ai artifact) was not opened by this lane; the Nickname row and sheet follow the
  ticket's copy, and every value lives in MsgrDimens' "Nickname" block. Pixel fidelity is a pending human check.

## Device results (mediumPhoneApi35)

`./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=
ContactProfileNicknameTest,NicknameSheetTest,SqlNicknameStoreContractTest,ProfileDaoTest,ContactProfileRouteTest,
ContactProfileScreenTest,SafetyNumberScreenTest` — 48 tests, 47 passed, 1 failed: ContactProfileNicknameTest failed
at its Remove step on a test-harness call (`performScrollTo()` on the Remove nickname button: "Semantic Node has no
parent layout with a Scroll SemanticsAction" — the sheet is not a scroll container). Everything before it passed on
the device: Mara titled "Mara Okafor", "Add nickname" row ≥ 48dp, typing "Mars" + Save (≥ 48dp) stored the nickname,
profile title "Mars", "Nickname · profile name Mara Okafor", the header and the chat-list row "Mars". The call was
removed (a plain click); the re-run of that class plus SafetyNumberNicknameCopyTest is PENDING — it was queued behind
the shared host's saturated build/device queue and not executed in this phase. NicknameSheetTest (AC3: 33 typed → 32
kept, counter "32/32"; spaces-only → Save disabled), SqlNicknameStoreContractTest (7) and the updated ProfileDaoTest
were green.

## Pending (not claimed)

- The device re-run named above (AC2's Remove half, SafetyNumberNicknameCopyTest).
- The real linked-device sync through the deployed relay and the artboard comparison: docs/manual-tests.md
  "MSGR-18.4-ANDROID" (PENDING).
