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

That single command is the gate. It is exactly what CI runs: it compiles both
modules, runs the `:core` and `:app` JVM unit tests, runs Android lint with
warnings as errors, runs detekt (`config/detekt/detekt.yml`, type-resolved) and
ktlint on both modules, and assembles the debug and release APKs. A non-zero
exit is red; fix it, do not bypass it.

CI additionally proves the detekt gate is live: it compiles the committed
`config/detekt/fixtures/bad/BadLogUsage.kt` into `:app`'s debug source set with
`./gradlew detekt -PdetektFixtures=true` and requires that run to FAIL naming
the fixture. Instrumented tests (`app/src/androidTest`) need a device:
`./gradlew :app:connectedDebugAndroidTest`.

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
  disk in plaintext.
- Screenshots are blocked on sensitive screens (`FLAG_SECURE`).
- The app requests no permission beyond `INTERNET`; backups are disabled.
- Cleartext HTTP is refused for every host (`network_security_config.xml`),
  debug builds included.
- Logging goes only through `app.msgr.core.log.Logger`, which takes event
  names, never message strings; detekt forbids `android.util.Log`, `println`
  and `System.out` outside `app.msgr.android.log`. Release builds log nothing.

## Fonts

`app/src/main/res/font/` bundles static weights of Bricolage Grotesque,
Hanken Grotesk and JetBrains Mono (SIL Open Font License 1.1; license texts in
`app/src/main/assets/licenses/`).
