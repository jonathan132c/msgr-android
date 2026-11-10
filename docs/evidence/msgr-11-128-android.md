# MSGR-11.128-ANDROID — current app-lock state at banner offer

`notify/InAppBannerFeed.offer` now reads `AppLockController.lock.locked.value` in its final `state.offer` call,
after the potentially suspending privacy-settings read. The earlier snapshot still decides the incoming tone at
the same point as before. All other guards, settings reads and banner rules are unchanged. The ticket's
`ui/conversation/InAppBannerFeed.kt` path is outdated; the production feed lives under `notify/`.

## Regression coverage added

`app/src/androidTest/kotlin/app/msgr/android/InAppBannerFeedTest.kt` uses the real `Messaging` runtime, a stored
incoming text in SQLCipher, notification previews enabled, a neutral banner screen, a pinned banner clock and
`RecordingSoundsRule`:

- `locksDuringPrivacySuspensionRefusesBanner` awaits `afterPrivacyReadBeforeOffer`, requires authentication, then
  releases the privacy-read continuation and awaits the offer's result before asserting refusal and empty state.
- `unlockedDuringPrivacySuspensionOffersBanner` crosses the same boundary while remaining unlocked, then asserts
  acceptance and the expected conversation, title, text and count.
- Both assert one incoming tone already occurred at the checkpoint, with no additional tone after completion.

The private dispatcher queues the offer's continuations. Starting each read while occupying the serial DB worker
ensures it suspends even when SQL is fast. Checkpoint and completion waits use `ASYNC_TIMEOUT_MS`, with no sleeps.
Cleanup releases held continuations, cancels and joins the owned offer, and restores the screen; the shared rules
reset the lock, banner, clock, sound player, credentials and database. State assertions bypass AppLockGate rendering.

## Validation status

Run on the Gradle managed device `mediumPhoneApi35` (no physical device was connected), 2026-11-09, each command
through the kit's lifecycle wrapper with `-x :app:forceStopRelaunch` (the force-stop proof is unrelated to this fix):

- Pre-fix red: `./gradlew :app:mediumPhoneApi35DebugAndroidTest
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.InAppBannerFeedTest` with the final call
  temporarily back to `locked = locked`: 2 tests run, 1 failed. `locksDuringPrivacySuspensionRefusesBanner` failed
  with `AssertionError: banner accepted while locked: true`, and `unlockedDuringPrivacySuspensionOffersBanner`
  passed.
- Post-fix green: the same command with the fix: 2/2 passed.
- Existing suites with the fix: `InAppBannerFeedTest`, `InAppBannerFlowTest`, `InAppBannerMuteTest`,
  `InAppBannerTimerTest`, `InAppBannerPrivacyTest` and `MessageSoundFlowTest` all passed. The receipt completed
  with exit code 0.
- JVM: `:app:testDebugUnitTest` for `NotificationGateTest`, `InAppBannerGateTest`, `InAppBannerStateTest`,
  `MessageSoundGateTest` and `MessageSoundsTest`, plus `:app:detekt`, `:app:lintDebug` and the unit/androidTest
  Kotlin compiles. The receipt completed with exit code 0.

The full repository gate (`./gradlew build check` and the remaining gate-plan phases) was not run here; the workflow
runs it.

This fixture starts from a stored incoming row. It does not prove transport/decryption behavior, measured banner
height, or audible playback. Existing real-device banner feel, real lock-screen behavior, design comparison and
audible-sound observations remain pending in `docs/manual-tests.md`; no original observation is closed here.
