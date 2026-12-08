# MSGR-33.13-ANDROID — wipe a disbanded group on a confirmed groupDisband or any group-route 404

Host: macOS, JDK 17, Gradle 8.11.1 wrapper. Every command ran from the worktree through the lane's
`test_lifecycle.py run … --resource build` wrapper.

## What changed

- **Wire** — `docs/content-schema.md`: kind `groupDisband` (`groupId`, `timestamp`), a sorted-key document like the
  story replies; vector `group-disband`
  `{"groupId":"00000000-0000-4000-8000-0000000000aa","kind":"groupDisband","timestamp":1800000000000,"v":1}`
  (104 bytes, padded to 160); the receive and wipe rules under "Group state".
- **Codec** — `Content.GroupDisband` (its toString prints no id), `content/GroupDisbandJson.kt`. Both fields are
  required, and the groupId must pass `AttachmentPointer.isSafeId`, or the document reads as Unsupported. Encoding
  sorts the keys; decoding accepts any key order.
- **Receive** — MessageReceiver hands the document to `GroupInbound.onGroupDisband` (a default-bodied method). For a
  group the device holds, `GroupReceiver` asks `GET /groups/{id}`:
  - 404: wipes the group (`ReceiveResult.GroupWiped`).
  - 200, 403 or another refusal: drops the document, nothing deleted (`Ignored`).
  - no answer (IOException or a 5xx): marks the group pending (`group_disbands_pending`) and acks the envelope
    (`Ignored`). `GroupRuntime.retryDisbandChecks()`, called by `LiveDelivery.connect` before each drain, asks again.
  - group not held: `Ignored`, with no request.

  Nothing on this path reads or writes a 1:1 conversation or a row.
- **404 hook** — `GroupClient(onGroupGone)` fires on a 404 from fetch, PATCH, invite-link mint and
  `PUT /groups/{id}/messages`. It does not fire for create or join, so an invite link's 404 still reads "expired". On a
  404, `GroupManager.refresh` now returns null and saves nothing; before, it saved the group as Left, which recreated
  the conversation. A 403 is still Left.
- **One wipe** — `GroupWiper`. In :core it is `GroupWiper.of(store)` → `GroupStore.wipeGroup`. In :app,
  `messaging/AppGroupWiper` first runs msgr.db's transaction, then deletes each wiped message's
  `filesDir/attachments/<id>/` and calls `MessageNotifier.cancel`. `GroupRuntime.wipe(groupId)` is the entry point the
  Disband action will reuse.
- **`GroupDao.wipeGroup`** is ONE transaction:
  - message ids are read first;
  - `MessageDao.deleteMessages` deletes attachments, outbox, reactions, edits, pins, previews and story quotes, nested
    inside the transaction;
  - remaining pins, sender_keys for every recorded distribution id plus the group's own and initial ids, the roster,
    the group row (its key), and the bookkeeping rows are deleted;
  - `ConversationDao.deleteGroupConversationNow` deletes the conversation; the draft is a column of that row, so no
    separate draft store exists.
  - No system row is written. A second call returns null.
- **Migration 0022** — `group_distributions` (filled when an SKDM is processed: a member's rotated distribution id is
  random, so this is the only way a wipe can find that member's sender keys; backfilled at upgrade from each held
  group's roster members' existing `sender_keys` rows) and `group_disbands_pending`.

### Deviation from the plan: a network error does not leave the envelope un-acked

The plan asked for "network error → do not ack, the relay redelivers". That cannot work. The groupDisband is a 1:1
`SessionCipher` message, and decrypting it already spends its ratchet key. A redelivered copy would decrypt as
`Duplicate` and be quarantined: EnvelopeProcessor's own KDoc gives this reason for acking replays without decrypting.
So the envelope is acked and the unconfirmed group is persisted in `group_disbands_pending`, then re-checked on the
next connect.

## Pre-change reds

1. `ContentSchemaVectorsTest` with the doc fence added but no codec expectation (phase `core-vectors-red`):
   `the doc and this test name the same vectors()` FAILED (ContentSchemaVectorsTest.kt:211) and
   `every vector encodes to exactly its documented bytes…` FAILED (no expectation for `group-disband`).
2. `GroupDisbandTest` against a mutant: MessageReceiver's `GroupDisband` branch returns `Ignored` (the pre-change
   dispatch, which read the document as Unsupported), and GroupParty's client has no 404 hook (the pre-change
   GroupClient). Phase `core-disband-mutant`: 6 of 11 FAILED:
   - the 404 disband
   - the network-error disband with its retry
   - PATCH 404
   - group-send 404
   - mint and refresh 404
   - the late group envelope

   The 200, 403, unknown-group and control cases pass on both trees, as "nothing deleted" should.

   AC3's `GroupWipeTest` exercises `GroupStore.wipeGroup` and `AppGroupWiper`, which do not exist before this change,
   so it cannot compile against the pre-change tree. Its atomicity half carries its own red: a mid-wipe fault (dropped
   `group_distributions`) must leave every seeded row, file and notification in place.

## Post-change results

