# MSGR-23.2-ANDROID — Stories tab: evidence

Receive side of stories (envelope type `story`, content kind `story`), the stories table and its 24 h expiry, the
Stories tab per design/msgr/Stories.dc.html, and Privacy's Stories switch. Compose (MSGR-23.6..23.8) and the viewer
(MSGR-23.5) are later tickets: the tab's buttons and My story card are disabled and its rows open nothing until those
register their routes.

## Decisions

- **A story is never a message row.** MessageReceiver hands a `Content.Story` to the `StoryInbound` seam; an
  unreadable story document (`Unsupported("story")`, e.g. both `text` and `attachment`) or a `story` envelope that
  carries another kind is `ReceiveResult.StoryDropped(Unreadable)`: the EnvelopeProcessor acknowledges it and nothing is
  stored — the spec's "nothing is stored", deliberately the one exception to "unreadable → Unsupported row".
- **One gate for both paths.** `stories/StoryReceiver` is called by MessageReceiver (1:1) and by GroupReceiver (a story
  inside a group fan-out envelope). The membership check reads the DOCUMENT's `groupId` against GroupStore (on record,
  not left, author an active member) — never the envelope's fan-out tag. Assumption recorded in the contract header.
- **The Stories switch is read live** (the messaging runtime's followed settings StateFlow, `SettingsMessagingPrefs
  .stories()`), never a cached first read (the MSGR-20.4 dormant-flag lesson). Turning it off writes the setting first
  and then runs the EXPLICIT deletion (`StoryExpiry.clear`), distinct from the 24 h timer (`StoryExpiry.runOnce`).
- **Expiry** = min(timestamp, received_at) + 24 h; a story is gone AT expires_at and kept one millisecond before. A story
  already past it on arrival is dropped (`StoryRefusal.Expired`): it could never render.
- **Attachments**: the pointer only, as canonical JSON in `stories.attachment_json` inside SQLCipher. `StoryFiles` names
  the future viewer's download path so expiry and the switch already delete it.
- **Meta / label copy** is produced in :core (`StoryFormat`), as ChatListFormat does for the chat list, so the JVM test
  and the screen share one rule; the label uses the artboard's typographic apostrophe (U+2019).
- **Visual values** all live in `ui/theme/StoriesDimens.kt` (MsgrDimens.kt is at the 800-line cap), quoting the
  artboard's inline styles. Avatar tints follow the artboard's pairs (group rows tint-orange/warn).

## Pre-fix reds (mutants, then reverted)

Green-field types cannot run against the pre-change code, so the load-bearing gates were observed red against
deliberately unwired intermediates, through the build-queue wrapper (`./gradlew :core:test --tests
app.msgr.core.messaging.StoryReceiveTest`):

1. StoryReceiver with the Stories-switch check and the group-membership check disabled → 4 red:
   `a story naming a group the sender is not in…`, `with Stories off an incoming story is acknowledged and dropped`,
   `a pending member, a left group and an unknown group are all refused`, `an attachment story keeps its pointer only…`
   (its NotGroupMember event). Reverted → green.
2. MessageReceiver without the unreadable-story drop and without the `story`-envelope kind check → 2 red:
   `a document carrying both text and attachment is acknowledged and nothing is stored` (an Unsupported row was
   stored) and `a story envelope carrying a text is dropped, never stored as a message`. Reverted → green.

The tab-bar filter is pinned by app JVM VisibleTabsTest and the instrumented StoriesSettingTest (exactly three tab
items, by Role.Tab, while off); before this ticket the bar always drew four.

## Commands and results (this implementation round)

- `./gradlew :core:test --tests <StoryReceiveTest, StoryFormatTest, StoryExpiryTest, InMemoryStoryStoreContractTest,
  StoryCodecTest, ContentSchemaVectorsTest, ContentCodecTest, NicknameSyncCodecTest, MsgrMigrationsTest, SettingsTest,
  NicknameSyncReceiveTest, GroupTypingTest, TypingEnvelopeTest>` — BUILD SUCCESSFUL.
- `./gradlew :app:compileDebugAndroidTestKotlin :app:testDebugUnitTest --tests VisibleTabsTest --tests StoriesUiTest`
  — BUILD SUCCESSFUL.
- `./gradlew :core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck :app:lintDebug` — clean after fixes.
- `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=
  app.msgr.android.StoriesScreenTest,app.msgr.android.StoriesSettingTest,app.msgr.android.SqlStoryStoreContractTest,
  app.msgr.android.PrivacyScreenTest` — 28/28 passed on mediumPhoneApi35 (the forceStopRelaunch finalizer that follows
  the task was stopped by hand; it is the gate's, not this ticket's). After that run StoriesRoute was changed to draw
  the screen's header while msgr.db opens (so NavShellTest's "Stories" heading is there on the first frame); that edit
  was compiled, linted and JVM-tested, and is covered by the lane's instrumented gate phase.

## Acceptance repair round (AC1, AC5, AC6 instrumented proof on the final tree)

No code changed in this round. The acceptance check found the instrumented proof missing on the final tree: the run
above came before the StoriesRoute edit, so AC1, AC5 and AC6 had no proof. This round re-ran both classes on the current tree
(StoriesRoute edit included) through the build-queue lifecycle wrapper (`test_lifecycle.py run --phase instrumented
--resource device`):

- `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=
  app.msgr.android.StoriesScreenTest,app.msgr.android.StoriesSettingTest --console=plain` — "Starting 5 tests on
  mediumPhoneApi35_0 … 5/5 completed. (0 skipped) (0 failed)". The task's `:app:forceStopRelaunch` finalizer ran to
  green (build/force-stop-relaunch.json), and the run ended BUILD SUCCESSFUL, exit 0. This covers
  StoriesScreenTest (AC1 sections/order/meta/label; AC6 node presence and the measured ≥44dp compose buttons) and
  StoriesSettingTest (AC5 three tabs while off, stories table emptied, an incoming story acknowledged and not stored,
  tab back on).

## Residual risks / pending

- Byte parity of the story vectors with iOS (MSGR-23.3) and desktop (MSGR-23.4) is a cross-repo clause not provable
  here; the vectors follow the spec's "Content document" table field for field.
- The group fan-out path for stories depends on how the senders (23.6..23.8) deliver group stories; both 1:1-with-
  groupId and in-group-envelope arrivals go through the same gate.
- The artboard comparison on a real device and TalkBack reading of the rows are pending manual checks.
