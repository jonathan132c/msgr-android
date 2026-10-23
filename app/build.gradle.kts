import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.detekt)
    alias(libs.plugins.ktlint)
    // MSGR-3.7-ANDROID: turns app/google-services.json into Firebase's string resources (FCM wake). Security: it adds
    // no permission or component itself; firebase-messaging's merged manifest is documented in AndroidManifest.xml.
    alias(libs.plugins.google.services)
}

// Firebase config (MSGR-3.7-ANDROID). The real app/google-services.json is gitignored: CI's release job writes it from
// a secret, a developer drops in their own. Without it, the committed placeholder (dummy project "msgr-placeholder") is
// copied in at configuration time so `./gradlew build check` stays green on a clean clone, in CI and in a worktree. A
// placeholder build boots fine but never receives a push — and verifyFirebaseConfig below refuses to sign one.
val firebasePlaceholderProjectId = "msgr-placeholder"
val googleServicesJson: File = file("google-services.json")
if (!googleServicesJson.exists()) {
    rootProject.file("config/firebase/google-services.placeholder.json").copyTo(googleServicesJson)
}

// Server endpoint + TLS pin, both from gradle.properties (overridable with -P). Security-relevant:
// MSGR_BASE_URL is enforced https:// by verifyMsgrBaseUrl below; MSGR_HOST_PIN, when set, adds a <pin-set> for
// the base URL's host on top of the committed cleartext-blocking network_security_config.xml.
val msgrBaseUrl: Provider<String> = providers.gradleProperty("MSGR_BASE_URL").orElse("")
// MSGR_PUBLIC_BASE_URL (MSGR-3.9-ANDROID) is the web base of shareable links (<base>/u/<username>, also the QR code's
// payload); verifyMsgrBaseUrl enforces https:// with a host, so a blank value can never bake "/u/..." into a share.
val msgrPublicBaseUrl: Provider<String> = providers.gradleProperty("MSGR_PUBLIC_BASE_URL").orElse("")
val msgrHostPin: Provider<String> = providers.gradleProperty("MSGR_HOST_PIN").orElse("")
val msgrHostPins: List<String> = msgrHostPin.get().split(',').map { it.trim() }.filter { it.isNotEmpty() }

// MSGR LAB (lab/* branches only, never upstream main): -PMSGR_LAB_CA_FILE=<PEM> enables the `lab` build type, a
// debuggable app.msgr.android.lab that trusts that one lab CA (and no other) for MSGR_BASE_URL's host only, under the
// MSGR_HOST_PIN pin-set; every other host keeps the system-CA baseline and cleartext stays blocked everywhere. Unset
// (CI, release, every upstream workflow) the lab variant is disabled and the build is exactly upstream's.
val msgrLabCaFile: String? = providers.gradleProperty("MSGR_LAB_CA_FILE").orNull?.takeIf { it.isNotBlank() }

// Detekt signal fixture (config/detekt/fixtures/bad/) joins the debug source set ONLY when CI asks for it with
// -PdetektFixtures=true, so it never ships and the normal gate stays green.
val detektFixtures: Boolean = providers.gradleProperty("detektFixtures").map { it.toBoolean() }.getOrElse(false)

// Release signing: the UPLOAD keystore comes only from the environment (CI secrets — .github/workflows/
// android-release.yml). Absent, the release build stays unsigned exactly as before, so the gate needs no key.
val uploadKeystore: String? = providers.environmentVariable("MSGR_UPLOAD_KEYSTORE").orNull

