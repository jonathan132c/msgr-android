# MSGR-33.9-ANDROID — require screenshot blocking in a chat, and lock chats that require it

Base: adb20c94 (= origin/main when the worktree was cut). Everything below was run from the ticket worktree through
`.claude/hooks/test_lifecycle.py run … --resource device` (the host's test queue); the commands are the gradle lines.

## Decisions

- **One thesis.** One ticket, one contract: the 1:1 requirement and the group flag share the setting, the lock card and the
  notification rule, so they ship together (the ticket says so). The text of parts 1, 3, 5 and 6 is copied verbatim into
  `docs/content-schema.md` "Screenshot privacy", so it stays identical to MSGR-33.10-IOS, 33.11-DESKTOP and 33.16-IOS.
- **Forbidden scope.** `subprojects/boards/MSGR/config.json` has no `scopeForbidden` key, so the ANDROID list is empty. Only
  `core/`, `app/`, `docs/`, `contracts/`, `scripts/ci/ui-policy.json` and `CLAUDE.md` were edited.
- **Required inputs, never silent defaults.** `Outbox(…, screenshots: ScreenshotPolicyStore)`, `IncomingNotice.noticeFor(…,
  locked)`, `ChatListFilter.visible(…, locked)`, `InAppBannerGate.arrival(…, chatLocked)`, `ChatRow(…, locked)` and
  `GroupSnapshot.blockScreenshotters` are required parameters, so a caller that forgets the lock fails to compile.
  `MessageReceiver.screenshots` is nullable like its sibling seams (`groups`, `nicknames`, `stories`): null ignores the
  documents. `ChatListUi.locked` and `ConversationUiState.screenshotLock` default to "not locked" for the stateless screens'
  many tests; the production routes pass them explicitly and ConversationScreenshotRouteTest / the chat-list route pin that.
- **Fail closed on the setting, not on the requirement.** `ScreenshotPrivacy.locked(setting?, required)`: an unread setting
  counts as allowing screenshots. The conversation route reads it as `Boolean?` (`rememberBlockScreenshotsSetting`), NOT the
  shell's `rememberBlockScreenshots`, which seeds `true`. Until msgr.db says whether the chat requires blocking the screen
  draws the header only (`ScreenshotLock.Pending`) — never content.
- **First evaluation after install.** `ScreenshotLockFeedback` treats "no state sent yet" as different, as the ticket words
  it, so the first evaluation of a direct chat sends one `screenshotLock` even when unlocked (it also corrects a peer's stale
  banner). It skips Note to Self, message requests, blocked chats and an unread setting, so a stranger never learns this
  phone's state. The background sweeps (runtime start, every Block-screenshots change) cover only chats with screenshot
  history; a conversation open and a changed peer requirement evaluate the chat whatever its history. Judgement call for the
  reviewer: reading the sentence literally at every start would send a document to every chat once per install.
- **Rows.** `MessageKind.ScreenshotPolicy` ("true"/"false" body, sender = who set it) and `MessageKind.GroupScreenshotPolicy`
  (the admin's own outgoing "You …" row; a member's system row is sent by the group id, never an account). Both sentences live
  in :core (`ScreenshotPrivacy.sentence`) so the bubble and the chat-list preview cannot drift; like the call rows' preview
  text they are English. Unlike a timer row, these two ARE the chat-list preview, as the ticket asks.
- **Group flag.** `GroupResponse.blockScreenshotters` defaults false (a relay without MSGR-33.2 omits it, so the group lock
  simply never triggers there). A join placeholder (revision 0) and a first adopt write no row.
- **Read receipts and countdowns.** A locked chat is never "on screen": `rememberResumed` withholds
  `Messaging.setVisibleConversation` and the route never calls `markOnScreen`, so nothing arriving is read.
- **File size.** `MessageDao.kt` stays at exactly 700 lines (untouched); logic went into new files, and the edited large
  files grew by a few lines each (`MessageReceiver`, `Messaging`, `ConversationRoute`).

## Commands and results

One final run, after the last lint repairs, through the lifecycle wrapper (`--resource device`), exit 0, BUILD SUCCESSFUL:

```
./gradlew --console=plain --continue :core:ktlintCheck :core:detekt :app:ktlintCheck :app:detekt \
  :app:compileDebugAndroidTestKotlin :core:test \
  :app:testDebugUnitTest --tests=app.msgr.android.notify.MessageNotifierScreenshotLockTest \
  --tests=app.msgr.android.notify.InAppBannerGateTest --tests=app.msgr.android.notify.NotificationGateTest \
  --tests=app.msgr.android.notify.MessageNotifierTypingTest --tests=app.msgr.android.ui.conversation.ScreenshotLockRuleTest
```

## Results

- **Ran and green:** ktlint and detekt on :core and :app (main and tests, incl. the androidTest source set); the full
  `:core:test` suite (codec vectors, store contract, send/receive, lock feedback, group flag, migrations, preview, filter,
  notice); the five targeted :app JVM classes (notification, banner gate, lock rule); and
  `:app:compileDebugAndroidTestKotlin`, so every new instrumented class compiles.
- **Not run (pending):** the instrumented tests themselves (`SqlScreenshotPolicyStoreContractTest`,
  `GroupScreenshot*`, `ConversationScreenshot*`, `ChatListScreenshotLockTest`, `ContactProfileScreenshotSwitchTest`) — they
  compile but no emulator ran; the lane's instrumented phase runs them (`scripts/ci/ui-policy.json` selects them). Android
  `r8-store-proxies` was not run here.
- **AC10 (acceptance repair round):** `./gradlew --console=plain :app:testReleaseUnitTest` was red with one failure:
  `GroupWipeUpgradeTest` seeds a schema-21 database through today's `GroupDao.putGroup`, which now writes 0024's
  `block_screenshotters` column ("table groups has no column named block_screenshotters"). The test now writes its
  groups with the schema-21 columns only, as a build of that schema did. Then `:app:testReleaseUnitTest
  :app:testDebugUnitTest` and the literal `./gradlew build check --console=plain` (incl. `:core:test`, both app unit
  suites, `lint`, `uiScheduleCheck` and `coverageCheck`) each ended BUILD SUCCESSFUL, exit 0.
- **Pre-fix reds / mutants:** not recorded in this round (no combined mutant run was made); the pins that go red against
  the pre-change code are the compile-time required parameters (`Outbox`, `IncomingNotice.noticeFor`,
  `ChatListFilter.visible`, `InAppBannerGate.arrival`) and the lock-feedback "first evaluation sends" and
  stale/absent-field receive cases, which fail on a store that applies an older or unreadable document.
- **Group half:** proven only against `FakeGroupServer` (a relay without MSGR-33.2-SERVER omits `blockScreenshotters`, so
  the flag reads off); the live 403 path and a real relay's admin-only PATCH are pending that server ticket.
- **Manual:** the real-device checks are listed under MSGR-33.9 in `docs/manual-tests.md` and are pending.
