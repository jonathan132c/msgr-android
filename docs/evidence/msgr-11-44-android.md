# MSGR-11.44-ANDROID — implementation evidence

Ticket: the one review nit left from MSGR-5.12-ANDROID, `ConversationRoute.kt:487`. The ticket text is cut off:

> Leaving the conversation with a generated but unsent preview leaves its encrypted thumbnail upload file on disk:
> rememberPreviewController (lines 479-502) creates the PreviewController with remember(conversationId), but

The completed reading, checked against the code: nothing discards a `PreviewDraft.Loaded`'s `PreparedThumbnail` when
the composition that remembers the controller goes away. That happens on Back, on navigating away, and when the
`conversationId` key changes. Every other path that drops a Loaded preview already hands its thumbnail to `discard`
(`update()` on a draft change or previews off, `takeForSend` when the send goes text only, a stale generate's result).
Leaving the route was the one gap, so the encrypted upload stayed in `filesDir/attachments/outbox`. If the source
review meant something else, the PR description states this reading so a reviewer can say so.

## What changed

- `ui/conversation/PreviewController.kt`: new `release()`.
  - If the draft is Loaded, its thumbnail (when there is one) goes to `discard`.
  - `generation` is bumped. A generate still running when the route leaves lands in the existing stale branch of
    `generate()`, and its thumbnail is discarded there.
  - The draft goes back to `NoUrl`.
  - `takeForSend`, `update`, `setEnabled`, `generate` and `remove` are unchanged. A thumbnail that `takeForSend`
    handed to the send belongs to the sender, and `release()` never sees it: the draft is already `NoUrl` by then.
- `ui/conversation/ConversationRoute.kt`, `rememberPreviewController`: `DisposableEffect(controller) { onDispose {
  controller.release() } }`. It is keyed on the controller instance, so it fires when the route leaves the
  composition and when `conversationId` changes. It does not fire on recomposition. The `discard` lambda reads the
  runtime through `rememberUpdatedState`, which still holds the last runtime at dispose. `release()` is synchronous,
  so the cancelled composition scope does not matter.
- Not touched: `LinkPreviewRuntime` (including its `NonCancellable` self-discard for a caller gone mid-generate),
  `AttachmentRuntime`, `EncryptedAttachmentStore`.
- Test-only: `LinkPreviewRoundTripTest`'s private `LinkedSite` and `PublicResolver` moved, unchanged in behavior, to
  `androidTest/.../LinkPreviewSiteSupport.kt` as `LinkPreviewSite` and `PublicPreviewResolver`. The new route test
  reuses the same linked site. `LinkPreviewRoundTripTest`'s tests are unchanged.

Out of scope: a process killed with an unsent Loaded draft still leaves the file, because no dispose runs. Outbox
files are swept only when their send is over (MSGR-11.22). A startup sweep would be a separate ticket.

## Tests

- `PreviewControllerTest` (:app JVM, JUnit 5). The existing seven tests are unchanged and are the no-behavior-change
  pins. Four new tests:
  - `release discards an unsent loaded thumbnail and leaves no preview`: the fix.
  - `a generate that lands after release is dropped and its thumbnail discarded`: the generation bump.
  - `release after the send discards nothing - the sent thumbnail is the sender's`: the handover boundary.
  - `release with nothing loaded discards nothing`: NoUrl, Available and Failed.
- `ConversationPreviewDisposeTest` (new, instrumented, JUnit 4). This is the signal pin: it shows that the dispose
  really reaches `release()` and that the file really leaves the disk. `ConversationRoute` runs over the real msgr.db
  and messaging runtime. "Generate preview" goes through `LinkPreviewRuntime.testSeams` to a local TLS site, and the
  thumbnail is re-encoded, encrypted and uploaded to the relay stand-in. The test waits for the Loaded card, the blob
  and exactly one file in `filesDir/attachments/outbox`. Then:
  - `leavingTheConversationDeletesAnUnsentPreviewThumbnail`: the route leaves the composition.
  - `switchingToAnotherConversationDeletesTheUnsentPreviewThumbnail`: the same route switches `conversationId`.
  Each waits, bounded, on the outbox directory to empty and fails naming the files left.

## Commands and results

All runs went through the canonical lifecycle runner
(`python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace <worktree> --cwd <worktree> --mode read --phase <phase> --timeout <s> --resource device -- <command>`).

Device runs used the Gradle managed device the lane's gate uses (`mediumPhoneApi35`: Android 15, API 35, booted
headless by Gradle for the run), on a macOS Apple-silicon host.