android {
    namespace = "app.msgr.android"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.msgr.android"
        minSdk = 26
        targetSdk = 35
        // Play needs a monotonic versionCode: the nightly passes its run number as -PMSGR_VERSION_CODE.
        versionCode = providers.gradleProperty("MSGR_VERSION_CODE").map(String::toInt).getOrElse(1)
        versionName = "0.1.0"
        // MsgrTestRunner (androidTest) grants POST_NOTIFICATIONS before any test starts (MSGR-3.7-ANDROID), so the API 33+
        // permission dialog can never cover a Compose screen under test.
        testInstrumentationRunner = "app.msgr.android.MsgrTestRunner"

        buildConfigField("String", "MSGR_BASE_URL", "\"${msgrBaseUrl.get()}\"")
        buildConfigField("String", "MSGR_PUBLIC_BASE_URL", "\"${msgrPublicBaseUrl.get()}\"")
        buildConfigField("String", "MSGR_HOST_PIN", "\"${msgrHostPin.get()}\"")
        // Blank pin => the committed no-pin baseline; otherwise the generated config that adds the <pin-set>.
        manifestPlaceholders["networkSecurityConfig"] =
            if (msgrHostPins.isEmpty()) "@xml/network_security_config" else "@xml/network_security_config_pinned"
        // MSGR-6.2-ANDROID: the group invite App Link <MSGR_PUBLIC_BASE_URL>/g/<linkId> is filtered on exactly this host
        // and path prefix (verifyMsgrBaseUrl already refuses a base that is not https:// with a host).
        val publicLink = runCatching { URI(msgrPublicBaseUrl.get()) }.getOrNull()
        manifestPlaceholders["msgrPublicHost"] = publicLink?.host.orEmpty()
        manifestPlaceholders["msgrGroupLinkPrefix"] = publicLink?.path.orEmpty().trimEnd('/') + "/g/"
    }

    signingConfigs {
        if (uploadKeystore != null) {
            create("upload") {
                storeFile = file(uploadKeystore)
                storePassword = providers.environmentVariable("MSGR_UPLOAD_STORE_PASSWORD").orNull
                keyAlias = providers.environmentVariable("MSGR_UPLOAD_KEY_ALIAS").getOrElse("upload")
                keyPassword = providers.environmentVariable("MSGR_UPLOAD_KEY_PASSWORD").orNull
            }
        }
    }

    buildTypes {
        debug {
            enableUnitTestCoverage = true
        }
        // MSGR LAB: see msgrLabCaFile above. Debug in every respect except its id, name and network policy.
        create("lab") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".lab"
            versionNameSuffix = "-lab"
            matchingFallbacks += "debug"
            manifestPlaceholders["networkSecurityConfig"] = "@xml/network_security_config_lab"
        }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (uploadKeystore != null) {
                signingConfig = signingConfigs.getByName("upload")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // Required by libsignal-android: its AAR metadata declares coreLibraryDesugaringEnabled=true and AGP's
        // checkAarMetadata fails the build unless the consuming app desugars as well.
        isCoreLibraryDesugaringEnabled = true
    }

    packaging {
        resources {
            // The :core test fixtures bring the JUnit 5 jars onto the androidTest classpath (MSGR-3.3-ANDROID's
            // ProtocolStoreContractTest is a Jupiter class); six of them ship the same META-INF licence files,
            // which the instrumented APK merge refuses as duplicates. Licences carry no runtime behaviour.
            excludes += setOf("META-INF/LICENSE.md", "META-INF/LICENSE-notice.md")
            // libsignal's jars also carry its macOS and Windows desktop libraries as Java resources (six files,
            // ~127 MB); no Android device can load them, so keep them out of every APK and bundle.
            excludes += setOf("**/*.dylib", "**/*.dll")
        }
        jniLibs {
            // libsignal-android ships a second, test-only native library (~75 MB per ABI) next to libsignal_jni.so;
            // nothing loads it in the app, so keep it out of every APK.
            excludes += "**/libsignal_jni_testing.so"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets {
        // MSGR LAB: the lab build type logs like debug (MsgrLogger / CallStatsLog live in src/debug and src/release).
        getByName("lab").kotlin.srcDir("src/debug/kotlin")
        if (detektFixtures) {
            getByName("debug").kotlin.srcDir(rootProject.file("config/detekt/fixtures/bad"))
        }
    }

    testOptions {
        unitTests.all { it.useJUnitPlatform() }
        // Gradle Managed Device: `./gradlew mediumPhoneApi35DebugAndroidTest` boots a headless emulator and runs
        // app/src/androidTest — the gate's `instrumented` phase, so the Compose-screen criteria are executed, not
        // just compiled. Image downloads once (system-images;android-35;google_apis;arm64-v8a).
        managedDevices {
            localDevices {
                create("mediumPhoneApi35") {
                    device = "Medium Phone"
                    apiLevel = 35
                    systemImageSource = "google"
                }
            }
        }
    }

    lint {
        warningsAsErrors = true
        // Version-freshness checks read the live network or the runner's installed SDK platforms; they would
        // turn the gate red on every upstream release (OldTargetApi fired on CI's platform-36 image, not locally).
        disable += listOf("GradleDependency", "AndroidGradlePluginVersion", "OldTargetApi")
    }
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
    android.set(true)
}

// ktlint-gradle wires its per-source-set check tasks into `check` directly, so the aggregate `ktlintCheck` never
// appears in a `./gradlew build check` run. Make `check` go through it, so the task listing names it (AC1).
tasks.named("check") { dependsOn("ktlintCheck") }

// ForbiddenMethodCall (no android.util.Log / println / System.out) needs type resolution, which only the
// per-variant tasks have; the plain `detekt` task (which `check` runs) silently skips it on Android. Make
// `detekt` pull in the type-resolved runs so both `./gradlew detekt` and `./gradlew check` enforce the rule.
tasks.named("detekt") {
    dependsOn("detektDebug", "detektRelease")
}

tasks.withType<io.gitlab.arturbosch.detekt.Detekt>().configureEach {
    jvmTarget = "17"
}

// Build-time https:// check for MSGR_BASE_URL, run before every variant build. Fails (never warns): a cleartext
// base URL would be refused at runtime by network_security_config anyway, so catch it where it is cheapest.
// Also logs loudly when MSGR_HOST_PIN is blank — allowed (CI has no pin), but never silent.
val verifyMsgrBaseUrl =
    tasks.register("verifyMsgrBaseUrl") {
        val baseUrl = msgrBaseUrl
        val publicBaseUrl = msgrPublicBaseUrl
        val pinBlank = msgrHostPins.isEmpty()
        doLast {
            val publicUrl = publicBaseUrl.get()
            if (!publicUrl.startsWith("https://") || URI(publicUrl).host.isNullOrBlank()) {
                throw GradleException(
                    "MSGR_PUBLIC_BASE_URL must be https:// with a host (set in gradle.properties or " +
                        "-PMSGR_PUBLIC_BASE_URL) — got '$publicUrl'",
                )
            }
            val url = baseUrl.get()
            if (!url.startsWith("https://")) {
                throw GradleException(
                    "MSGR_BASE_URL must start with https:// (set in gradle.properties or -PMSGR_BASE_URL) — got '$url'",
                )
            }
            if (URI(url).host.isNullOrBlank()) {
                throw GradleException("MSGR_BASE_URL has no host — got '$url'")
            }
            if (pinBlank) {
                logger.warn(
                    "MSGR_HOST_PIN IS BLANK — PIN-SET OMITTED. This build trusts any CA-valid certificate for " +
                        "$url (cleartext is still blocked). Set MSGR_HOST_PIN for a release build.",
                )
            }
        }
    }
tasks.named("preBuild") { dependsOn(verifyMsgrBaseUrl) }

// A SIGNED release (MSGR_UPLOAD_KEYSTORE set) must carry the real Firebase config: a placeholder build would install and
// run but never wake for a message, so it fails here rather than ship. Unsigned builds (the gate) are not affected.
// -PMSGR_FIREBASE_PLACEHOLDER_OK=true is the one explicit exception, for a signed build that is never published (the
// nightly's artifact-only run until its FIREBASE_GOOGLE_SERVICES_JSON secret exists; android-release.yml refuses it when
// publishing to Play).
val firebasePlaceholderOk: Boolean =
    providers.gradleProperty("MSGR_FIREBASE_PLACEHOLDER_OK").map { it.toBoolean() }.getOrElse(false)
val verifyFirebaseConfig =
    tasks.register("verifyFirebaseConfig") {
        val signed = uploadKeystore != null && !firebasePlaceholderOk
        val config = googleServicesJson
        val placeholderId = firebasePlaceholderProjectId
        doLast {
            if (signed && config.readText().contains("\"$placeholderId\"")) {
                throw GradleException(
                    "app/google-services.json is the placeholder ($placeholderId) but this release is signed — write the " +
                        "real Firebase config before signing.",
                )
            }
        }
    }
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(verifyFirebaseConfig) }

