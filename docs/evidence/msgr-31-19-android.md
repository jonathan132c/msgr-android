# MSGR-31.19-ANDROID — Review and send: caption and sending one capture to several chats or My story

Design of record: design/msgr/CameraSend.dc.html (read in full: the capture area, the top row, the options row, the
330dp sheet, its rows and Send button, and its state script). Values live only in `ui/theme/CameraSendDimens.kt`.

## What was verified, and how

All commands run from the ticket worktree through the lane wrapper
(`test_lifecycle.py run ... --resource device -- ./gradlew --console=plain ...`).

| AC | Proof | Where |
| --- | --- | --- |
| 1 Send label | `CameraSendScreenTest.sendIsDisabledAndAsksWhoWithNobody...`; pure half `SendSheetRulesTest` | instrumented + `:core:test` |
| 2 one upload, N messages, caption, chat list order | `CaptureSendTest.three chats and a caption make one upload and three encrypted messages ...` (relay calls counted by path, one stored object, three distinct ciphertexts decrypted by B, C, D, one pointer, the caption, the top three of the chat list with the sending tick) | `:core:test` |
| 3 My story + chat, failing chat | `CaptureSendTest.my story and one chat ...` (story seam called once, after the chat row exists), `a relay failing for one chat leaves that chat Failed and retryable ...` (five attempts, Failed, `retry` true, the story still posted) | `:core:test` |
| 4 metadata gone | `CameraSendFlowTest` (end to end: a tagged JPEG and a tagged MP4 sent by `AttachmentRuntime.sendCapture` over `ShareRelay`; the peer decrypts the PUT message, the blob its pointer names is decrypted and read with ExifInterface / MediaMetadataRetriever + `Mp4Metadata.boxes`), `CameraSendMetadataTest` (the strip alone; fixture preconditions assert the metadata IS there first), `Mp4MetadataTest` | instrumented + `:core:test` |
| 5 discard and capture directory | `CameraDiscardTest`, `CameraCacheTest`, `CaptureStoreSendTempTest`; after a SEND: `CameraSendFlowTest` (capture directory and record temps empty, MediaStore image and video counts unchanged) | instrumented + app JVM |
| 6 no content in logs | `CaptureSendLogTest` (success and failure paths, sink asserted non-empty; no analytics SDK exists, `Logger` is the one sink) | `:core:test` |
| 7 review screen | `CameraSendScreenTest` (Retake 44dp at the start, toolbar slot at the end inside 12dp, the note, local search, checkbox rows incl. "Group · 5 members", Send to N, font scale 2 grows the title and a row name >= 1.6x while the sheet stays 330dp); `CameraReviewVideoTest` (a captured clip: every player sample volume 0 and REPEAT_MODE_ONE, playing, two automatic loops, never ended) | instrumented |
| task 8 standard size | `StandardVideoSizeTest` (the 1280x720 rule); `CameraSendMetadataTest.aClipLargerThanTheStandardSizeLeavesAt1280x720` (a 1920x1080 capture leaves at 1280x720, clean, with sound) | `:core:test` + instrumented |
| 8 lane gate | the lane's Gate step | lane |

The caption fix is pinned by `AttachmentCaptionTest` and `GroupAttachmentSendTest` (a caption reaches the wire; a voice row's
duration never does); before this ticket `Outbox.attempt` built every attachment document with no body, so both red on the base.

## Results (local, ticket worktree)

