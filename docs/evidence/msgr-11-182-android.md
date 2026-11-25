# MSGR-11.182-ANDROID — implementation evidence

Ticket: three review nits left from MSGR-5.19-ANDROID (automatic link previews). The ticket's three task strings are
cut off mid-sentence in the board's normalized record, and no fuller copy was available to the lane (Jira was not
reachable from the implementer). Each nit below was read against the code at the cited line. If the reviewer meant
something else, this reading is stated here so they can say so.

> 1. `Settings.kt:170` — linkPreviews is still on by default, but on now means the app fetches links automatically:
>    The old KDoc justified linkPreviews = true with "the offer alone fetches nothing" until the user taps Generate.
>    This diff rewrites the KDoc so on n…
> 2. `PreviewController.kt:87` — An automatic generate that goes out of date keeps fetching and uploading, so pausing
>    mid-URL can start overlapping gener…: generate() starts the fetch with scope.launch { … } and never stores the
>    Job. When the first link c…
> 3. `LinkPreviewRoundTripTest.kt:239` — Removed-preview round-trip test no longer checks uploads, so nothing confirms
>    Remove discards the automatic thumbnail: The rewritten test drops assertTrue("an upload was made for a removed
>    preview", blobs.isEmpty()). The o…

## Decisions

| Nit | Decision | Where |
| --- | --- | --- |
| 1 | Addressed (KDoc only): the default stays `true` (AC2: no behavior change) and the KDoc now states why it stays on under automatic fetching | `core/.../settings/Settings.kt`, `PrivacySettings.linkPreviews` |
| 2 | Addressed: a stale generate is cancelled; the runtime skips the thumbnail upload once its caller is cancelled and owns the discard of a result its cancelled caller never receives | `ui/conversation/PreviewController.kt`, `messaging/LinkPreviewRuntime.kt` |
| 3 | Addressed: the removed-preview round trip asserts the upload happened and that Remove discarded it from the outbox | `androidTest/.../LinkPreviewRoundTripTest.kt` |

## What changed

### Nit 1 — the default's justification

The stored default and `SettingKeys.LINK_PREVIEWS` are untouched. The KDoc now gives the reasons on stays the default
with automatic fetching: only a 1:1 composer fetches, only the first https link the user typed; LinkPreviewFetcher's
policy (https only, at most 3 re-checked redirects, AddressPolicy refusing loopback/private/link-local, 10 s, size
caps) on the preview client with no credential; the chip with Remove before Send and no refetch after Remove;
receivers never fetch; Privacy turns it off. A comment cannot go red: this nit is proven by the diff hunk, the
`:core` compile under allWarningsAsErrors and SettingsTest's unchanged default assertions (in the gate).

### Nit 2 — cancel a stale generate

Cause, read in the code: `generate()` launched the generator on `scope` and dropped the `Job`. When the generate went
stale (link changed, Remove, Send, leaving) only the generation number moved, so the coroutine kept running; with the
400 ms debounce, a pause mid-URL started a generate for the half-typed link and a later pause started a second one
for the full link while the first was still running.

- `PreviewController`: the launched `Job` is kept in `inFlight` and cancelled (`stopGenerate()`) at every point that
  makes it stale: `update()` leaving a Loading draft (link changed, Remove, previews off), `takeForSend`, `release`,
  and before a new generate starts. The stale-result branch (ticket != generation → discard a Loaded thumbnail) is
  kept for a generator that finishes despite the cancellation. KDoc updated (class, `release`, `update`).
- `LinkPreviewRuntime.generate`: its blocking work still runs NonCancellable (a blocking fetch cannot be
  interrupted; at most 10 s), but:
  - the thumbnail upload is skipped once the caller is cancelled (the `upload` lambda handed to
    `LinkPreviewGenerator` reads `caller.isActive` first; skipped returns `SourceUnreadable`, which the generator
    already treats as "no image"), so a stale generate no longer uploads;
  - the self-discard moved from "caller inactive when the work finished" to a `catch (CancellationException)` around
    `withContext`: `withContext` drops its result whenever the caller was cancelled by the time it resumes, and the
    old check missed a cancellation landing after it but before the resume, which would orphan the outbox file. Now
    exactly one side owns a produced thumbnail: the runtime when the caller gets the exception, the controller (its
    stale branch) when the result is returned.

Cancellation safety against the upload step: a cancellation can no longer orphan a file, because the upload either
does not start (caller already cancelled) or completes inside NonCancellable and its result is discarded by whichever
side ends up holding it. ConversationPreviewDisposeTest (outbox emptied on leaving) and nit 3's assertion guard the
outbox.

### Nit 3 — Remove discards the automatic thumbnail

`blobs.isEmpty()` can no longer hold: since MSGR-5.19 the automatic generate uploads before the user can tap Remove.
The test now waits for the Loaded title AND an outbox file, asserts exactly one blob on the relay and one file in
`filesDir/attachments/outbox`, taps Remove, then waits (bounded, on the directory itself) for the outbox to empty and
asserts it is empty; after the text-only send the relay still holds that one blob only. No fixed sleep.

## Tests

- `PreviewControllerTest` (:app JVM). Four new cases, each over a `ParkedGenerate` that records the cancellation it
  receives:
  - `Remove while loading cancels the generate in flight`
  - `the first link changing while loading cancels the generate in flight`
  - `sending or leaving while loading cancels the generate in flight`
  - `pausing mid-URL never leaves two automatic generates in flight` (the nit's scenario through the debounce Window)
  The three late-result cases (send while loading, link changed, release) now use `LateResult`, a generator that
  ignores cancellation like the runtime's NonCancellable work, so they still pin the stale-result discard. They pass
  against the old and the new code alike.
- `LinkPreviewRoundTripTest.aRemovedAutomaticPreviewIsNotFetchedAgainAndSendsTextOnly` (instrumented): nit 3.

## Commands and results

All runs through `python3 <forge>/.claude/hooks/test_lifecycle.py run --workspace android-msgr-11-182-android
--cwd <worktree> --mode read --phase <phase> --timeout <s> --resource <build|device> -- <command>`, macOS host.

### Nit 2 — pre-fix RED (phase `nit2-prefix-red`)

New tests in place, production code as reviewed.

```
./gradlew :app:testDebugUnitTest --tests app.msgr.android.ui.conversation.PreviewControllerTest --console=plain
```

Result: 23 tests, 4 failed, `BUILD FAILED`, exit 1 — exactly the four new cancellation cases (the parked generator
was never cancelled: cancelled count 0 where 1/2 were expected); the 19 others, including the three `LateResult`
conversions, passed.

### Nit 2 — post-fix GREEN (phase `nit2-postfix-green`)

Same command after the controller and runtime change: 23 tests, 0 failures, exit 0
(`app/build/test-results/testDebugUnitTest/TEST-app.msgr.android.ui.conversation.PreviewControllerTest.xml`).

### Nit 3 — mutant RED and GREEN

Production already discards on Remove, so the red is a mutant red (the repo's pattern for coverage nits, as in
msgr-5-17 / msgr-3-18). Mutant, applied temporarily in `PreviewController.update()`:

```diff
-        if (current is PreviewDraft.Loaded) current.thumbnail?.let(discard)
+        if (current is PreviewDraft.Loaded) current.thumbnail?.let { }
```

Phase `nit3-mutant-red` (`--resource device`, Gradle managed device mediumPhoneApi35, macOS host):

```
./gradlew mediumPhoneApi35DebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.msgr.android.LinkPreviewRoundTripTest#aRemovedAutomaticPreviewIsNotFetchedAgainAndSendsTextOnly --console=plain
```

Result (mutant applied): 1 test, 1 failed, `:app:mediumPhoneApi35DebugAndroidTest FAILED`, exactly the new assertion:

```
LinkPreviewRoundTripTest > aRemovedAutomaticPreviewIsNotFetchedAgainAndSendsTextOnly[mediumPhoneApi35] FAILED
java.lang.AssertionError: outbox files after Remove expected:<[]> but was:<[outbox/1224b529-d6e4-4788-bb78-376b54de4c23]>
```

The earlier assertions (one blob uploaded, one outbox file before Remove) passed under the mutant, so the automatic
upload is observed and only the discard is missing. The mutant was reverted right after. The un-mutated test's GREEN
run is left to the gate's `instrumented` phase (scripts/ci/ui-tests.py `--mode focused`; its receipt
build/ui-selection.json records whether LinkPreviewRoundTripTest ran).

### Lint and compile (phase `lint-compile`)

```
./gradlew --continue :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :core:compileTestKotlin :app:ktlintCheck :app:detekt :core:ktlintCheck :core:detekt --console=plain -q
```

Result: exit 0, no findings.

### The gate

The full lane gate (`.claude/gate-plan.json`: check, r8-store-proxies, detekt-fixture, instrumented) is the lane's own
Gate step and was not run here.
