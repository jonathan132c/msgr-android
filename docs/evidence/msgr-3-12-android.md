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
