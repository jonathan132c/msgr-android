---
name: quality-gate
description: Use when checking that a change is ready: runs msgr-android's gate as four phases — `./gradlew build check` (compile, :core + :app unit tests, detekt, ktlintCheck, Android lint with warnings as errors, debug + release APKs), the release APK's store-proxy check, the detekt bad-fixture signal pin, and the instrumented tests on a Gradle Managed Device emulator.
---

!`git status --short`

## Phase manifest — declare EXACTLY these rows, in this order, from the repo root

| name | kind | argv | what it proves |
|---|---|---|---|
| `check` | check | `./gradlew build check --console=plain` | compiles both modules; runs `:core:test`, `:app:testDebugUnitTest`, `:core:detekt`, `:app:detekt`, `:core:ktlintCheck`, `:app:ktlintCheck`, `:app:lintDebug` (warnings as errors); assembles debug + release |
| `r8-store-proxies` | check | `python3 scripts/gate/r8-store-proxies.py` | reads the release APK `check` just assembled and REQUIRES every store handed to `dbHopping` (keys/DbHop.kt) to survive R8 as an interface under its own name — debug builds are not minified, so no test sees a release that cannot build its store proxies (2026-10-17..11-01: Messaging.get() threw on every call, no mail was ever fetched) |
| `detekt-fixture` | check | `bash scripts/gate/detekt-fixture.sh` | runs `./gradlew detekt -PdetektFixtures=true` with the committed bad-Log fixture compiled in and REQUIRES it to fail naming `BadLogUsage.kt:<line>` — the signal pin that the ForbiddenMethodCall rule is live |
| `instrumented` | test | `python3 scripts/ci/ui-tests.py --mode focused --receipt build/ui-selection.json -- ./gradlew mediumPhoneApi35DebugAndroidTest --console=plain` | boots a headless emulator (Gradle Managed Device, API 35) and runs mandatory smoke/native contracts plus changed-feature UI tests under `app/src/androidTest` — the Compose-screen, FLAG_SECURE, Keystore and network-policy criteria live here |

**Do NOT split `check` into per-task phases** (`:core:test`, `:app:lintDebug`, `:app:assembleDebug`, ...). `check` is Gradle's aggregate task and the acceptance criteria name this exact argv; a split run never executes detekt or ktlintCheck and proves nothing about them. The four rows above are already the independent phases.

All four are REQUIRED. `instrumented` is slow (first run downloads the system image; later runs boot in ~1–2 min) — that is the cost of actually executing the UI criteria instead of only compiling them.

## Iterating

While working on one module these are faster, but they are NOT gate phases and the gate always finishes on the manifest above:
- `./gradlew :core:test`
- `./gradlew :app:lintDebug`
- `./gradlew detekt ktlintCheck`
- `./gradlew :app:assembleDebug :app:assembleRelease`

Reports: lint `app/build/reports/lint-results-debug.html`; unit tests `core/build/reports/tests/`, `app/build/reports/tests/`; instrumented `app/build/reports/androidTests/managedDevice/`.

A non-zero exit is red. Fix the reported failure and do not bypass it: never add `-x test`, never widen the lint disable list, never turn off warningsAsErrors, never loosen `config/detekt/detekt.yml`, never `@Suppress` a detekt rule without a comment naming why.

---

The gate is exactly the three-row manifest above. A red result is fixed, never bypassed.

The committed UI policy uses the merge-base against origin/main plus working changes. Shared, unmapped, deleted or missing-history changes use the full suite. Acceptance proofs remain required. `make gate UI_TEST_MODE=full` is the complete final gate; `make ui-full` runs all instrumentation. The runner and policy are generated from gantry tools/ui-regression; regenerate canonical sources rather than hand-editing copies.
