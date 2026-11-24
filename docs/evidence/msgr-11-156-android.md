# MSGR-11.156-ANDROID — turning Stories off must leave no story stored

Fast follow of MSGR-23.2-ANDROID (the Stories tab). Only the PrivacyRoute clear / receive-gate race changes; no other
behavior, no migration, no wire change, no new dependency or permission, logging stays event names only.

## Cause (read in code)

`PrivacyRoute.onStories(false)` wrote `setStories(false)` and then ran `StoryExpiryRunner.clear()` ONCE. The receive
gate does not read that write: `StoryReceiver.enabled()` is `SettingsMessagingPrefs.stories()`, i.e. `current.value` of
the runtime's `followMessagingSettings` StateFlow, which follows the settings table on its own collector and catches up
some time after the write (MSGR-23.2's own StoriesSettingTest has to `waitUntil { !runtime.storiesOn() }` before it
delivers its off story). Two windows followed:

1. a story drained after the clear's `deleteAll` but before the follower reads off passes `!enabled()` and is stored;
2. a story that passed `enabled()` just before the flip is inserted after the clear.

Either way the row stayed in msgr.db until its 24 h expiry.

## Fix — both mechanisms the ticket names, because each alone leaves one window

- **Re-clear once the followed value reads off** (`messaging/StoriesRuntime.kt`): `StoryExpiryRunner.switched(context,
  on)` is called by `onStories` in tap order; off launches, on the runner's process-lifetime scope (leaving Privacy does
  not cancel it), `clearOnceOff`: await `MessagingRuntime.awaitStories(false)` (:core
  `SettingsMessagingPrefs.awaitStories` — the SAME follower the gate reads, no second settings subscription, the
  MSGR-11.137 invariant kept), bounded at 60 s, then — only if `storiesOn()` still reads off — `clear()` again. A newer
  tap cancels a pending one, so a quick off → on never clears after Stories came back on. This catches every story whose
  insert ran on msgr.db's single writer before that second `deleteAll`.
- **Re-check at insert time** (`stories/StoryReceiver.kt`): after a successful `store.insert`, the receiver reads
  `enabled()` once more; off deletes exactly that row (`StoryStore.delete(authorAci, timestamp)`, new on the seam:
  InMemoryStoryStore + StoryDao, contract case `deleteRemovesOnlyThatStory`) and returns
  `StoryDropped(SettingOff)`, logging the existing refusal event only. This catches every insert that completes after
  the second clear, since by then the follower already reads off.

Why together they close both windows: the follower flips at t_off; the second clear is enqueued after t_off. An insert
completing before that clear is deleted by it; an insert completing after it re-reads the switch after t_off and reads
off. The first clear in PrivacyRoute is kept unchanged.

## Tests and results

Commands run through the kit wrapper (`test_lifecycle.py run ... --`), from the worktree.

- `./gradlew :core:test --tests app.msgr.core.messaging.StoryReceiveTest` — new case `a story stored after the switch
  turned off between the gate and the insert is removed again` (switch reads on at the gate, off afterwards).
  - Pre-fix red (unfixed StoryReceiver): FAILED at StoryReceiveTest.kt:208 — result was `StoryStored`, row kept; the
    companion case `a story stored while the switch stays on is kept after the re-check` also FAILED (1 read, not 2).
  - Post-fix: `:core:test --tests StoryReceiveTest --tests InMemoryStoryStoreContractTest` BUILD SUCCESSFUL (all
    existing StoryReceiveTest cases unmodified and green).
- `./gradlew :app:testDebugUnitTest --tests app.msgr.android.messaging.StoriesClearOnceOffTest` — over the production
  `SettingsMessagingPrefs` binding: no clear while the follower reads on, exactly one once it reads off, none when Stories
  reads on again by the time the wait ends. BUILD SUCCESSFUL.
