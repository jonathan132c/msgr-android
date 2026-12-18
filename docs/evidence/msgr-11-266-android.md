# MSGR-11.266-ANDROID — implementation evidence

Fast follow: the one review nit from MSGR-5.25-ANDROID (reaction notification copy). The ticket text is cut off
mid-sentence ("In editors, diffs and rev…"); it was matched by symbol and the intent read from the code. The nit is
**addressed**, not declined.

## Nit and resolution

`ReactionCopy.kt` lines 29-30: `VARIATION_SELECTOR_TEXT` held a raw U+FE0E and `VARIATION_SELECTOR_EMOJI` a raw U+FE0F
inside a char literal. Both are invisible in editors, diffs and reviews, so a reader sees an empty-looking literal and
cannot tell the two apart. They are now Kotlin Unicode escapes (a backslash, `u`, then the four hex digits FE0E / FE0F),
still `Char` consts, so `.code` in `base()` compares identically, under a one-line comment naming the code points. The
KDoc's example glyphs (the heart-on-fire ZWJ sequence held an invisible U+FE0F and U+200D) are respelled in code-point
notation, so the file holds no invisible code point at all. Leaving them would have made the guard below either flag the
comment or have to skip comments, which would weaken it.

Scoped decision, not a decline: `ReactionCopyTest`'s verb cases keep their raw variation-selector literals as test data
(the ticket names only `ReactionCopy.kt`, and AC2 forbids a change beyond the listed nit). The guard reads only
`ReactionCopy.kt`.

Editing note: some editing paths turn such an escape back into the code point when they write it (this change's first
write did exactly that, and the guard caught it), so the escapes were produced with `chr(92)` in a one-line rewrite and
the guard is what pins the result.

## Change

- `app/src/main/kotlin/app/msgr/android/notify/ReactionCopy.kt`: the two consts, one comment, two KDoc sentences.
- `app/src/test/kotlin/app/msgr/android/notify/ReactionCopyTest.kt`: one added case, `the source spells its variation
  selectors as escapes, never as invisible literals`. It reads `src/main/kotlin/.../ReactionCopy.kt` (Gradle runs :app
  unit tests from the module directory, as SoundAssetsTest relies on), asserts the file exists first (a moved path fails
  loudly, never vacuously), then lists every U+FE00..U+FE0F and U+200D code point as `line N: U+XXXX`.
- docs: this note, CLAUDE.md's MSGR-5.25 section and evidence list.

No :core, manifest, resource, build-script, contract or ui-policy change; no behavior change.

## Tests

- Pre-fix red (the guard added, `ReactionCopy.kt` untouched): `:app:testDebugUnitTest --tests
  app.msgr.android.notify.ReactionCopyTest` — 5 tests, 1 failed (the guard), the four verb cases green. Message:
  `invisible code points in ReactionCopy.kt, spell them as escapes: [line 23: U+FE0F, line 23: U+200D, line 29: U+FE0E,
  line 30: U+FE0F]`. Line 23 is the KDoc's heart-on-fire example; lines 29-30 are the nit.
- Post-fix: see Results.

## Results

Every command ran through the lifecycle wrapper from the worktree.

- Before the escapes were in place (the guard added, the verb classes run alongside): `:app:testDebugUnitTest --tests
  ReactionCopyTest --tests ReactionNoticeCopyTest --tests MessageNotifierReactionTest --tests NotificationGateTest` — 36
  tests, 1 failed (the guard); the other 35 green, so the guard is the only thing that sees the nit.
- After the fix, the same command: BUILD SUCCESSFUL, all 36 green (ReactionCopyTest 5/5, plus the named regressions
  ReactionNoticeCopyTest, MessageNotifierReactionTest and NotificationGateTest, which prove no behavior change).
- `:app:testReleaseUnitTest --tests app.msgr.android.notify.ReactionCopyTest :app:ktlintCheck :app:detekt :app:lintDebug
  :app:compileDebugUnitTestKotlin`: BUILD SUCCESSFUL (mirrors the focused app-release-unit phase, plus lint and the
  test sources' compile).

## Gate

Only the lane's Gate receipts establish AC2 (every required phase exits 0). The local runs above are targeted proof only.
