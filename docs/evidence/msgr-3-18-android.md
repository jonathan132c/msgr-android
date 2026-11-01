# MSGR-3.18-ANDROID — "show message previews in notifications" still shows the text: evidence

Outcome: **the iOS regression does not reproduce on Android.** With previews on, the production drain → decrypt →
notify path posts the decrypted text. No production code changed. This round adds one test for AC3: the setting
toggled on → off → on in one process.

Every command ran through the kit's `test_lifecycle.py run` controller with `--resource device`. Device runs used the
Gradle managed device `mediumPhoneApi35` (Medium Phone, API 35, google image, headless). The host was macOS. No
physical device or standalone emulator was attached (`adb devices -l` listed none).

## Pre-change run (unmodified worktree HEAD, branched off origin/main)

Command (phase `msgr-3-18-repro`):

```
./gradlew :app:mediumPhoneApi35DebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.NotificationPreviewTest,app.msgr.android.NotificationRedactionTest,app.msgr.android.NotificationStartupTest
```

Result: 10 tests, 0 failed, 0 skipped, `BUILD SUCCESSFUL`. Every test was green:

- `NotificationPreviewTest`:
  - `previewsOnShowTheTextDecryptedOnThisDeviceWhilePublicStaysGeneric` (AC1)
  - `previewsOffShowOnlyNewMessageAndTheBodyAppearsInNoField` (AC2)
  - `aContentFreeWakePushDrainsAndPostsAGenericNotification` (AC2, the FCM `data["wake"]` path)
  - `previewsOffSurviveAReopenedDatabaseAsANewProcessWouldSee`
  - `appLockKeepsTheNotificationGenericEvenWithPreviewsOn`
  - `aMessageWithNoTextIsGenericEvenWithPreviewsOn`
  - `tappingTheNotificationOpensItsConversation`
- `NotificationRedactionTest.turningPreviewsOffRedactsNotificationsAlreadyInTheShade` (MSGR-11.39)
- Both `NotificationStartupTest` cases

So the named regression has **no pre-fix red on Android**. The AC1 test reads the posted notification back from the
system shade and checks it by string equality: EXTRA_TEXT and EXTRA_BIG_TEXT equal the unique decrypted body, and
EXTRA_TITLE equals the conversation title. It also checks that the public (lock-screen) version stays generic and
that the relay never carried the plaintext. That fetch is pinned non-vacuously by the recorded `GET /v1/messages`
and `DELETE /v1/messages/{guid}`.

## Diagnosis (code read along the ticket's three candidates; nothing found to fix)

- **Stored setting.** `PrivacySettings.fromStored` reads `notification_previews` with a default of on.
  `Settings.setNotificationPreviews` is the same write Privacy's switch uses.
  `previewsOffSurviveAReopenedDatabaseAsANewProcessWouldSee` proves the value is stored, not held in memory.
- **Push-wake handling.** `MsgrMessagingService` reads only `data["wake"]` and drains through `LiveDelivery`. The
  socket path passes the same live `LiveDelivery.foreground` flag to `MessageNotifier.onOutcome`, and
  `NotificationGate.candidate` posts only when that flag is false.
- **Decrypt and render.** `MessageNotifier.onOutcome` takes one fresh `runtime.db.privacy.privacy.first()` snapshot
  for each post. `IncomingNotice.noticeFor` returns Detailed only when app lock is off, previews are on and the body
  is non-blank. The Detailed branch of `post` is the only place text is set.

## Manual reproduction (ticket steps)

**Not performed; pending.** It needs two accounts on a real relay with push. This host had no such setup and no
attached device. The real-device procedure is in `docs/manual-tests.md`, under MSGR-3.11-ANDROID: lock screen, shade,
a real process restart, and the new step 4, which is AC3 without a restart. These steps are not reported as passed:
the shade is observed only through the emulator fixture above.

Ticket note: on Android the lock-screen (public) version is generic by design (MSGR-3.11). AC1's "device is locked"
case therefore shows the text in the private notification, which the shade displays once unlocked. The lock screen
itself shows "msgr" / "New message".

## New coverage (AC3) — no pre-fix red, stated honestly

`NotificationPreviewTest.previewsToggleTakesEffectForTheNextIncomingMessageWithoutRestart` runs in one process with no
reopened msgr.db:

1. Previews on, delivery 1: the shade shows the title and exactly the body.
2. `setNotificationPreviews(false)`, delivery 2: every field is generic, including the public version.
3. `setNotificationPreviews(true)`, delivery 3: the body shows again, and the relay never carried it.

Each delivery comes from a new peer, so each check reads that conversation's own notification. The same refactor
moved the AC1 assertions into a shared `assertDetailed` helper; the assertions themselves are unchanged.

This test is new coverage, not proof of a fix: it also passes against the unchanged production code. To show that it
pins the signal (the read per post) and not just the handler, a temporary mutant was run. It cached the first
privacy snapshot in `MessageNotifier`, and the test went **red** at delivery 2 (phase `msgr-3-18-mutant`):

```
ComparisonFailure: title expected:<[msgr]> but was:<[f02c6a29-…]>
  at NotificationPreviewSupportKt.assertGenericEverywhere(NotificationPreviewSupport.kt:310)
  at NotificationPreviewTest.previewsToggleTakesEffectForTheNextIncomingMessageWithoutRestart
```

The mutant was then reverted. `git diff` shows no change under `app/src/main`.

## Post-change results

- The same three classes (phase `msgr-3-18-ac`): 11 tests, 0 failed, 0 skipped, `BUILD SUCCESSFUL`. This run
  includes the new toggle test.
- `./gradlew :app:detekt :app:ktlintCheck :app:lintDebug :app:compileDebugAndroidTestKotlin
  :app:compileDebugUnitTestKotlin` passed (phases `msgr-3-18-lint`, `msgr-3-18-lint2`).
- The full `./gradlew build check` gate is the lane's step. It does not run the instrumented tests.

Artifacts: `app/build/outputs/androidTest-results/managedDevice/debug/mediumPhoneApi35/` and
`app/build/reports/androidTests/managedDevice/debug/`.