/** Writes res/xml/network_security_config_pinned.xml (baseline + <pin-set> for the base URL's host). */
abstract class GeneratePinnedNetworkSecurityConfig : DefaultTask() {
    @get:Input
    abstract val baseUrl: Property<String>

    @get:Input
    abstract val pins: ListProperty<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val dir = outputDir.get().asFile
        dir.deleteRecursively()
        if (pins.get().isEmpty()) return
        val host = URI(baseUrl.get()).host
        val pinLines = pins.get().joinToString("\n") { "            <pin digest=\"SHA-256\">$it</pin>" }
        val xml = dir.resolve("xml/network_security_config_pinned.xml")
        xml.parentFile.mkdirs()
        xml.writeText(
            """
            |<?xml version="1.0" encoding="utf-8"?>
            |<!-- GENERATED from MSGR_HOST_PIN by :app:generate<Variant>PinnedNetworkSecurityConfig — do not edit. -->
            |<network-security-config>
            |    <base-config cleartextTrafficPermitted="false">
            |        <trust-anchors>
            |            <certificates src="system" />
            |        </trust-anchors>
            |    </base-config>
            |    <domain-config cleartextTrafficPermitted="false">
            |        <domain includeSubdomains="false">$host</domain>
            |        <pin-set>
            |$pinLines
            |        </pin-set>
            |    </domain-config>
            |</network-security-config>
            |
            """.trimMargin(),
        )
    }
}

