# MSGR-11.220-ANDROID — the MSGR-27.14 review nit on the dark received waveform's played/unplayed gap: evidence

The one nit is declined, with the reason in source comments where it applies. No token value or behavior changed.

## The nit

The ticket's task text is cut off ("…The new dark recvW"). Its readable part says: in `Waveform` (`VoiceBubble.kt`)
played bars use `MsgrColors.accent` and a received note's unplayed bars now use `recvWaveformIdle`, and in dark theme
the two are only about 2.2:1 apart. The cited line (`Colors.kt:1234`) is stale (the file has under 500 lines); the
token is `DarkPalette.recvWaveformIdle` in today's `Colors.kt`.

## Decision: declined

From the committed dark values (WCAG relative luminance, flare 0.05):

| token | hex | luminance |
| --- | --- | --- |
| accent (played bars) | #F2F4F1 | 0.8993 |
| recv1 (fade stop, the lighter) | #4A5358 | 0.0835 |
| recv2 (fade stop) | #3E464B | 0.0592 |
| recvWaveformIdle (unplayed bars) | #9BA7A6 | 0.3738 |

- 3:1 from the played accent needs an unplayed luminance of at most (0.8993 + 0.05) / 3 - 0.05 = **0.2664**.
- MSGR-27.14's pinned floor (unplayed bars ≥ 3:1 on both received-bubble stops, WCAG 1.4.11) needs at least
  3 × (0.0835 + 0.05) - 0.05 = **0.3505**.

The ceiling is below the floor, so no `recvWaveformIdle` value meets both; even a pure-white accent leaves the
ceiling at 0.30. The floor is kept (the bars must read on the bubble). The best value on the floor reaches about
2.37:1 against today's 2.24:1, which is no real gain, so the token is unchanged.

The reason is in source comments where the nit applies: the `MsgrPalette.recvWaveformIdle` KDoc and a comment at
`DarkPalette.recvWaveformIdle` (`ui/theme/Colors.kt`), and one hex-free sentence in `Waveform`'s KDoc
(`ui/conversation/VoiceBubble.kt`; line `val idle = …` is untouched, as MonochromeTokensTest's source pin requires).

## The pin

`MonochromeTokensTest`'s new `no dark recvWaveformIdle can reach 3 to 1 from the played accent and on the recv stops
at once` re-derives the decline from `DarkPalette` on every run: the 3:1-from-accent ceiling must lie below the
3:1-on-recv floor (using the lighter recv stop), `recvWaveformIdle` must still meet the floor, and the played/unplayed
contrast must still be under 3:1. It goes red the day a palette change makes the nit addressable.

## Results

Runs used the kit's `test_lifecycle.py run` controller in the worktree on macOS (pure JVM, no device):

```
./gradlew --console=plain :app:testDebugUnitTest --tests=app.msgr.android.ui.theme.MonochromeTokensTest
```

### No pre-fix red

A decline changes no behavior, so there is no pre-fix red to show. The pin's signal is shown with a mutant instead.

### Mutant red (reverted)

The plan's suggested mutant (dark `accent` → #808080) does NOT flip the inequality: a darker accent lowers the
ceiling further. That run failed only the byte-for-byte hex test; the new test stayed green, as the arithmetic says.

The load-bearing mutant is a darker recv pair: dark `recv1` and `recv2` both → #2A3338. Result: 12 tests, 2 failures —
the hex spec (`dark recv1 is 0xFF2A3338`) and the new test:

```
3:1-from-accent ceiling 0.2664 is not below the 3:1-on-recv floor 0.1944: the nit is addressable
```

### Post-revert green

With the mutant reverted, MonochromeTokensTest: 12 tests, 0 failures (the new test included).

### Lint and compile

`./gradlew --continue -q :app:detekt :app:ktlintCheck :app:compileDebugUnitTestKotlin` is green.

## Lane gate (AC2)

The delivery lane's Gate phase runs the `.claude/gate-plan.json` gate on the final revision; the `instrumented` phase
is required because the diff touches `app/src/main` (comment lines in `Colors.kt` and `VoiceBubble.kt` only). The lane
records the receipts. Only the targeted runs above were made here.

Changed files: `app/src/main/kotlin/app/msgr/android/ui/theme/Colors.kt` (comments),
`app/src/main/kotlin/app/msgr/android/ui/conversation/VoiceBubble.kt` (KDoc),
`app/src/test/kotlin/app/msgr/android/ui/theme/MonochromeTokensTest.kt` (one added test), this file, and `CLAUDE.md`.
