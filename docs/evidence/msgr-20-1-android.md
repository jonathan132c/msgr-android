# MSGR-20.1-ANDROID — Message sounds: evidence

## What changed

- `app/src/main/res/raw/{notification.wav, message_incoming.mp3, message_outgoing.wav}` copied with `cp` from
  `subprojects/boards/MSGR/assets/sounds/` (outside the repo); sha256 checked right after the copy and pinned by
  SoundAssetsTest. Origin: docs/third-party.md.
- `notify/MessageNotifier`: channel `messages_v2` with the raw/notification sound
  (USAGE_NOTIFICATION_COMMUNICATION_INSTANT), legacy `messages` deleted on every start.
- `notify/MessageSoundGate` (pure rules) and `notify/MessageSounds.kt` (player over output/ringer/clock seams, the
  SoundPool output, the process-wide holder).
- Wiring: `InAppBannerFeed.offer` (incoming), `ConversationRoute.onSend` and `AttachmentController.send` (outgoing).

## Decisions

- **Window.** One incoming tone per 1,000 ms measured from the last tone PLAYED; arrivals folded into a window do not
  extend it. 999 ms is folded, 1,000 ms plays.
- **The open conversation sounds.** The gate has no screen input; the banner's top-of-stack suppression lives in
  InAppBannerGate.shows and is not consulted.
- **Ringer for outgoing too.** The ticket says nothing plays off RINGER_MODE_NORMAL; that is applied to both tones.
- **Voice notes are silent.** The ticket names onSend / onSendPicked; voiceRelease keeps its plain report. The document
  picker (onPickedFile) shares onSendPicked's private send and sounds with it.
- **Refused sends.** A text refused before the hand-off (no runtime/row yet, or an unaccepted safety-number change)
  returns before the tone; an attachment sounds only on `AttachmentSendOutcome.Queued`.
- **Cold start.** SoundPool loads asynchronously; a tone asked for before its sample loaded plays when the load
  completes, so the first arrival after a cold start is not silent.
- **Deprecated usage.** USAGE_NOTIFICATION_COMMUNICATION_INSTANT (the ticket's) is deprecated since API 33 and mapped to
  USAGE_NOTIFICATION by the platform; used under `@Suppress("DEPRECATION")` with the reason in code.

## Commands (from the worktree, through the kit's test_lifecycle.py wrapper)

1. `./gradlew :app:testDebugUnitTest --tests "app.msgr.android.notify.*"` — JVM: MessageSoundGateTest, MessageSoundsTest,
   SoundAssetsTest, plus the unchanged NotificationGateTest, InAppBannerGateTest, InAppBannerStateTest.
2. `./gradlew :app:mediumPhoneApi35DebugAndroidTest
   -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.NotificationChannelTest,app.msgr.android.MessageSoundFlowTest`
   — Gradle-managed device mediumPhoneApi35 (API 35).

## Results

- 2026-11-06, command 1: green — MessageSoundGateTest, MessageSoundsTest, SoundAssetsTest and the three existing notify
  tests all pass (app/build/test-results/testDebugUnitTest).
- 2026-11-06, command 2 on mediumPhoneApi35: 5/5 green in 72.7 s — NotificationChannelTest (fresh install; legacy
  upgrade), MessageSoundFlowTest (chat list → 1 incoming tone; Mara's open chat → 1 tone, 0 banners; a sent text → 1
  outgoing tone, its delivery receipt → still 1 outgoing and 0 incoming).
  API 35 returned the channel sound as the name-based URI, so the `endsWith("/raw/notification")` check holds as written.

AC1's red (2026-11-06, mediumPhoneApi35): MessageNotifier was temporarily put back to the pre-fix channel
(`CHANNEL_ID = "messages"`, no setSound, no delete) and NotificationChannelTest run alone
(`... -x :app:forceStopRelaunch -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.NotificationChannelTest`):
both tests FAILED with `channel messages_v2 after the start; channels: [messages, calls]` — the legacy channel
survives and no sounding channel exists. The fix was then restored (the green run above is against it).

The gate's `instrumented` phase finalizer `:app:forceStopRelaunch` failed in the green run on an environment step
(`adb -s emulator-5580 install -r -t app-debug.apk` timed out after 180 s on the host AVD) after all five tests had
passed; it does not involve this ticket's code and is left to the workflow's Gate phase.

## Existing tests unchanged (AC6)

`git diff --name-only origin/main` lists no existing test file: NotificationGateTest, InAppBannerGateTest,
InAppBannerStateTest, InAppBanner{Flow,Mute,Timer,Privacy}Test, InAppBannerTestSupport, NotificationPreviewTest and
NotificationRedactionTest are untouched; InAppBannerTestSupport's channel filter follows `MessageNotifier.CHANNEL_ID`.
The full gate (`./gradlew build check`) is the workflow's Gate phase.

## Pending

The audible check (a speaker actually playing each tone, the channel sound on the lock screen, silent/vibrate) cannot
be established locally and is a pending step in docs/manual-tests.md.