/** MSGR LAB: writes res/raw/msgr_lab_ca.pem and res/xml/network_security_config_lab.xml for the lab variant only. */
abstract class GenerateLabNetworkSecurityConfig : DefaultTask() {
    @get:Input
    abstract val baseUrl: Property<String>

    @get:Input
    abstract val pins: ListProperty<String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val caFile: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val dir = outputDir.get().asFile
        dir.deleteRecursively()
        val pem = caFile.get().asFile.readText()
        if (!pem.contains("-----BEGIN CERTIFICATE-----") || pem.contains("PRIVATE KEY")) {
            throw GradleException("MSGR_LAB_CA_FILE must be a PEM CA certificate and nothing else (never a key)")
        }
        if (pins.get().isEmpty()) {
            throw GradleException("the lab build requires MSGR_HOST_PIN (SHA-256 SPKI pin of the lab CA)")
        }
        val host = URI(baseUrl.get()).host
        dir.resolve("raw").mkdirs()
        dir.resolve("raw/msgr_lab_ca.pem").writeText(pem)
        val pinLines = pins.get().joinToString("\n") { "            <pin digest=\"SHA-256\">$it</pin>" }
        val xml = dir.resolve("xml/network_security_config_lab.xml")
        xml.parentFile.mkdirs()
        xml.writeText(
            """
            |<?xml version="1.0" encoding="utf-8"?>
            |<!-- GENERATED for the MSGR LAB build type only (MSGR_LAB_CA_FILE) — do not edit, never in release. -->
            |<network-security-config>
            |    <base-config cleartextTrafficPermitted="false">
            |        <trust-anchors>
            |            <certificates src="system" />
            |        </trust-anchors>
            |    </base-config>
            |    <domain-config cleartextTrafficPermitted="false">
            |        <domain includeSubdomains="false">$host</domain>
            |        <trust-anchors>
            |            <certificates src="@raw/msgr_lab_ca" />
            |        </trust-anchors>
            |        <pin-set>
            |$pinLines
            |        </pin-set>
            |    </domain-config>
            |</network-security-config>
            |
            """.trimMargin(),
        )
    }
}

