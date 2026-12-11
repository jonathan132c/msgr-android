# MSGR-11.248-ANDROID — implementation evidence

Fast follow: one review nit from MSGR-23.18-ANDROID, addressed (not declined).

## Nit and cause

Source: the MSGR-23.18 verify findings (`impl/verify/msgr-23-18-android/findings.json`). `storiesActiveRing`'s KDoc
called the active own-story ring "the same solid 2.5 dp accent as the artboard's New-row ring", yet it was backed by its
own `private val ACTIVE_RING = 2.5.dp` two lines below `NEW_RING = 2.5.dp`. Nothing tied the two together, so changing
one would silently desynchronise them. The finding's own fix: back it with `NEW_RING`.

## Decision

Addressed in the diff; no decline comment is needed. `storiesActiveRing` now reads `NEW_RING`, the constant behind
`storiesNewRing`; `ACTIVE_RING` is deleted; the KDoc says why. Both rings stay 2.5 dp (no behavior change), and the
public property names, `storiesActivePreviewInset`, StoriesAvatar.kt and MyStoryCard.kt are untouched.

## Change

- `app/.../ui/theme/StoriesDimens.kt`: `val MsgrDimens.storiesActiveRing: Dp get() = NEW_RING`; `ACTIVE_RING` removed;
  KDoc extended by one sentence.
- `app/src/test/.../ui/theme/StoriesRingTokensTest.kt` (new, JUnit 5): `the active own-story ring is the New-row ring
  token` (active == New-row) and `both solid rings stay the artboard's 2_5 dp` (the no-behavior-change guard).
- docs: this note, CLAUDE.md's "My story with an active story" section and the docs/evidence list.

## Pre-fix signal

- Structural, on the unchanged source: `grep -n ACTIVE_RING .../StoriesDimens.kt` printed lines 73
  (`val MsgrDimens.storiesActiveRing: Dp get() = ACTIVE_RING`) and 147 (`private val ACTIVE_RING = 2.5.dp`); two
  `= 2.5.dp` constants existed (NEW_RING, ACTIVE_RING).
- Mutant red (planned, NOT run): a plain equality test passes before the fix (both are 2.5), so the red proof is
  `NEW_RING = 3.dp` on the pre-fix source, which would leave the active ring at 2.5 and fail the tie test. The run was
  queued behind other lanes' device units for several minutes and was cancelled to keep the round bounded; the claim
  rests on reading the pre-fix source (an independent literal), not on an observed red.

## Post-fix results

- `./gradlew --console=plain :app:testDebugUnitTest --tests=app.msgr.android.ui.theme.StoriesRingTokensTest` (lifecycle
  wrapper, worktree cwd): `StoriesRingTokensTest` 2 tests, 0 failures, 0 errors (both tests green on the fixed source).
- `grep -n ACTIVE_RING .../StoriesDimens.kt` prints nothing; one `= 2.5.dp` constant remains in the file's ring block.
- `./gradlew --console=plain :app:testDebugUnitTest --tests=...StoriesRingTokensTest :app:detekt :app:ktlintCheck
  :app:compileDebugUnitTestKotlin` (lifecycle wrapper): exit 0. A first run failed `:app:detekt` MaxLineLength on the
  new test's assertion line; the two values were hoisted into locals and the rerun is clean.
- Not run: the post-fix mutant (`NEW_RING = 3.dp` on the fixed source, expecting the tie test green and the value
  guard red), for the same queue-cost reason as the pre-fix mutant.
- Instrumented selection: the focused policy maps no Stories UI class to `ui/theme/StoriesDimens.kt`, so the instrumented
  phase runs smoke + always and records `unmapped-or-shared` for this file (`fullSuitePending`). No Stories UI test is
  selected by the gate; the rendered ring is unchanged because the stroke width input is numerically identical (2.5 dp).
- Full lane gate: run by the workflow's Gate phase.
