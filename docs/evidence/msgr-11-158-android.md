# MSGR-11.158-ANDROID — measure the story expiry wait after the pass

`StoryExpiryRunner.loop` previously subtracted the pass's start time from the next deadline, then began waiting
after `runOnce` completed. A pass starting at T, ending at T + 2,000 ms, and returning T + 5,000 ms therefore waited
another 5,000 ms and woke 2,000 ms late.

The loop now reads `clock()` after the guarded IO pass completes. `waitAfter` takes that required `nowAfterPass`
value and uses `(nextAt - nowAfterPass).coerceAtLeast(1L)` for a deadline after the pass's start. A failed pass or
`nextAt <= passStartedAt` still backs off 30 seconds; a successful pass with no next deadline still waits for a
wake-up alone. Cancellation propagation, conflated wake-ups, credential checks, and explicit Stories-off clearing
retain their existing paths.

## Regression coverage

`app/src/test/kotlin/app/msgr/android/messaging/StoryExpiryWaitTest.kt` uses fixed timestamps without sleeps:

- Start T, finish T + 2,000, deadline T + 5,000: expect `Wait.For(3_000)`.
- Finish exactly at the deadline or 1,000 ms after it: expect `Wait.For(1)` in both cases.
- Zero-duration passes retain the 5,000 ms and 1 ms future-deadline cases.
- Failed passes retry after 30 seconds regardless of the returned deadline or elapsed pass time.
- Deadlines equal to T, T - 1, or zero retain the 30-second backoff even after an elapsed pass.
- Empty stores retain wake-only waiting; failed/successful passes and null/stale/future deadlines never produce
  a non-positive timed wait, including finish times before, at, and after the deadlines.

## Validation status

Builds, tests, lint, and the lifecycle wrapper were not run in this implementation step, as instructed: the
controller owns execution because lifecycle process inspection is blocked in the macOS sandbox. No RED/GREEN
result or gate pass is claimed. The three new regression cases target the old arithmetic, which returns 5,000 ms
for each of their fixtures; this is a code-review observation, not an executed test result.

Targeted checks for the controller:

- `:app:testDebugUnitTest --tests app.msgr.android.messaging.StoryExpiryWaitTest`
- `:app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:detekt :app:ktlintCheck :app:lintDebug`

The lane separately owns the required repository gate and its terminal receipt. The unit fixtures check scheduling
arithmetic, not operating-system wake latency.
