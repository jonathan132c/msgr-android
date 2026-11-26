# MSGR-23.5-ANDROID — Story viewer: reply and react privately — evidence

Design of record: `design/msgr/StoryViewer.dc.html` on the MSGR board (the "Story viewer" artboard). The reply bar's
inline styles are quoted in `app/src/main/kotlin/app/msgr/android/ui/theme/StoryViewerDimens.kt` (the one place its
values live): the row `left/right 12px, bottom 30px, gap 8px` inside the stage's 96 px reservation; the field `48px`
high, `radius 24px`, `1px rgba(255,255,255,.35)` outline, `0 18px` padding, 15 px text at 70 % white for the
placeholder "Reply to Mara…"; three `44px` round buttons on `rgba(255,255,255,.12)` with 20 px emoji, labelled
"React ❤️", "React 😂", "React 🔥".

## Decisions

- **Byte identity with the iOS producer.** iOS (MSGR-23.6-IOS) owns the send side of both fields and writes every
  document with sorted keys; this codec writes table order. The vectors were copied byte for byte from
  `msgr-ios/docs/content-schema.md` (verified line-identical with a byte comparison of the two files), and the codec
  writes a document carrying `storyContext` / `story: true` in the sorted-key form (`StoryReplyJson.sortKeys`) — every
  other document keeps its bytes (StoryReplyCodecTest pins a plain text and a message reaction). This mirrors iOS
  adopting this repo's order for `typing.groupId` and `story`. Readers on both sides are key-order tolerant.
- **`reaction.timestamp`.** iOS's `story-reaction` vector carries the reaction's own send time `timestamp`, which this
  repo's MSGR-5.6 reactions never wrote. `Content.Reaction.timestamp` is written only for a story reaction (so the
  vector is reproduced) and read only for one; message reactions are unchanged.
- **One 1:1 envelope to the author.** `StoryReplies.reply` resolves the AUTHOR's direct conversation (found, or opened
  as this account's own when a fellow group member has none) and queues one Outbox text whose every attempt re-sends the
  `storyContext` from the stored quote; `react` sends one reaction straight to the author's aci. Neither touches
  GroupSender. A request or blocked author is refused (MessageRequests.isSilenced), and :app refuses both while the
  author's changed safety number is unaccepted — the composer's gates.
