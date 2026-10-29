# MSGR-6.4-ANDROID — add people to a group: evidence

Every command ran through the kit's `test_lifecycle.py run` controller. JVM work used `--resource build`. Device work
used `--resource device` on the Gradle managed device `mediumPhoneApi35` (Medium Phone, API 35, google image,
headless). JDK 17 ran on the macOS host.

## Pre-change reds

1. `./gradlew :core:test --tests app.msgr.core.groups.GroupAddMembersFlowTest`, run against the unchanged
   `GroupManager.addMembers(groupId, acis)`. The probe asserted the transcript row by its stored kind text, so it
   compiled before `MessageKind.MembersAdded` existed:

   ```
   GroupAddMembersFlowTest > confirming writes exactly one members-added row naming Mara and Jonas() FAILED
       org.opentest4j.AssertionFailedError at GroupAddMembersFlowTest.kt:31
   members-added rows in the transcript ==> expected: <[Mara and Jonas]> but was: <[]>
   ```

   The same run passed the one-PATCH and roster assertions. That behavior already existed, so those assertions are
   named regressions rather than reds.
2. These tests were compile-red before the change, because the API they assert did not exist yet:
   - `GroupPermissionsStateTest` — `GroupInfoState.canAddMembers`
   - `AddMembersRulesTest` — `AddMembersRules`
   - `MessagePreviewTest` and `MessageStoreContractTest` — `MessageKind.MembersAdded`
   - `GroupInfoScreenTest` — `GroupInfoTags.ADD_MEMBERS` and `GroupInfoActions.onAddMembers`
   - `AddMembersScreenTest` and `AddMembersFlowTest` — the screen itself

   No runtime red exists for them. The first device run (below) supplies real reds from this round's own screen
   defects.

## Post-change results

