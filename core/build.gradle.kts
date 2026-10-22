plugins {
    jacoco
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.detekt)
    alias(libs.plugins.ktlint)
    // The protocol-store CONTRACT (ProtocolStoreContractTest, MSGR-3.3-ANDROID) lives in src/testFixtures so the
    // same suite runs here against the in-memory store and in :app's androidTest against SqlCipherProtocolStore.
    `java-test-fixtures`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
    }
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
}

ktlint {
    version.set(libs.versions.ktlint)
}

// ktlint-gradle wires its per-source-set check tasks into `check` directly, so the aggregate `ktlintCheck` never
// appears in a `./gradlew build check` run. Make `check` go through it, so the task listing names it (AC1).
tasks.named("check") { dependsOn("ktlintCheck") }

// ForbiddenMethodCall (no android.util.Log / println / System.out) needs type resolution, which only the
// per-source-set tasks have; the plain `detekt` task (which `check` runs) silently skips it. Make `detekt`
// pull in the type-resolved run so both `./gradlew detekt` and `./gradlew check` enforce the rule.
tasks.named("detekt") {
    dependsOn("detektMain", "detektTest")
}

tasks.withType<io.gitlab.arturbosch.detekt.Detekt>().configureEach {
    jvmTarget = "17"
}

dependencies {
    // Pure-JVM JSON for the registration wire models; no Android artifact enters :core.
    implementation(libs.kotlinx.serialization.json)
    // libsignal's JVM artifact (AGPL-3.0, host natives): the protocol stores and their contract are JVM-testable.
    // `api` because the store types (SignalProtocolStore, IdentityKey, ...) are part of :core's public surface.
    api(libs.libsignal.client)
    // Settings and AppLock (MSGR-3.8-ANDROID) expose Flow/StateFlow, so coroutines are part of :core's public surface.
    // Pure JVM (Apache-2.0); no Android artifact enters :core.
    api(libs.kotlinx.coroutines.core)

    // The contract carries JUnit 5 @Test annotations; consumers bring their own runner (JUnit 4 on a device), so the
    // dependency stays implementation-scoped and never leaks onto :app's androidTest classpath.
    testFixturesImplementation(libs.junit.jupiter)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    // ContentSchemaVectorsTest (MSGR-3.6-ANDROID) checks the codec against the vectors in docs/content-schema.md, the
    // byte contract iOS reproduces; declared as an input so editing the doc re-runs the tests.
    val contentSchema = rootProject.file("docs/content-schema.md")
    inputs.file(contentSchema)
    systemProperty("msgr.contentSchema", contentSchema.path)
    // SafetyNumberVectorsTest (MSGR-2.6-ANDROID) checks the safety-number vectors in docs/safety-number.md, the
    // contract iOS reproduces; an input for the same reason.
    val safetyNumber = rootProject.file("docs/safety-number.md")
    inputs.file(safetyNumber)
    systemProperty("msgr.safetyNumber", safetyNumber.path)
    // ProvisioningVectorsTest (MSGR-7.2-ANDROID) checks the device-linking vector in docs/provisioning.md, the contract
    // iOS and the new-device side reproduce; an input for the same reason.
    val provisioning = rootProject.file("docs/provisioning.md")
    inputs.file(provisioning)
    systemProperty("msgr.provisioning", provisioning.path)
    // LinkPreviewFixtureTest (MSGR-5.12-ANDROID) decodes the link-preview fixture iOS (MSGR-5.13-IOS) commits byte for
    // byte; an input for the same reason.
    val linkPreviewFixture = rootProject.file("docs/link-preview-fixture.json")
    inputs.file(linkPreviewFixture)
    systemProperty("msgr.linkPreviewFixture", linkPreviewFixture.path)
}

// Coverage includes every compiled production class, including classes no test loads.
jacoco {
    toolVersion = libs.versions.jacoco.get()
}
tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}