- **Quote resolution at write time.** `message_story_quotes` (migration 0019) keeps author, story timestamp, kind
  (text/photo/video), the first line and the story's expiresAt, resolved when the row is written (the sender against
  the story it replied from, the author against its own story), so the bubble renders "Story · …" / "Your story · …"
  without a live story lookup, and "Story no longer available" AT the stored expiry on `ConversationUiState.clock` — or
  when the story was not on the device when the row was written. Deviation from the plan: no live
  `StoryStore.find` at render time (iOS resolves at write time too). Review round 1: the excerpt (the story's text)
  never outlives the story in msgr.db — `StoryExpiry.runOnce` nulls every quote's excerpt expired at the same now it
  deletes stories at, and `StoryExpiry.clear` (Stories turned off) nulls every excerpt (:core `StoryQuoteExcerpts`,
  implemented by InMemoryMessageStore and MessageDao over `message_story_quotes`); the quote row's ids, kind and
  expiresAt stay, and `StoryQuotes.isAvailable` treats a text quote with no excerpt as gone, so after either path
  — even a clear before the story's expiresAt — the bubble reads "Story no longer available", never a blank
  "Story · " (StoryQuoteScrubTest, StoryConversationTest).
- **Story reactions are system rows.** `MessageKind.StoryReaction` (`story_reaction`, free TEXT, no migration): the
  sender's "You reacted ❤️ to <Name>'s story" and the author's "<Name> reacted ❤️ to your story"; never a
  reactions-table row, never the chat-list preview, never unread, never archived. A story reaction naming another
  author, or a removal, is dropped. Review round 1: so is one naming a story this account does not hold (the receiver's
  `ownStory` seam misses) and one whose emoji is not ONE emoji-like grapheme (`StoryReactionEmoji`: no letter,
  whitespace, control or lone ASCII character); both reaction rows carry the conversation's disappearing-message timer
  (`ExpiryRules.outgoing` / `incoming`), like the reply text.
- **Linked devices.** A sentSync of a story reply lands on a linked device as a plain outgoing text (no quote); the
  ticket does not ask for linked-device rendering.

## Pre-fix red (the one assertion-level red)

The two vectors were committed to docs/content-schema.md first, then ContentSchemaVectorsTest — with the new
`story-reply and story-reaction decode and re-encode to exactly the iOS producer bytes` case, which uses only
pre-existing API — was run against the PRE-FIX `Content.kt` / `ContentCodec.kt` (restored from HEAD for the run, the
change put back after):

```
./gradlew :core:test --tests app.msgr.core.content.ContentSchemaVectorsTest     (pre-fix codec)
10 tests completed, 4 failed
story-reply and story-reaction decode and re-encode to exactly the iOS producer bytes() FAILED
    story-reply re-encodes as {"v":1,"kind":"text","timestamp":1767312000000,"body":"Count me in"}
    ==> expected: <{"body":"Count me in","kind":"text","storyContext":{…
the doc and this test name the same vectors() FAILED            (two new vector names)
every vector encodes to exactly its documented bytes and padded length() FAILED   (no expectation for story-reply)
story vectors carry exactly one face, and the both-faces one is refused() FAILED  (story-* now names two more)
```

The pre-fix codec drops `storyContext` and rewrites the keys in table order — the exact byte divergence the fix
removes. Every other new test (StoryReplyCodecTest, StoryReplySendTest, StoryReactionSendTest,
GroupStoryReplyPrivacyTest, the contract cases, StoryConversationTest, StoryViewerReplyTest, ConversationStoryReplyTest
and the layout case) is a new-feature test whose pre-fix "red" is a missing symbol (it does not compile against the
pre-fix tree), not a failing assertion. StoryViewerPrivacyTest is the named regression: green before and after,
unmodified.

## Post-fix results (this worktree)

```
./gradlew :core:test --console=plain                                   BUILD SUCCESSFUL (every :core test)
./gradlew :app:testDebugUnitTest --console=plain                       BUILD SUCCESSFUL (every :app JVM test)
./gradlew :app:compileDebugAndroidTestKotlin                           BUILD SUCCESSFUL
./gradlew :core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck :app:lintDebug    clean
```

Instrumented, on the Gradle Managed Device `mediumPhoneApi35` of this macOS host (a targeted run, not the gate's):

```
./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=\
  app.msgr.android.StoryViewerReplyTest,app.msgr.android.StoryViewerLayoutTest,\
  app.msgr.android.ConversationStoryReplyTest,app.msgr.android.SqlMessageStoreContractTest,\
  app.msgr.android.StoryViewerPlaybackTest
BUILD SUCCESSFUL in 12m 41s — 49 tests, 0 failures, 0 errors, 0 skipped
```

- StoryViewerReplyTest (AC6): focused field → identical selection and progress after `mainClock.advanceTimeBy(10_000)`
  with neither `paused` nor `held` set; its guard (no focus, same 10 s) advances past the story; the placeholder node
  reads "Reply to Mara…"; Send on the IME action hands (the open story, "Count me in") to the send and the field's
  editable text is empty after; React ❤️ hands (the open story, ❤️) to the reaction send.
- StoryViewerLayoutTest: measured bounds — 96 dp reservation unchanged, field 48 dp high 12 dp from the left and 30 dp
  above the bottom, three 44 x 44 dp buttons centred on the field, 8 dp gaps, 12 dp right margin.
- ConversationStoryReplyTest (AC1/AC2/AC5 rendered): "Story · First tomatoes of the year. Bring a bag Saturday." in
  the sender's bubble; "Your story · Rally at noon" 1 ms before expiry, "Story no longer available" at it; "You reacted
  ❤️ to Mara Okafor's story" / "Mara Okafor reacted ❤️ to your story".
- SqlMessageStoreContractTest over SQLCipher: the two new contract cases (story quote round trip + delete, story
  reaction row) and every existing case; StoryViewerPlaybackTest unchanged and green.

## Review round 1

Pre-fix red, the new :core cases run against the round-1 head before any source edit:

```
./gradlew :core:test --tests app.msgr.core.stories.StoryReactionSendTest --tests app.msgr.core.stories.StoryQuoteScrubTest
8 tests completed, 5 failed
both story reaction rows follow the conversation's disappearing-message timer()
    sender row ==> expected: <(3600, 1767306660000)> but was: <(0, null)>
a story reaction naming a story the author never posted is dropped with nothing stored()
    expected: <[Dropped]> but was: <[Stored(...)]>
a story reaction whose emoji is free text or more than one grapheme is dropped()
    expected: <[Dropped, Dropped, Dropped, Dropped, Dropped]> but was: <[Stored(...), Duplicate, ...]>
the expiry pass that deletes the story nulls its quote's excerpt, not one millisecond before()
    excerpt once the story expired ==> expected: <null> but was: <First tomatoes of the year. Bring a bag Saturday.>
turning Stories off nulls every quote's excerpt whatever its age()
    expected: <null> but was: <First tomatoes of the year. Bring a bag Saturday.>
```

Fixes: StoryReactionInbound (ownStory lookup, `StoryReactionEmoji`, `ExpiryRules.incoming` on the conversation's
timer); StoryReplies.react (`ExpiryRules.outgoing`); StoryExpiry + `StoryQuoteExcerpts` (excerpt scrub on expiry and
clear; contract case `aStoryQuoteExcerptIsScrubbedAtExpiryAndOnClear`, InMemory + SqlMessageStoreContractTest); the
viewer pads for `WindowInsets.ime` (union with the navigation bars) under edge-to-edge; StoryReplyBarState sends one
reply and one reaction at a time (app JVM StoryConversationTest); the reply field's first name is read once per story,
with the author's contact title for a group member with no direct conversation; the reply field keeps "Reply to
<Name>…" as its content description; the conversation's story quote re-reads the clock once at its expiresAt.

## Review round 4

Two open items: `StoryReactionEmoji.isValid` was a denylist, and the reply draft outlived a story change.

Pre-fix reds. The new tests ran against the round-3 head before any source edit:

```
./gradlew :core:test --tests app.msgr.core.messaging.StoryReactionEmojiTest
3 tests completed, 2 failed
controls, invisibles, digits, marks, letters and text are refused()
    RLO accepted: [8238] ==> expected: <false> but was: <true>
a bidi-control reaction to the own story is dropped and stores nothing()
    expected: <Dropped> but was: <Stored(messageId=..., startedCountdown=false)>

./gradlew :app:testDebugUnitTest --tests app.msgr.android.ui.stories.StoryConversationTest
9 tests completed, 1 failed
a draft typed on story one is not sent to story two's author ...()
    replies after moving to story two ==> expected: <[]>
    but was: <[(StoryIdentity(authorAci=...a1, timestamp=2), For Mara only)]>
```

Fixes:

- `StoryReactionEmoji` is now an allowlist. It accepts one `\X` cluster of at most 16 code points (both caps are checked before the regex), which must be one of:
  - a keycap: `0-9 # *`, then an optional VS16, then U+20E3
  - a regional-indicator pair
  - a sequence that starts with a pictographic code point and contains only pictographs (hand-built ranges, since `Character.isEmoji` is JDK 21 only), ZWJ, VS15/VS16, skin-tone modifiers and tag characters
- `StoryReplyBarState` records which story a draft was typed on:
  - Send for any other story sends nothing.
  - StoryViewerRoute calls `showing(current.identity)` on every story change, which empties the field.
  - Focus and the in-flight guards carry over, so the playback hold and duplicate protection survive the move.

Post-fix results:

- StoryReactionEmojiTest, StoryReactionSendTest and StoryConversationTest are green.
- `./gradlew detekt` is clean.
- `:app:compileDebugAndroidTestKotlin` compiles. It includes the new instrumented case `StoryViewerReplyTest.aDraftTypedOnOneStoryIsEmptyOnTheNextAndSendsNothing`, which runs in the gate's instrumented phase.

## Pending

- The full four-phase gate (`./gradlew build check`, r8-store-proxies, detekt-fixture, the focused instrumented run)
  is the lane's Gate step.
- Byte identity with msgr-desktop (MSGR-23.7-DESKTOP) cannot be proven until it lands its vectors.
- Two-phone observations (real keyboard, TalkBack, a real iOS peer): docs/manual-tests.md "MSGR-23.5-ANDROID".