- `./gradlew :core:ktlintCheck :core:detekt :core:test` (the whole :core suite, coverage floors not run here): green.
- `./gradlew :app:ktlintCheck :app:detekt :app:lintDebug :app:compileDebugAndroidTestKotlin` and the app JVM
  `CameraSendStateTest` + `CaptureStoreSendTempTest`: green after two repairs the first pass found (lint's
  SuspiciousIndentation in `sendCapture`, WrongConstant on the extractor's sample flags).
- The instrumented classes (CameraSendScreenTest, CameraDiscardTest, CameraSendMetadataTest and the updated
  CameraCacheTest, CameraReviewScreenTest, CameraSystemBarsTest, SqlMessageStoreContractTest) COMPILE; they were not run
  in this iteration (no emulator slot); the lane's instrumented phase runs them.

## Source-readiness repair (instrumented, mediumPhoneApi35 through the lane wrapper)

- First device run of the camera-send classes: every clip strip failed with `IOException: mp4 metadata box meta` —
  MediaMuxer writes its own `moov/meta` into every output, so no clip could be sent (CameraSendFlowTest's clip send
  answered Failed). Fixed by `Mp4Metadata.blankMetadata` (same-size zeroed `free` box; `Mp4MetadataTest`), then green.
- CameraSendScreenTest's first run: the sheet tag sat after its padding (285.7dp, not 330), the empty edit-toolbar slot
  had no width, and rows below the fold were never composed by the lazy list. Fixed (tag before padding, a one-tool
  minimum slot width, the test scrolls the tagged list to a row), then green.
- CameraDiscardTest's "second Back keeps editing" reached the activity's dispatcher, which had no handler while asking;
  a BackHandler now answers it as Keep editing.
- Green on device: CameraSendMetadataTest (3, incl. 1920x1080 → 1280x720), CameraSendFlowTest (2), CameraReviewVideoTest,
  CameraSendScreenTest (7), CameraDiscardTest (6); see the lane's instrumented phase for the full suite.

## Pre-fix reds (by construction on the base 246f3a2e)

- `AttachmentCaptionTest.a caption typed on a photo ...` and `GroupAttachmentSendTest.a caption reaches every member ...`:
  the decrypted document's body is null on the base.
- `MessageStoreContractTest.aConversationsLastStatusFollowsItsNewestMessage`: `ConversationRow.lastStatus` does not exist.
- `CameraDiscardTest.systemBackAsksDiscardPhotoOnce...`: system Back discarded silently, so no question showed.
- `CameraSendScreenTest`: the base placeholder had none of the nodes (Retake, the sheet, SEND_BUTTON).

These were not executed against the base (the ticket worktree is the only checkout): they are red by the missing symbol or node.

## Mutants (to run in the lane's evidence round; not run in this iteration)

- AC2: upload once per chat instead of once: `CaptureSendTest` asserts one `POST /attachments/upload-url` and one stored object.
- AC4: `CaptureMediaStripper` returning the capture as is: `CameraSendMetadataTest`'s clip and photo assertions go red.
- AC6: logging the caption in `CaptureSend`: `CaptureSendLogTest` goes red.

## Decisions and limits

- Video at the standard size (source-readiness repair): a clip larger than 1280x720 is re-encoded by `VideoScaler`
  with platform MediaCodec + EGL/GLES2 only (no Media3 Transformer, so no new dependency); a clip within it is only
  re-muxed. Photos keep `ImageSanitizer.MAX_EDGE`. No new plaintext file: decoded frames live in codec/GPU memory.
- The third short-lived plaintext file (`noBackupFilesDir/captures-rec/<id>.send.mp4`) is MediaMuxer's seekable output;
  CLAUDE.md's Key Invariants bullet is amended. Its input is read through a decrypting stream; backward seeks re-decrypt.
- The chat-list sending tick is not in any artboard; it is the minimum a reviewer can judge (`ChatRowStatusDimens`).
- A story that fails after the chats were enqueued is logged and not retried; a story-only failure keeps the review.
- N local copies are kept (one per message id); My story uploads separately through MSGR-23.8's path.
- "Group · N members": the review route reads msgr.db's group records (active roster size, conversation id = group id)
  into `SendSheetRules.targets`; until read, or if the read fails, the line reads "Group".
- The relay half of AC4 is `CameraSendFlowTest`: the real send, the relay's payload decrypted, the media read back.
- Real-device checks are pending in docs/manual-tests.md; nothing here is a post-publication observation.

## Review round 1

- `VideoRemuxer.copyAll` copies one track per extractor pass (as the scaled path did), so a clip within 720p is no
  longer read in timestamp order across interleaved chunks, where every backward hop re-decrypted from byte 0.
- `scripts/ci/ui-policy.json`: `ShellCameraWiring.kt` is unmapped again (it also wires the Chats tab), so a change to
  it runs the full UI suite.
- The send sheet offers My story only once the Stories switch reads on, in the loading state too; a msgr.db or runtime
  open failure shows "Could not load your chats" with a 44dp Try again (`CameraSendScreenTest`).
- `MessageDao` re-reads the conversations on a status change only when the old or new status is Sending or Failed,
  the only statuses the chat list's mark draws.
- Declined: one local copy per recipient (shared local media would need a store keyed by something other than the
  message id, a second change), and passing the review's measured size into the strip (the strip runs on the
  runtime's scope, not the screen's; the size count is one forward pass beside the re-mux's own).
