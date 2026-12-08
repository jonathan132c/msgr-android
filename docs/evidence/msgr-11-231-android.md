# MSGR-11.231-ANDROID — the MSGR-33.3 review nit (disband fan-out)

## The nit

The ticket's only task (normalized ticket text, cut off mid-sentence):

> core/src/main/kotlin/app/msgr/core/groups/GroupDisband.kt:1058 — Disband sends one 1:1 request per member, one at a
> time, while holding the protocol lock: After the 204, roster.count { aci -> oneToOne.send(aci, document, now) !=
> SendResult.Sent } makes one blocking send per active roster account, on

- **Truncation:** the rest of the sentence was not available. The Jira issue could not be read from this session
  because the Atlassian connector was not authenticated. The decision below answers the visible ask: sequential,
  blocking per-member sends while the protocol lock is held.
- **Stale line number:** `GroupDisband.kt` is 61 lines on origin/main, so line 1058 does not exist. The quoted code is
  the `roster.count { … }` fan-out at line 51. It runs under the protocol lock through `GroupRuntime.disband`
  (`act { disbander.disband(groupId) }`, GroupRuntime.kt:169).

## Decision: declined, with the reason in a source comment

The comment sits directly above the `roster.count` fan-out in
`core/src/main/kotlin/app/msgr/core/groups/GroupDisband.kt`. The reasons are:

1. **No parallel legs.** Every leg advances libsignal session state in the single-writer protocol store. The production
   `ContentSender` (MessageSender) is not thread-safe, and `GroupDisband` is documented as "Blocking and NOT
   thread-safe". Running the legs in parallel would first require a thread-safe sender, which is a separate change.
2. **No lock release between legs.** If the lock were released between legs, other protocol work could see a group
   that the relay has already deleted (step 2, the 204) but this device has not yet wiped (step 4). That breaks the
   documented strict order.
3. **Repo-wide pattern.** GroupSender's SKDM 1:1 fan-out and MessageSender's SelfSync batch also send to each member
   or device in turn, under the lock. A concurrency fork used only by disband would diverge from that pattern.
4. **Bounded cost.** A group is disbanded at most once. Under the MSGR-33.13 receive contract, a member that misses its
   document because a leg was slow or failed still wipes the group on its next 404.

## Signal

There is no pre-fix red. The fix is a decline with no behavior change, so no command can fail before the change and
pass after it. This follows the fix-cause rubric: state the absence of a signal instead of inventing one. The
regression net for the unchanged behavior is the existing suite: `GroupDisbandSendTest` and `GroupDisbandTest`, both
unmodified, run in the `core-unit` gate phase.

## Diff scope

- `GroupDisband.kt`: comment lines only.
- `CLAUDE.md`: a decline note under "Disband a group (MSGR-33.3-ANDROID)".
- This file.

## Targeted checks run by the implementer

All commands ran through the kit's `test_lifecycle.py` wrapper, with the worktree as cwd.

- `./gradlew --console=plain -q :core:detekt :core:ktlintCheck :core:compileTestKotlin`
  - First run: exit 1, detekt MaxLineLength on two comment lines.
  - After rewrapping the comment: exit 0.
- `./gradlew --console=plain -q :core:test --tests app.msgr.core.groups.GroupDisbandSendTest --tests app.msgr.core.groups.GroupDisbandTest`
  - Exit 0. Both suites were unmodified.

The lane's Gate phase runs and records the full gate phases.
