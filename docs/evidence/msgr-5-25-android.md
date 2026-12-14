# MSGR-5.25-ANDROID — reaction notification copy

Scope: only the wording of the reaction notification and in-app banner (MSGR-19.4). "<name> liked / disliked / loves /
reacted to your message", the verb picked by the reactor's emoji, whatever the message was. No :core, wire, migration or
manifest change; no new permission; privacy (app lock, previews off, public version) unchanged.

## Decisions

- Emoji source. `ReceiveResult.ReactionStored` stays ids-only (its KDoc keeps emoji out of the signal and out of
  `toString`). `ReactionNotice.preview` reads the reactor's current emoji from msgr.db's reactions row
  (`dao.reactions(listOf(messageId))`, the lookup `MessageMutations` uses) inside the existing profile-lookup hop on
  `MsgrDb.dispatcher` (no extra hop, MSGR-11.203). `preview` runs only when a preview is shown, so app lock and previews
  off still read neither the profile nor the emoji. If the reaction was removed in between, the copy is "reacted to your
  message"; whether to post is unchanged.
- Which heart is "heart". Only U+2764 RED HEART, with or without U+FE0F/U+FE0E (the quick bar sends bare U+2764, emoji
  keyboards U+2764 U+FE0F). 💚, 💔, 😍 and the ZWJ sequence ❤️‍🔥 fall back to "reacted". The iOS twin (MSGR-5.26) should
  match this table; its implementation was not visible here, so parity is unverified.
- Skin tones. U+1F3FB..U+1F3FF are dropped before matching, so a toned thumb is still a thumb.
- "<sender> = display name" is MSGR-19.4's title rule, unchanged: the reactor's decrypted profile name, else the chat's
  display title, else "Someone" (a private nickname is deliberately not used).
- Removed: `NotificationGate.reactionTarget`, `ReactionTarget` and the strings `notification_reaction_comment/photo/file`
  (lint UnusedResources is an error). The matching NotificationGateTest case went with them; the noun mapping has no
  other consumer.

## Pre-fix red (test-first)

Fixture and MessageNotifierReactionTest updated to the new copy, production unchanged:

```
./gradlew --console=plain :app:testDebugUnitTest --tests=app.msgr.android.notify.MessageNotifierReactionTest
20 tests completed, 10 failed
expected:<Mara liked your [message]> but was:<Mara liked your [photo]>
expected:<Mara l[oves your message]> but was:<Mara l[iked your comment]>
expected:<[lunch?, Mara liked your message]> but was:<[lunch?, Mara liked your comment]>
expected:<Someone liked your [message]> but was:<Someone liked your [comment]>
```

## Post-fix results (host)

- `:app:testDebugUnitTest` on ReactionCopyTest (4), ReactionNoticeCopyTest (3), MessageNotifierReactionTest (20),
  NotificationGateTest (8): all green.
- `:app:detekt :app:ktlintCheck :app:lintDebug :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin`: clean.

## Pending

- app-release-unit, coverage and the instrumented phase (ReactionNotificationTest, InAppBannerReactionTest) belong to
  the lane gate; no receipt exists from this step, so they are not claimed.
- The two-phone, shade and lock-screen check is the pending step in docs/manual-tests.md ("MSGR-5.25-ANDROID — Reaction
  notification copy").
