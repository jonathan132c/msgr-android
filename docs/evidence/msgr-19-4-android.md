# MSGR-19.4-ANDROID — notify the recipient when someone reacts to their message

## What changed

- :core `MessageMutations.applyReaction` reads the reactor's stored reaction before the put and answers
  `MutationResult.Reacted(messageId, targetAuthorAci)` for a non-remove reaction that set a new or different emoji;
  a remove and a replayed identical emoji stay `Applied`. `MessageReceiver.mutation` maps `Reacted` on a message this
  account authored, from another account, to the new `ReceiveResult.ReactionStored(messageId, reactorAci)`. Edits,
  pins, removes, replays, reactions to the peer's own message, unknown targets, sentSync (own-device) reactions and
  story reactions keep the answers they had.
- :app `NotificationGate.reactionCandidate` / `reactionNotifies` / `reactionTarget`, `ReactionNotice` (composition),
  the reaction branch of `MessageNotifier.onOutcome` and of `InAppBannerFeed.offer`, three strings.
- No wire, content-document or schema change, so no contract record.

## Decisions

- **Title source.** The title is the reactor's direct conversation's display title — the ONE title rule
  (ContactTitle: nickname → profile name → username → address-book name → "Unknown"), as every other notification
  surface. A strict "profile name" reading would bypass a local nickname; review may overrule.
- **Who is notified.** Re-derived twice: core emits `ReactionStored` only for a target authored by this account and a
  reactor that is not this account; :app re-checks both against the stored row (`reactionNotifies`) and requires the
  conversation's peer to be the reactor, so the title is the reactor's name.
- **No re-notify.** A re-sent identical emoji (a new guid, so EnvelopeProcessor does not dedupe it) and a remove are
  `MessageChanged`; a changed emoji notifies again.
- **Kinds.** Text → "liked your comment"; an Attachment whose first pointer is an image (GIF included) → "liked your
  photo"; any other attachment, a voice note and a view-once photo (its content stays secret) → "liked your file".
- **One notification per conversation.** The reaction posts under the conversation's tag and id 1, replacing (and
  being replaced by) a message notification in the same chat, so `cancel` (expiry) and `redactShown` (previews off)
  cover it. A separate tag would escape both.
- **Privacy parity.** App lock or previews off → "msgr" / "New message"; the lock-screen version is always generic.
  The system notification has no mute check today, for messages or reactions alike; the banner keeps
  InAppBannerGate's mute rule.
- **No in-app tone** for a reaction (the ticket names none; a reaction is not a message). The system channel still
  sounds when backgrounded.
- **Banner grouping.** The banner's per-chat grouping is unchanged: a reaction after a message in the same chat
  counts as one more arrival ("2 new messages · <latest>").
- **Out of scope.** Group chats have no reaction path (GroupReceiver applies none); story reactions go to
  StoryReactionInbound and never produce `ReactionStored` (pinned).

## Proof map

| AC | Proof |
| --- | --- |
| AC1 | instrumented `ReactionNotificationTest.aReactionToTheUsersTextThroughAContentFreeWakePostsLikedYourComment`; app JVM `MessageNotifierReactionTest` |
| AC2 | instrumented `ReactionNotificationTest.aReactionToTheUsersPhotoOrFileNamesIt`; `NotificationGateTest` kind matrix |
| AC3 | instrumented `InAppBannerReactionTest` (both cases); `MessageNotifierReactionTest` banner cases |
| AC4 | `ReactionNotificationTest` AC1 case: push data is exactly `wake`, and no relay request or response carries the name, the composed text or the emoji, while the posted notification shows the composed text |
| AC5 | `ReactionNotificationTest.aReactionToAMessageTheUserDidNotAuthorOrARemovedOneRaisesNoNotification` (with a positive control in the same test); own reaction: core `ReactionReceiveSignalTest` (sentSync → Ignored), `MessageNotifierReactionTest`, `NotificationGateTest` |

The user's own reaction arriving from another of this account's devices cannot be driven by the instrumented Peer
(a different account); it is a sentSync, pinned at the receiver (Ignored) and at the notifier (reactor = self).

## Pre-fix reds

- core `ReactionReceiveSignalTest` with only the new `ReceiveResult.ReactionStored` type added (no receiver change):
  6 tests, 2 failed — "a reaction to my text ==> expected: <ReactionStored(...)> but was: <MessageChanged(...)>" and
  "a changed emoji ==> expected: <ReactionStored(...)> but was: <MessageChanged(...)>"; the four negatives passed, as
  they must.
- app `MessageNotifierReactionTest` against a mutant with both reaction branches turned into "return nothing" (the
  pre-change behaviour): 7 tests, 4 failed (comment, photo/file, privacy, banner); the three negatives passed.
- instrumented `ReactionNotificationTest` + `InAppBannerReactionTest` on mediumPhoneApi35 against the same mutant:
  5 tests, 4 failed — the comment, photo/file and banner cases, and the AC5 case at its positive control (its negatives
  held, proving they are not vacuous); `inTheReactedChatNoBannerShows` passed, as it must.

## Commands (worktree root, via the lifecycle wrapper)

- `./gradlew :core:test --tests 'app.msgr.core.messaging.*' --tests 'app.msgr.core.stories.*'` — green.
- `./gradlew :app:testDebugUnitTest --tests 'app.msgr.android.notify.*'` — green (incl. MessageNotifierTypingTest,
  MessageNotifierInAppSoundsIndependenceTest, InAppBannerGateTest, NotificationGateTest).
- `./gradlew :core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck :core:compileTestKotlin
  :app:compileDebugAndroidTestKotlin` — green.
- `./gradlew mediumPhoneApi35DebugAndroidTest
  -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ReactionNotificationTest,app.msgr.android.InAppBannerReactionTest`
  — see Results.

## Results

- Instrumented, post-change, mediumPhoneApi35 (Gradle managed device, API 35): 5 tests, 0 failures, 0 skipped
  (ReactionNotificationTest x3, InAppBannerReactionTest x2); JUnit XML under
  app/build/outputs/androidTest-results/managedDevice/debug/mediumPhoneApi35/.
- `:app:detekt :app:ktlintCheck :app:lintDebug :app:compileDebugAndroidTestKotlin` and the notify JVM tests: green.
- The full four-phase gate is the lane's own step and is not claimed here.

The real two-phone, real-FCM and lock-screen observations are pending in docs/manual-tests.md.
