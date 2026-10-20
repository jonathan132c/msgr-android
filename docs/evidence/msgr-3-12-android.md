# MSGR-3.12-ANDROID — implementation evidence

Ticket: preserve conversation position through keyboard and composer resizing. AC3 asks for the command, the emulator
OS and the pre-change result, and for a failing pre-change assertion behind every claimed defect. This file records
the historical paired runs below, from base commit `fcdf2636c12954eac24f965a1b487de6f6a21667` on 2026-10-19.
The recovery section records the later validation on the current base.

## Emulator

| Property | Value |
| --- | --- |
| AVD | Medium_Phone_API_35 (`emulator-5554`, `sdk_gphone64_arm64`) |
| OS | Android 15, API 35 (`ro.build.version.release=15`, `ro.build.version.sdk=35`) |
| ABI | arm64-v8a |
| Build fingerprint | `google/sdk_gphone64_arm64/emu64a:15/AE3A.240806.036/12592187:user/release-keys` |

## Historical procedure

1. Pre-change: put the base commit's main sources back in the working tree, leaving every test file at its
   post-change version. The command is
   `git restore --source=HEAD --worktree -- app/src/main/kotlin/app/msgr/android/ui/conversation/Composer.kt app/src/main/kotlin/app/msgr/android/ui/theme/Tokens.kt`.
   These two files hold the ticket's whole production change. Then run:

   ```
   ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationKeyboardTest,app.msgr.android.ConversationKeyboardRouteTest
   ```

2. Post-change: restore both files (`git restore --worktree -- <the two files>`). Run the same command, adding the
   classes that pin the behaviour this ticket must keep:

   ```
   ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationKeyboardTest,app.msgr.android.ConversationKeyboardRouteTest,app.msgr.android.ConversationScreenTest,app.msgr.android.AppLockGateTest,app.msgr.android.PrivacyFlagSecureTest,app.msgr.android.FlagSecureTest
   ```

   This covers MSGR-3.10-ANDROID send/receive auto-scroll, app lock and FLAG_SECURE.

## Historical pre-change result: exit 1, 8 tests, 2 failed, 0 skipped

| Test | Result | Failing assertion |
| --- | --- | --- |
| ConversationKeyboardTest.aDraftGrowsTheComposerFromOneToFiveLinesThenStops | FAILED | `2-line draft (44.0px) not taller than 1 lines (44.0px)` |
| ConversationKeyboardTest.aDraftGrowingToFiveLinesAndShrinkingWhileReadingHistoryKeepsTheReferenceMessageInPlace | FAILED | `a five-line draft resizes the composer field (1 line 44.0px, 5 lines 44.0px)` |
| ConversationKeyboardTest.aKeyboardShownAndHiddenRepeatedlyAtTheNewestMessageKeepsTheLastBubbleAboveTheComposer | passed | — |
| ConversationKeyboardTest.aKeyboardShownAndHiddenWhileReadingHistoryKeepsTheReferenceMessageInPlace | passed | — |
| ConversationKeyboardTest.aReplyBarAddedAndCancelledWhileReadingHistoryKeepsTheReferenceMessageInPlace | passed | — |
| ConversationKeyboardTest.sendingOrReceivingWithTheKeyboardUpAndAGrownDraftStillScrollsToTheNewMessageAboveTheComposer | passed | — |
| ConversationKeyboardRouteTest.theRealKeyboardShownAndHiddenRepeatedlyAtTheNewestMessageKeepsTheLastBubbleAboveTheComposer | passed (real soft keyboard, not skipped) | — |
| ConversationKeyboardRouteTest.theRealKeyboardAndReplyBarWhileReadingHistoryKeepTheReferenceMessageInPlace | passed (real soft keyboard, not skipped) | — |

The run found one defect, and the change claims only that one. Before the change, the "Message" field was
`singleLine = true` at a fixed 44dp, so a multi-line draft never resized the composer: every draft measured 44.0px.
The fix is in `Composer.kt`: `minLines = 1`, `maxLines = COMPOSER_MAX_LINES` (5), `heightIn(min = composerControlSize)`,
and controls aligned to the bottom. `Tokens.kt` gains the draft's vertical padding token. Both failures above come from
that defect.