- `./gradlew :core:test --tests 'app.msgr.core.groups.*' --tests app.msgr.core.chatlist.MessagePreviewTest --tests
  app.msgr.core.messaging.InMemoryMessageStoreContractTest` passed: 97 tests, 0 failed. The run included these named
  regressions, all green: GroupPatchRetryTest (exactly one 409 retry at the reply's revision), GroupRosterRebaseTest
  (stale-roster rebase, incl. `addMembers from a stale roster keeps another admin's removal`), GroupMessagingTest,
  GroupDistributionRecoveryTest and InMemoryGroupStoreContractTest.
- `GroupAddMembersFlowTest` has 5 cases:
  - One PATCH at the record's revision whose full roster is `{A: admin, B: member, Mara: member, Jonas: member}`.
    Mara, Jonas and Jonas's linked tablet (device 2) each open the group with A's exact key. Exactly one
    MembersAdded row holds `["Mara","Jonas"]`, which joins to "Mara and Jonas", and the conversation stays at
    unread 0.
  - Exactly one groupKey send per new account, fanned out to the tablet.
  - A relay 403 after the permission changed returns NotAllowed: no row is written, the roster is unchanged and
    Mara's mailbox stays empty.
  - A key share that fails after the PATCH returns Undelivered, the row is still written, and only one PATCH is sent.
  - An add of nobody new returns Done: no request is sent and no row is written.
- `./gradlew :app:mediumPhoneApi35DebugAndroidTest
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.GroupInfoScreenTest,app.msgr.android.AddMembersScreenTest,app.msgr.android.AddMembersFlowTest,app.msgr.android.SqlMessageStoreContractTest`
  - First run: 53 tests, 8 failed. All 8 were real defects in this round's screen and are fixed:
    - The chip's measured height was 36.19dp, short of the 44dp floor, so the target is now explicitly
      `heightIn(min = 44dp)`.
    - The confirm sheet threw `merge function called on unmergeable property PaneTitle`, failing 6 cases. The clickable
      dim merged the sheet's pane title into itself, so the dim is now a tap gesture.
    - One row measured 63.999985dp against a strict 64dp check. The check now uses the same half-dp tolerance as
      `assertHeightIsAtLeast`.
  - Second run: 53 tests, 0 failed, 0 skipped. A third run after the final refactors (DoneMessage split,
    MessageItem's bubbleless-kind set) also passed: 53 tests, 0 failed.
- `./gradlew --continue :core:check :app:check` covers detekt, ktlint, Android lint (warnings as errors) and the unit
  tests. The first run found TooManyFunctions, MaxLineLength, LongMethod, LongParameterList, ReturnCount and ktlint
  wrapping/blank-line issues; all were fixed. The final runs passed: `:core:check` BUILD SUCCESSFUL, and
  `:app:check :app:compileDebugAndroidTestKotlin` BUILD SUCCESSFUL. The full `./gradlew build check` gate is the
  lane's step.

### Route-level HTTP recording (AC5/AC6/AC7, added in the second implement round)

`AddMembersFlowTest` and `AddMembersScreenTest` drive `AddMembersContent` over seams, so they count seam calls rather
than HTTP requests. `AddMembersRouteTest` closes that gap. It runs the production `AddMembersRoute` over a fresh
msgr.db, the app's own messaging runtime and `MsgrHttp`, pointed at `TlsRegistrationServer`, which records every
request it receives. The runtime's one start-up request, the discoverability reconcile, is awaited on its own recorded
signal before the baseline is taken. The cases:

- Typing "jon" leaves the recorded request list unchanged.
- Confirming sends exactly one `PATCH /v1/groups/{id}` with `revision` 12 and the full roster `{self: admin, Priya:
  member, Mara: member, Jonas: member}`.
- A 200 reply ends in the done state and leaves exactly one MembersAdded row (`["Mara","Jonas"]`) in msgr.db.
- A 403 reply shows "Only admins can add members now". Both chips and "Add 2 people" stay, and no row is written.

Command: `./gradlew :app:mediumPhoneApi35DebugAndroidTest
-Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.AddMembersRouteTest`. Its result is recorded in
the round's report. No pre-change red exists, because the route did not exist before this ticket.

## Contract gate receipts (AC8/AC9)

Proposal: `contracts/msgr-6-4-android.yaml` declares `exposes: []` and depends on
`msgr-server-patch-group-request-v1`, `msgr-server-group-record-response-v1` and `content-document-group-key`. All three
use checker `mock`, which is registered in `contract_checkers.CHECKERS`.

**Every row below is a machine receipt.** `docs/evidence/msgr-6-4-android-contract-gate.py` runs the lane's own
`contract_gate.py` and writes `docs/evidence/msgr-6-4-android-contract-receipts.json` (no clock, no absolute path).
Each case asserts its expected exit, the text the verdict must carry and that `MSGR-6.4-ANDROID` is named in
`breaking_consumers` for every exit-1 case; the script exits 0 only when every expectation holds. The tables here only
summarize that JSON; where they differ, the JSON is the record. Ran through the lifecycle controller
(`--resource device`, phase `contract-receipts`):

```
python3 docs/evidence/msgr-6-4-android-contract-gate.py <gantry-root> <worktree>
→ all_pass: true; every case's exit matched; pairs: all three true; publish: true
```

### Isolated stores and hashes

Every case rebuilds its own store at `build/contract-gate/<case>/MSGR` from a read-only copy of the instance
(`config.json`, `impl/config.json`, `normalized/`, `contracts/` incl. `schemas/`) plus this round's proposal, so each
mutation starts from the published records. The real instance store is never written. Each gate-run receipt carries
the sha256 of the exact producer record and of every consumer record the checker saw, plus each record's referenced
schema files (`referenced_files`, via the gate's own `referenced_files`; empty for all three records, which reference
no schema or vector file).

| record | sha256 | receipt label |
|---|---|---|
| worktree `contracts/msgr-6-4-android.yaml` (= every store copy) | `267f712e…4113` | consumer, `implemented-candidate-proposal` |
| `msgr-1-14-server.yaml` (published, unchanged) | `7a4b113d…b6fe` | producer, `matches_published_store_record: true` |
| `msgr-6-2-android.yaml` (published, unchanged) | `35d0d36b…a98e` | producer, `matches_published_store_record: true` |

A consumer's coverage label is derived from its exact content: bytes equal to the worktree proposal →
`implemented-candidate-proposal`; equal to the instance's published record → `registered-store`; anything else (a
deliberately mutated expectation) → `expectation-fixture`. No other registered consumer of these three names exists in
the store (`Lane.consumers_of` returns only MSGR-6.4-ANDROID), so no candidate fixture is claimed as live coverage.

### Pair resolution

Asserted through `lane_lib.Lane` on the green store, not inferred from "no consumers" lines; each gate run also
asserts the producer's verdict lists the pair names and does not report "no consumers" for them
(`checker_saw_pair_names`).

| name | `Lane.producers_of` | `Lane.consumers_of(name, exclude=producer)` | consumer `requires` == worktree proposal |
|---|---|---|---|
| msgr-server-patch-group-request-v1 | [MSGR-1.14-SERVER] | [MSGR-6.4-ANDROID] | true |
| msgr-server-group-record-response-v1 | [MSGR-1.14-SERVER] | [MSGR-6.4-ANDROID] | true |
| content-document-group-key | [MSGR-6.2-ANDROID] | [MSGR-6.4-ANDROID] | true |

### Gate runs (`contract_gate.py <isolated> <KEY> --json`)

| case | gate key | mutated record (sha256) | consumer label | exit | verdict line |
|---|---|---|---|---|---|
| green-server | MSGR-1.14-SERVER | none (`7a4b113d…`) | implemented-candidate-proposal | 0 | not breaking |
| green-groups | MSGR-6.2-ANDROID | none (`35d0d36b…`) | implemented-candidate-proposal | 0 | not breaking |
| red-field-patch-revision | MSGR-1.14-SERVER | server: patch drops `revision` (`95d8023b…`) | implemented-candidate-proposal | 1 | "MSGR-6.4-ANDROID requires field(s) ['revision'] absent from the proposed contract" |
| red-wire-record-id | MSGR-1.14-SERVER | server: record `id` serialized as `groupId` (`bd6623ea…`) | implemented-candidate-proposal | 1 | "field 'id': producer serializes it as 'groupId' but the consumer decodes 'id'" |
| red-optional-patch-members | MSGR-1.14-SERVER | consumer: patch `members` `optional: false` (`a088bdae…`) | expectation-fixture | 1 | "field 'members': producer may omit it but the consumer requires it present" |
| red-nullable-groupkey-revision | MSGR-6.2-ANDROID | groups: groupKey `revision` `nullable: true` (`a2d0d532…`) | implemented-candidate-proposal | 1 | "field 'revision': producer may emit null but the consumer cannot decode null" |
| red-enum-patch-role | MSGR-1.14-SERVER | server: patch `members.role` + `owner` (`48a62d89…`) | implemented-candidate-proposal | 1 | "producer emits ['owner'] which the consumer's enum … cannot decode" |
| red-enum-permission | MSGR-1.14-SERVER | server: record `permissions.addMembers` + `everyone` (`c3722d29…`) | implemented-candidate-proposal | 1 | "producer emits ['everyone'] …" |
| coerce-enum-record-role | MSGR-1.14-SERVER | server: record `members.role` + `owner` (`bf929379…`) | implemented-candidate-proposal | 0 | not breaking — `coercesUnknown: true` waives the subset rule, matching `toMembers` |
| unverifiable-record-role | MSGR-1.14-SERVER | server: record publishes no `members.role` wire (`7f41a892…`) | implemented-candidate-proposal | 2 | `error: true`: "could not run — … the consumer asserts wire facts the producer publishes none for" |
| noop-consumer-only | MSGR-6.4-ANDROID `--worktree` | none | — | 0 | `contracts: []`; recorded with `counts_as_compatibility_evidence: false` |

Every exit-1 row has `breaking_consumers: [MSGR-6.4-ANDROID]`. Only the two green rows and the coerce row carry
`counts_as_compatibility_evidence: true`; the no-op and the could-not-run never do. The same `owner` value breaks the
patch request but is waived on the record; the only difference between those consumer entries is `coercesUnknown`,
so the declaration is load-bearing.

### Publish and read-back

The receipt's `publish` block runs `contract_gate.py <isolated-store> MSGR-6.4-ANDROID --worktree <wt> --publish
--json` against a fresh isolated store (`build/contract-gate/publish/MSGR`) that does not yet hold the record, after
asserting the proposal's sha256 is unchanged since the gate runs. It records: exit 0, `published: true`,
`copied_files: []`; the stored record read back (sha256 `e3123f6a…a041`, the gate's re-dumped YAML) parses equal to
the proposal and keeps `exposes: []`, so nothing is published as an implemented producer; its referenced files (none)
all resolve; the only store file changed is `msgr-6-4-android.yaml`. After publication, `Lane.consumers_of` resolves
the three pairs to the stored record with `requires` equal to the proposal, and the MSGR-1.14-SERVER and
MSGR-6.2-ANDROID gates re-run green against it, now labelled `registered-store` (registered in that isolated store).

The publish exit 0 of a consumer-only record is the publish mechanism, not compatibility evidence; compatibility is
the producer runs above. The live instance store is published by the lane's Contracts phase with the same command
against `<instance>`, which performs the same read-back itself.

The mock checker proves field and wire facts only. Byte-level and runtime properties are proven by production-path
tests:

- base64 and the 32-byte key: ContentCodecTest and ContentSchemaVectorsTest.
- The 403 authorization path, the one 409 retry and key distribution to every device: GroupAddMembersFlowTest,
  GroupPatchRetryTest and GroupRosterRebaseTest.

Jira Blocks links (MSGR-6.2-ANDROID, MSGR-2.8-ANDROID, MSGR-1.14-SERVER) stay the merge-order prerequisite.
