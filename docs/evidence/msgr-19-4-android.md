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

- **Title source.** The title is the reactor's decrypted profile name (contacts.name, `ReactionNotice.title`), as AC1
  says, even when the chat is titled by a nickname; only with no profile name known (no shared profile key yet) does it
  fall back to the chat's display title. When neither supplies a name, the reaction copy uses "Someone".
  Review round 1 overruled the first build, which used the display title.
- **Who is notified.** Re-derived twice: core emits `ReactionStored` only for a target authored by this account and a
  reactor that is not this account; :app re-checks both against the stored row (`reactionNotifies`) and requires the
  conversation's peer to be the reactor, so the title is the reactor's name.
- **No re-notify.** A re-sent identical emoji (a new guid, so EnvelopeProcessor does not dedupe it) and a remove are
  `MessageChanged`; a changed emoji notifies again.
- **Kinds.** Text → "liked your comment"; an Attachment whose first pointer is an image (GIF included) → "liked your
  photo"; any other attachment, a voice note and a view-once photo (its content stays secret) → "liked your file".
- **Its own notification in the conversation.** The reaction posts under the conversation's tag with id 2, so it never
  replaces an unread message's notification (id 1); a newer reaction replaces the older one. `cancel` (expiry) and
  `redactShown` (previews off) cover both ids (review round 1).
- **Privacy parity.** App lock or previews off → "msgr" / "New message"; the lock-screen version is always generic.
  When either setting already requires generic copy, the system notification skips the profile lookup. Otherwise it
  reads privacy again after the lookup to honor a change made while the lookup was in progress.
- **Redaction race.** `MessageNotifier.redactShown` and the reaction post share one lock. A reaction remembers the
  redaction count from before its privacy read and posts only the generic copy when a redaction ran since. A preview
  this process posted that Android has accepted but not yet listed in activeNotifications is cancelled by tag (the
  cancel is ordered after the post), so a redaction scan cannot miss it.
- **Mute.** A muted conversation posts no reaction notification, in the shade or the in-app banner. The notifier
  checks mute again after preparing the preview, on the dispatcher that also writes mute, so a mute during the
  profile lookup suppresses it.
- **No in-app tone** for a reaction (the ticket names none; a reaction is not a message). The system channel still
  sounds when backgrounded.
- **Banner grouping.** A reaction replaces the banner with standalone copy (`InAppBannerState.offer(message = false)`).
  The next message starts a new count at one.
- **One read only when it matters.** `applyReaction` reads the reactor's previous emoji only for a set (never a
  remove), on another author's message, and not for this account's own sends (`detectChange = false` from
  MessageActions.react) (review round 1).
- **Out of scope.** Group chats have no reaction path (GroupReceiver applies none); story reactions go to
  StoryReactionInbound and never produce `ReactionStored` (pinned).

## Proof map

| AC | Proof |
| --- | --- |
| AC1 | instrumented `ReactionNotificationTest.aReactionToTheUsersTextThroughAContentFreeWakePostsLikedYourComment` (Mara's profile name stored, chat titled by a nickname); app JVM `MessageNotifierReactionTest` |
| AC2 | instrumented `ReactionNotificationTest.aReactionToTheUsersPhotoOrFileNamesIt`; `NotificationGateTest` kind matrix |
| AC3 | instrumented `InAppBannerReactionTest` (grouped message banner replacement, nickname-titled chat, and suppression in the reacted chat); app JVM `InAppBannerStateTest`, `InAppBannerGateTest`, and `MessageNotifierReactionTest` banner cases |
| AC4 | `ReactionNotificationTest` AC1 case checks the `wake`-only push, the posted copy, and the absence of plaintext in raw relay traffic and decoded JSON strings. `relayPrivacyCheckDetectsJsonEscapedReactions` exercises the assertion with an escaped emoji. App JVM `MessageNotifierReactionTest` covers on-device copy. |
| AC5 | `ReactionNotificationTest.aReactionToAMessageTheUserDidNotAuthorOrARemovedOneRaisesNoNotification` (with a positive control in the same test); own reaction driven: `ReactionNotificationTest.theUsersOwnReactionFromTheirOtherDeviceRaisesNoNotification`; also core `ReactionReceiveSignalTest` (sentSync → Ignored), `MessageNotifierReactionTest`, `NotificationGateTest` |

The user's own reaction is driven as it arrives: `Peer.sibling()` is device 2 of this account (the seeded aci and
identity key), which syncs the reaction as a sentSync through the content-free wake, as MessageSender's SelfSync does;
a synced text through the same channel is stored first, so the sibling's envelopes demonstrably decrypt.

## Review round 1

- Pre-fix red: app JVM `MessageNotifierReactionTest`, 9 tests, 2 failed — "title expected:<Mara[ Okafor]> but
  was:<Mara[]>" (profile name vs the chat's nickname title) and "both shown expected:<[lunch?, Mara liked your
  comment]> but was:<[Mara liked your comment]>" (the reaction replaced the unread message's notification).
- New: `InAppBannerStateTest` reaction-count case, core `ReactionReceiveSignalTest` read-count case.
- Post-fix, AVD Medium_Phone_API_35 (`connectedDebugAndroidTest`, ReactionNotificationTest + InAppBannerReactionTest):
  6 tests, 5 passed — incl. the AC1 profile-name case and the new own-reaction (sibling sentSync) case. One failed:
  `aReactionToTheUsersPhotoOrFileNamesIt` ran first in the cold process and its first wake's ack wait saw no relay
  request at all ("the relay received no ack for the envelope: []"); that test's body is unchanged this round. A
  warm-up drain in `@Before` crashed the instrumentation process and was reverted. The lane's gate reruns the suite.