### 1. Pre-fix — RED

The new tests and `release()` as an EMPTY seam were in place, with no `DisposableEffect` in the route. That is the
code as reviewed plus one method that does nothing.

Phase `msgr-11-44-jvm-prefix-red`:

```
./gradlew :app:testDebugUnitTest --tests app.msgr.android.ui.conversation.PreviewControllerTest --console=plain
```

Result: 11 tests, 2 failed, `BUILD FAILED`, Gradle exit 1.

| Test | Result |
| --- | --- |
| release discards an unsent loaded thumbnail and leaves no preview | failed: `the unsent thumbnail left behind ==> expected: <[PreparedThumbnail(bytes=1)]> but was: <[]>` |
| a generate that lands after release is dropped and its thumbnail discarded | failed: `the released draft took the late preview ==> expected: <NoUrl> but was: <Loaded(url=https://example.org/agenda, …, thumbnail=PreparedThumbnail(bytes=1))>` |
| release after the send discards nothing - the sent thumbnail is the sender's | passed (control) |
| release with nothing loaded discards nothing | passed (control) |
| the seven existing tests | passed |

Phase `msgr-11-44-connected-prefix-red`:

```
./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationPreviewDisposeTest --console=plain
```

Result: 2 tests, 2 failed, `BUILD FAILED`, Gradle exit 1. In both, Generate really ran and uploaded the thumbnail
(the test waited for the card, the blob and the outbox file before leaving), and the file was still there after the
leave:

| Test | Result |
| --- | --- |
| leavingTheConversationDeletesAnUnsentPreviewThumbnail | failed: `outbox files after the route left the composition expected:<[]> but was:<[outbox/fa25ac47-922b-486b-aceb-67a39b86d7be]>` |
| switchingToAnotherConversationDeletesTheUnsentPreviewThumbnail | failed: `outbox files after the route switched conversation expected:<[]> but was:<[outbox/7a9c2687-e67d-4132-bc94-dd7b2e536ccf]>` |

The defect is reproduced on the device: the encrypted upload of an unsent preview stays on disk after leaving.

### 2. Post-fix

Phase `msgr-11-44-jvm-postfix`, after `release()` and the route's `DisposableEffect`:

```
./gradlew --continue :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:ktlintCheck :app:detekt :app:testDebugUnitTest --tests app.msgr.android.ui.conversation.PreviewControllerTest --console=plain
```

Result: `BUILD SUCCESSFUL`, exit 0. `PreviewControllerTest` ran 11 tests with 0 failures. Both test source sets
compiled, and ktlint and detekt were clean. An earlier run of the same phase failed in detekt on a KDoc line over the
length limit in `ConversationRoute.kt`. The line was rewrapped, and the run above is after that.

Phase `msgr-11-44-connected-postfix`:

```
./gradlew :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.ConversationPreviewDisposeTest,app.msgr.android.LinkPreviewRoundTripTest,app.msgr.android.ConversationRouteTest,app.msgr.android.ConversationScreenTest --console=plain
```

Result: 24 tests, 0 failed, 0 skipped, `BUILD SUCCESSFUL`, Gradle exit 0.

| Suite | Passed | What it pins |
| --- | --- | --- |
| ConversationPreviewDisposeTest | 2/2 | the fix, on the real route and disk |
| LinkPreviewRoundTripTest | 3/3 | Generate → encrypted send with the thumbnail kept → received card; Remove and previews-off send text only (also proves the moved `LinkPreviewSite` behaves as before) |
| ConversationRouteTest | 2/2 | the route opens under FLAG_SECURE; another conversation's message does not move the open one |
| ConversationScreenTest | 17/17 | the conversation screen's send, receive, scroll, retry, quote and voice behavior |

### 3. The gate

The full `./gradlew build check` is the lane's own Gate step, and it was not run here. The checks above cover the
touched module's compile (main, unit test and androidTest), ktlint, detekt and the affected tests.
