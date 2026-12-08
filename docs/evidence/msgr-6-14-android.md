# MSGR-6.14-ANDROID — implementation evidence

Bug (Jira MSGR-642): a group photo sent from iOS (MSGR-6.12-IOS) or desktop showed on Android as "Unsupported message",
and the Android composer could not send an attachment to a group at all.

## Causes

1. Receive: `GroupReceiver.onGroupEnvelope` stored only `Content.Text`; every other kind — the group `attachment`
   included — fell into `else -> MessageKind.Unsupported` (comment: "Group attachments, receipts and the rest are a later
   ticket's"). The codec also ignored the attachment's `groupId`, so a malformed one was read as a 1:1 attachment.
2. Send: `AttachmentRuntime.send` handed every upload to `Outbox.enqueueAttachment`; `Outbox.attempt` sends 1:1 to
   `conversation.peerAci`, which is null for a group, so the row went straight to Failed and the photo never left.

## Change

- Wire (docs/content-schema.md): `attachment` gains optional `body` (caption) and `groupId`; new "Group attachments"
  section quoting the iOS contract; vector `attachment-group` copied byte for byte from msgr-ios docs/content-schema.md
  "Group photo attachment" (418 bytes, padded 480). A group attachment is written in iOS's sorted-key form (the
  story-reply precedent), so Android's sent bytes equal iOS's; every 1:1 vector is unchanged.
- `Content.Attachment` + `ContentCodec`: `body`/`groupId` read and written; a present non-string `body` or an unsafe
  `groupId` makes the document Unsupported.
- `GroupReceiver`: an attachment whose `groupId` names the envelope's group, from an active member (the existing
  `memberRecord` roster gate, before decrypt), is stored in the group conversation exactly as MessageReceiver stores a
  1:1 one (kind from the pointers, files Pending, the sender's timer from first read) → `ReceiveResult.Stored`, so
  :app's `Messaging.fetchAttachments` downloads it like any 1:1 attachment. One naming another group, or none, is
  `Ignored` with no row. No delivery receipt, no profile key.
- `MessageReceiver.onAttachment`: an attachment WITH `groupId` arriving 1:1 is an Unsupported row, never a 1:1 photo.
- Send: new `core/.../groups/GroupAttachments.kt` — `GroupAttachments.send` (GroupManager.send's row-then-send template:
  canSend gate, Sending row under the caller's message id so the local encrypted copies resolve, group timer,
  `GroupSender.send` of the document with `groupId` = one encryption, ONE PUT /groups/{id}/messages, members' devices
  and own other devices per MSGR-6.17; Sent/Failed) and `AttachmentDelivery.deliver` (the one funnel: a group
  conversation goes to `GroupAttachments`, everything else to the Outbox unchanged; once the group send is over the
  outbox ciphertext files are deleted as the Outbox does (MSGR-11.22); a refusal before any row also drops the local
  copies). :app `AttachmentRuntime.send` calls it under the protocol lock (wired in `Messaging.build` over
  `GroupRuntime.attachments`); `toSendOutcome` reports a failed/refused group send as Failed. Every composer path —
  gallery, file, voice, camera, share — reaches `AttachmentRuntime.send`, so one branch covers them.
- Deviation from the plan: `GroupAttachments` is its own class rather than `GroupManager.sendAttachment`, keeping
  GroupManager.kt (491 lines) under the 500-line warning; `GroupRuntime` exposes it instead of a `sendAttachment` door.
- View-once in groups: the pointer's `viewOnce` passes through unchanged (the iOS contract neither requires nor forbids
  it; its vector carries `false`); no UI gating was added.
- Caption: read and written for byte parity, not drawn (Android draws no attachment caption, 1:1 included).

## Pre-fix reds (run against the unmodified production code, new tests + the doc vector only)

Command: `python3 .claude/hooks/test_lifecycle.py run --workspace android-msgr-6-14-android --cwd <worktree> --mode read
--phase core-unit-red --timeout 1800 --resource build -- ./gradlew --console=plain :core:test --tests
'app.msgr.core.groups.GroupAttachmentReceiveTest' --tests 'app.msgr.core.content.GroupAttachmentCodecTest'` — 4 tests,
4 failed:

| Test | AC | Pre-fix result |
|---|---|---|
| GroupAttachmentReceiveTest: an active member's group photo is stored as a pending attachment row | AC1 | **RED**: `B handled the group photo as [Unsupported(messageId=…)]` |
| GroupAttachmentReceiveTest: a group attachment naming another group is ignored with no row | AC3 | **RED**: `expected: <[Ignored]> but was: <[Unsupported(messageId=…)]>` |
| GroupAttachmentReceiveTest: a 1:1 attachment document inside a group envelope is ignored with no row | AC3 | **RED**: `expected: <[Ignored]> but was: <[Unsupported(messageId=…)]>` |
| GroupAttachmentCodecTest: a groupId that is not one safe id string makes the attachment Unsupported | AC3 | **RED**: `groupId "../groups" decoded as Attachment(…) ==> expected: <Unsupported(kind=attachment)>` |

Send side: the routing tests need the new seam, so they cannot compile against the pre-fix code. They were run once
against a mutant that routes a group conversation to the Outbox as the pre-fix code did (`ConversationKind.Group` →
`ConversationKind.Self` in `AttachmentDelivery.deliver`), then reverted — GroupAttachmentSendTest 4 tests, 3 failed:
`the group send ==> expected: <Sent> but was: <Queued>`, `the refused group send ==> expected: <Failed> but was:
<Queued>`, `the send to a group not held ==> expected: <Refused> but was: <Queued>`. The Queued row then fails in
`Outbox.attempt` (peerAci null), the defect named above.

Contract pins, green pre- and post-fix: GroupReceiveGuardsTest "a group attachment from a non-member writes no row"
(the roster gate already refused a stranger before decrypt; AC3) and GroupAttachmentOneToOneTest (the 1:1 groupId rule;
the field did not exist pre-fix).

## Post-fix results

- `:core:test --tests 'app.msgr.core.groups.*' --tests 'app.msgr.core.content.*' --tests 'app.msgr.core.messaging.*'
  --tests 'app.msgr.core.attachments.*' --tests 'app.msgr.core.backup.*' --tests 'app.msgr.core.stories.*'`: green,
  incl. ContentSchemaVectorsTest (`attachment-group` encodes to exactly its 418 bytes / 480 padded and round-trips),
  GroupAttachmentReceiveTest (3), GroupAttachmentSendTest (4: one upload-url, one object PUT, one group batch of
  `ciphertext` items to B and C carrying one ciphertext, A's row Sent, outbox file deleted, B and C store it Pending and
  download the identical bytes; a 1:1 chat still queued in the Outbox; refused → no row, upload and local copy
  discarded; a 500 on the batch → row Failed, outbox file deleted), GroupAttachmentCodecTest (4),
  GroupAttachmentOneToOneTest (2), GroupReceiveGuardsTest (4).
- `:app:testDebugUnitTest --tests 'app.msgr.android.messaging.AttachmentSendOutcomeTest'`: green.
- `:core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck`, `:app:lintDebug`, `:app:compileDebugUnitTestKotlin`:
  clean.
- Pending, not claimable by local checks: a real iPhone → Android group photo and an Android → iOS one on the live
  relay (docs/manual-tests.md, MSGR-6.14-ANDROID).
