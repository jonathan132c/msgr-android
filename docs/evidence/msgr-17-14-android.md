# MSGR-17.14-ANDROID — a hung instrumented test fails by name instead of stalling the gate

One thesis: give every instrumented test a bound. No product code, no gate tooling (`scripts/ci`, `test/`,
`.claude/gate-plan.json`) and no wire or schema change.

## Cause (inferred, no stack dump was captured)

MSGR-31.11-ANDROID's lane runs of the same 81-class / 363-test selection stopped three times at 355/363 inside
`StoriesOffRaceTest.storyPassingTheGateJustBeforeTheFlipLeavesNoStoryRow` (started, never finished) and sat about two
hours until cancelled (exit 125, incomplete). Five later reruns of the same tree passed, so the hang is load-dependent.
The class made unbounded blocking calls (`runBlocking` on `LiveDelivery.drain` and `Messaging.get`, `storedCount()`
on `MsgrDb.dispatcher`, `storedRow()`'s `settings.values.first()`), some inside `compose.waitUntil` lambdas whose
timeout cannot interrupt a call that never returns. Neither the class nor the run had a bound of its own.

## Change

1. `app/build.gradle.kts` `defaultConfig`: `testInstrumentationRunnerArguments["timeout_msec"] = "180000"`.
   AndroidJUnitRunner (MsgrTestRunner extends it) wraps each JUnit4 test METHOD in `FailOnTimeout`; AGP passes the
   argument as `am instrument -e timeout_msec`, so the managed-device run and `scripts/ci/ui-tests.py` (which refuses
   runner arguments on its argv) both inherit it. Scope: the method body only; a wedge in a `@Rule`, `@Before` or
   `@After` (FreshMsgrDbRule, the MailboxServer teardown, ActivityScenario close) is NOT covered by it.
2. `StoriesOffRaceTest`: every blocking call goes through a private `bounded(call, limitMs)`; an expired bound throws
   `AssertionError("<call> did not return within <n> ms")`. New test `anExpiredBoundFailsTheTestNamingTheCall`.

### Sizing of 180 s

Slowest PASSING test across the managed-device JUnit XML under `subprojects/repos/.worktrees` (read from the
`TEST-mediumPhoneApi35_0-_app-.xml` files):
`ConversationRetentionRouteTest.everySeededMessageStaysStoredAndReachableThroughFastBoundaryScrolling` — 68.588 s in
`android-msgr-34-1-android`, 40.8 s in `android-msgr-11-262-android`, usually about 35 s. ConversationRetentionTest's
cases take 26–30 s; every other test is under 40 s. 180 s is 2.6x the slowest pass and about 5x its usual time, and still
turns a two-hour hang into a named red within minutes. 300 s is the conservative alternative if a full run shows any
test near 120 s.

### Why `bounded` is unstructured

`LiveDelivery.drain` does blocking HTTP inside `withContext(Dispatchers.IO)`. `runBlocking { withTimeout(n) {
withContext(pool) { call() } } }` waits for its child and never expires when the call ignores cancellation. `bounded`
starts the call as `CoroutineScope(pool).async { … }` on a daemon cached pool and times out only the caller's `await`.
The abandoned call keeps its daemon thread until the process ends (acceptable for a failing test); `@After` calls
`pool.shutdownNow()`.

### Disposition of each blocking call in StoriesOffRaceTest

| Call | Disposition |
| --- | --- |
| `seedDirectChat(MARA, …)` (both tests) | `bounded("seedDirectChat(c-mara)")`, ASYNC_TIMEOUT_MS |
| `Messaging.get(targetContext())` | `bounded("Messaging.get(targetContext())")` |
| `LiveDelivery.drain(targetContext(), null)` inside `drain()` | `bounded("LiveDelivery.drain(targetContext(), null)")`; the raced drain on the drainer thread gets 2 x ASYNC_TIMEOUT_MS because beforeInsert holds it for up to ASYNC_TIMEOUT_MS |
| `storedCount()` (also in every `waitUntil` lambda and assertion) | `bounded("storedCount() on MsgrDb.dispatcher")` |
| `storedRow()` (also in the `waitUntil` lambdas) | `bounded("settings.values.first()[STORIES]")` |
| `releaseFollower.await()` in `beforeFollow` | runs inside the production follower coroutine, so it is `withTimeoutOrNull(4 x ASYNC_TIMEOUT_MS)` that records an `AssertionError` in an `AtomicReference` and returns (never throws into production); the test asserts the reference is null at the end. The test's `finally` releases the follower, so the limit only matters for a wedged test |
| `drainer.join` | bounded by itself; raised to the drain limit + 2 x ASYNC_TIMEOUT_MS so a wedge reports its call name, not "the raced drain did not return" |
| `followerHeld.await`, `insertHeld.await`, `releaseInsert.await` | already bounded (ASYNC_TIMEOUT_MS) |
| `mailbox.awaitReceived` | already bounded by its own ASYNC_TIMEOUT_MS deadline |
| `compose.waitUntil`, `awaitNode`, `openPrivacy`, `tapPrivacyRow` | already bounded (ASYNC_TIMEOUT_MS); their lambdas' blocking calls are now bounded too |
| `ActivityScenario.launch` / `close` | internal lifecycle timeout (not part of this change) |

Worst path through the class stays far below 180 s at the lane's ASYNC_TIMEOUT_MS = 10 s, so the named assertion
reports before the runner's `TestTimedOutException`.

## AC1 probe (temporary, never committed)

`app/src/androidTest/kotlin/app/msgr/android/PerTestTimeoutProbeTest.kt`, untracked so `scripts/ci/ui-tests.py` selects it
as a changed test, deleted after the proof:

```kotlin
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class PerTestTimeoutProbeTest {
    @Test
    fun a_blocksForever() {
        started = true
        val never = CountDownLatch(1)
        while (true) {
            try { never.await() } catch (ignored: InterruptedException) { /* deaf: only FailOnTimeout can end this */ }
        }
    }

    @Test
    fun b_runsAfterTheBlockedTest() { assertTrue("a_blocksForever never started", started) }

    private companion object { @Volatile var started = false }
}
```

## Results

Run through the kit wrapper (`test_lifecycle.py run ... --`) from the worktree.

- Static checks, green on the final tree (with the probe present, then absent):
  `./gradlew :app:compileDebugAndroidTestKotlin :app:compileDebugUnitTestKotlin :app:detekt :app:ktlintCheck`. The first
  ktlint run reported two `function-signature` findings in StoriesOffRaceTest (fixed); the re-run was clean.
- Device proofs: NOT EXECUTED by the implementation step. The one device run started
  (`instrumented-ac1-probe`: `python3 scripts/ci/ui-tests.py --mode focused --receipt build/ui-selection-ac1.json --
  ./gradlew mediumPhoneApi35DebugAndroidTest --console=plain`, `--timeout 1500`) never left the test queue: it logged
  `waiting for a test slot — 1/1 android units held` for more than 276 s behind other lanes' device work and was stopped
  by the implementer, so no result exists. The probe was deleted again and was never committed.
  The acceptance-repair round (2026-12-15) tried again and also got NO result. It re-added the probe and queued
  both AC1 runs through the kit wrapper (`--resource device`, wrapper `--timeout 3000`): the gated phase above
  (`--phase instrumented-ac1-probe`) and the run without the wrapper's fail-fast
  (`--phase instrumented-ac1-probe-unwrapped`, `./gradlew mediumPhoneApi35DebugAndroidTest
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.PerTestTimeoutProbeTest --console=plain`).
  For about 3,290 s, `1/1 android units held` by another lane's `instrumented` run, and both runs ended with
  `cancelled while waiting for a test slot; no command started`. The probe was deleted again and never committed.
  Still to be produced by a step that holds the device slot (nothing below is claimed as passed):
  1. AC1 post-fix: re-add the probe, run the command above; expected exit 1, `executionState` completed,
     `firstFailure.test` = `app.msgr.android.PerTestTimeoutProbeTest > a_blocksForever[mediumPhoneApi35_0]`, stdout
     carrying `TestTimedOutException: test timed out after 180000 milliseconds`. The gate's `native_fail_fast.py` stops at
     the first `FAILED` line, so "the run goes on" (b_runsAfterTheBlockedTest passing) is only observable in an
     unwrapped run: `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.PerTestTimeoutProbeTest`.
  2. AC1 pre-fix red: the same phase without the `timeout_msec` line is expected to show no `FAILED` line and end only at
     the wrapper deadline (the incident's shape).
  3. AC2: the instrumented phase over StoriesOffRaceTest (3 tests: both race tests and the expiry test) green. Mutant
     proof of the unstructured bound: replace `bounded`'s body with
     `runBlocking { withTimeout(limitMs) { withContext(boundedDispatcher) { block() } } }`; the expiry test is then expected
     to hang until the runner's 180 s timeout and fail as `TestTimedOutException`, not as the named AssertionError.
  4. R3: `ui-tests.py --mode full` once, since `timeout_msec` moves every test body onto FailOnTimeout's worker thread
     while `app/build.gradle.kts` is unmapped in `ui-policy.json` (focused mode would not run those tests).