- `./gradlew --console=plain :core:test`: whole suite green, run together with `:core:detekt :app:detekt
  :core:ktlintCheck :app:ktlintCheck :core:compileTestKotlin :app:compileDebugUnitTestKotlin
  :app:compileDebugAndroidTestKotlin`. After line-length fixes, a final `:core:detekt :app:detekt :core:ktlintCheck
  :app:ktlintCheck :app:compileDebugAndroidTestKotlin` plus `:core:test` (groups/content/db) is green (phases
  `final-lint`, `final-detekt`).
- `./gradlew --console=plain :app:testDebugUnitTest --tests app.msgr.android.db.GroupWipeTest`: BUILD SUCCESSFUL, 3
  tests:
  - one transaction; every group table empty; another group's sender key and the 1:1 chat kept; file and notification
    gone;
  - rollback on a fault;
  - a late group envelope acked with nothing recreated.
- The instrumented `SqlGroupStoreContractTest` gains `wipeDeletesTheGroupAndEveryRowOnce` and
  `pendingDisbandsAreRememberedUntilCleared` on SQLCipher. These run in the lane's instrumented gate phase; they were
  not run here.

The full gate (`build check`, r8, detekt-fixture, app-release-unit, coverage, instrumented) belongs to the lane's Gate
phase. The live relay-driven disband is pending in docs/manual-tests.md, blocked by MSGR-33.1-SERVER.

## Review round 1

- [important] A wipe could delete another group's sender keys through a distribution id any 1:1 sender filed.
  `GroupReceiver.onSenderKeyDistribution` now files a distribution only for a group held here, not left, whose roster
  lists the sender as active, and records it per (address, device_id, distribution_id): migration 0022's
  `group_distributions` carries those columns (0022 is unshipped, new in this PR). `GroupDao`'s wipe deletes exactly
  those `sender_keys` rows, plus every key of the group's own and initial ids (both derived from this device's record).
  Pre-fix reds: `GroupDisbandTest` "a sender-key distribution from a non-member or for an unknown group records nothing
  for a wipe" (GroupDisbandTest.kt:227, 2 ids recorded, expected 1) and `GroupWipeTest` "a wipe deletes only the
  recorded sender's key for a recorded id, never another group's keys" (GroupWipeTest.kt:252, this device's own key
  for the other group deleted).
- [nit] `retryPendingDisbands` stops at the first unanswered GET and leaves the rest pending, so a bad link holds the
  protocol lock and the drain for at most one timeout. Test: `GroupDisbandTest` "a connect's retry stops at the first
  unanswered GET and leaves the rest pending" (one GET for two pending groups).

## Review round 2

- [important] Wiping a group ran `MessageDao.deleteMessages(ids)`, i.e. all nine `MessageSql.DELETE_STEPS` once per
  message. The first step is a conversation-wide quote scrub (`UPDATE messages SET quote_text = NULL ...`) that no index
  serves past `conversation_id`, so a wipe of N messages visited about N²/2 rows inside the one transaction, on the
  single writer, under the protocol lock. `GroupDao.wipeGroup` now calls `MessageDao.deleteConversationMessages(groupId)`,
  which runs each of `MessageSql.DELETE_CONVERSATION_STEPS` once: `DELETE_STEPS`' child-table deletes rewritten to
  `message_id IN (SELECT id FROM messages WHERE conversation_id = ?1)` (derived from that list, so the two cannot
  diverge), then `DELETE FROM messages WHERE conversation_id = ?1`. No quote scrub: every reply that could quote a
  deleted row is in the same conversation and goes in the same transaction. The message ids are still read first for
  the caller's file cleanup.
- Test: `GroupWipeTest` "a wipe deletes a long quoting thread set-based, with no per-message quote scrub" — 40 replies
  each quoting the one before, plus outbox, link-preview and story-quote rows; counts compiled-statement executions at
  the database seam. Pre-fix red: `per-message quote scrubs the wipe ran expected:<0> but was:<43>`. Post-fix: green
  (no scrub, fewer executions than messages, every child table of the wiped ids empty), with the other four
  GroupWipeTest cases (incl. the mid-wipe rollback) still green.
- Command: `./gradlew --console=plain :app:testDebugUnitTest --tests app.msgr.android.db.GroupWipeTest`.

## Review round 3

- [important] On an install upgraded from schema 21, members' sender keys rotated before 0022 had no
  `group_distributions` row, so a wipe left them in `sender_keys` (AC3). Migration 0022 (still unshipped, edited in
  place) now backfills `group_distributions` from each held group's roster members' existing `sender_keys` rows
  (`sender_keys.address` = the member's aci). `DELETE_SENDER_KEYS` keeps a recorded key that another group also files
  or that is another held group's own distribution id, so the backfill of a member two groups share never deletes the
  other group's key. Declined: an SKDM processed before the group record is held (`sender_key_unfiled`) stays unfiled;
  filing it on the sender's word alone would reopen the round-1 hole.
- Test: `GroupWipeUpgradeTest` — groups held at schema 21 with rotated random-id keys (incl. a second device), then
  every migration, then a wipe. Pre-fix red: `a member's rotated key expected:<0> but was:<1>`. Post-fix: green, with
  the shared member's, the other group's member's, a non-member's and the other group's own-id keys kept; the five
  GroupWipeTest cases, MsgrMigrationsTest (0022 now asserts the backfill), SchemaMigratorTest and GroupDisbandTest
  stay green.
- Command: `./gradlew --console=plain :app:testDebugUnitTest --tests app.msgr.android.db.GroupWipeUpgradeTest`.
