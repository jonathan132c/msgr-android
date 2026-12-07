# MSGR-6.17-ANDROID — implementation evidence

Bug (Jira MSGR-635): every group send from an account with a linked device (e.g. a desktop) failed. msgr-ios PR #238
is the reference fix on iOS.

## Cause

`GroupSender.attempt` built the PUT /groups/{id}/messages batch from `record.activeMembers.filter { it.aci != selfAci }`,
so no device of the sender's own account was ever addressed. The relay expects every registered device of every active
member except the sending device, so it answered 409 `missingDevices: [(ownAci, 2)]`. The 409 repair only re-distributed
the sender key to the members it named, and `distribute` (correctly) never sends to the own aci, so the single retry
left the own device out again and the send failed with a second 409.

## Change

- `core/.../groups/GroupSender.kt`: the batch addresses every sessioned device of every active member except
  (selfAci, selfDeviceId). This includes the own account's other devices, and only those presenting this account's
  identity key. A 409 `missingDevices` or 410 `staleDevices` entry naming an own device builds that device's session
  through the new required `ownSessions` seam; no sender-key distribution goes to it. `distribute`'s `it != selfAci`
  filter is unchanged, and the own aci in the 409 redo set has no effect.
- `core/.../messaging/OwnDeviceSessions.kt` (new `fun interface`) and `MessageSender.establish(ownAci, deviceId)`: GET
  /keys/{ownAci}/{deviceId}, then a session from the served bundle, which must carry this device's identity key even
  without SelfSync. Nothing is posted: there is no `send(ownAci, …)`, which would take the sentSync path, and
  MSGR-11.31's unserved bookkeeping is untouched.
- :app `GroupRuntime`/`Messaging`: the messaging runtime's one MessageSender is passed as `ownSessions`. The parameter
  is required and has no default, so a wiring that leaves it out does not compile instead of quietly dropping the
  feature.
- Receive side: no change was needed. A linked device that gets an own-aci group item it cannot decrypt (it never
  received the sender key) ends at `GroupReceiver` → `DecryptFailed(NoSession)` → `EnvelopeProcessor` records it
  quarantined and acks it. No row is written, because Android has no Undecryptable row kind on this path.
- No `contracts/` change: own-device items use the msgr-6-2-android group-messages schema unchanged.

## Tests — core `GroupOwnDevicesTest` (FakeRelay + FakeGroupServer, A/B/C, A's device 2 shares A's identity)

| Case | AC | Pre-fix | Post-fix |
|---|---|---|---|
| own device 2 already holds a session (built by MSGR-7.2's Note-to-Self sibling sync), then A sends: the first batch is exactly {(A,2),(B,1),(C,1)}, never (A,1); one batch; Done | AC1 | **RED** (GroupOwnDevicesTest.kt:59): `the first batch did not address own device 2: [(0b…0b, 1), (0c…0c, 1)]` | green |
| own device 2 registered, no session: exactly 2 batches, the first without (A,2), the retried one exactly {(A,2),(B,1),(C,1)}; Done; no PUT /messages/{A} from A.1 during the send (no SKDM, group key or sentSync 1:1 to the own aci); own key fetches exactly [GET /keys/{A}/2]; senderKeySentTo stays {B,C}; device 2's mailbox holds the one group envelope | AC2 | **RED** (GroupOwnDevicesTest.kt:78): `the retried batch ==> expected: <[(0a…0a, 2), (0b…0b, 1), (0c…0c, 1)]> but was: <[(0b…0b, 1), (0c…0c, 1)]>` | green |
| A's group ciphertext delivered to device 2 (group on record, no sender key) through EnvelopeProcessor: `Ack(DecryptFailed(NoSession))`, guid recorded quarantined, 0 rows | AC3 | green pre-fix: the receive path already behaved this way, so this test pins it and does not catch a regression. **RED against a mutant** (`quarantined = result is ReceiveResult.Duplicate` in EnvelopeProcessor) at GroupOwnDevicesTest.kt:107; the mutant was run once and reverted | green |

Neighbouring suites that must stay green (all of `:core:test`): GroupMessagingTest (incl. a peer's new device found by
the 409), GroupDistributionRecoveryTest, GroupAddMembersFlowTest, GroupTypingTest, GroupLinkJoinTest,
GroupPermissionsStateTest, GroupInviteExpiredTest, SelfSyncSendTest, SelfNoteSendTest, EnvelopeProcessorTest.

## Commands

All went through `python3 <kit>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode
mutate --resource build -- …`:

- `--phase core-unit -- ./gradlew --console=plain :core:test --tests app.msgr.core.groups.GroupOwnDevicesTest`, run
  before any main-source edit: 3 tests, 2 failed (the AC1/AC2 reds above), AC3 green.
- `--phase core-unit -- ./gradlew --console=plain :core:test`, after the fix: BUILD SUCCESSFUL, all green including
  the 3 new tests.
- The same targeted command against the EnvelopeProcessor mutant: 1 failed (AC3), then reverted.
- `--phase lint -- ./gradlew --console=plain --continue :core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck
  :core:compileTestKotlin :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin`: every compile, detekt
  and :app ktlint task passed. :core ktlint found 3 formatting issues in the new test and GroupParty; they were fixed.
- `--phase core-unit -- ./gradlew --console=plain --continue :core:ktlintCheck :core:detekt :core:test`: BUILD
  SUCCESSFUL (lint clean, every :core test green).
- `./gradlew build check` (AC3's named command) and the full gate-plan phases are run by the lane's Gate phase. Their
  receipts are the acceptance record; this document does not claim them.

## Pending

A real linked desktop no longer causing 409s on group sends from Android needs a live multi-device check outside
these local tests.