- Instrumented (Medium Phone API 35 managed device, `--resource device`):
  `./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.StoriesOffRaceTest`
  — `StoriesOffRaceTest` turns Stories off through the production Privacy switch (PrivacyRoute.onStories(false)) and
  drains a story through LiveDelivery → StoryReceiver INSIDE each window, never waiting on `runtime.storiesOn()` before
  delivering. Each window is held DETERMINISTICALLY by a test-only seam, `messaging/StoriesRaceProbe` (both hooks null
  in production; `beforeFollow` runs in `followMessagingSettings`' onEach before the follower adopts a value,
  `beforeInsert` in `storyReceiver`'s store wrapper before a gate-passed insert, on the receiving thread):
  1. `storyDrainedAfterTheFirstClearBeforeTheFollowerReadsOffLeavesNoStoryRow` — the follower is held on the off value;
     the test waits for stored "false" and Privacy's first clear (0 rows), asserts the gate still reads on, drains, and
     asserts the story WAS stored (1 row: the window was hit). Releasing the follower must then settle to 0 rows — only
     the follow-up clear can do that.
  2. `storyPassingTheGateJustBeforeTheFlipLeavesNoStoryRow` — the raced story's insert is held after it passed the gate
     (read on); Stories is then tapped off, the first clear runs (0 rows) and the follower reads off; releasing the
     insert puts the row in AFTER that clear, so only the post-insert re-check can leave 0 rows.
  Pre-fix (one clear, no re-check) each test ends with 1 row. Result: see "Instrumented run" below.
- Lint: `./gradlew :core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck :app:lintDebug` BUILD SUCCESSFUL;
  `:app:compileDebugAndroidTestKotlin` and `:app:compileDebugUnitTestKotlin` compile.

## Instrumented run

Earlier round (timing-dependent version of the test, since replaced): 7 tests green incl. SqlStoryStoreContractTest's
six cases and the new `deleteRemovesOnlyThatStory`.

This round, Medium Phone API 35 managed device, 2026-11-13, through the kit wrapper (`--resource device`):

- Post-fix, phase `instrumented`: `./gradlew :app:mediumPhoneApi35DebugAndroidTest
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.StoriesOffRaceTest` — "Starting 2 tests … Tests
  2/2 completed (0 failed)", finalizer `:app:forceStopRelaunch` green, BUILD SUCCESSFUL, exit 0.
- Pre-fix red, phase `instrumented-prefix-red`: the same command with the fork point's `StoryReceiver` result block
  (no post-insert re-check) and `PrivacyRoute.onStories` (no `StoryExpiryRunner.switched`) restored, the probes kept —
  BOTH tests FAILED with `AssertionError: story rows left after the off settled: 1`, i.e. each passed its in-window
  assertions (window 1: the story stored while the follower was held on; window 2: the held insert released after the
  first clear) and then kept the row. Exit non-zero (BUILD FAILED, `:app:mediumPhoneApi35DebugAndroidTest`).
- Post-fix again, phase `instrumented`, after the fix was put back and a ktlint-only reformat of `probed` in
  StoriesRuntime.kt (the final bytes): the test task re-executed — "Starting 2 tests … Finished 2 tests" with 0
  failed, `force_stop_relaunch: green`, BUILD SUCCESSFUL, exit 0. One intermediate run between these had StoriesOffRaceTest
  2/2 green but its `:app:forceStopRelaunch` finalizer red: OnboardingForceStopTest's `stage` crashed inside Compose's
  `SlotWriter.moveSlotGapTo` (ArrayIndexOutOfBoundsException) while MainActivity was being destroyed, before it published
  its pid. Onboarding is untouched by this ticket, and that proof was green in the four other runs this round.
- Lint: `./gradlew :app:detekt :app:ktlintCheck :core:detekt :core:ktlintCheck :app:lintDebug` BUILD SUCCESSFUL; JVM
  `:app:testDebugUnitTest --tests app.msgr.android.messaging.StoriesClearOnceOffTest --tests '*InAppSoundsFollowTest'`
  BUILD SUCCESSFUL (the follower's one-subscription invariant holds with the probe's onEach).

Not done here: the full gate `./gradlew build check` and the other stories/privacy device classes; the lane's gate
and the post-PR CI lane run them.
