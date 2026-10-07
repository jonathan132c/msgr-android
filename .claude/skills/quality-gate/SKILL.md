---
name: quality-gate
description: Use when checking that a change is ready: runs msgr-android's gate (./gradlew build check), which compiles both modules, runs the :core JUnit 5 tests, runs Android lint with warnings as errors, and assembles the debug and release APKs.
---

!`git status --short`

Run the gate from the repo root:

```
./gradlew build check
```

This single command covers everything: :core:test, :app:lintDebug, and :app:assembleDebug plus :app:assembleRelease, with Kotlin allWarningsAsErrors on both modules. A non-zero exit is red. Fix the reported failure and do not bypass it: never add `-x test`, never widen the lint disable list, and never turn off warningsAsErrors.

When working on one module, you can iterate faster with these, but always finish on the full gate:
- `./gradlew :core:test`
- `./gradlew :app:lintDebug`
- `./gradlew :app:assembleDebug :app:assembleRelease`

The lint report is at app/build/reports/lint-results-debug.html. The test reports are under core/build/reports/tests/.

---

The gate is exactly ./gradlew build check. A red result is fixed, never bypassed.
