# msgr-android

Native Android client for **msgr**, a Signal-style end-to-end-encrypted private
messenger. Kotlin, Jetpack Compose, and (from M1) libsignal-android.

## Modules

| Module  | Kind                | Purpose |
|---------|---------------------|---------|
| `:core` | plain Kotlin/JVM    | Protocol and domain logic. No Android dependency, so it is unit-tested with JUnit 5 on the JVM, no emulator. |
| `:app`  | Android application | The Compose UI shell. `applicationId` `app.msgr.android`, minSdk 26, target/compileSdk 35. |

Root: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`,
`gradle/libs.versions.toml` (the version catalog), and the committed Gradle wrapper.

## The gate

```sh
./gradlew build check
```

That single command runs the whole non-device gate: it compiles both
modules, runs the `:core` and `:app` JVM unit tests and the unit-coverage
floors, runs Android lint with warnings as errors, runs detekt
(`config/detekt/detekt.yml`, type-resolved) and ktlint on both modules, and
assembles the debug and release APKs. A non-zero exit is red; fix it, do not
bypass it. CI runs the same work split into the phases of
`.claude/gate-plan.json` (see `/quality-gate`): `check` without the unit-test
tasks, then the unit suites and coverage as their own steps, so the lane's local
gate can run only the unit tests a change touched and leave the whole suites to
GitHub-hosted CI.

CI additionally proves the detekt gate is live: it compiles the committed
`config/detekt/fixtures/bad/BadLogUsage.kt` into `:app`'s debug source set with
`./gradlew detekt -PdetektFixtures=true` and requires that run to FAIL naming
the fixture. Instrumented tests (`app/src/androidTest`) need a device and never run in CI
(not on PRs, pushes or nightlies; the lane's local gate runs them when a change
touches their `paths` in `.claude/gate-plan.json`):
`./gradlew :app:connectedDebugAndroidTest`, or a Gradle managed device —
`./gradlew mediumPhoneApi35DebugAndroidTest` (Medium Phone, 411dp wide) or
`./gradlew narrowPhoneApi35DebugAndroidTest` (Nexus One, 320dp wide, the width of
CI's default emulator; MSGR-17.3). Run a layout assertion on both: a test that is
green only on the wider screen can still be red on a 320dp phone (ChatListFolderMenuNarrowTest
lays the chat list out 320dp wide on any device for exactly this). `./gradlew check`
also runs `python3 -m unittest discover -s test -p 'test_ui_*.py'` (the root
`uiScheduleCheck` task, MSGR-17.3). It keeps
`android-release.yml` and `ui-regression-nightly.yml` scheduled and dispatchable,
and keeps CI on every unit phase with no UI suite.

Build properties (`gradle.properties`, overridable with `-P`):

- `MSGR_BASE_URL` — server base URL, exposed as `BuildConfig.MSGR_BASE_URL`.
  The build fails unless it starts with `https://`. The committed value is a
  `.invalid` placeholder until a production host is chosen.
- `MSGR_HOST_PIN` — SHA-256 SPKI pin(s), base64, comma-separated, for that
  host. Blank (as in CI) keeps the committed no-pin
  `network_security_config.xml` and logs `PIN-SET OMITTED`; set, the build
  generates a config with a `<pin-set>` for the host.

Toolchain: Gradle 8.11.1 (wrapper), AGP 8.9.3, Kotlin 2.1.21, Compose via the
Kotlin Compose compiler plugin. Runs on JDK 17 through 23 (CI uses Temurin 21).
Point Gradle at an Android SDK with `local.properties` (`sdk.dir=...`, gitignored)
or `ANDROID_HOME`.

## Security posture

- All message content is end-to-end encrypted by libsignal on device. The
  server only ever relays ciphertext.
- Device credentials (identity keys, registration secrets) live only in
  Android-Keystore-backed storage.
- The local database will be SQLCipher; nothing message-related is written to
  disk in plaintext. Attachments (MSGR-5.4) are encrypted on device with a
  per-attachment key before upload (the key travels only inside the
  Signal-encrypted message), and a received attachment is stored as an
  androidx.security `EncryptedFile` under `filesDir/attachments/`. The one
  short-lived exception is a voice recording while the mic button is held
  (MPEG-4 needs a seekable file): it is encrypted and deleted when released.
- Every photo is re-encoded before it is sent, so EXIF metadata — GPS
  location included — never leaves the device.
- Screenshots are blocked on sensitive screens (`FLAG_SECURE`).
- The app requests `INTERNET` plus the biometric permissions BiometricPrompt
  needs (`USE_BIOMETRIC`, and `USE_FINGERPRINT` merged by androidx.biometric
  for API 26-27; normal install-time permissions, MSGR-3.8), `POST_NOTIFICATIONS`
  for new-message notifications, and what firebase-messaging merges for the FCM
  wake (`WAKE_LOCK`, `ACCESS_NETWORK_STATE`, `com.google.android.c2dm.permission.RECEIVE`
  and an app-private receiver permission; MSGR-3.7), `RECORD_AUDIO` for voice
  messages (a runtime permission asked for at the first hold of the mic button;
  the microphone records only while the button is held; MSGR-5.4), `CAMERA`
  for the two QR scans — the safety-number scan (MSGR-2.6) and the link-a-device
  scan (MSGR-7.2) — asked for at first use, frames decoded on device and never
  stored or sent, and nothing
  else — photos and files come from the system pickers, so there is no storage
  permission; backups are disabled.