## Review round 2

- Cause: `InAppBannerFeed.offerReaction` passed the reactor's profile name only as `fallbackTitle`, and
  `InAppBannerGate.arrival` titles with `ChatListFormat.displayTitle(conversation)` first, so in a nickname-titled chat
  the banner read "Coach M" while the notification (and the banner's own body) said "Mara Okafor".
- Pre-fix red: app JVM `InAppBannerGateTest` with a case calling `arrival` exactly as `offerReaction` did (chat titled
  "Coach M", `fallbackTitle = "Mara Okafor"`): 10 tests, 1 failed — the title assertion (InAppBannerGateTest.kt:120).
- Fix: `arrival` takes an optional `titleOverride` (default null, so messages are unchanged); `offerReaction` passes
  `reaction.title`. Post-fix: `InAppBannerGateTest` (override and blank-override case) and
  `MessageNotifierReactionTest` green; `:app:compileDebugAndroidTestKotlin`, `:app:ktlintCheck`, `:app:detekt` green.
- New instrumented `InAppBannerReactionTest.inANicknameTitledChatTheBannerIsTitledWithTheReactorsProfileName`
  (profile name + nickname stored through the production writers, now shared in ReactionTestSupport); its device run
  is the lane gate's instrumented phase and is not claimed here.

## Grouped banner follow-up

- Pre-fix, Gantry `app-unit` selected `InAppBannerStateTest.reactionReplacesGroupedMessageBannerWithItsOwnCopy`.
  It exited 1 at the reaction-body assertion with `expected: <Single> but was: <Grouped(2)>`.
- Post-fix, Gantry `app-unit` passed both `InAppBannerStateTest` and `MessageNotifierReactionTest` in separate runs.
  The managed device compiled the instrumented tests and passed all three `InAppBannerReactionTest` cases.
  The Gantry instrumented command exited 1 in the `forceStopRelaunch` finalizer after `AppearanceLightForceStopTest`
  timed out waiting for PixelCopy.
- Gantry `instrumented` for `ReactionNotificationTest` exited 0. All four cases passed, including the content-free
  wake, and the `forceStopRelaunch` finalizer passed on that run.

## Reaction privacy follow-up

- Gantry `app-unit` selected `MessageNotifierReactionTest`. Before the fix, the unnamed-contact test failed at the
  title assertion and the generic-notification test recorded an unexpected profile lookup. After the fix, all ten
  cases passed.
- On `mediumPhoneApi35`, all five `ReactionNotificationTest` cases passed, including the distinct profile and chat
  names, the sibling-device reaction, and the JSON-escaped emoji control.
- The next repair added two `MessageNotifierReactionTest` cases that change privacy during the profile lookup. Before
  the fix, both expected `msgr` and received `Mara Okafor`. After rereading privacy, all 12 notifier cases passed.
  The selected `ReactionNotificationTest` ran again on `mediumPhoneApi35` with five passes and zero failures.
- The two new notifier cases covered shade redaction after the final privacy snapshot and a background reaction in a
  muted conversation. Before the fix, the first exposed the reactor's profile name and the second posted a notification.
  After the fix, Gantry `app-unit` compiled the app's unit tests and all 14 `MessageNotifierReactionTest` cases passed.
  Gantry `instrumented` compiled the Android tests and all five `ReactionNotificationTest` cases passed on
  `mediumPhoneApi35`.

## Review: a pending preview vs a privacy change, and mute

- Earlier repair rounds tracked each reaction submission across process death (JobScheduler, alarms, persisted
  submission IDs, dismiss receivers). That machinery is gone: it kept failing source readiness on new edge cases,
  and the two review threads ask for less — no preview left in the shade after previews are turned off, and no
  alert in a muted chat. A process killed between the previews-off write and the redaction is the same gap message
  notifications have had since MSGR-11.39; it is not addressed here.
- New app JVM `MessageNotifierReactionTest` case "a redaction revokes a reaction preview Android accepted but has
  not listed yet" (`QueuedShade`: posts wait in a queue while activeNotifications stays empty). Against a mutant
  without the cancel of unlisted previews it failed: "a preview still queued after the redaction expected null".
  With the fix all 16 cases passed, with MessageNotifierTypingTest, MessageNotifierChannelUpgradeTest,
  MessageNotifierInAppSoundsIndependenceTest, MsgrSettingsStoreTest, `:app:compileDebugAndroidTestKotlin`,
  `:app:ktlintCheck` and `:app:detekt`.

## AC4 verification after the lint repair

- Gantry `check` reproduced `standard:condition-wrapping` in `ReactionNotificationTest.kt` and exited 1. It exited
  0 after the raw plaintext check was moved into an early return, with the decoded JSON check and regression intact.
- Gantry `app-unit` selected `MessageNotifierReactionTest` and exited 0. Gradle reused its up-to-date result of 12
  passing tests for the on-device notification copy and privacy settings.
- Gantry `instrumented` selected `ReactionNotificationTest` and exited 0. It compiled the Android tests and all five
  cases passed on `mediumPhoneApi35`, including the content-free wake and the JSON-escaped emoji control.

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
