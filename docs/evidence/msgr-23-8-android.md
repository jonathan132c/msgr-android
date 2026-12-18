# MSGR-23.8-ANDROID — New story (the send side)

Design of record: design/msgr/StoryCompose.dc.html (read in full: header and tabs, 440 dp canvas, Aa and link buttons,
six swatches, Send to card, footer and Post). Every value is in `ui/theme/StoryComposeDimens.kt`.

## Decisions

- **One send path.** `:core` `StoryPublisher` is the only code that sends a story. A 1:1 audience goes through
  `ContentSender` (MessageSender tags the envelope `story` and repairs one 409/410); a group goes through `GroupStorySend`
  once (`GroupRuntime.sendStory` -> `GroupSender.send`, which now tags a `Content.Story` item `story`; receivers route a
  group envelope by its groupId, never by the tag). `StoryPublishing` is a thin app adapter.
- **Audience is re-derived at send time** (`StoryAudience.directPeers`): a custom list's acis are never trusted, so an aci
  blocked or turned into a request after the list was saved is dropped, and so is this account.
- **30 s boundary.** `videoAccepted` rounds the container's duration to whole seconds, half down, and accepts at most 30:
  30_000 and 30_500 ms pass, 30_501 and 31_000 ms are refused; an unknown or empty duration is refused. A retriever
  reports a few ms more than the encoded length, which is why a stated tolerance exists at all.
- **The custom-list picker is shown over the composer**, not as its own route, so the typed text survives (a nav
  destination would drop the composer's remembered state). It offers Recent chats only: no Contacts tab and no Find
  contacts (a deviation from the plan, which reused both; AC4 needs only Recent chats).
- **Tabs are 44 dp tall** (the artboard's are about 37 dp), so the header is 50 dp rather than 48: the touch-target
  minimum wins over the artboard's pixel.
- **Group rows** appear only for an active record whose sendMessages permission admits this account, titled by the
  group's name (or its conversation's).
- **Name clash:** the plan's `attachments/StoryVideoProbe.kt` is `attachments/StoryClipDuration.kt`, because
  `StoryVideoProbe` already names the viewer's test seam in that package.
- **Photo previews** decode the same re-encoded, upright, metadata-free JPEG that is uploaded.
- **Known pre-existing gap, not changed:** a library VIDEO is uploaded as picked (only photos are re-encoded). Stripping
  a video's metadata needs a re-mux and a plaintext temp file, a fourth exception CLAUDE.md's key invariant forbids.
  Recorded in contracts/msgr-23-8-android.yaml.
- **Cross-repo residual risk:** iOS and desktop opening a `story`-tagged group envelope, and byte parity of the story-text
  vector with them, cannot be shown from this repo (msgr-server's contracts/msgr-23-1-server.yaml does list `story` for
  the group item). The story-text vector line was not changed.

## Pre-fix reds

- `GroupStorySendTest > a group story is one group send with every item typed story and the groupId in the document`:
  red against the unchanged `GroupSender.envelopeType` (the item was tagged `ciphertext`):
  `./gradlew :core:test --tests=app.msgr.core.stories.GroupStorySendTest` failed at GroupStorySendTest.kt:111 (the
  item-type assertion); green once `Content.Story -> EnvelopeType.STORY` was restored.
- The remaining behaviour sits behind new classes, so there is nothing on the base to fail. The mutants the plan names
  (My story admitting request rows, a list keeping a now-blocked aci, a reversed font cycle, `<` at the 30 s boundary,
  Post on whitespace) were NOT run in this step: only the group-tag red above was proven. Each is covered by a
  dedicated assertion (StoryAudienceTest, StoryPublishTest, StoryComposeRulesTest, StoryComposeStateTest) that was only
  seen green.

## Commands and results

All through the lane wrapper, cwd the ticket worktree.

- `./gradlew :core:test --tests=...StoryPublishTest --tests=...GroupStorySendTest --tests=...StoryComposeRulesTest
  --tests=...StoryAudienceTest --tests=...InMemoryStoryListStoreContractTest --tests=...MsgrMigrationsTest
  --tests=...SchemaMigratorTest`: green (StoryPublishTest 10, GroupStorySendTest 3, StoryAudienceTest 6,
  InMemoryStoryListStoreContractTest 9, StoryComposeRulesTest 11 cases).
- `./gradlew :core:ktlintCheck :app:ktlintCheck :core:detekt :app:detekt :app:lintDebug` green; `:app:compileDebugAndroidTestKotlin`
  green; `:app:testDebugUnitTest` / `:app:testReleaseUnitTest` for StoryComposeStateTest and StoryComposeRouteArgsTest
  green; the regressions StoryReceiveTest (15), GroupTypingTest (7), CaptureSendTest (11), ContentSchemaVectorsTest (10)
  green.
- Instrumented classes (StoryComposeScreenTest, StoryComposeFlowTest, StoryCustomListFlowTest, StoryComposeExifTest,
  StoryComposeVideoTest, SqlStoryListStoreContractTest, MyStoryCellTest) compile; they run in the lane's instrumented
  phase (receipt build/ui-selection.json), not locally by this step.

## Gate repair (instrumented phase, attempt 2)

Red, run alone (`mediumPhoneApi35DebugAndroidTest`, class filter StoryComposeExifTest + StoryComposeFlowTest): 5 of 6
failed. Three causes, each seen before its fix:

- Post's coroutine resumed off the main thread, so `onPosted`'s `popBackStack` threw "Method setCurrentState must be
  called on the main thread" (anOceanTextStory…). `StoryComposeRoute`'s post now runs on `Dispatchers.Main.immediate`,
  like AddMembersRoute.
- The tests tapped the Stories controls while StoriesRoute was still opening msgr.db (the header is drawn with no
  actions, so the tap did nothing), and tapped Post while it lay below the viewport (two chats in Send to, the failure
  line, or the keyboard). `awaitStoriesReady` waits for the enabled control (also after returning to the tab, and the
  My story card for its tap); `tapPost`, and the custom-list test's New custom list tap, scroll the control in first.
- A picked photo whose provider reports no MIME type (the tests' file Uri) was refused as an upload failure with no
  request. `StoryPublishing.prepareMedia` now lets the bytes decide too (ImageSignature, as MSGR-5.4's chat path does),
  so such a photo is re-encoded and posted.

Green after: the same filter plus StoryCustomListFlowTest, 7 of 7. StoryComposeVideoTest's 30 s case
(`StoryComposeVideoTest.kt:75`, VIDEO_PREVIEW never shown) was red in one narrow run and is not addressed here.

## Gate repair (instrumented phase, attempt 4)

Red in the gate: `StoryComposeVideoTest.aThirtySecondVideoIsKeptPreviewsMutedInALoopAndEnablesPost`, ComposeTimeoutException
at `StoryComposeVideoTest.kt:75` (waiting for VIDEO_PREVIEW). Cause: the test, not the screen. The preview is inside the
canvas's clickable PICK_MEDIA box, and that box merges its descendants. In the merged semantics tree the box keeps its own
test tag and the preview's tag is merged away, so `hasTestTag(VIDEO_PREVIEW)` could never match there. The 31 s case's
"not kept" check had the same problem, so it could not fail. Both lookups now read the unmerged tree (`previewShown()`).
Green after: `mediumPhoneApi35DebugAndroidTest` with the class filter StoryComposeVideoTest, 2 of 2 (run twice), and
`:app:detekt :app:ktlintCheck` both green.

## Not proven locally

Two phones, TalkBack, the artboard comparison and iOS/desktop receipt of a group story: docs/manual-tests.md.