- A push never carries content: the app reads only `data["wake"]` and then
  fetches and decrypts its mailbox itself. Under app lock a notification shows
  only "New message".
- Cleartext HTTP is refused for every host (`network_security_config.xml`),
  debug builds included.
- Logging goes only through `app.msgr.core.log.Logger`, which takes event
  names, never message strings; detekt forbids `android.util.Log`, `println`
  and `System.out` outside `app.msgr.android.log`. Release builds log nothing.

## Runtime dependencies (license and supply chain)

All from Maven Central / Google Maven, versions pinned in `gradle/libs.versions.toml`.

| Dependency | Module | License | Notes |
|---|---|---|---|
| `org.signal:libsignal-android` | `:app` | **AGPL-3.0** | Identity keys and registration ids (never hand-rolled crypto). Ships native `libsignal_jni.so` per ABI; the test-only `libsignal_jni_testing.so` is excluded from every APK. Its AAR requires core library desugaring, so `:app` enables it (`com.android.tools:desugar_jdk_libs`, GPL-2.0 with Classpath Exception). |
| `org.jetbrains.kotlinx:kotlinx-serialization-json` | `:core` | Apache-2.0 | Registration wire models (pure JVM). |
| `com.squareup.okhttp3:okhttp` | `:app` | Apache-2.0 | `MsgrHttp`, the app's single HTTP client (no interceptors). `mockwebserver` + `okhttp-tls` are androidTest-only. |
| `androidx.lifecycle:lifecycle-process` (+ `lifecycle-common`) | `:app` | Apache-2.0 | `ProcessLifecycleOwner`: the app-foreground signal that runs the pre-key refresh (MSGR-3.4). |
| `com.google.firebase:firebase-messaging` | `:app` | Apache-2.0 | FCM wake (MSGR-3.7). Pulls Google Play services base/basement/tasks/cloud-messaging, Firebase Installations and Google's datatransport telemetry libraries. The gitignored `app/google-services.json` is processed by the `com.google.gms.google-services` Gradle plugin (Apache-2.0, build-time only); without it the committed placeholder `config/firebase/google-services.placeholder.json` is used, which never receives a push, and a signed release refuses it. |
| `androidx.security:security-crypto` | `:app` | Apache-2.0 | EncryptedSharedPreferences `msgr.device` on a Keystore MasterKey — the device credential's only home — and, since MSGR-5.4, the `EncryptedFile`s holding received attachments on the same MasterKey. Deprecated upstream; kept because the registration and attachment specs name it. |
| `androidx.exifinterface:exifinterface` | `:app` | Apache-2.0 | MSGR-5.4: reads a photo's orientation before it is re-encoded and proves the re-encoded JPEG carries no GPS tag before upload. Pure Java, no native code, no manifest entries or permissions; transitive edges are only `androidx.annotation` and `org.jspecify` (annotations). |

## Registration (MSGR-3.2)

Phone number → SMS code → (registration-lock PIN on a 423) → device 1. The wire contract lives in
`:core` (`app.msgr.core.registration`, snapshot-tested on the JVM); the screens set `FLAG_SECURE`; the
credential is written only by `DeviceCredentialStore`. Manual checks that need a real device are in
`docs/manual-tests.md`.

## Pre-keys (MSGR-3.4)

`:core`'s `PreKeyManager` (`app.msgr.core.keys`) publishes this device's pre-keys with `PUT /keys` right after
registration (a signed Curve25519 pre-key, 100 one-time pre-keys, 100 one-time Kyber-1024 pre-keys and one
last-resort Kyber pre-key), then `refresh()` — at most hourly, on every app foreground (`MsgrApp` /
`ProcessLifecycleOwner`) and later on each WebSocket connect — rotates the signed pre-key after two days (keeping
the old one seven more days) and refills either one-time pool to 100 once `GET /keys/count` reports fewer than 10.
Every key is stored in msgr.db before it is uploaded, and keys travel as base64: Curve25519 keys as libsignal's
`serialize()` (33 bytes with the type byte), Kyber-1024 keys RAW (1568 bytes, `serialize()` minus its 0x08 type
byte, as MSGR-1.5-SERVER validates); a Kyber signature still covers the serialized form, so a reader prepends 0x08
before verifying (`contracts/msgr-3-4-android.yaml`). Consumed one-time and Kyber one-time keys are
deleted on decrypt; the last-resort Kyber key never is.

## Fonts

`app/src/main/res/font/` bundles static weights of Bricolage Grotesque,
Hanken Grotesk and JetBrains Mono (SIL Open Font License 1.1; license texts in
`app/src/main/assets/licenses/`).

## Nightly tester releases

The Android Release workflow runs daily at **09:00 UTC** (02:00 PDT / 01:00 PST),
and can also be started manually from GitHub Actions. It publishes a Firebase APK
from `main` to the `nightly-testers` group, which emails testers when a new build
is ready. Manage membership in Firebase App Distribution → Testers & Groups.

The workflow requires real server and Firebase configuration and fails if either
is missing or mismatched. GitHub authenticates with a dedicated App Distribution
service account using OIDC. The Firebase APK keeps the first tester build's signing
key so updates preserve existing app data; Play bundles retain their upload key.
The workflow run number supplies the increasing Android version code.

## License

msgr links libsignal, which is AGPL-3.0-only, so msgr is distributed under AGPL-3.0 (see [LICENSE](LICENSE)). msgr has its own branding; the Signal name and marks are not used.
