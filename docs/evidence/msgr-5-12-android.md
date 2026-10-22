# MSGR-5.12-ANDROID — implementation evidence

Ticket: opt-in link previews generated on the SENDER's device, carried inside the encrypted content document, rendered
by the receiver without contacting the linked site. Paired with MSGR-5.13-IOS (same `linkPreview` field order,
`docs/content-schema.md` vectors and `docs/link-preview-fixture.json`).

## Decisions recorded here

- **Default.** Privacy → "Link previews" (`link_previews`) defaults to **on**. On only *offers* "Generate preview" for
  a draft's first https link; nothing is fetched until the user taps it for that draft. Off: nothing is offered or
  fetched. Previews are offered in 1:1 chats only; group texts carry none (a received group text's preview is ignored).
- **Wire placement.** `linkPreview` is written after `mentions` and before `profileKey` (`profileKey` stays last).
  An invalid preview is dropped, never Unsupported.
- **Storage.** migration 0013 `message_link_previews` (url, title, description, image_index); the thumbnail is an
  ordinary `attachments` row of the text, so download (digest before decrypt), Ready/Failed, expiry (files then rows)
  and deletion are the MSGR-5.4 lifecycle unchanged.
- **Backups.** The MSGR-9.2/9.3 archive contract is unchanged: previews and their thumbnails are not archived (a
  restored text renders without a card). `BackupScan`/`BackupArchive` filter the thumbnail out of a text's record.
- **Edits.** `edit` carries no preview; a card is drawn only while its url is still one of the body's links, so an edit
  that removes the link removes the card.
- **DNS rebinding.** The fetcher checks every hop's resolved addresses before requesting it, and `PreviewHttp` checks
  again in the `Dns` OkHttp connects with, so a socket only opens to an address the policy allowed.
- **Shared fixture location.** `docs/link-preview-fixture.json` (not under `contracts/`, which holds one wire record
  per ticket); the wire record is `contracts/msgr-5-12-android.yaml`.

## Proof map

| AC clause | Test (layer) |
| --- | --- |
| Generate only on explicit tap; off/removed fetch nothing | `PreviewControllerTest` (:app JVM, recording site under the real generator), `PreviewDraftsTest`, `LinkPreviewComposerTest` (instrumented) |
| https only, ≤3 redirects re-validated, private addresses refused, 10 s, 1 MiB / 5 MiB caps, typed failures | `LinkPreviewFetcherTest` (:core JVM) |
| Metadata inert | `HtmlMetaTest` (:core JVM) |
| Send never blocked; failed/loading → text only | `PreviewControllerTest`, `LinkPreviewMessagingTest`, `LinkPreviewComposerTest` |
| url must be in the body | `LinkPreviewsTest`, `LinkPreviewMessagingTest`, `LinkPreviewReceiveTest` |
| Relay sees ciphertext only; receiver makes zero requests to the linked site | `LinkPreviewMessagingTest` (FakeRelay call log), `LinkPreviewReceiveTest` (recording site server + MailboxServer log) |
| Received card renders from stored rows after a restart; tap opens the url | `LinkPreviewReceiveTest` (instrumented: real drain, decrypt, msgr.db reopen) |
| ONE UI flow: Generate on the draft → real encrypted send → received card (host/title/description/thumbnail) after a restart, tap opens the url, text intact; the production composer wiring (route → PreviewController → LinkPreviewRuntime → MessagingRuntime.send with the preview) so a disconnected renderer cannot pass | `LinkPreviewRoundTripTest` (instrumented: `ConversationRoute` over the real runtime; Generate fetches a recording TLS site via `LinkPreviewRuntime.testSeams`, the thumbnail is uploaded to the relay stand-in; the peer decrypts the real PUT with its own PQXDH session and sends the same preview back; the drain decrypts it, the thumbnail downloads from the relay; route torn down + msgr.db closed, then recomposed; the site saw only Generate's two requests). Also route-level: Remove preview and previews-off send text only and fetch nothing |
| Paired fixture decodes; old/unknown-field compatibility | `LinkPreviewFixtureTest`, `LinkPreviewJsonTest`, `ContentSchemaVectorsTest` |
| Expiry/deletion clear preview content | `LinkPreviewStoreContractTest` (in-memory + SQLCipher subclasses) |

## Runs

Every command ran through the canonical `test_lifecycle.py run ... --resource device` wrapper from the worktree root,
on the macOS host JVM (JDK 17 toolchain), 2026-10-20.

1. `./gradlew :core:compileTestKotlin :core:test --tests 'app.msgr.core.content.*' --tests 'app.msgr.core.conversation.*'
   --tests 'app.msgr.core.previews.*' --tests 'app.msgr.core.messaging.*' --tests 'app.msgr.core.db.*'
   --tests 'app.msgr.core.backup.*' --tests 'app.msgr.core.settings.*'` — first run red at compile
   (`PreviewTransport.kt` redundant `else`, fixed); second run 374 tests, 1 failed:
   `SchemaMigratorTest."the shipped migration list is contiguous and creates every shipped table"` (it listed tables up
   to 0012; updated for 0013). Every new suite green on that run: `LinkPreviewJsonTest`, `LinkPreviewFixtureTest`,
   `ContentSchemaVectorsTest` (incl. the three new canonical vectors' byte counts and the two decode-to-text vectors),
   `LinkPreviewsTest`, `LinkPreviewFetcherTest`, `HtmlMetaTest`, `PreviewDraftsTest`, `LinkPreviewMessagingTest` (9),
   `InMemoryLinkPreviewStoreContractTest` (4), `MsgrMigrationsTest`; the unchanged regressions in the same packages
   (`MessageLinksTest`, `TwoPartyMessagingTest`, `SelfSyncSendTest`, `OutboxBackoffTest`, `DisappearingMessagesTest`,
   `ExpiryWorkerTest`, the in-memory store contracts, `BackupArchiveTest`, `BackupSchemaVectorsTest`, the old content
   vectors) stayed green.
2. `./gradlew :core:ktlintFormat :app:ktlintFormat :core:test :core:detekt :core:ktlintCheck
   :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:testDebugUnitTest --tests
   'app.msgr.android.ui.conversation.*' :app:detekt :app:ktlintCheck :app:lintDebug --continue` — everything compiled
   (main, JVM tests and androidTest of both modules), all :core tests and `PreviewControllerTest` (7) green; red only in
   detekt (MaxLineLength where ktlintFormat had joined expression bodies, one ReturnCount, one
   LoopWithTooManyJumpStatements, ConversationRoute's cyclomatic complexity, TextBubble's length, AttachmentRuntime's
   function count) — each fixed in code, not baselined.
3. The same command again — green except `:app:detekt` (ConversationRoute.kt reached 11 functions, TooManyFunctions);
   `previewBody` moved to `PreviewController.kt`. `PreviewHttpTest` (3) green.
4. Mutation proof of the receive/send gate: `LinkPreviewRows.accepted` changed to also keep a preview whenever the body
   is non-empty, then `./gradlew :core:test --tests 'app.msgr.core.messaging.LinkPreviewMessagingTest'` — 9 tests, 3
   red ("a preview whose url is not in the body is dropped and nothing is downloaded", "the url must match a body link
   exactly - another case or a trailing dot is dropped", "the sender never sends a preview for a link its own body does
   not hold"). The mutation was reverted before run 5. The same run's `:app:detekt` (which also scans test sources)
   flagged three over-long lines in `PreviewControllerTest`; rewrapped.
5. After the revert: `./gradlew :core:test :core:detekt :core:ktlintCheck :app:testDebugUnitTest --tests
   'app.msgr.android.ui.conversation.*' --tests 'app.msgr.android.net.*' :app:compileDebugAndroidTestKotlin
   :app:detekt :app:ktlintCheck --continue` — exit 0: every :core test (incl. `LinkPreviewMessagingTest` 9/9),
   `PreviewControllerTest` and `PreviewHttpTest` green, androidTest compiled, detekt and ktlint clean on both modules.

Acceptance repair round: `LinkPreviewRoundTripTest` added (AC1 and AC4's composer clause); `MailboxServer` gained
pluggable extra routes + `url()`, and `Peer` a served key bundle (`keysJson`) and `open` (decrypts what the app PUT).
That round ended before its androidTest compile went green: `:app:compileDebugAndroidTestKotlin` failed on two
`in blobs` checks over a `ConcurrentHashMap` (Kotlin's KT-18053 `contains` = `containsValue` error, which would also
have made the "thumbnail was uploaded" assertion check the wrong thing) and `:app:ktlintAndroidTestSourceSetCheck`
on four `function-signature` findings. The resumed round replaced both with `containsKey` and gave the four helpers
block bodies (joining them would break detekt's MaxLineLength).

6. `./gradlew :core:compileTestKotlin :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin
   :app:ktlintAndroidTestSourceSetCheck :app:detekt` — exit 0 (every test source set of both modules compiles).
7. `./gradlew mediumPhoneApi35DebugAndroidTest
   -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.LinkPreviewRoundTripTest` (Gradle managed
   device mediumPhoneApi35, API 35) — 3 tests, 1 RED: the removed-preview and previews-off flows passed, and the full
   round trip got through Generate (site saw exactly the page + thumbnail), the encrypted send (the peer decrypted the
   preview and its pointer), the drain and the thumbnail download, then failed after the restart at
   `awaitUnmerged(previewImage(...))` (line 198): no thumbnail on the re-composed route. Cause: the route reads its
   rows (MessageDao) before `Messaging.get` has rebuilt the runtime for the reopened msgr.db, so the first
   `AttachmentImages.load` found no store and returned null, and the bubble's `produceState` (keyed on message id and
   index only) never loaded again. A real defect, not a test artifact: any cold open of a chat could lose its
   thumbnails (and photos) the same way. Fix: `AttachmentController.imagesOnceReady(runtime != null)` gives the
   screen `AttachmentImages.None` until the runtime exists, and `PreviewImage` / `Photo` key their load on the loader
   too, so the switch to the real loader loads again.
8. `./gradlew :app:compileDebugUnitTestKotlin :app:ktlintCheck :app:detekt mediumPhoneApi35DebugAndroidTest
   -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.LinkPreviewRoundTripTest --continue` — exit 0:
   ktlint and detekt clean, `LinkPreviewRoundTripTest` 3/3 green on mediumPhoneApi35 (the round trip incl. both cards'
   thumbnails, host, title, description and body after the restart, the received card's tap opening the url, the
   linked site seeing only Generate's two requests, no preview plaintext on the relay).

Run individually on the managed device: `LinkPreviewRoundTripTest` (runs 7-8). The other instrumented suites
(`LinkPreviewReceiveTest`, `LinkPreviewComposerTest`, `PrivacyLinkPreviewsTest`, `SqlLinkPreviewStoreContractTest`)
ran in the first gate's `mediumPhoneApi35DebugAndroidTest` phase (exit 0) and run again in the next gate. `:app:lintDebug` last ran
in run 2 (green); the APK assembly is left to the full gate.
