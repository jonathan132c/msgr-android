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
        // Two runner arguments, both set here because the UI runner (scripts/ci/ui-tests.py) forbids passing runner
        // arguments on its argv and the managed-device run reads only this block.
        // asyncTimeoutMs: the hosted 2-core emulator gets a 30 s shared async bound (ASYNC_TIMEOUT_MS in
        // RegistrationTestSupport); the lane's emulator keeps the 10 s default.
        if (System.getenv("GITHUB_ACTIONS") == "true") testInstrumentationRunnerArguments["asyncTimeoutMs"] = "30000"
        // timeout_msec (MSGR-17.14-ANDROID): AndroidJUnitRunner (MsgrTestRunner extends it) wraps every JUnit4 test METHOD in
        // FailOnTimeout, so a test that blocks forever fails by its own name with TestTimedOutException and the run goes on,
        // instead of stalling the gate until it is cancelled with no verdict. It bounds the method body only: a wedge in a
        // @Rule, @Before or @After is outside it. 180 s is about 2.6x the slowest PASSING test seen in recent gate logs
        // (ConversationRetentionRouteTest's fast-scrolling case, 68.6 s under load, about 35 s usually); see
        // docs/evidence/msgr-17-14-android.md. Unconditional: the lane's emulator and the hosted one both get it.
        testInstrumentationRunnerArguments["timeout_msec"] = "180000"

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
        if (detektFixtures) {
            getByName("debug").kotlin.srcDir(rootProject.file("config/detekt/fixtures/bad"))
        }
    }

    testOptions {
        // Robolectric's MessageNotifier unit test resolves the actual channel's bundled sound and strings.
        unitTests.isIncludeAndroidResources = true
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
                // MSGR-17.3-ANDROID: CI's instrumented job (reactivecircus/android-emulator-runner, no profile) boots a
                // 320x640 mdpi screen — 320dp wide, 91dp narrower than Medium Phone — so a layout assertion verified only
                // on mediumPhoneApi35 can still go red there. Nexus One is 320dp wide too:
                // `./gradlew narrowPhoneApi35DebugAndroidTest` (or `make ui-narrow`) reproduces CI's width locally. Not a
                // gate phase: the gate's narrow proof is ChatListFolderMenuNarrowTest, which lays the screen out 320dp
                // wide on mediumPhoneApi35 too.
                create("narrowPhoneApi35") {
                    device = "Nexus One"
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

androidComponents {
    onVariants { variant ->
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

// MSGR-3.17-ANDROID AC5 (onboarding completed), MSGR-3.20-ANDROID AC1 (a text sent to Note to Self) and
// MSGR-20.4-ANDROID AC1 (In-app sounds turned off), each across a real `am force-stop` and a relaunch in a new process.
// An instrumented test cannot kill its own process, so scripts/device/force_stop_relaunch.py drives
// OnboardingForceStopTest's, NoteToSelfForceStopTest's and then InAppSoundsForceStopTest's `stage`
// and `verify` halves from the host over adb and force-stops the app between them. It finalizes the gate's
// `instrumented` phase (mediumPhoneApi35DebugAndroidTest), so every gate run records it: the managed device is torn
// down by then and the script boots its own read-only AVD (-PmsgrForceStopTarget, default `--avd
// Medium_Phone_API_35`; `--serial <id>` for a running device), prints every half's instrumentation output ("Process
// crashed." for stage, "OK (1 test)" for verify) and exits non-zero unless all hold. CI's connectedDebugAndroidTest
// is not wired. No declared outputs, so it is never skipped as up to date. Receipt: build/force-stop-relaunch.json.
val forceStopTarget: List<String> =
    providers.gradleProperty("msgrForceStopTarget").getOrElse("--avd Medium_Phone_API_35").trim().split(Regex("\\s+"))
val androidSdkDir = androidComponents.sdkComponents.sdkDirectory
val forceStopRelaunch =
    tasks.register<Exec>("forceStopRelaunch") {
        group = "verification"
        description = "MSGR-3.17 AC5 + MSGR-3.20 AC1 + MSGR-20.4 AC1: stage, am force-stop, verify in a new process."
        dependsOn("assembleDebug", "assembleDebugAndroidTest")
        workingDir = rootDir
        commandLine(
            listOf("python3", "scripts/device/force_stop_relaunch.py") + forceStopTarget +
                listOf("--receipt", "build/force-stop-relaunch.json"),
        )
        doFirst { environment("ANDROID_HOME", androidSdkDir.get().asFile.absolutePath) }
    }
tasks.matching { it.name == "mediumPhoneApi35DebugAndroidTest" }.configureEach { finalizedBy(forceStopRelaunch) }

// MSGR-25.2-ANDROID AC4's upgrade half: scripts/device/upgrade_install.py builds the base APK from the merge-base with
// origin/main (no Appearance setting), installs it, runs AppearanceUpgradeTest#stage in it, `adb install -r`s this
// build over it with no `pm clear`, then runs #verify. Same target property as forceStopRelaunch; not on the gate's
// instrumented phase (it builds a second tree). Receipt: build/upgrade-install.json.
tasks.register<Exec>("upgradeInstall") {
    group = "verification"
    description = "MSGR-25.2 AC4: base APK installed and run, this build installed over it with adb install -r, verify."
    dependsOn("assembleDebug", "assembleDebugAndroidTest")
    workingDir = rootDir
    commandLine(
        listOf("python3", "scripts/device/upgrade_install.py") + forceStopTarget +
            listOf("--receipt", "build/upgrade-install.json"),
    )
    doFirst { environment("ANDROID_HOME", androidSdkDir.get().asFile.absolutePath) }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    // Story video (Apache-2.0): platform audio/video decoders, encrypted local DataSource, PlayerView only.
    // No session service or exported component; media3-ui adds resources, no permission. Manifest checked by lane.
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
    // MSGR-31.23: the text burn-in for a clip. Transformer + effect add no permission and no exported component; the
    // input is read only through the decrypting StoryVideoDataSource, the output is only the existing send.mp4 slot.
    implementation(libs.androidx.media3.transformer)
    implementation(libs.androidx.media3.effect)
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
    // Camera video (MSGR-31.5-ANDROID): CameraX's VideoCapture + Recorder (Apache-2.0), same pinned cameraX. Security:
    // it merges no permission (RECORD_AUDIO and CAMERA are already declared for MSGR-5.4 / MSGR-2.6) and no component;
    // audio is enabled on a recording only when RECORD_AUDIO is granted, and every clip ends in the encrypted capture
    // cache (CaptureStore), never MediaStore.
    implementation(libs.androidx.camera.video)
    implementation(libs.mlkit.barcode.scanning)
    // Blur faces (MSGR-31.9-ANDROID): ML Kit's BUNDLED face model (ML Kit terms, closed-source), the same shape as the
    // barcode one above. Security: it merges no permission and no component beyond the non-exported
    // MlKitComponentDiscoveryService / MlKitInitProvider the barcode artifact already merged; it analyses ONE captured
    // photo in memory on the device, and the detections live only in the edit list: nothing is stored, logged or sent.
    implementation(libs.mlkit.face.detection)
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
    // MSGR-20.4 AC3: execute MessageNotifier itself on the JVM, with Android framework shadows (Robolectric, MIT)
    // and mocked database collaborators (Mockito, MIT; Byte Buddy + Objenesis). Test-only: no APK/manifest surface.
    // JUnit 4 (EPL-1.0) is needed at compile time for the runner and annotations; Vintage below is runtime-only.
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.mockito.core)
    // MSGR-33.13-ANDROID AC3: the group wipe's DAOs over an in-memory database on the JVM — androidx's framework
    // SupportSQLiteOpenHelper (Apache-2.0; already in the APK via androidx.work). Test-only: no APK/manifest surface.
    testImplementation(libs.androidx.sqlite.framework)
    // Robolectric uses a JUnit 4 runner; Vintage (EPL-2.0) runs it alongside all existing Jupiter tests.
    testRuntimeOnly(libs.junit.vintage.engine)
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
