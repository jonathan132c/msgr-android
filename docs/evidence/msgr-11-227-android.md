# MSGR-11.227-ANDROID — implementation evidence

Fast follow: one review nit from MSGR-6.17-ANDROID, addressed (not declined).

## Nit and cause

`GroupSender.establishOwn` called `ownSessions.establish(selfAci, id)` (GET /keys/{ownAci}/{id}) for every own device a
409 `missingDevices` or 410 `staleDevices` named, with no negative cache. An own device that never yields a session
(e.g. its served bundle carries an identity key that is not this account's) is named again by the relay on every group
send, so every send re-fetched its keys.

## Change

- `core/.../groups/GroupSender.kt`: a per-generation negative cache modeled on MessageSender's MSGR-11.31 sentSync
  bookkeeping (`unserved` / `unservedFor`). An own device whose establish answered a failure other than
  `SendFailure.NetworkUnavailable` is remembered and skipped by later 409/410 repairs until `listGeneration()` changes.
  An offline fetch is never remembered (retried next send); a successful establish never is. New constructor parameter
  `listGeneration: () -> Long = { 0L }` (default keeps every existing test construction site unchanged).
- :app `GroupRuntime.groupRuntime` takes a REQUIRED `listGeneration` (no default, so no wiring can silently omit it) and
  `Messaging` passes `LinkedDevices.ownDevices::generation` — the same `OwnDevices.generation` SelfSync already reads,
  bumped on every successful GET /devices. Without it a re-provisioned own device would be skipped for the process
  lifetime.
- Not touched: MessageSender (its own `unserved` stays independent), wire models, contracts. The change only removes
  redundant GET /keys requests; it adds no request, header or body.

## Tests — core `GroupOwnDeviceCacheTest` (FakeRelay + FakeGroupServer, A/B/C)

| Case | Pre-fix | Post-fix |
|---|---|---|
| A's device 2 registered under a different identity (establish refused every time): two `manager.send` calls make exactly ONE GET /keys/{A}/2 from A.1 | **RED** (GroupOwnDeviceCacheTest.kt:81): `GET /keys/0a…0a/2 across two sends (first=Rejected(status=409), second=Rejected(status=409)): [GET /keys/0a…0a/2 from 0a…0a.1, GET /keys/0a…0a/2 from 0a…0a.1] ==> expected: <1> but was: <2>` | green |
| recording OwnDeviceSessions answering UntrustedIdentity: one establish within a generation; a bumped generation asks again | **RED** (GroupOwnDeviceCacheTest.kt:107): `establish calls within one generation` (2 calls) | green |
| recording OwnDeviceSessions answering NetworkUnavailable: establish called on both sends | green pre-fix (nothing was cached); **RED against a mutant** that caches every failure (`unserved += device` unconditionally) at GroupOwnDeviceCacheTest.kt:94; run once and reverted | green |
| recording OwnDeviceSessions answering success (null) without a session: establish called on both sends (success never cached) | green pre-fix (guards against over-caching) | green |
| genuine linked device 2: first send repairs it via 409, second send is one batch {(A,2),(B,1),(C,1)}, Done, no further GET /keys/{A}/2 | green pre-fix (guards the success path) | green |

The pre-fix red was produced by running the new test with the cache's insert disabled (equivalent to the pre-fix
`establishOwn`), through the lane lifecycle wrapper:
`./gradlew --console=plain :core:test --tests app.msgr.core.groups.GroupOwnDeviceCacheTest` (phase core-unit-prefix-red,
2 of 5 failed); the mutant run is phase core-unit-mutant-red (1 of 5 failed).

## Results

- `:core:test --tests 'app.msgr.core.groups.*' --tests …SelfSyncSendTest --tests …DeviceMismatchRetryTest`: green,
  existing group/regression suites unedited.
- `:core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck :core:compileTestKotlin :app:compileDebugUnitTestKotlin`:
  clean.
- Full lane gate: run by the workflow's Gate phase.