The keyboard (stand-in and real), Back dismissal and reply-bar cases already passed before the change. The existing
reversed, bottom-anchored LazyColumn already held position. Per the ticket ("change implementation only for
demonstrated failures, retaining coverage"), those paths got no production change and their tests stay as coverage.

## Historical post-change result: exit 0, 28 tests, 0 failed, 0 skipped

- ConversationKeyboardTest: all 6 passed, including both tests that failed above.
- ConversationKeyboardRouteTest: both passed on the real soft keyboard. FLAG_SECURE was asserted with the keyboard up and
  after it closed.
- ConversationScreenTest: all 17 passed. These include the MSGR-3.10-ANDROID auto-scroll rows
  `sendingWhileScrolledAwayScrollsTheSentMessageFullyIntoView`, `receivingWhileScrolledAwayScrollsTheNewMessageFullyIntoView`,
  `receivingWhilePeerTypesKeepsTheNewMessageFullyVisibleAboveTheTypingRow`, `anOlderPageOrAStatusChangeDoesNotScrollTheList`,
  `theNewestRowExpiringDoesNotScrollTheList` and `reEnteringCompositionKeepsTheRestoredPosition`, plus the 44dp Send
  button.
- AppLockGateTest.aPersistentOpenFailureGivesUpWithTryAgainAndNeverShowsTheShell: passed (app lock).
- PrivacyFlagSecureTest.blockScreenshotsFollowsTheSwitchAndTheLockViewIsAlwaysSecure: passed (app lock view +
  FLAG_SECURE).
- FlagSecureTest.phoneCodeAndPinScreensAreSecureAndTheShellAfterRegistrationIsNot: passed.

`ConversationKeyboardTest.sendingOrReceivingWithTheKeyboardUpAndAGrownDraftStillScrollsToTheNewMessageAboveTheComposer`
ties MSGR-3.10 to this change. The setup is: reading history, keyboard up, a 3-line draft. A received message, then a
sent 4-line draft, must each still scroll the list to the new newest bubble, which must settle fully above the grown
composer and the keyboard.


## Recovery on base 2ffdd61da354f8f5c6417a693447baa5b742eef4

The later full managed-device run found a real send/receive visibility failure (294 of 295 tests passed).
An unchanged narrow run reproduced it. Failure-only geometry showed the simulated-keyboard fixture also
admitted the real platform IME: its bottom inset was 883px. The list was only 210px tall for a 308px row,
so the original full-visibility assertion could not succeed. This was a fixture defect, distinct from the
composer's demonstrated fixed-height defect above.

The stand-in fixture now intercepts platform text-input sessions with `InterceptPlatformTextInput`, keeping
its existing 40% keyboard spacer as the only keyboard. The separate real-keyboard route fixture is unchanged.
A required zero-platform-IME assertion failed before interception (`expected 0, actual 883`) and passed
afterward. The original row/list/composer geometry predicates, time limits and tolerances were retained;
the production scroll implementation was unchanged.

Current managed-device proof, on the Android 15/API 35 arm64 Medium Phone image:

```
./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationKeyboardTest,app.msgr.android.ConversationKeyboardRouteTest --console=plain
```

All 8 selected tests passed with 0 failures, 0 errors and 0 skips. Both real-keyboard route tests ran.
The formerly failing send/receive test also passed independently with the unchanged visibility assertions.
These are targeted proofs; the complete current-base gate is recorded separately in the PR and lane journal.


The recovery also found an untracked Python hook cache participating in the source fingerprint. Recompiling
unchanged hook bytes with a different Python bytecode invalidation mode changed that fingerprint. Adding
`__pycache__/` to the repository ignore rules made both timestamp and checked-hash cache regeneration leave
the source fingerprint unchanged. The installed hook bytes were preserved. This derived-artifact issue is
separate from the keyboard fixture failure above.


## Compact-viewport CI follow-up

PR 46 CI run `39320115916`, at feature commit `4176a2703c9dc6b65c096db62880510df2233317`, passed build/checks
but failed two of 297 instrumented tests (zero skips). Its emulator boot log reported 320x640 pixels at 160 dpi,
with the default API 35 x86_64 image; the earlier local managed-device run used 1080x2400 at 420 dpi.

The real-keyboard history case failed after adding the reply bar. A controlled local approximation used the same
320x640/160 override on the owned API 35 Google arm64 managed device. It reproduced reference visibility failure at
the earlier first-keyboard transition. Exact CI guest/image parity is not claimed. Captured decor positions were
(0, -235) in both window and screen coordinates; the activity's adjustment mode was unspecified, and the IME inset
was 283px. Compose already applied IME padding, so the additional upward window movement hid the conversation.

A separate native assertion of unshifted window/root bounds failed before the change (expected y=0, actual -235).
Setting MainActivity's manifest `windowSoftInputMode` to `adjustResize` made that same window assertion pass; decor
returned to (0, 0), the reported adjustment mode became resize, and the conversation stayed above the keyboard.
The permanent route test also checks the actual adjustment flag, so removing the manifest setting cannot silently
pass on a larger screen where panning happens not to reproduce.

The original history assertion then exposed a separate test overconstraint. Its unchanged reference had height
100px and an original bottom offset of 116px; the shrunken list was 177px high. Preserving that offset necessarily
clips part of the row (216px cannot fit in 177px). AC1 still requires the newest bubble fully visible. AC2 requires
the same history reference visible within 8dp, without jumping to newest; it does not require that whole row visible
when it cannot fit at its original anchor. The helper now requires the whole row whenever it fits at that anchor,
and positive visible intersection otherwise. Reference selection/ID, the 8dp limit, no-jump check and timing stay
unchanged. An entirely hidden reference still fails.

Four deterministic cases call the actual geometry assertion: the captured partial-row layout, avoidable clipping,
a wholly hidden reference, and drift beyond 8dp despite partial visibility. Restoring the old height-only condition
made exactly the captured-layout case fail (three passed, one failed); the corrected helper passed all four.
All three real-keyboard route cases plus these four checks then passed under the compact override: seven tests,
zero failures/errors/skips. Temporary overrides were restored and verified after every run, including failures.
The temporary display rule, permits and failure tracing are excluded from the shipping test source.

The separate CI timeout in the existing view-once recreation test occurred while awaiting the initial photo row,
before recreation. One unchanged compact-viewport run passed before the manifest experiment. That failure remains
unreproduced and is not attributed to this correction or labeled a flake. The original test source is unchanged.
The complete final-source gate and subsequent exact-head CI are recorded separately in the PR and lane journal.
