# MSGR-11.142-ANDROID — implementation evidence

Ticket: one review nit left from MSGR-11.127-ANDROID (the messages_v2 channel upgrade keeping the legacy channel's
importance and lock-screen visibility). Acceptance: the nit is addressed in the diff or declined with a reason, the
gate passes, and nothing beyond the nit changes. The nit is addressed; nothing is declined.

## The nit and what changed

| # | Nit | Change |
| --- | --- | --- |
| 1 | `app/src/main/kotlin/app/msgr/android/notify/MessageNotifier.kt:91`: `migrateChannel` created messages_v2 first, then `CarriedLockScreen.record`, then deleted the legacy channel. A crash between the create and the record lost the user's legacy "hide on the lock screen" (VISIBILITY_SECRET) for good: the next start sees messages_v2, reads no legacy channel and copies nothing | `migrateChannel` now records the carried visibility BEFORE `createNotificationChannel(messages_v2)` (MessageNotifier.kt:93-95); the legacy delete stays last. `createChannel`'s KDoc and `CarriedLockScreen`'s KDoc (ChannelCarryOver.kt) say why |

## Crash-window semantics

- Crash between the record and the create (new window): the legacy channel still exists and messages_v2 does not, so
  the next start records the same value again (SharedPreferences `commit = true`, an idempotent overwrite) and
  completes the upgrade. If the user changed the legacy channel in between, the newer choice is the one recorded.
- Crash between the create and the delete (unchanged): the next start sees messages_v2, copies nothing and deletes the
  legacy channel; the visibility was already recorded, which is what this fix guarantees.
- A run without a crash is value-identical to before: the record still fires only when the legacy channel existed with
  an override and messages_v2 did not, so a fresh install records nothing and "once created, copy nothing" holds.

Behavior beyond the nit: none. Only the order of two statements inside `migrateChannel` changed; nothing outside
`notify/` references `migrateChannel`, `ChannelCarryOver` or `CarriedLockScreen`.

## Tests

| Test | Layer | Pins |
| --- | --- | --- |
| `MessageNotifierChannelUpgradeTest.a crash between creating the new channel and recording the legacy visibility does not lose it` (new) | :app JVM (Robolectric, sdk 35) | legacy IMPORTANCE_LOW + VISIBILITY_SECRET; the first `createChannel` runs through a ContextWrapper whose "msgr.notify" preferences throw (the crash at the record), the second with the real context (the next start): carried visibility is SECRET, messages_v2 importance LOW with its sound, legacy gone |
| MessageNotifierChannelUpgradeTest's eight existing cases (unchanged) | :app JVM | importance carry, off stays off, fresh-install defaults, copy nothing once created, posted visibility secret/private, the carry-over rules |
| NotificationGateTest (unchanged) | :app JVM | notification candidacy |
| NotificationChannelTest (unchanged, compile-checked) | instrumented | fresh install and the legacy upgrade over its own ids |

## Commands and results

Every command went through
`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode read --phase <phase> --timeout 1800 --resource <build|device> -- <command>`
on the macOS host. No emulator was used.

1. Phase `prefix-red-kotlin` (`--resource build`), the new test in place and `MessageNotifier.kt` at base:
   `./gradlew :app:testDebugUnitTest --tests app.msgr.android.notify.MessageNotifierChannelUpgradeTest`.
   Result: `9 tests completed, 1 failed`, `BUILD FAILED`, exit 1:
   `a crash between creating the new channel and recording the legacy visibility does not lose it FAILED —
   java.lang.AssertionError: carried visibility (was null) expected:<-1> but was:<null>`
   (MessageNotifierChannelUpgradeTest.kt:116). The eight existing cases passed.
2. Phase `postfix-kotlin` (`--resource build`), after the reorder:
   `./gradlew :app:testDebugUnitTest --tests app.msgr.android.notify.MessageNotifierChannelUpgradeTest --tests app.msgr.android.notify.NotificationGateTest :app:compileDebugAndroidTestKotlin`.
   Result: `BUILD SUCCESSFUL`, exit 0 (MessageNotifierChannelUpgradeTest 9/9, NotificationGateTest green, the
   instrumented sources compile unchanged).
3. Phase `lint` (`--resource device`): `./gradlew :app:detekt :app:ktlintCheck :app:lintDebug`.
   Result: `BUILD SUCCESSFUL`, exit 0. (:core is untouched.)

The full gate, `./gradlew build check`, is run by the lane's Gate phase.