androidComponents {
    // MSGR LAB: the lab variant exists only when MSGR_LAB_CA_FILE is given.
    beforeVariants(selector().withBuildType("lab")) { it.enable = msgrLabCaFile != null }
    onVariants { variant ->
        if (variant.buildType == "lab") {
            val labGenerator =
                tasks.register<GenerateLabNetworkSecurityConfig>("generateLabNetworkSecurityConfig") {
                    baseUrl.set(msgrBaseUrl)
                    pins.set(msgrHostPins)
                    caFile.set(file(msgrLabCaFile!!))
                }
            variant.sources.res?.addGeneratedSourceDirectory(labGenerator, GenerateLabNetworkSecurityConfig::outputDir)
        }
        // One generator per variant: AGP owns each task's output location and merges it into that variant's res.
        val generator =
            tasks.register<GeneratePinnedNetworkSecurityConfig>(
                "generate${variant.name.replaceFirstChar { it.uppercase() }}PinnedNetworkSecurityConfig",
            ) {
                baseUrl.set(msgrBaseUrl)
                pins.set(msgrHostPins)
            }
        variant.sources.res?.addGeneratedSourceDirectory(generator, GeneratePinnedNetworkSecurityConfig::outputDir)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.navigation.compose)
    // MsgrHttp: the app's one HTTP client (registration now, every authenticated route later).
    implementation(libs.okhttp)
    // Identity key pair + registration id generation (AGPL-3.0, native code per ABI).
    implementation(libs.libsignal.android)
    // EncryptedSharedPreferences on a Keystore MasterKey: the only home of the device credential.
    implementation(libs.androidx.security.crypto)
    // msgr.db (MSGR-3.3-ANDROID): SQLCipher Community Edition (BSD-style, native libsqlcipher.so per ABI) behind
    // androidx SupportSQLiteOpenHelper, and the single-writer dispatcher every protocol-store call runs on.
    implementation(libs.sqlcipher.android)
    implementation(libs.androidx.sqlite)
    implementation(libs.kotlinx.coroutines.core)
    // App lock (MSGR-3.8-ANDROID): BiometricPrompt (merges the normal install-time USE_BIOMETRIC / USE_FINGERPRINT
    // permissions; no runtime prompt, no data access), ProcessLifecycleOwner for the background grace
    // (lifecycle-process, declared once in the MSGR-3.4 block below), and the
    // FragmentActivity BiometricPrompt hosts on, pinned so lint sees a fragment that matches activity 1.10.
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment.ktx)
    // MSGR-3.4-ANDROID: ProcessLifecycleOwner's ON_START runs the pre-key refresh each time the app comes to the
    // foreground. Exposes nothing new: its merged manifest adds only androidx.startup's non-exported
    // InitializationProvider, and no permission. The MSGR-3.8 app lock's background grace uses it too.
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.common)
    // MSGR-3.7-ANDROID: FCM wake (Apache-2.0, Google Maven). Security: merges the normal install-time permissions
    // WAKE_LOCK, ACCESS_NETWORK_STATE and com.google.android.c2dm.permission.RECEIVE, the app-private
    // <applicationId>.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION, Google's own (permission-protected) FirebaseInstanceIdReceiver,
    // and non-exported FirebaseInitProvider / ComponentDiscoveryService entries; it reads nothing on the device. The push
    // carries no content: MsgrMessagingService reads only data["wake"].
    implementation(libs.firebase.messaging)
    // Username QR code (MSGR-3.9-ANDROID): ZXing core, the only dependency that ticket adds. Apache-2.0, pure Java,
    // no native code, no manifest entries or permissions; it only encodes the shareable link into a module matrix.
    implementation(libs.zxing.core)
    // Safety-number scan (MSGR-2.6-ANDROID). Security: these merge no permission (CAMERA is declared, with its reason,
    // in our manifest) and read nothing until the user taps Scan. CameraX (Apache-2.0) gives the preview and frames;
    // ML Kit's BUNDLED barcode model (ML Kit terms, closed-source) decodes QR codes on device — the model is in the APK,
    // so no download and no network at scan time. ML Kit's merged manifest adds only its non-exported
    // MlKitComponentDiscoveryService / MlKitInitProvider and Google's datatransport, which FCM already brings.
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.mlkit.barcode.scanning)
    // Attachments (MSGR-5.4-ANDROID): androidx ExifInterface (Apache-2.0, pure Java, no manifest entries or permissions)
    // reads a photo's orientation before it is re-encoded, and proves the re-encoded JPEG holds no GPS tag before upload.
    // It only ever reads in-memory bytes; it never writes a file.
    implementation(libs.androidx.exifinterface)
    // 1:1 calls (MSGR-8.2-ANDROID): Stream's prebuilt libwebrtc (Apache-2.0, Maven Central) — PeerConnectionFactory,
    // DTLS-SRTP media (never disabled), the default JavaAudioDeviceModule and Camera2 capture. Security: the AAR merges
    // only INTERNET and ACCESS_NETWORK_STATE (both already present) and no component (RECORD_AUDIO, CAMERA and
    // MODIFY_AUDIO_SETTINGS are declared, with their reasons, in our manifest); it opens the network only toward the TURN relay and the peer ICE negotiates. Native code per ABI.
    implementation(libs.stream.webrtc.android)
    // Secure backups (MSGR-9.2-ANDROID): androidx.work (Apache-2.0) runs the daily backup as unique periodic work
    // "msgr-backup" (24 h, NetworkType.UNMETERED, battery not low). Security: it merges the normal install-time
    // permissions RECEIVE_BOOT_COMPLETED (to re-arm the schedule after a reboot) and FOREGROUND_SERVICE (MSGR-11.35:
    // the backup runs as dataSync foreground work; FOREGROUND_SERVICE_DATA_SYNC is declared in the manifest), plus
    // WAKE_LOCK and ACCESS_NETWORK_STATE, which firebase-messaging already merges. Components: SystemAlarmService,
    // SystemForegroundService (typed dataSync in the manifest), room's MultiInstanceInvalidationService and the
    // constraint-proxy / reschedule / force-stop receivers, all exported=false; SystemJobService exported but guarded by
    // BIND_JOB_SERVICE (only the platform's JobScheduler binds it); DiagnosticsReceiver exported but guarded by DUMP
    // (adb only); a WorkManagerInitializer entry on the existing androidx.startup provider. Its job database holds work
    // specs only (never a key) and, like every app file, is excluded by allowBackup=false and the extraction rules.
    // Nothing it adds reads user data; the backup it runs is sealed under the user's recovery key.
    implementation(libs.androidx.work.runtime.ktx)
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)

    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.okhttp.tls)
    // MSGR-9.2-ANDROID: WorkManagerTestInitHelper, so BackupWorkTest inspects the enqueued periodic request.
    androidTestImplementation(libs.androidx.work.testing)
    // ProtocolStoreContractTest (MSGR-3.3-ANDROID), run on a device against SqlCipherProtocolStore.
    androidTestImplementation(testFixtures(project(":core")))
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
