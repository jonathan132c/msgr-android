# MSGR-5.14-ANDROID — implementation evidence

Ticket: send and play GIF attachments in chat. A GIF goes through the existing encrypted attachment pipeline
unchanged; the receiver plays it animated and looping, falls back to the generic file row when its bytes do not
decode, and the disappearing-message job deletes it like any attachment. No relay schema, wire field, migration or
dependency changes: image/gif travels in the existing `contentType` field inside the encrypted content document.

## The cause (what the code did before)

- Send: `AttachmentRuntime.prepare` sent every `image/*` (or JPEG/PNG/WebP-signed file) through `ImageSanitizer`,
  which re-encodes to JPEG 85 — a GIF arrived as a still `image/jpeg`.
- Receive: `AttachmentBubble`'s dispatch was `Failed → Pending → pointer.isImage → Photo → File`, so an `image/gif`
  pointer rendered as the still thumbnail (BitmapFactory's first frame).

## What changed

| Area | Change |
| --- | --- |
| `:core` `content/Content.kt` | `AttachmentPointer.GIF_CONTENT_TYPE` (`image/gif`), `MAX_GIF_BYTES` (16 MiB, like a voice note: playback holds the whole file in memory) and `isGif` (image/gif, case-insensitive, within the cap). A GIF stays `isImage`, so previews, view-once and the image viewer keep their photo rules |
| `:app` `attachments/ImageSignature.kt` | `Kind` {Photo, Gif, Other} from the leading bytes; `isGif(stream)`, `isGif(bytes)`. `matches` (the sanitize gate) is unchanged for JPEG/PNG/WebP and never true for a GIF |
| `:app` `attachments/PrepareRoute.kt` (new) | The pure send-side rule: GIF bytes → `Gif` (sent byte for byte as image/gif whatever the label); any other image by label or bytes → `Sanitize`; everything else → `AsIs`. The bytes decide, so a JPEG labelled image/gif is still re-encoded |
| `:app` `messaging/AttachmentRuntime.kt` | `prepare` follows `PrepareRoute`; a GIF is wrapped as `GifSource` (content type image/gif) and keeps the view-once choice. The 100 MiB uploader cap and the EncryptedFile local copy apply unchanged |
| `:app` `ui/conversation/AttachmentBubbleKind.kt` (new) | The pure dispatch `AttachmentBubbleKind.of` (Failed, Pending, AnimatedGif, Photo, File; `isGif` before `isImage`), `shownAs(GifLoad)` (Playing → AnimatedGif, Fallback → File), `GifLoad`, and `GifDecoding.load` — the decode step: bytes without a GIF signature never reach the decoder; a decoder that returns null, throws or runs out of memory gives `Fallback` |
| `:app` `attachments/GifPlayback.kt` (new) | The platform decoder: API 28+ `ImageDecoder.decodeDrawable(ByteBuffer)` → `AnimatedImageDrawable` with `REPEAT_INFINITE`, downsampled by `AttachmentBitmaps.sampleSize`; API 26-27 (minSdk 26 has no animated decoder) the first frame as a still drawable |
| `:app` `ui/conversation/GifPainter.kt` (new) | Draws the drawable as a Compose `Painter` (keeps Compose click + semantics); starts the animation when remembered, stops it and drops callbacks when forgotten |
| `:app` `ui/conversation/AttachmentBubbles.kt`, `MessageBubble.kt`, `ConversationUiState.kt`, `AttachmentController.kt`, `ConversationRoute.kt` | `AttachmentGifs` seam (`ConversationUiState.gifs`, default `None` → Fallback); the controller reads the EncryptedFile into memory (`readPlaintext`, capped at `MAX_GIF_BYTES`) and decodes on IO; never put in the decoded-photo cache. `GifBubble` renders the animation or `FileRow` |
| `strings.xml` | `conversation_gif` ("GIF") as the animation's content description |
| `docs/content-schema.md`, `docs/manual-tests.md`, `CLAUDE.md` | The GIF rule in the pointer prose; the real-device playback check; the inventory |
| `contracts/msgr-5-14-android.yaml` (new) | The consumer record (below) |

Decisions to review: the viewer opens a GIF with a still frame (`ImageViewerState.viewable` unchanged); a GIF over
16 MiB is shown as a still photo; on API 26/27 a GIF shows its first frame still; GIF comment/application-extension
blocks (where XMP can sit) are sent as they are — a GIF has no EXIF block, so there is no GPS tag to strip.

## Tests (all JVM, no emulator)

| Test | Module | AC | Pins |
| --- | --- | --- | --- |
| `AttachmentSendTest.a GIF is uploaded as ciphertext only, with image gif carried inside the encrypted envelope alone` | :core | AC1 | over FakeRelay: the stored object is exactly ciphertext length, holds no `GIF87a`/`GIF89a`, none of the GIF's leading 64 bytes and no `image/gif`; the object PUT carries only the minted `content-length` (no Content-Type); no recorded request path/header/JSON body names image/gif or carries the GIF's bytes base64-encoded; Bob decrypts the envelope to a pointer whose contentType is image/gif and `isGif`, and the stored object opens to the GIF |
| `PrepareRouteTest` (4 tests) | :app | AC1 | GIF87a/GIF89a → Gif under image/gif, octet-stream and image/jpeg labels; a JPEG labelled image/gif → Sanitize; photos → Sanitize; PDF/video → AsIs |
| `ImageSignatureTest` (2 new tests) | :app | AC1/AC3 | GIF heads are `Kind.Gif`, never `matches`; truncated (`GIF89`), `GIF90a`, lower-case, JPEG, garbage and empty are not GIFs |
| `AttachmentBubbleKindTest` (7 tests) | :app | AC2/AC3 | image/gif + Ready → AnimatedGif (not Photo, not File); jpeg/png → Photo, pdf → File; over the cap → Photo, at the cap → AnimatedGif; Failed/Pending GIFs keep the download notes (a download failure is NOT the decode fallback); a valid 43-byte GIF89a decodes → Playing; malformed bytes declared image/gif (`GIF89a` + 0xFF garbage, a valid GIF truncated to 13 bytes, a bare `GIF87a`, zero bytes, a JPEG head) → `assertDoesNotThrow` + Fallback + shown as File; a throwing / OOM / null decoder → Fallback, unsigned bytes never reach the decoder |
| `AttachmentPointerGifTest` (3 tests) | :core | AC2 | `isGif` by type and cap, a GIF is `isImage`, a GIF pointer round-trips through `ContentCodec` unchanged |
| `ExpiryWorkerTest.an expiring timer removes a GIF's stored ciphertext the same way as a photo's, and not a tick early` | :core | AC4 | a received GIF and JPEG read at T get expire_at T + 30 s (ExpiryRules); one millisecond before, nothing is handed to the file deleter and the stand-in store keeps all three files; at expiry both rows are gone and their store entries cleared, the GIF's attachment (image/gif) was handed to the deleter; a GIF with a 60 s timer survives |

The decode step's stand-in: the unit tests compile against android.jar, which has neither ImageDecoder nor
javax.imageio, so `AttachmentBubbleKindTest` reaches the JDK's own GIF decoder (`javax.imageio.ImageIO.read`) by
reflection and feeds it through the same `GifDecoding.load` the bubble's loader calls. The Android decoder
(`GifPlayback.decode`) itself — ImageDecoder's behaviour on malformed bytes, and real animated playback — is only
exercisable on a device: it is covered by compile + lint here and by the MSGR-5.14-ANDROID entry in
`docs/manual-tests.md`, which is pending (not run by this lane).

Commands (all through the kit's lifecycle wrapper, `python3 .claude/hooks/test_lifecycle.py run --workspace <wt>
--cwd <wt> --mode read --phase <name> --timeout 1800 --resource build -- …`; detekt with `--resource device`):

```
./gradlew --continue :core:test --tests app.msgr.core.attachments.AttachmentSendTest \
  --tests app.msgr.core.messaging.ExpiryWorkerTest --tests app.msgr.core.content.AttachmentPointerGifTest \
  :app:testDebugUnitTest --tests 'app.msgr.android.attachments.*' \
  --tests app.msgr.android.ui.conversation.AttachmentBubbleKindTest
./gradlew --continue :core:compileTestKotlin :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:lintDebug
./gradlew --continue :core:detekt :app:detekt
```

### Pre-change reds

The new tests reference symbols this ticket adds (`isGif`, `PrepareRoute`, `AttachmentBubbleKind`), so against the
untouched tree they do not compile. To show the assertions bite on the OLD behaviour, the two decisions were mutated
back to the pre-change rules for one run (not committed): `AttachmentBubbleKind.of` with `isImage` before `isGif`
(the old dispatch), and `PrepareRoute.of` without its GIF branch (the old prepare: image/\* → sanitize, else as is).
Result, `:app:testDebugUnitTest` (phase `gif-prefix-red`): 20 tests, 5 failed —

- `PrepareRouteTest > GIF87a and GIF89a bytes labelled image gif are sent as GIFs, not re-encoded` (got Sanitize)
- `PrepareRouteTest > GIF bytes under a wrong or generic label are still sent as GIFs` (got AsIs/Sanitize)
- `AttachmentBubbleKindTest > a downloaded image gif is the animated GIF component, not the still photo or the file row` (got Photo)
- `AttachmentBubbleKindTest > malformed bytes declared image gif fall back to …` (dispatch got Photo)
- `AttachmentBubbleKindTest > a GIF over the in-memory playback cap is shown as a still photo …` (at the cap got Photo)

Restored, the same run is green (20 tests, 0 failed).

Invariant pins, green before and after by design (the paths are content-type agnostic): the :core AC1 ciphertext test
and the AC4 expiry test. AC4's assertion was seen red once during authoring — the test briefly ran the class's
default worker, whose file deleter does not clear the stand-in store, and failed with `stored files after the timer
ran out ==> expected: <[later-gif/0]> but was: <[gif/0, photo/0, later-gif/0]>` — so it does detect a deletion that
leaves the GIF's ciphertext behind. The AC1 ciphertext assertion was run once against a plaintext-sending mutation
(not committed): `AttachmentUploader.encryptTo` overwrote the outbox file with the plaintext GIF padded to the
ciphertext length, so the object length still matched. Phase `gif-ac1-mutation-red`, `./gradlew :core:test --tests
'app.msgr.core.attachments.AttachmentSendTest.a GIF is uploaded as ciphertext only*'`: FAILED,
`AssertionFailedError at AttachmentSendTest.kt:172` (`the object holds a GIF signature`). With the mutation reverted,
phase `gif-ac1-restored` (`:core:test --tests app.msgr.core.attachments.AttachmentSendTest`) is green again.

Post-change: all of the above green; `:app:lintDebug` green (after replacing `BitmapDrawable(…)` with KTX
`toDrawable`), `:core:detekt` / `:app:detekt` green (after `error()` in a test), androidTest sources compile.

## Contract receipts (AC5, AC6)

Record: `contracts/msgr-5-14-android.yaml` — `exposes: []` (no new handoff), `dependsOn` exactly the seven assigned
names, each `{name, requires: {fields, wire}}`, wire facts from this repo's decoders (`AttachmentWire.kt`,
`AttachmentUploader.kt`, `AttachmentJson.kt`, `ContentCodec.kt`; header comment). chunked-aead-v1 asserts field names
only (`wire: {}`): its producer publishes no wire block, and its bytes are proven by `AttachmentCipherTest`'s vector,
not by the mock checker. Checker for every producer entry: `mock` (registered in `contract_checkers.CHECKERS`).

### Retained engine receipts (round 2 — replaces the prose-only tables below as the evidence)

The acceptance judge parked round 1 because the runs below were only described in prose. This round they are
re-run by a script and their raw engine outputs are committed, byte for byte, in
`docs/evidence/msgr-5-14-android-receipts/`:

- `run-receipts.sh` — the exact commands. It runs the kit's `contract_gate.py` (run-ticket-lane engine) over each
  isolated store, writes each run's own `--json` output to `<case>-<producer>.json` and its exit code to
  `<case>-<producer>.exit`, the sha256 of every record/schema in each case's store to `<case>.sha256`, and the
  producer-side mutation diffs to `<case>.mutation.diff`. It **asserts** its own expectations and exits 1 otherwise:
  green runs exit 0; every breaking run exits 1 **and** names `MSGR-5.14-ANDROID` in `breaking_consumers`; the
  unverifiable run exits 2 and names it; and a control store — the green store with the candidate removed —
  reports `no consumers in the store` for each of the four `msgr-server-attachment-*` names while the green run does
  not (the differential that shows the green MSGR-1.15-SERVER run really checked this candidate; for the other three
  names the breaking runs naming MSGR-5.14-ANDROID show it).
- `run-receipts.result.json` — the test-lifecycle wrapper's terminal receipt for that script (written by
  `.claude/hooks/test_lifecycle.py run … --result`, not by the implementer): outcome, exit code, timings.
- `run-receipts.stdout.log` — the script's stdout as the lifecycle captured it (one verdict line per run).
- `green-msgr-1-15-server.result.json` + `.stdout.log` — a separate lifecycle-wrapped single run of the green
  MSGR-1.15-SERVER gate.

MSGR-11.68-ANDROID: the two `*.result.json` receipts had the developer's absolute home and worktree paths in
`logs.stderr`, `logs.stdout` and `workspace`; those three fields now read `<lifecycle-logs>/<runId>/…` and
`<worktree>`, every other field unchanged. `run-receipts.sh` now exits 2 before running anything when
`contract_gate.py` is not at `ENGINE` (overridable; default the kit-relative path).

Result of the retained run (2026-10-29, lifecycle phase `contract-receipts`, runId `9e930e9fb2a54ea29912356ed59b5318`,
`outcome: completed`, `exitCode: 0`), per `run-receipts.stdout.log`:

| Run (`<case>-<producer>.json` / `.exit`) | Names | Exit | Consumer MSGR-5.14-ANDROID |
| --- | --- | --- | --- |
| `green-MSGR-1.15-SERVER` | the four msgr-server-attachment-*-v1 | 0 | checked (differential vs control below) |
| `green-MSGR-5.4-ANDROID` | attachment-pointer, content-document-attachment | 0 | checked (named by red-pointer) |
| `green-MSGR-5.5-IOS` | chunked-aead-v1 | 0 | checked (named by red-aead) |
| `control-no-candidate-MSGR-1.15-SERVER` | the four server names | 0 | absent: "no consumers in the store" for all four — so the green 0 is not a no-op |
| `red-server-MSGR-1.15-SERVER` | wire renames contentLength/uploadUrl; required-field removals content-length/downloadUrl | 1 | `breaking_consumers: ["MSGR-5.14-ANDROID"]` |
| `red-pointer-MSGR-5.4-ANDROID` | contentType nullable: true; timestamp optional: true | 1 | `breaking_consumers: ["MSGR-5.14-ANDROID", "MSGR-5.5-IOS"]` |
| `red-aead-MSGR-5.5-IOS` | required-field removal `vector` | 1 | `breaking_consumers: ["MSGR-5.14-ANDROID"]` |
| `unverifiable-MSGR-5.5-IOS` | consumer asserts wire.keyBytes the producer does not publish | 2 (`error: true`) | named in the could-not-run detail |

Hashes (`<case>.sha256`): the candidate is `6b87916d…fdcad` (= the worktree's `contracts/msgr-5-14-android.yaml`) in
green, red-server, red-pointer and red-aead, absent from control-no-candidate, and `6b062727…8e91d` in unverifiable; the unmutated producers and
`schemas/chunked-aead-v1.json` equal the store hashes in the table below; each red case differs from green only in
its one mutated producer (`<case>.mutation.diff`).

The same day the production-path tests the mock checker cannot stand in for were re-run (lifecycle phase
`gif-targeted`, exit 0): `:core:test` AttachmentSendTest, ExpiryWorkerTest, AttachmentPointerGifTest,
AttachmentCipherTest (chunked-AEAD contract vector), ContentSchemaVectorsTest; `:app:testDebugUnitTest`
PrepareRouteTest, ImageSignatureTest, AttachmentBubbleKindTest; and `:app:compileDebugUnitTestKotlin`.

Coverage labels: MSGR-5.14-ANDROID (the candidate `contracts/msgr-5-14-android.yaml`, copied unchanged into every
case except `unverifiable`, which carries one added wire assertion) = **implemented-candidate-proposal**; MSGR-5.5-IOS as a
consumer of attachment-pointer / content-document-attachment = **registered-store**; the three producers are the
**registered-store** published records, unchanged (`green.sha256` equals the store hashes in the table below). No
expectation fixtures. This ticket exposes nothing, so there is no exposed-name run.

Consumer-only run against the real store (`contract_gate.py subprojects/boards/MSGR MSGR-5.14-ANDROID --worktree <wt>
--json`): exit 0, `contracts: []` — as expected it validates nothing (the gate checks exposes), so it is NOT counted.

Isolated store: `build/contract-isolation/<case>/MSGR` in the worktree (gitignored) = the instance's `config.json`,
`impl/config.json`, `normalized/{stories,dependencies}.yaml`, and `contracts/` holding ONLY the three published
producer records, `schemas/chunked-aead-v1.json` and this round's candidate. sha256 of the bytes checked:

| Record | Role / coverage label | sha256 |
| --- | --- | --- |
| `contracts/msgr-5-14-android.yaml` (worktree = isolated copy) | consumer MSGR-5.14-ANDROID, implemented-candidate-proposal | `6b87916d16a38ca8a17dba7beb7f7965521c72a7e6e8628638e80dce415fdcad` |
| `msgr-1-15-server.yaml` (isolated = store) | producer MSGR-1.15-SERVER, registered-store | `6fedbea3332f8b2d82e5a087c843749a2cfccf71ae7fdf1cf4db1a25990ceff8` |
| `msgr-5-4-android.yaml` (isolated = store) | producer MSGR-5.4-ANDROID, registered-store | `c7b55edf82850347452af6dc0faa1c41677c4c80545d319ce6db35a6cbae9738` |
| `msgr-5-5-ios.yaml` (isolated = store) | producer MSGR-5.5-IOS, registered-store; also a registered-store consumer of attachment-pointer / content-document-attachment | `7a9be3c640548d30662ed7fc42ad1fa30558c8c51febbe8105cf0c1193d78f37` |
| `schemas/chunked-aead-v1.json` (isolated = store) | referenced by MSGR-5.5-IOS chunked-aead-v1 `spec.path` | `849787ba4fdfd939a9aeb5479dd35cfed444c464f2b68412b6da5aa79bc99136` |

No expectation fixtures were needed: all seven producers are published.

### Green (compatible pair) — exit 0

| Producer run | Names checked against MSGR-5.14-ANDROID | Result |
| --- | --- | --- |
| `contract_gate.py <iso>/green/MSGR MSGR-1.15-SERVER --json` | msgr-server-attachment-upload-url-request-v1, -upload-url-response-v1, -blob-put-v1, -download-url-response-v1 | exit 0, no break, no "no consumers" line for any of the four |
| `… MSGR-5.4-ANDROID --json` | attachment-pointer, content-document-attachment (consumers: MSGR-5.14-ANDROID and MSGR-5.5-IOS) | exit 0; "no consumers" only for upload-url-request and blob-put (names this ticket does not consume) |
| `… MSGR-5.5-IOS --json` | chunked-aead-v1 | exit 0; "no consumers" only for upload-url-request |

A green exit alone is not taken as coverage: that the checker really saw MSGR-5.14-ANDROID for every one of the
seven names is shown by the breaking runs below, each of which names it.

### Breaking — exit 1, affected consumer named

| Case (sha256 of the mutated producer) | Mutation | Output |
| --- | --- | --- |
| red-server `msgr-1-15-server.yaml` `9f1352276d4a1488cc45dee7dc1da4704508c8518bb15106f78f4330861a25b6` | wire rename contentLength → content_length (request-v1); wire rename uploadUrl → upload_url (response-v1); required-field removal `content-length` (blob-put-v1) and `downloadUrl` (download-url-response-v1) | exit 1, `breaking_consumers: [MSGR-5.14-ANDROID]`; details: `field 'contentLength': producer serializes it as 'content_length' but the consumer decodes 'contentLength'`, `field 'uploadUrl': … 'upload_url' …`, `requires field(s) ['content-length'] absent`, `requires field(s) ['downloadUrl'] absent` |
| red-pointer `msgr-5-4-android.yaml` `9896e384546e28d82b15f0a87dbd50d4d57a7b4e1c7be5d8a431109f17d61a7e` | attachment-pointer `contentType` nullable: true (nullable boundary); content-document-attachment `timestamp` optional: true (optional boundary) | exit 1, `breaking_consumers: [MSGR-5.14-ANDROID, MSGR-5.5-IOS]`; `MSGR-5.14-ANDROID: field 'contentType': producer may emit null but the consumer cannot decode null` (MSGR-5.5-IOS asserts no nullability, so only this ticket breaks on it), `MSGR-5.14-ANDROID: field 'timestamp': producer may omit it but the consumer requires it present` (and the same for MSGR-5.5-IOS) |
| red-aead `msgr-5-5-ios.yaml` `489e488ee74e41ca22573901b41ff1477114074bed631e4bbd1db09cbe085db5` | required-field removal `vector` (chunked-aead-v1) | exit 1, `breaking_consumers: [MSGR-5.14-ANDROID]`, `requires field(s) ['vector'] absent from the proposed contract` |

No enum facts exist on any of the seven names, so there is no enum boundary to exercise.

Revalidation (2026-10-28): the store's three producer records were unchanged since these runs (mtimes before the
candidate's last write), and the worktree candidate was unchanged since it was copied into the isolated cases. The
current candidate and the store's `msgr-1-15-server.yaml` were copied into `green` again, and all six runs
(green x3, red-server, red-pointer, red-aead) gave the same exit codes and the same `breaking_consumers`/details as
above. Rerun `:core`/`:app` targeted tests (phase `gif-targeted`): AttachmentSendTest 7, ExpiryWorkerTest 6,
AttachmentPointerGifTest 3, AttachmentCipherTest 13, ContentSchemaVectorsTest 8, PrepareRouteTest 4,
ImageSignatureTest 4, AttachmentBubbleKindTest 7 (plus the other `attachments.*` classes), 0 failures. The test
sources of `:core`, `:app` unit and `:app` androidTest all compile.

### Unverifiable — exit 2, never a pass

| Case | Mutation | Output |
| --- | --- | --- |
| unverifiable, candidate `6b062727cc0028ce160302e4533ead204d625d192a62c1155a932f8f4be8e91d` | the consumer asserts `wire.keyBytes` on chunked-aead-v1, whose producer publishes no wire block | `… MSGR-5.5-IOS --json`: exit 2, `error: true`, `chunked-aead-v1: could not run — unverifiable wire assertion(s) … MSGR-5.14-ANDROID: field 'keyBytes': the consumer asserts wire facts the producer publishes none for` |

This is why the committed record asserts no wire facts for chunked-aead-v1.

### What the mock checker does not prove

Field names and wire facts only. Schema bytes, nesting, base64 lengths, the chunked-AEAD construction and the
relay's ciphertext-only property are proven by the production tests: `AttachmentCipherTest` (contract vector),
`ContentSchemaVectorsTest` (docs/content-schema.md), `AttachmentSendTest` (above). `spec.path` under mock does not
execute the referenced schema.

### Publication

Still not run by the implementer (round 2 included): `--publish` writes the instance store
(`subprojects/boards/MSGR/contracts/`), which is outside this worktree and outside the implementer's write scope, and
the lane runs its Contracts phase after Acceptance. So the publish/read-back clause of AC6 can only be met by the
lane, not by anything committed here. The lane's Contracts phase gates and publishes the worktree proposal through
`contract_gate.py --publish` (the implementer never writes the instance store). The publish and its read-back of
`subprojects/boards/MSGR/contracts/msgr-5-14-android.yaml` against the candidate sha256 above remain pending. As a
consumer-only record its publication registers MSGR-5.14-ANDROID as a consumer of the seven names; it is not a
producer and claims no live downstream coverage. Jira Blocks links (Blocked By MSGR-1.15-SERVER) remain the
merge-order prerequisite.
