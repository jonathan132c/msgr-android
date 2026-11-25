# MSGR-5.19-ANDROID — Generate the link preview automatically while composing

## Change

- `ui/conversation/PreviewController.kt`: a draft in `PreviewDraft.Available` with Link previews on schedules an
  automatic `generate()` behind the `debounce` constructor seam (default `delay(AUTO_GENERATE_DEBOUNCE_MS)`, 400 ms).
  Every text change, or the preference reading on, while Available restarts the wait (trailing edge: one fetch per
  typing burst). The wait's end re-checks the draft, and a remove, the preference turning off, the link leaving the
  draft, `takeForSend` and `release` cancel it. `Removed` and `Failed` never schedule: a removed preview is not fetched
  again while its link stays first in the draft (the existing `PreviewDrafts.onDraftChanged` rule), and a failure is
  retried only by the chip's "Try again".
- `ui/conversation/LinkPreviewChip.kt`: the "Generate preview" control is gone; an offered draft shows its host until
  the automatic generate starts. `ConversationTags.PREVIEW_GENERATE` now tags only the Failed state's "Try again".
  String `conversation_preview_generate` removed, `conversation_preview_generate_for` replaced by
  `conversation_preview_retry_for`.
- `ui/conversation/ConversationRoute.kt` (one line, no growth): `onComposerChange` hands the controller
  `previewBody(composer, text)`, so while editing a message (an edit carries no preview) the text never offers or
  auto-generates one — before this ticket an edit's link only offered the button.
- :core `PreviewDraft` KDoc only — no transition changed. The receive side (MessageReceiver, LinkPreviews.matchesBody,
  PreviewCard from stored rows) is untouched.

## Pre-fix reds (signal before the diff)

The new `PreviewControllerTest` cases were run against the controller with only the `debounce` parameter added (no
behaviour):

```
python3 <kit>/.claude/hooks/test_lifecycle.py run --workspace android-msgr-5-19-android --cwd <worktree> \
  --mode mutate --phase app-jvm-prefix --timeout 1800 --resource build -- \
  ./gradlew :app:testDebugUnitTest --tests app.msgr.android.ui.conversation.PreviewControllerTest --console=plain
```

19 tests, 7 failed: typing fetches once the window elapses; keystrokes coalesce to one request; previews turned on
after typing fetch; previews off fetch nothing AND turning them on does (the pref-off check's paired signal); a
removed automatic preview is not fetched again (its leading automatic fetch); Remove inside the window (no wait was
scheduled); a failure is not auto-retried (no automatic first attempt). The one green, "sending or leaving inside the
window fetches nothing", is a refusal and is expected green before the change; it is pinned by its red siblings.

## Post-fix results

Run through the lifecycle wrapper (`--resource build`), 2026-11-25:

- `./gradlew :app:testDebugUnitTest --tests app.msgr.android.ui.conversation.PreviewControllerTest`: 19 tests,
  0 failures.
- `./gradlew :core:test --tests "app.msgr.core.previews.*" --tests app.msgr.core.conversation.LinkPreviewsTest
  --tests "app.msgr.core.settings.*"`: green.
- `./gradlew :core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck :app:lintDebug :core:compileTestKotlin
  :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin`: green.
- KDoc that still described the tap-only fetch (`Settings` link_previews, `Composer`, `PrivacyActions`,
  `LinkPreviewFetcher`) now names the setting as the consent gate for the automatic generate.

The instrumented proofs are left to the lane's Gate and Acceptance phases:

- AC1: instrumented `LinkPreviewComposerTest` (no `PREVIEW_GENERATE` node for Available/Loaded; Try again for Failed)
  and `LinkPreviewRoundTripTest.aGeneratedPreviewIsSentEncryptedAndTheReceivedCardRendersAfterARestart` (typing only,
  no tap, waits on the Loaded title node).
- AC2: app JVM `PreviewControllerTest` (pref-off zero site requests paired with its pref-on twin) and the route-level
  `LinkPreviewRoundTripTest.withLinkPreviewsOffTheComposerOffersNothingAndSendsTextOnly`.
- AC3: app JVM `PreviewControllerTest` (removed after the automatic fetch; Remove inside the window) and
  `LinkPreviewRoundTripTest.aRemovedAutomaticPreviewIsNotFetchedAgainAndSendsTextOnly`.
- AC4 (no behaviour change): `./gradlew :core:test` (LinkPreviewsTest, LinkPreviewMessagingTest,
  LinkPreviewFetcherTest, PreviewDraftsTest, LinkPreviewFixtureTest), instrumented LinkPreviewReceiveTest and the
  round trip's receive half; `ConversationPreviewDisposeTest` (MSGR-11.44) now reaches Loaded through the automatic
  generate with its outbox assertion unchanged.
