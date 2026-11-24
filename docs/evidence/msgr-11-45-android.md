# MSGR-11.45-ANDROID — implementation evidence

Ticket: five review nits left from MSGR-8.7-ANDROID (the Calls tab and call history). The ticket's nit texts are cut
off mid-sentence; each reading below is checked against the code, and the PR description states it so a reviewer can
say if the source review meant something else. All five are addressed in the diff; none is declined.

## What changed, per nit

1. **`core/calls/CallRecord.kt` — the dedup key was a callId the remote caller picks, unscoped.** `rowId(record,
   peerAci)` is now `call-<peerAci>:<callId>` (a random UUID when the callId is unknown, as before), and `store` passes
   its peer. One peer reusing or guessing another conversation's callId used to have its record refused as that
   conversation's duplicate through `insertMessage`'s id dedup (or pre-empt the other's). Accepted one-time upgrade
   edge: rows stored before keep `call-<callId>`; the same call stored again after the upgrade computes the scoped id
   once, and the store's (conversation, sender, sentAt, kind) duplicate check still refuses an identical re-store.
   The row id is a local msgr.db primary key only — it is not in the content document, call signaling or the backup
   archive codec (message records carry no row id — `BackupArchive.messageRow` restores each with a fresh UUID — and
   call rows, being system rows, are not archived at all), so no shared contract changes.
2. **`ui/calls/CallsRoute.kt` — a FAILED safety-number lookup placed the call.** `safetyNumberChanged` returns
   `Boolean?` (Messaging.guarded's null = the lookup threw, logged as `calls_safety_number_failed`), exposed as the
   defaulted `safetyNumber` seam. The callback is `when (changed(...)) { false -> call; else -> open conversation }`:
   null now goes to the conversation (the accept gate), like true. A merely absent runtime still yields `false`
   inside the lambda, so that path keeps today's "the call screen fails on its own" behavior — only the exception
   path changes.
3. **`core/db/MsgrMigrations.kt` — no index on kind.** New `Migration(16)` `MESSAGE_KIND_INDEX`: `CREATE INDEX
   messages_by_kind ON messages (kind, sent_at)`, appended to `ALL`. Migrations 1-15 are untouched.
4. **`db/MessageDao.kt` + `db/ConversationDao.kt` — one conversations query per history row.** New internal
   `ConversationDao.conversationsNow(ids)`: one `SELECT … WHERE id IN (…)` over the distinct ids, chunked at 500 bound
   variables. `callHistory` maps its rows through that map: same order, same LIMIT, a row whose conversation is gone
   still dropped.
5. **`ui/calls/CallsRoute.kt` + `CallsScreen.kt` — blank tab forever when msgr.db fails to open.** The route keeps a
   `DaoLoad` state (Opening / Open / Failed) around the defaulted `openDao` seam; `CallsScreen(failed = true)` draws
   "Could not load your calls" (polite live region) and a full-width "Try again" (`SecondaryButton`, 48dp) that bumps
   the attempt and re-runs the open. Loading stays the blank box and empty stays EmptyCalls. New `CallsTags.ERROR` /
   `RETRY`, strings `calls_load_failed` / `calls_retry`, `CallsActions.onRetry` (default no-op).

Test-only: `CallsTestSupport`'s `Seeded.rowId` uses the scoped id; `SqlMessageStoreContractTest` runs the new
contract method.

Base note: this branch was cut from an `origin/main` whose last migration was 0013, and the runs below used
`messages_by_kind` as 0014. The base has since shipped 0014 (MSGR-2.14-ANDROID, `contacts.avatar_id`/`avatar_at`) and
0015 (MSGR-2.11-ANDROID, `contacts.contact_name`), so on the sync to that base `messages_by_kind` was renumbered to
0016 — never kept as a second 0014: SchemaMigrator refuses duplicates, and a device already at 0014 would never run
it. The statement is unchanged; the run results below predate the renumbering, and the lane's gate re-runs them.

## Tests

- `CallRecordTest` (JVM): new `the same callId from two different peers stores two rows`; the existing row-id
  assertion now expects `call-<peer>:<callId>`.
- `MessageStoreContractTest` (testFixtures; InMemory on the JVM, SQLCipher on the device): new
  `aCallIdIsDedupedPerPeerNotAcrossPeers` (two peers, one callId, two rows; the other peer's repeat still refused).
- `MsgrMigrationsTest` (JVM): versions 1..16, latest 16, `ALL.last()`, and `0016 creates messages_by_kind without
  touching an older migration` (one CREATE INDEX, no INSERT, no earlier migration mentions the index).
- `CallsRouteTest` (new, instrumented): the route over msgr.db with recorded `onCall` / `onOpenConversation`:
  - `aFailedSafetyNumberLookupOpensTheConversationInsteadOfCalling` (nit 2);
  - `anUnchangedSafetyNumberStillPlacesTheCall` (nit 2's control: `false` still calls);
  - `aFailedOpenShowsTheErrorWithTryAgainNotABlankOrEmptyTab` (nit 5: ERROR + RETRY present, LIST and EMPTY absent,
    RETRY measured at least 44dp both ways);
  - `tryAgainAfterAFailedOpenShowsTheHistory` (nit 5: a failed open, then Try again opens msgr.db and the list shows).
- Nit 4 has no red test, honestly: it is efficiency only, with the observable result pinned equal. Its pin is the
  unchanged call-history contract methods (`callHistoryIsEveryCallRowNewestFirstWithItsConversation`,
  `callHistoryIsEmptyWithoutCallRows`, …) passing in both InMemory and SQLCipher stores before and after, plus the
  diff itself.

## Commands and results

All runs went through the canonical lifecycle runner
(`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <forge> --cwd <worktree> --mode read --phase <phase>
--timeout <s> --resource device -- <command>`). Device runs used the Gradle managed device the lane's gate uses
(`mediumPhoneApi35`: Android 15, API 35, booted headless by Gradle), on a macOS Apple-silicon host. Earlier
attempts of a JVM-only red phase under `--resource build` never started: one was deferred by the queue
(`waiting-for-capacity`, exit 125, no command started) while other lanes held both build units, and the others were
withdrawn while still queued. They ran nothing and are not results; the reds were then folded into the device phase.

### 1. Pre-fix — RED

Every new test was in place. The production code was put back to the reviewed behavior for this one run, each at the
exact line the fix changes, and restored right after:

- nit 1: `CallRecord.rowId` returned the unscoped `call-<callId>`;
- nit 2: the callback still read `if (changed(...) == true) open else call` (the seam already returned `Boolean?`);
- nit 3: `MESSAGE_KIND_INDEX` was left out of `MsgrMigrations.ALL`;
- nit 5: a failed open stayed in the `Opening` (blank) state, as before.

Phase `msgr-11-45-prefix-red`:

```
./gradlew --continue :core:test --tests app.msgr.core.calls.CallRecordTest --tests app.msgr.core.db.MsgrMigrationsTest \
  --tests app.msgr.core.messaging.InMemoryMessageStoreContractTest :app:mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.CallsRouteTest,app.msgr.android.SqlMessageStoreContractTest \
  --console=plain
```

Result: `BUILD FAILED`, Gradle exit 1. JVM: 55 tests, 4 failed. Device: 35 tests, 4 failed.

| Nit | Test | Result |
| --- | --- | --- |
| 1 | CallRecordTest `the same callId from two different peers stores two rows` | failed: `the second peer's call with the same callId was refused as a duplicate ==> expected: not <null>` |
| 1 | CallRecordTest `storing one callId twice with different start times keeps one row` | failed: `row id ==> expected: <call-00000000-0000-4000-8000-00000000000b:8b0f3c2a-…> but was: <call-8b0f3c2a-…>` |
| 1 | InMemoryMessageStoreContractTest `aCallIdIsDedupedPerPeerNotAcrossPeers` | failed: `a peer's call was refused: peer=MessageRow(id=call-5c1f7a0e-…) other=null` |
| 1 | SqlMessageStoreContractTest `aCallIdIsDedupedPerPeerNotAcrossPeers` (SQLCipher msgr.db) | failed: the same message |
| 3 | MsgrMigrationsTest `0003 settings through 0014 the messages kind index, contiguous` | failed: `shipped versions [1, …, 13] ==> expected: <[1, …, 13, 14]> but was: <[1, …, 13]>` |
| 2 | CallsRouteTest `aFailedSafetyNumberLookupOpensTheConversationInsteadOfCalling` | failed: `calls placed after a failed safety-number lookup expected:<[]> but was:<[00000000-0000-4000-8000-0000000000c0 video=false]>` |
| 2 | CallsRouteTest `anUnchangedSafetyNumberStillPlacesTheCall` | passed (control) |
| 5 | CallsRouteTest `aFailedOpenShowsTheErrorWithTryAgainNotABlankOrEmptyTab` | failed: `ComposeTimeoutException: Condition still not satisfied after 10000 ms` (awaiting `calls.error` over the blank box) |
| 5 | CallsRouteTest `tryAgainAfterAFailedOpenShowsTheHistory` | failed: the same timeout (no error state, so no Try again) |
| — | every other SqlMessageStoreContractTest method, incl. the call-history ones | passed |

Nit 4 has no row here: with the per-row lookups the history is identical, so nothing can go red.

### 2. Post-fix

Phase `msgr-11-45-postfix`, with every fix in place:

```
./gradlew --continue :core:test :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin ktlintCheck detekt \
  :app:mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.CallsRouteTest,app.msgr.android.SqlMessageStoreContractTest,app.msgr.android.CallsScreenTest,app.msgr.android.CallsPolicyTest,app.msgr.android.CallHistoryLifecycleTest,app.msgr.android.CallsPermissionTest \
  --console=plain
```

Result: `BUILD SUCCESSFUL in 3m 10s`, Gradle exit 0. The full `:core:test` passed with no failure in any suite
(CallRecordTest 7, MsgrMigrationsTest 17, InMemoryMessageStoreContractTest 31, CallHistoryTest 6, SchemaMigratorTest
7, …). Both test source sets of :app compiled; ktlint and detekt were clean in both modules. On the device, 48 tests,
0 failed, 0 skipped:

| Suite | What it pins |
| --- | --- |
| CallsRouteTest (4) | nits 2 and 5, on the route over msgr.db |
| SqlMessageStoreContractTest (31) | nit 1 on SQLCipher; nit 4's batched `callHistory` equal to InMemory; msgr.db opened through the kind-index migration (0014 at the time of this run; 0016 after the renumbering above) |
| CallsScreenTest, CallsPolicyTest, CallHistoryLifecycleTest, CallsPermissionTest | MSGR-8.7's tab rendering/order, callbacks through the real runtime, the blocked/request/unaccepted-safety-number policy, FLAG_SECURE, the call-permission prompts: unchanged behavior |

### 2b. After the renumbering to 0016 (JVM, compile and lint only)

Phase `msgr-11-45-targeted`:

```
./gradlew --continue :core:test --tests app.msgr.core.calls.CallRecordTest --tests app.msgr.core.db.MsgrMigrationsTest \
  --tests app.msgr.core.messaging.InMemoryMessageStoreContractTest --tests app.msgr.core.calls.CallHistoryTest \
  --tests app.msgr.core.db.SchemaMigratorTest :core:compileTestKotlin :app:compileDebugUnitTestKotlin \
  :app:compileDebugAndroidTestKotlin ktlintCheck detekt --console=plain
```

Result: `BUILD SUCCESSFUL in 1m 58s`, exit 0 — the named :core suites green against migration 0016, both :app test
source sets compiled, ktlint and detekt clean in both modules. The device suites were not re-run after the
renumbering; the lane's gate (`instrumented` phase) runs them on msgr.db migrated through 0016.

### 3. The gate

The full `./gradlew build check` (with Android lint, warnings as errors, and the release APK) is the lane's own Gate
step and was not run here.

### 4. Scope: no CI or gate infrastructure

This diff changes no build, CI or gate files. An earlier candidate also had copies of the gantry UI runner
(`scripts/ci/ui-tests.py`, `native_fail_fast.py`, `process_scope.py`, `ui-policy.json`, rendered by gantry's
`tools/ui-regression/rollout.py`). They were removed: no code or test in this ticket reads them. Their runner,
selection receipt and policy interface belongs to gantry and has to go through its own reviewed rollout, as
`rollout.py` says. `scripts/ci/coverage.py` is unchanged.
