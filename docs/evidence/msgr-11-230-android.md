# MSGR-11.230-ANDROID — implementation evidence

Fast follow: one review nit from MSGR-33.13-ANDROID with two clauses. Both are addressed, and one sub-clause of the
suggested roster gate is declined in a source comment.

## Nit (source: the MSGR-33.13-ANDROID review `findings.json`; the ticket text is cut off mid-sentence)

> onGroupDisband sends a blocking GET for any 1:1 sender's document, with no roster check and no dedupe against an
> already-pending disband. (1) No sender check: the SKDM path files a distribution only when
> `record.roleOf(sourceAci)?.isActive == true`, but this path accepts any 1:1 sender who knows a held group id and lets
> it trigger an authenticated GET and, unanswered, a `group_disbands_pending` row. (2) No dedupe: N groupDisband
> documents in one drain cost N GETs — on a half-up link N timeouts under the protocol lock — even after the first marked
> the group pending. The relay's 404 still decides any wipe.

The finding's line numbers (`GroupReceiver.kt:1391`, `:1370`, `:1404-1409`, `:1416-1417`) count lines in the review
diff. In the file they point to `onGroupDisband`, the SKDM roster gate in `onSenderKeyDistribution`,
`retryPendingDisbands` and `confirmDisband`.

## Change — `core/src/main/kotlin/app/msgr/core/groups/GroupReceiver.kt` `onGroupDisband` only

- Clause 1, fixed: once the held-record null check passes, a sender whose `record.roleOf(sourceAci)?.isActive != true`
  gets `Ignored` (logged as the event `group_disband_nonmember`). No request is made and nothing is marked pending.
- Declined sub-clause: the SKDM gate also requires `record.status != GroupStatus.Left`. That part is not applied here.
  A group held read-only after a 403 is never refreshed again, so the disband document is its only route to a wipe.
  Its last-known roster still has to list the sender. The KDoc records the reason.
- Clause 2, fixed: a group already in `store.disbandsPending()` gets `Ignored` (logged as
  `group_disband_already_pending`) with no GET. `retryPendingDisbands` keeps that confirmation. This uses the existing
  store seam, with no new store method, migration or contract change. The list holds only groups that are waiting for a
  confirmation.
- Not touched: `confirmDisband`, `retryPendingDisbands`, GroupStore and its implementations, wire, :app.
- `docs/content-schema.md`: the groupDisband receive rule gains one sentence about the two cases that make no request.
  This is a prose change; no vector was edited.

## Tests — `core/src/test/kotlin/app/msgr/core/groups/GroupDisbandTest.kt`

| Case | Pre-fix | Post-fix |
|---|---|---|
| `a groupDisband from a sender who is not an active member asks nothing and changes nothing` — stranger D sends a disband for B's held group: zero GET /groups/{id}, group held, nothing pending, Ack(Ignored), no 1:1 | **RED** (GroupDisbandTest.kt:240): `GET /groups/{id} requests a non-member's disband made ==> expected: <0> but was: <1>` | green |
| `a groupDisband already pending asks no second GET and the retry still confirms it` — offline GET: 1st disband → pending (1 GET); 2nd → 0 GETs, pending exactly [id], held; then routes restored + server disband → `retryPendingDisbands() == 1`, wiped | **RED** (GroupDisbandTest.kt:263): `GET /groups/{id} requests the repeated disband made ==> expected: <0> but was: <1>` | green |

Pre-fix run, with only the tests added and GroupReceiver.kt not yet edited, through the lane lifecycle wrapper (phase
core-unit):
`./gradlew --console=plain :core:test --tests app.msgr.core.groups.GroupDisbandTest` — 15 tests, 2 failed (the two
rows above), and every existing case green.

## Results

- `./gradlew --console=plain :core:test` (phase core-unit, full suite) after the fix: BUILD SUCCESSFUL. All existing
  GroupDisbandTest cases (200/403/404/network + retry, retry stop, unknown group, SKDM non-member, per-route 404s, late
  envelope) pass unedited, as do ContentSchemaVectorsTest, GroupDisbandCodecTest, InMemoryGroupStoreContractTest,
  GroupMessagingTest and GroupTypingTest.
- `./gradlew --console=plain :core:detekt :core:ktlintCheck :core:compileTestKotlin`: clean.
- `instrumented` phase not required: none of the changed paths (core/src/main, core/src/test, docs, CLAUDE.md) matches
  its `paths` filter (app/src/main|debug|androidTest, core/src/testFixtures, app/build.gradle.kts, scripts/ci/…,
  scripts/device/…).
- Full lane gate (check, r8-store-proxies, detekt-fixture, unit suites, coverage): run by the workflow's Gate phase.
