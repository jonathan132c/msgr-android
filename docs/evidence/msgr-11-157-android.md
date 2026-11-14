# MSGR-11.157-ANDROID — story expiry loop must not spin on an undeletable due row

One of the three MSGR-23.2-ANDROID review nits (the privacy-race and tab-flicker nits are separate tickets).

## Cause

- `app/src/main/kotlin/app/msgr/android/db/StoryDao.kt` `deleteWhere` (before this change): the SELECT decoded each
  matching row with `read()`, and the DELETE ran only `if (gone.isNotEmpty())`. When every due row failed to decode,
  nothing was deleted, and `nextExpiry()` (an unfiltered `MIN(expires_at)`) kept returning the same past time.
  The same read used `generateSequence { if (moveToNext()) read(it) else null }`, which ENDS at the first row that
  does not decode, so a decodable due story after such a row was deleted but never handed to the file sweep.
- `app/src/main/kotlin/app/msgr/android/messaging/StoriesRuntime.kt` `StoryExpiryRunner.loop` (before this change):
  `wait = next.at - clock()` blocked only when it was null or greater than 0; a wait of 0 or less went straight into
  another pass (a Keystore credential load, a MsgrDb.dispatcher hop, two SQLCipher queries) with no delay, forever.

## Fix

- `StoryDao.deleteWhere` runs `DELETE FROM stories WHERE <clause>` through a compiled statement every time, in the
  same transaction as the read, and calls `changed()` when `executeUpdateDelete()` removed a row. The read visits every
  matching row and skips one that does not decode, so the returned list is still exactly the decodable rows (the file
  sweep's input). Shared by `deleteExpired` (timer expiry) and `deleteAll` (the Stories switch's clear).
- `StoryExpiryRunner.waitAfter(passFailed, nextAt, passStartedAt)` (pure, internal) is the loop's wait: failed pass →
  30 s (unchanged); nothing stored → a wake-up alone (unchanged); `nextAt` after the pass's start → until then;
  `nextAt` at or before the pass's start → 30 s back-off (such a row was due for that pass, so it could not be
  deleted, or the clock moved back). The wait is measured from the pass's start rather than a clock read after it, so
  a story that falls due DURING a pass waits at most the pass's length, never the 30 s back-off. No outcome is a wait
  of 0 or less.

Disclosed nuance: `changed()` now also fires when a DELETE removed only undecodable rows (one extra Stories-tab
re-read). An undecodable row has no readable face, so no file can be named for it — only its row is guaranteed gone.
Not changed here: `StoryDao.all()` has the same `generateSequence` early stop (an undecodable row hides the rows read
after it from the tab); with the expiry fix such a row is gone within its 24 h, and changing what the tab lists is
outside this nit.

## Tests

- Instrumented `app/src/androidTest/kotlin/app/msgr/android/StoryExpiryUndecodableRowTest.kt` — a throwaway SQLCipher
  db (`MsgrDb.openEncrypted`, SqlStoryStoreContractTest's recipe), rows seeded by raw SQL past StoryDao: one with no
  text and no attachment, one with an unknown font. `StoryExpiry.runOnce` (the loop's pass) leaves no row with
  expires_at <= now, `nextExpiry()` is the future story's time, the sweep gets the decodable due story only, and
  `deleteAll` empties a table holding only an undecodable row.
- App JVM `app/src/test/kotlin/app/msgr/android/messaging/StoryExpiryWaitTest.kt` — due later waits the exact delta,
  nothing stored waits for a wake, a failed pass waits 30 s, a due time at / before / long before the pass's start
  waits 30 s, and no combination waits 0 ms or less.

## Pre-fix red (unchanged StoryDao, new test)

`./gradlew :app:mediumPhoneApi35DebugAndroidTest -x :app:forceStopRelaunch
-Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.StoryExpiryUndecodableRowTest` (managed device
mediumPhoneApi35, via the kit lifecycle wrapper):

```
StoryExpiryUndecodableRowTest > deleteAllRemovesRowsThatDoNotDecode FAILED
    java.lang.AssertionError: rows left expected:<0> but was:<1>
StoryExpiryUndecodableRowTest > decodableDueStoriesStillExpireBesideAnUndecodableOne FAILED
    java.lang.AssertionError: rows handed to the file sweep expected:<[StoredStory(timestamp=1767225600010, viewed=false, group=false)]> but was:<[]>
StoryExpiryUndecodableRowTest > expiryDeletesDueRowsThatDoNotDecode FAILED
    java.lang.AssertionError: due rows left by the WHERE clause expected:<0> but was:<2>
Tests on mediumPhoneApi35 failed: There was 3 failure(s).
```

## Mutant red (wait decision)

`waitAfter` is new, so the literal pre-fix code has no function for StoryExpiryWaitTest to call; its signal is a
mutant: the `else` (due at or before the pass's start) branch temporarily set back to the old fall-through,
`Wait.For(nextAt - passStartedAt)`. `./gradlew :app:testDebugUnitTest --tests
app.msgr.android.messaging.StoryExpiryWaitTest` → `5 tests completed, 2 failed`:

```
AssertionFailedError: due at the pass start ==
AssertionFailedError: failed=false next=0 waited For(ms=-1767225600000) ==
```

The fix was then restored. The true pre-fix red is the instrumented test above.

## Post-fix

- `:app:mediumPhoneApi35DebugAndroidTest -x :app:forceStopRelaunch` filtered to `StoryExpiryUndecodableRowTest` and
  `SqlStoryStoreContractTest`: `Finished 8 tests on mediumPhoneApi35`, BUILD SUCCESSFUL (the 3 new tests plus the 5
  story-store contract methods, so decodable-row semantics, `expiryDeletesAtExpiresAtNotBefore` included, are unchanged).
  Re-run for the acceptance round through the kit lifecycle wrapper (phase `ac2-instrumented`, resource device) with
  `--rerun` so the managed-device task executed instead of reporting UP-TO-DATE: `Starting 8 tests on
  mediumPhoneApi35` / `Finished 8 tests on mediumPhoneApi35`, BUILD SUCCESSFUL, exit 0. This covers both halves of AC2
  over the production StoryDao: `expiryDeletesDueRowsThatDoNotDecode` (the undecodable due row is deleted, so
  `nextExpiry()` leaves the past) and `decodableDueStoriesStillExpireBesideAnUndecodableOne` plus the 5
  SqlStoryStoreContractTest methods (decodable due stories still expire as before).
- `:app:testDebugUnitTest --tests app.msgr.android.messaging.StoryExpiryWaitTest`: 5 tests, 0 failures.
- `:app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:detekt :app:ktlintCheck :app:lintDebug`:
  exit 0.
- The repo gate (`./gradlew build check`) is run by the lane's gate phase, not here.
