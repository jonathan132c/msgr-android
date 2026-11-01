# MSGR-11.68-ANDROID — implementation evidence

Fast follow for MSGR-5.14-ANDROID (GIF attachments, PR #72): six review nits. AC1: each nit is addressed in the diff
or declined in the PR description with a reason. AC2: the gate passes and nothing beyond the six nits changes.

All six are **addressed in the diff**; none is declined. Every command below ran through the canonical lifecycle
wrapper (`python3 .claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode read --phase
<phase> --resource build|device -- <command>`). The red-first step for nits 1, 3 and 4 first extracted the code under
test behind a JVM seam with its old behaviour unchanged (`GifSource.of` = the picked bytes; `GifLoads` with no bound;
`GifAutoplay.begin` = an unconditional `start()`), ran the new tests red against it, then made the fix.

## Nit 1 — a GIF's comment and XMP blocks reached the recipient (PrepareRoute.kt:28)

Before: `AttachmentRuntime.prepare` sent a GIF byte for byte (`GifSource` delegated to the picked file), so Comment
Extensions and Application Extensions such as XMP (`XMP DataXMP`) were uploaded as they were.

Change:
- `:core` `attachments/GifSanitizer.kt` (new): a streaming structural copy of the GIF block grammar — never decodes or
  re-encodes pixels. Kept: header, logical screen descriptor + global color table, every image (descriptor, local
  color table, LZW data), Graphic Control and Plain Text extensions, and the NETSCAPE2.0 / ANIMEXTS1.0 loop block.
  Dropped: Comment extensions, every other Application Extension (XMP, ICC, vendor), unknown extensions, bytes after
  the trailer. A missing trailer is appended; a stream that is not a GIF or ends inside a block throws IOException,
  so the send fails like any unreadable attachment rather than going out unstripped. At most one block (≤ 768 bytes)
  is held at a time. No `readNBytes` (Android has it only from API 33).
- `:app` `attachments/GifSource.kt` (moved out of AttachmentRuntime): `open()` reads through `GifSanitizer.strip`;
  still image/gif, file name kept. The provider's size stays the uploader's hint (it records the bytes it actually
  read as the pointer's size, AttachmentUploader.encryptTo). PrepareRoute's KDoc "known limit" is replaced.

Tests: `GifSanitizerTest` (core, new: clean GIF byte-identical; comment + XMP + ICC dropped and the result equals the
clean GIF; local color table + plain text kept, tail dropped; trailer appended; JPEG / truncated / unknown block
refused; close propagates) and `GifSourceTest` (app JVM, the uploaded bytes).

## Nit 2 — isGif ignored case, isImage did not (Content.kt:278)

Change: `AttachmentPointer.isImage` is `contentType.startsWith("image/", ignoreCase = true)`, so `isGif` implies
`isImage` and an `Image/GIF` pointer gets every photo rule. Test: `AttachmentPointerGifTest` `isImage ignores case
like isGif, so every GIF is an image`.

## Nit 3 — unbounded concurrent whole-file GIF loads (AttachmentController.kt:135)

Change: `ui/conversation/GifLoads.kt` (new) runs each GIF's read + decode under a `kotlinx.coroutines.sync.Semaphore`
of `MAX_CONCURRENT = 2` per conversation screen; AttachmentController's `gifs` goes through it (the read itself is
the unchanged `readPlaintext(..., MAX_GIF_BYTES)` with the same error handling, moved to `readGif`). The permit
covers the read and the decode, so at most two whole GIFs are being buffered/decoded at once; a GIF that is already
playing holds its own bytes as before (no cache was added — AC2).

Test: `GifLoadsTest` — eight loads on a single-threaded event loop with `io = Dispatchers.Unconfined`, each read held
open by its own `CompletableDeferred` gate: the number in flight is counted when every load has run to its first wait
(no sleep), the peak is recorded over the whole run, and all eight finish `Playing` once the gates are released one
by one (bounded by a 5 s `withTimeout`). A second case: failed reads release their permits.

## Nit 4 — GIFs ignored "Remove animations" (GifPainter.kt:74)

Change: `GifPainter(drawable, motionEnabled)`; `onRemembered` calls `GifAutoplay.begin(animatable, motionEnabled)`,
which starts the animation only when motion is enabled — otherwise the first frame stays still. GifBubble passes the
repo's existing `rememberMotionEnabled()` (TypingIndicator.kt, MSGR-3.16: animator duration scale ≠ 0, re-read on a
settings change) and keys the painter on it, so turning the setting on while a GIF is shown stops it (the old
painter's `onForgotten` stop) and turning it off starts it.

Test: `GifAutoplayTest` over a recording `Animatable` — with motion off `start()` is never called (and no
start-then-stop either), with motion on exactly once; the API 26-27 still frame (no Animatable) is left alone.
The composable wiring itself (`rememberMotionEnabled()` → `GifPainter`) is not covered by an instrumented test in
this round; it reuses the MSGR-3.16 helper that ConversationTypingTest proves against a real animator scale of 0.

## Nit 5 — committed receipts exposed absolute local paths (run-receipts.result.json:1)

Change: `run-receipts.result.json` and `green-msgr-1-15-server.result.json` (the same leak) have `logs.stderr` /
`logs.stdout` as `<lifecycle-logs>/<runId>/…` and `workspace` as `<worktree>`; every other field (commandKey,
fingerprints, exitCode, outcome, timings, runId) is byte-identical and both still parse as JSON.

## Nit 6 — the evidence script ran an out-of-repo engine unchecked (run-receipts.sh:13)

Change: `ENGINE` may be set by the caller, else the kit-relative default; if the file is not there the script prints
`contract_gate.py not found at <path> — …` on stderr and exits 2 before hashing or running anything. Behaviour with the
engine present is unchanged.

## Results

### Pre-fix reds (nits 1-4)

The worktree was snapshotted to `/tmp/msgr-1168-red` with the four tests written and the code under test only
extracted (old behaviour), then:

```
python3 .claude/hooks/test_lifecycle.py run --workspace /tmp/msgr-1168-red --cwd /tmp/msgr-1168-red --mode read \
  --phase prefix-red --timeout 3000 --resource build -- ./gradlew :core:test \
  --tests app.msgr.core.content.AttachmentPointerGifTest --tests app.msgr.core.attachments.GifSanitizerTest \
  :app:testDebugUnitTest --tests app.msgr.android.attachments.GifSourceTest \
  --tests app.msgr.android.ui.conversation.GifLoadsTest --tests app.msgr.android.ui.conversation.GifAutoplayTest \
  --continue --console=plain
```

`BUILD FAILED` with exactly the four expected reds (`:core` 10 tests / 1 failed — the new GifSanitizerTest cases are
green, being a new file; `:app` 7 tests / 3 failed):
- nit 2: `AttachmentPointerGifTest > isImage ignores case like isGif, so every GIF is an image()` —
  `isImage of Image/GIF ==> expected: <true> but was: <false>`.
- nit 1: `GifSourceTest > a picked GIF's comment and XMP blocks are not in the bytes that are uploaded()` —
  `XMP application extension uploaded: 165 bytes ==> expected: <true> but was: <false>`.
- nit 3: `GifLoadsTest > no more than MAX_CONCURRENT GIF reads are in flight, and every load still completes()` —
  `reads in flight with 8 GIF bubbles composed and none finished ==> expected: <2> but was: <8>`.
- nit 4: `GifAutoplayTest > with Remove animations on, a GIF is never started and shows its first frame()` —
  `start() calls with the animator duration scale at 0 ==> expected: <0> but was: <1>`.

### Nits 5 and 6

Lifecycle phase `nit6-engine-missing` (`--resource device`, `bash -c` from the worktree): the HEAD script
(`git show HEAD:…/run-receipts.sh`) and the fixed one were each run from `/tmp/msgr-11-68-nit6`, where the kit-relative
engine path does not resolve.
- Pre-fix: ran on regardless — every `cd build/contract-isolation/…` failed, python3 was invoked eight times on a
  missing `contract_gate.py` (`can't open file …/.claude/skills/run-ticket-lane/engine/contract_gate.py`), each run
  then reported `exit=2 … -> unexpected-exit`/`consumer-not-named`, `overall: FAIL`, exit 1 — an engine that is not
  there was indistinguishable from a contract failure.
- Post-fix: one line, `contract_gate.py not found at ../../../../.claude/skills/run-ticket-lane/engine/contract_gate.py
  — run from the worktree root inside a gantry checkout, or set ENGINE`, exit 2, nothing run.
- Receipts: before the change `rg -l /Users/ docs/evidence/msgr-5-14-android-receipts` listed
  `run-receipts.result.json` and `green-msgr-1-15-server.result.json`; after it the same scan matches nothing (exit 1),
  and both files still load with `json.load` (`json ok`).

### Post-fix (worktree)

Phase `postfix-green` (`--resource device`): `./gradlew :core:test :core:detekt :core:ktlintCheck
:app:testDebugUnitTest :app:detekt :app:ktlintCheck :app:lintDebug :app:compileDebugAndroidTestKotlin --continue`.
Every test task, `:app:lintDebug` (warnings as errors) and the instrumented-test compile passed; three style findings
in this diff failed it (ktlint body-expression wrap in GifSanitizerTest, detekt ReturnCount on
`GifSanitizer.ChunkStream.read`, detekt MaxLineLength in an AttachmentRuntime KDoc) and were fixed.

Phase `postfix-lint-2`: `./gradlew :core:test :core:detekt :core:ktlintCheck :app:testDebugUnitTest :app:detekt
:app:ktlintCheck :app:compileDebugUnitTestKotlin --continue` — `BUILD SUCCESSFUL`. The new and changed suites:
GifSanitizerTest 6/6, AttachmentPointerGifTest 4/4, GifSourceTest 2/2, GifLoadsTest 2/2, GifAutoplayTest 3/3, with
the MSGR-5.14 suites unchanged and green (PrepareRouteTest 4/4, AttachmentBubbleKindTest 7/7, ImageSignatureTest 4/4).

Not run in this round: the full gate (`./gradlew build check`, the lane's Gate step) and any instrumented test —
there is no instrumented test for these nits, and MSGR-5.14's deferred real-device GIF playback check in
docs/manual-tests.md stays pending (nothing here discharges it).
