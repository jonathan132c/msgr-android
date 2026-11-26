# MSGR-11.187-ANDROID — four MSGR-23.5-ANDROID review nits

Fast follow of MSGR-23.5-ANDROID (story replies and reactions). All four nits are fixed in the diff; none is declined.
Nothing else changes behavior. Every run used the kit wrapper (`test_lifecycle.py run … --resource build|device`) in the
ticket worktree; instrumented runs used the Medium Phone API 35 Gradle-managed device (`mediumPhoneApi35`), with
`-x :app:forceStopRelaunch` because the force-stop proofs are not touched by this ticket (the gate's `instrumented`
phase still runs them).

## Nit 1 — the reply-field name read every conversation for a person's story (StoryViewerRoute.kt)

Cause: `rememberStoryAuthorFirstName` ran `db.conversations.conversations.first()` on every story change, though a
person's story is named by its own row (`storyAuthorFirstName` ignores the rows for `StoryOwner.Person`).

Fix: the read moved into `storyReplyAuthorName` (StoryReplySends.kt). A person's story returns its placeholder with no
read; only a group story's author reads the conversations (and the contact title) once, still under
`Messaging.guarded("story_reply_name_failed")`.

Pre-fix red (the lookup extracted unchanged, always reading the rows):
`./gradlew :app:testDebugUnitTest --tests '*StoryConversationTest*'` — `a person story reads no conversation rows and a
group story reads them once`: `conversation reads for a person's story ==> expected: <0> but was: <1>`.

## Nit 2 — message_story_quotes had no expires_at index (MsgrMigrations.kt)

Cause: 0019 creates `message_story_quotes` keyed by `message_id` only. `StoryQuoteRows.scrubExcerpts` runs
`UPDATE message_story_quotes SET excerpt = NULL WHERE excerpt IS NOT NULL AND expires_at <= ?` on every story expiry
pass, so each scrub scanned the whole table.

Fix: a NEW migration, 0020 `STORY_QUOTES_EXPIRY_INDEX` —
`CREATE INDEX message_story_quotes_by_expiry ON message_story_quotes (expires_at)` (0018's `stories_by_expiry` pattern).
Shipped 0019 is unedited. An index changes the query plan, not results: the scrub boundaries in
MessageStoreContractTest (at expiry vs one tick before, and the explicit clear) are unchanged.

Pre-fix red: `./gradlew :core:test --tests '*MsgrMigrationsTest*'` — `Unresolved reference
'STORY_QUOTES_EXPIRY_INDEX'` (the new `0020 indexes message_story_quotes by expiry without touching an older migration`
case). Updated pins in the same diff: MsgrMigrationsTest's contiguity case (versions `1..20`, 0019 nineteenth, 0020
last, `latestVersion` 20) and SchemaMigratorTest's message (`0001..0020`; it lists tables only, so its expected list is
unchanged).

## Nit 3 — each keystroke recomposed the whole open viewer (StoryViewerRoute.kt)

Cause: `StoryReplyUi(..., replyBar.draft)` read the draft's `mutableStateOf` in `OpenStoryViewer`'s composition, so
every typed character invalidated the viewer and re-ran the stage with a new `StoryViewerUi`.

Fix: `StoryReplyUi.draft` is a `() -> String` (the `StoryViewerUi.progress` convention), read only inside
`ReplyField`; the route passes `{ replyBar.draft }`. Seam: the debug-only `StoryViewerProbe.onStageComposed` (null in
production, `BuildConfig.DEBUG`-guarded) reports each composition of `ViewerStage`.

Pre-fix red: `./gradlew mediumPhoneApi35DebugAndroidTest -x :app:forceStopRelaunch
-Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.StoryViewerReplyTest` —
`typingInTheReplyFieldDoesNotRecomposeTheStage`: `stage compositions while typing 11 characters expected:<3> but
was:<14>` (one stage composition per character). The other five StoryViewerReplyTest cases passed.

## Nit 4 — the placeholder could keep the previous author's name (StoryViewerRoute.kt)

Cause: `produceState(initial, current.identity)` uses its initial value only once and the state survives key changes,
so a new story first showed the previous author's name, and `?: value` kept it for good when the read failed.

Fix: the state is `remember(current.identity) { mutableStateOf(storyAuthorFirstName(current, emptyList())) }` with a
`LaunchedEffect(current.identity)`, so each story starts from its own placeholder. `storyReplyAuthorName` returns that
placeholder when the group read fails.

Pre-fix red (same extraction, failure returned null for the route's `?: value`; the case was named `… this story's own
placeholder, not the previous author's name` then, shortened afterwards for the line-length rule to `a failed group
lookup falls back to this story's placeholder, not the previous name`): `name after a failed read ==> expected:
<Unknown> but was: <null>`.

## Post-fix results

- `./gradlew :core:test --tests '*MsgrMigrationsTest*' --tests '*SchemaMigratorTest*'` — green.
- `./gradlew :app:testDebugUnitTest --tests '*StoryConversationTest*'` — green (11 tests).
- `./gradlew mediumPhoneApi35DebugAndroidTest -x :app:forceStopRelaunch
  -Pandroid.testInstrumentationRunnerArguments.class=…StoryViewerReplyTest,…StoryViewerLayoutTest,…StoryViewerPlaybackTest,…StoryViewerNavigationTest,…StoryViewerAccessibilityTest`
  — 22 tests, 0 failures (incl. `typingInTheReplyFieldDoesNotRecomposeTheStage` and the unchanged held-clock reply cases).
- `…class=app.msgr.android.SqlMessageStoreContractTest,app.msgr.android.StoryExpiryUndecodableRowTest` — green, over a
  msgr.db migrated through 0020 on SQLCipher.

The full lane gate (all four gate-plan phases) is run by the workflow's Gate step.
