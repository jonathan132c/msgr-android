# MSGR-11.203-ANDROID — implementation evidence

Ticket: two review nits left from MSGR-19.4-ANDROID (reaction notifications). Acceptance: each nit is addressed in
the diff or declined with a reason in a source comment, the gate passes, and nothing beyond the nits changes. Both
nits are addressed; nothing is declined.

The ticket's line citations are stale (`MessageNotifier.kt:833` in a 341-line file, `InAppBannerController.kt:661`
in a 169-line file). The nits map to the symbols `MessageNotifier.postReaction` and `InAppBannerState.offer`.

## The nits and what changed

| # | Nit | Change |
| --- | --- | --- |
| 1 | `MessageNotifier.postReaction` ran its whole body in `withContext(MsgrDb.dispatcher)` (`MsgrDb.kt:107`, `Dispatchers.IO.limitedParallelism(1)`), so msgr.db's single writer stayed busy through the notification binder IPC and `redactionLock`, which the main thread also takes (`cancel`, `redactShown`) | The msgr.db reads are short hops: ReactionNotice's own hops, plus the new `mutedNow` re-check. The post (`synchronized(redactionLock) { version check → post → detailedReactions }`) runs on the caller's context, off the dispatcher, like the message path in `onOutcome`. The old design relied on mute writes sharing the dispatcher to stop a mute landing between the muted check and the post. To keep that guarantee, a successful post re-reads the chat, and if it was muted meanwhile it cancels the reaction notification (id 2) under `redactionLock` and drops it from `detailedReactions`. The KDoc on `postReaction` explains the new ordering |
| 2 | `InAppBannerState.offer(message = false)` set `count = 0` even when the banner already stood for N grouped messages from the same chat, so the next message read 1 | `val count = if (message) before + 1 else before`. `before` is 0 for a fresh banner or another chat's banner, so a reaction on its own still starts at 0. KDocs updated on `InAppBannerModel` and `offer` |

## Semantics

- Nit 1, mute vs post: a mute that lands before the muted check posts nothing (unchanged). A mute that lands during
  the post makes the re-check cancel the reaction. A mute that lands after the re-check leaves a reaction that was
  posted before the chat was muted, which is the same as a reaction posted earlier than that. `cancel` and
  `redactShown` still take `redactionLock`. The reconcile cancels only id 2 under the same lock, so whichever runs
  second finds the notification already gone or already generic, and nothing is re-posted.
- Nit 2 has one visible effect: a reaction over a banner grouped at N now shows `InAppBannerGate.body(N, reaction)`,
  "N new messages · <name> liked your …", where before it showed the reaction text alone. This is the nit's own
  subject. The instrumented InAppBannerReactionTest pinned the old body in its grouped case, so its expectation (and
  its name, "Replaces" → "Updates") changed with it. `InAppBannerGate.body` is unchanged.

Behavior beyond the nits: none. `onOutcome`, ReactionNotice, InAppBannerFeed and InAppBannerGate are untouched.

## Tests

| Test | Layer | Pins |
| --- | --- | --- |
| `InAppBannerStateTest.a message after a reaction over a grouped banner counts every message` (new) | :app JVM | 2 messages → reaction → message reads count 3 |
| `InAppBannerStateTest.a reaction over a grouped banner keeps its message count and shows as the latest text` (replaces `reactionReplacesGroupedMessageBannerWithItsOwnCopy`, which pinned the nit) | :app JVM | count stays 2, body `Grouped(2, reaction)` |
| `InAppBannerStateTest.a reaction with no banner showing, or from another chat, starts at count 0` (new) | :app JVM | the MSGR-19.4 reaction-alone case still holds |
| `MessageNotifierReactionTest.the single-writer dispatcher is free while the reaction posts` (new) | :app JVM (Robolectric) | the post is held open through `QueuedShade.onNotify` (latch, bounded at 10 s); a `withContext(MsgrDb.dispatcher)` probe must finish within 2 s |
| `MessageNotifierReactionTest.a mute landing while the reaction posts leaves no reaction notification` (new) | :app JVM (Robolectric) | the mute is written on MsgrDb.dispatcher while the post is held; after release, no reaction notification is left queued |
| MessageNotifierReactionTest's existing 16 cases, InAppBannerGateTest (unchanged) | :app JVM | copy, privacy, redaction, mute during lookup, own/peer-target silence, banner forms |

## Commands and results

Every command went through
`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace android-msgr-11-203-android --cwd <worktree> --mode read --phase <phase> --timeout <s> --resource build -- <command>`
on the macOS host. No emulator was used.

1. Phase `prefix-red`: the new tests in place, production code at base.
   `./gradlew --console=plain -q :app:testDebugUnitTest --tests 'app.msgr.android.notify.InAppBannerStateTest' --tests 'app.msgr.android.notify.MessageNotifierReactionTest'`
   Result: `29 tests completed, 4 failed`, exit 1:
   - `count after the next message: 1 ==> expected: <3> but was: <1>`
   - `count after the reaction ==> expected: <2> but was: <0>`
   - `a msgr.db hop while the reaction post is held expected:<ran> but was:<null>` (the probe timed out at 2 s)
   - `the mute landed while the post was held expected:<kotlin.Unit> but was:<null>` (the mute could not reach the
     dispatcher)
2. Phase `postfix-unit`, after both fixes:
   `./gradlew --console=plain -q :app:testDebugUnitTest --tests 'app.msgr.android.notify.InAppBannerStateTest' --tests 'app.msgr.android.notify.MessageNotifierReactionTest' --tests 'app.msgr.android.notify.InAppBannerGateTest'`
   Result: exit 0.
3. Phase `naive-mutant`, with the post-then-reconcile re-check disabled temporarily (reverted afterwards):
   `./gradlew --console=plain -q :app:testDebugUnitTest --tests 'app.msgr.android.notify.MessageNotifierReactionTest'`
   Result: `18 tests completed, 1 failed`, exit 1:
   `a reaction notification left after the mute expected null, but was:<Mara liked your comment>`. The mute pin goes
   red when a fix only moves the post off the dispatcher.
4. Phase `lint`: `./gradlew --console=plain -q :app:detekt :app:ktlintCheck :app:lintDebug :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin`
   Result: exit 0 (after one import-order fix in MessageNotifierReactionTest). Phase `lint-typed-main`:
   `./gradlew --console=plain -q :app:detektDebug`, exit 0. :core is untouched.
5. Phase `postfix-release-unit`: `./gradlew --console=plain -q :app:testReleaseUnitTest --tests 'app.msgr.android.notify.*'`
   Result: exit 0.

The full gate, including the instrumented phase that InAppBannerReactionTest and ReactionNotificationTest select, is
run by the lane's Gate phase.
