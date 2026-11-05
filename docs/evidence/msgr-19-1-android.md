# MSGR-19.1-ANDROID — in-app message banner while the app is open: evidence

Every command ran through the kit's `test_lifecycle.py run` controller from the ticket worktree (macOS host). Device
runs, where listed, use the Gradle managed device `mediumPhoneApi35` (Medium Phone, API 35).

## Design read

The design of record is https://claude.ai/artifact/JFYEPyG36XYffcSr2oavRU, exported as
`subprojects/boards/MSGR/design/msgr/InAppNotification.dc.html` (no `_ds/` token folder sits beside it; its CSS
variables are the tokens). Only the left 390 px phone pane is UI; the right pane is prototype controls. Values taken
from its markup, all in MsgrDimens' / MsgrColors' "In-app banner" blocks: `left/right: 10px`, `top: 54px`,
`border-radius: 22px`, `var(--surface)` fill, `1px solid var(--line)`, `box-shadow: 0 14px 34px rgba(0,0,0,.45)`;
padding `12px 44px 14px 12px`, gap 12; tile 40 / radius 13, initials 14px 600; name weight 600, one ellipsised line,
"now" 12px muted 8px beside it; body 14px muted, line-height 1.35, two-line clamp; Dismiss 36 x 36, radius 12, 6px
from the top end, 14px "M6 6l12 12M18 6L6 18" glyph at stroke 2.2; grab handle 36 x 4, radius 2, 5px above the bottom,
`var(--line-strong)`; timer line 2px `var(--accent)` scaling 1 → 0 from the left over 4 s linear; slide-in
`translateY(-120%) → 0` with opacity over 320 ms `cubic-bezier(.2,.9,.3,1.2)`; under reduced motion no animation and
the timer line hidden; `role="status" aria-live="polite"`, "Open <name>" and "Dismiss" labels. Tile tint/ink: the
artboard tints each chat (Mara `--tint-green`/`--accent`, Tenants Union `--tint-orange`/`--warn`); the app stores no
per-chat tint, so a direct chat uses the conversation header's tile (#2B3A1C / accent) and a group Group info's
(#3A2A1C / warn). The "No banner: the message lands in this chat" pill is prototype-pane feedback and is not built.
The tablet artboard is out of scope (MSGR-10.2).

## Targeted checks run

| Phase | Command | Result |
| --- | --- | --- |
| `jvm` | `./gradlew :app:testDebugUnitTest --tests app.msgr.android.notify.InAppBannerGateTest --tests app.msgr.android.notify.InAppBannerStateTest --tests app.msgr.android.notify.NotificationGateTest` | BUILD SUCCESSFUL; InAppBannerGateTest 9/9, InAppBannerStateTest 8/8, NotificationGateTest 4/4 (file unmodified) |
| `msgr-19-1-ac` | `./gradlew :app:detekt :app:ktlintCheck :app:lintDebug :app:compileDebugUnitTestKotlin :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=<the 4 banner classes>,app.msgr.android.NotificationPreviewTest,app.msgr.android.NotificationRedactionTest,app.msgr.android.NotificationStartupTest --continue` | detekt, ktlint, lintDebug green. 22 tests, 7 failed — all in the new classes' own helper (see below); the 11 regression tests (NotificationPreviewTest 8, NotificationRedactionTest 1, NotificationStartupTest 2, all unmodified) green |
| `msgr-19-1-ac2` | `./gradlew :app:ktlintCheck :app:detekt :app:mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=<the 4 banner classes> --continue` | BUILD SUCCESSFUL; 11 tests, 0 failed, 0 skipped |
| `instrumented-targeted` (repair) | `./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=<the 4 banner classes>,app.msgr.android.NotificationPreviewTest,app.msgr.android.NotificationRedactionTest` | 20 tests, 1 failed: AC1's new measured bound, `banner shown 3948 ms after the relay served the message` (the red that located the lock wait, below); the relayed group test green |
| `instrumented-repair-final` | `./gradlew :app:ktlintCheck :app:detekt mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=<the same 6 classes> --continue` | BUILD SUCCESSFUL; 20 tests, 0 failed, 0 skipped |
| `msgr-19-1-unwired` | the same 4 classes with MainActivity's `onResume` setting `activityResumed = false` (a temporary mutant: the banner branch never taken), then reverted | 11 tests, **11 failed** (below) |

The four banner classes are InAppBannerFlowTest, InAppBannerMuteTest, InAppBannerTimerTest and
InAppBannerPrivacyTest. `forceStopRelaunch` (the instrumented phase's finalizer) was green in every device run.

### First run's 7 reds (test-side, fixed)

Six were the `assertBanner` helper reading the open button's UNMERGED subtree, which still lists the tile's initials
("MO", "DA", "TU") that `clearAndSetSemantics {}` hides from accessibility — e.g. `expected:<[Mara Okafor, now,
coffee-…]> but was:<[MO, Mara Okafor, now, coffee-…]>`. Each run had already shown the right banner (title, "now",
body, "2 new messages · …", "New message"), and AC1's 500 ms wait had passed. The helper now reads the MERGED node.
The seventh, the app-lock test, timed out waiting for the lock view because the fake device prompt answered yes and
unlocked at once; it now refuses, and the test unlocks with `AppLock.onAuthSucceeded()` for its non-vacuous half.

### Reds with the banner branch never taken (`msgr-19-1-unwired`)

- Every banner-positive step times out on `awaitBanner` — AC1's bound itself: `Condition still not satisfied after
  500 ms` (InAppBannerFlowTest:56); AC2's Dad-conversation case, AC3's mention, all four AC4 tests, AC5 previews off
  after 10 s.
- AC2's "no banner in the open conversation" goes red at its non-vacuity step (no banner for Dad on the chat list).
- AC3's muted direct chat and AC5's app lock go red on the notification assertion: `notifications expected:<[]> but
  was:<[c-mara]>` — without the branch the background path posts a system notification while the activity is
  resumed.

The mutant was reverted (MainActivity reads `activityResumed = true` again; `msgr-19-1-ac2` ran on that source).

## Acceptance repair round (AC1 timing, AC3 groups, AC6 selection)

- **AC1, the 500 ms bound, now measured end to end.** The first version started its 500 ms wait only after
  `LiveDelivery.drain` had returned, so it timed Compose alone. `MailboxServer.servedAt` now records when the relay
  first served each envelope guid. `deliverMeasuredFrom` drains on a worker thread and records when a poll first sees
  the banner composed. The test asserts `servedToShownMs` (relay serve to banner, with the fetch, decrypt, store,
  MessageNotifier, InAppBannerState and composition all inside it) is at most 500. The first run of the measured test
  was **red: 3,948 ms**, and the next 2,810 ms (`drainStartToServedMs=8, servedToDrainEndMs=2771`). Logcat located the
  delay: `prekey_refresh_unexpected_status` at +2.7 s, then the decrypt's `receipt_send_failed`. The launch's pre-key
  refresh holds `PreKeySync.mutex`, the protocol lock that decrypts have shared since MSGR-3.6. A fresh test msgr.db
  always has the initial upload pending, so every launch generates the whole pool under that lock. The test now waits
  for that refresh to end (`awaitLaunchPreKeyRefresh`: its PUT /v1/keys reached the relay, then the lock is free)
  before it measures. **Open caveat:** a message that arrives while a pre-key pool is being generated waits for the
  generation. This is the existing shared-lock behaviour, not changed by this ticket. In production it happens only
  around the initial upload and pool refills, not on an ordinary foreground.
- **AC3, the muted-group clauses, now go through the relay.** `RelayGroup` stands in for the group on the fake relay.
  It answers GET /v1/groups/{id} with a roster (a `Peer` as admin, this account as member) and the name sealed by
  `GroupStateCipher` under a fresh key. The admin's groupKey and SenderKeyDistributionMessage arrive 1:1 as PQXDH
  ciphertext. Each group text is then encrypted once with libsignal's GroupCipher (`Peer.groupEnvelope`), served tagged
  with the group id, and decrypted on the device by GroupReceiver, which derives `mentionsSelf` from the decrypted
  `mentions`. The previous `deliverGroupMessage` shortcut, which inserted rows directly and called the notifier, is gone.
- **AC6, NotificationRedactionTest is now in the gate's focused selection.** `scripts/ci/ui-policy.json` maps
  `notify/**` and `ui/notify/**` to InAppBanner*, NotificationPreviewTest and NotificationRedactionTest. The
  NotificationRedactionTest entry is removed from `fullOnly`, because a feature now selects it. `ui-tests.py
  --plan-only` on this worktree lists NotificationRedactionTest among the 35 selected classes, so the `instrumented`
  phase runs it.

## AC6 status

The full gate `./gradlew build check` is the lane's step and was NOT run here. `git diff --stat origin/main` touches
none of NotificationGateTest, NotificationPreviewTest, NotificationRedactionTest or NotificationStartupTest. The
instrumented phase's focused selection now includes NotificationRedactionTest (above). The unit-coverage floors
(coverage-baseline.json: BRANCH 33, LINE 27, METHOD 33, about 0.9 points of headroom each) are checked by the gate.
The new Compose host/card and InAppBannerFeed are covered only by the instrumented tests, so the gate's coverageCheck
is the one to watch.

## Pending

- Real-device feel, the real lock screen and the artboard comparison: docs/manual-tests.md, MSGR-19.1-ANDROID.
