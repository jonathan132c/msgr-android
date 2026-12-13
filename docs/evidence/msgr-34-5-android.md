# MSGR-34.5-ANDROID: chat-list time column on local calendar days

Design of record: `design/msgr/TimeGapsConversation.dc.html` renders only the conversation screen (day separators,
bubbles); it draws no chat-list time column. This ticket therefore adds no visual value: the trailing `Text` in
`ChatRow.TitleLine` keeps `MsgrTypography.caption` and its accent/muted colour, and only its string changes.

## Decisions

- `core/chatlist/CalendarDays.kt` is the ONE local-calendar-day rule (dates counted in the injected zone, never elapsed
  hours). MSGR-34.1's conversation labels reuse it.
- A fifth bucket, `DayDistance.Later`, covers a sent day after today's local date (a skewed sender clock). The old
  formatter rendered those as a date; `Later` keeps that, and MSGR-34.1 must handle it in its exhaustive `when`.
- The Calls tab shares `ChatTimeFormatter`, so call-history times older than six days also change from dd/MM to
  "Dec 3" / "Dec 6, 2025". Accepted rather than forking the rule; `CallsScreenTest` derives its expectation from the
  formatter. The focused UI runner does not select `*Call*` tests for `core/` paths (an informational
  `unmapped-or-shared` coverage gap).
- Months come from the injected `Locale.UK` (en-GB renders September as "Sept"); the ticket only pins December.
  MSGR-11.245 replaced that with a fixed three-letter month table ("Sep 9"); see docs/evidence/msgr-11-245-android.md.
- Existing tests: no androidTest file asserts a literal time string. `ChatListTypingTest` (line ~162) and
  `CallsScreenTest` compute their expectation through `ChatTimeFormatter`, so none needed an edit.

## Pre-fix reds (unchanged production code)

Clock pinned to Thursday 2026-12-10T15:00 Europe/London, `Locale.UK`.

- `:core:test --tests=app.msgr.core.chatlist.ChatListFormatTest`: 4 of 20 failed (assertion reds):
  seven days ago (expected `Dec 3`, old code `03/12`), ten days ago (expected `Nov 30`, old `30/11`), prior year
  (expected `Dec 6, 2025`, old `06/12`), future-dated (expected `Dec 12`, old `12/12`).
- `CalendarDaysTest`: red as a COMPILE failure only (`Unresolved reference 'CalendarDays'` / `'DayDistance'`), not an
  assertion red; the formatter reds above carry the behavioural proof.

## Post-fix results

- `./gradlew --console=plain :core:test --tests=app.msgr.core.chatlist.ChatListFormatTest --tests=app.msgr.core.chatlist.CalendarDaysTest`:
  BUILD SUCCESSFUL.
- `./gradlew --console=plain :core:test` (whole core-unit phase): BUILD SUCCESSFUL.
- `:core:detekt :core:ktlintCheck :app:detekt :app:ktlintCheck :core:compileTestKotlin :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin`:
  BUILD SUCCESSFUL.
- Instrumented (`ChatListTimeColumnTest`, production `ChatListRoute` over msgr.db, clock pinned, time node read from the
  unmerged tree: equals `ChatTimeFormatter(...).format(sent)`, equals `"Dec 3"`, does not match `\d{2}/\d{2}`, is
  displayed; second method `"Dec 6, 2025"`): see the instrumented section below.

## Commands

All through `.claude/hooks/test_lifecycle.py run ... --resource device --` from the worktree.

```
./gradlew --console=plain :core:test --tests=app.msgr.core.chatlist.ChatListFormatTest --tests=app.msgr.core.chatlist.CalendarDaysTest
python3 scripts/ci/ui-tests.py --mode focused --receipt build/ui-selection.json -- ./gradlew mediumPhoneApi35DebugAndroidTest --console=plain
```

Receipt: `build/ui-selection.json` (selected classes include `app.msgr.android.ChatListTimeColumnTest`).

## Instrumented

Focused run on the `mediumPhoneApi35` Gradle Managed Device: 248 tests, 0 failures, 0 errors, 0 skipped (JUnit XML
`app/build/outputs/androidTest-results/managedDevice/debug/mediumPhoneApi35/TEST-mediumPhoneApi35_0-_app-.xml`). Both
`ChatListTimeColumnTest` methods passed (`aChatSentSevenOrMoreDaysAgoThisYearShowsItsShortMonthDate` 5.0 s,
`aChatFromAPriorYearShowsTheYear` 5.7 s). The selection included `ChatListTimeColumnTest` and the existing chat-list
classes (ChatListScreenTest, ChatListTypingTest, ChatListFolderMenuTest, ChatFoldersScreenTest, ...) because
`ui/chatlist/**` changed.

Not captured in this iteration: an instrumented pre-fix red (the same test with `core/src/main` reverted). The core
reds above are the pre-fix proof of the old output (`03/12` where `Dec 3` is expected); the literal `"Dec 3"`
assertion is what makes the instrumented test fail against it, since the formatter-equality assertion alone is
self-consistent. The focused runner's trailing `:app:forceStopRelaunch` step was cut off by the implementer's own
shell time limit, so `build/ui-selection.json` from this run reads `complete: false`; the lane gate's `instrumented`
phase is the complete receipt.
