plugins {
    jacoco
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.google.services) apply false
}

// Unit coverage for both production modules. Device tests are a separate required CI job.
jacoco {
    toolVersion = libs.versions.jacoco.get()
}
val unitCoverageData = files(
    "core/build/jacoco/test.exec",
    "app/build/outputs/unit_test_code_coverage/debugUnitTest/testDebugUnitTest.exec",
)
tasks.register<JacocoReport>("unitCoverageReport") {
    dependsOn(":core:test", ":app:testDebugUnitTest")
    executionData(unitCoverageData)
    classDirectories.setFrom(
        fileTree("core/build/classes/kotlin/main"),
        fileTree("app/build/tmp/kotlin-classes/debug") {
            exclude("**/R.class", "**/R$*.class", "**/BuildConfig.class")
        },
    )
    sourceDirectories.setFrom(files("core/src/main/kotlin", "app/src/main/kotlin", "app/src/main/java"))
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

// Attach enforcement to the same check aggregate that the local gate and CI already run.
val coverageCheck = tasks.register<Exec>("coverageCheck") {
    dependsOn("unitCoverageReport")
    doFirst {
        unitCoverageData.forEach { data ->
            check(data.isFile && data.length() > 0) { "Missing unit coverage execution data: $data" }
        }
    }
    commandLine("python3", "scripts/ci/coverage.py")
}
// MSGR-17.3/17.10-ANDROID: the release + nightly workflows stay scheduled and dispatchable, the nightly runs no UI
// tests (the unit gate only), while PRs keep focused UI and pushes to main and the release the full suite with its
// producer receipt
// (test/test_ui_schedule.py, pure stdlib). On the check aggregate so every gate run executes it; no declared outputs,
// so it is never skipped as up to date.
val uiScheduleCheck = tasks.register<Exec>("uiScheduleCheck") {
    workingDir = rootDir
    commandLine("python3", "-m", "unittest", "discover", "-s", "test", "-p", "test_ui_*.py", "-v")
}
subprojects {
    tasks.matching { it.name == "check" }.configureEach {
        dependsOn(coverageCheck)
        dependsOn(uiScheduleCheck)
    }
}
