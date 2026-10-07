// DETEKT SIGNAL FIXTURE — never shipped, never fixed.
//
// This file exists to keep the detekt gate honest (AGENTS.md: pin a feature on its SIGNAL, not just its
// handler). ForbiddenMethodCall only fires under type resolution, so a mis-wired `detekt` task passes green
// while catching nothing. CI compiles this file into :app's debug source set (-PdetektFixtures=true) and
// asserts `./gradlew detekt` exits non-zero naming this file and the Log.d line below.
package app.msgr.android.fixtures

internal object BadLogUsage {
    fun leak() {
        android.util.Log.d("x", "y")
    }
}
