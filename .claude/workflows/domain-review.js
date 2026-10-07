export const meta = {
  name: "domain-review",
  description: "Review the current diff across msgr-android's domains, adversarially verify each finding, then run the quality gate.",
  phases: [{ title: "Review" }, { title: "Verify" }, { title: "Gate" }],
};

// Domains generated from the project's subsystems — each reviews only its own paths.
const DOMAINS = [
  {
    "key": "core",
    "paths": [
      "core/",
      "docs/signal-blueprint.md"
    ],
    "desc": "Pure Kotlin/JVM protocol and domain module (:core) — the de-facto shared kernel the :app module depends on. Hosts BuildInfo.kt (hotspot; VERSION must stay semver and is asserted by BuildInfoTest) and, from M1, all libsignal-backed protocol logic (XEdDSA, PQXDH, Double Ratchet, Sesame per docs/signal-blueprint.md). Must never acquire an Android dependency so it stays unit-testable on the JVM with JUnit 5. Reviewers treat any hand-rolled cryptography, plaintext persistence, or android.* import here as blocking."
  },
  {
    "key": "android",
    "paths": [
      "app/"
    ],
    "desc": "Android application shell (:app): Jetpack Compose UI, the manifest, resources, and the privacy-critical platform config. Hotspot: app/src/main/kotlin/app/msgr/android/MainActivity.kt (sole entry point, highest churn x size). Also owns AndroidManifest.xml (INTERNET-only permission, allowBackup=false), res/xml/data_extraction_rules.xml and full_backup_content.xml (exclude every domain from cloud backup and device transfer), and app/build.gradle.kts (release minify, lint warningsAsErrors, Kotlin allWarningsAsErrors). Future FLAG_SECURE screens, Keystore storage and SQLCipher wiring land here."
  },
  {
    "key": "build",
    "paths": [
      "settings.gradle.kts",
      "build.gradle.kts",
      "gradle.properties",
      "gradle/",
      "gradlew",
      "gradlew.bat",
      ".gitignore",
      "README.md"
    ],
    "desc": "Gradle build system and the gate: root settings/build scripts, version catalog, wrapper, and gradle.properties. settings.gradle.kts enforces FAIL_ON_PROJECT_REPOS with google()+mavenCentral() only and the :core/:app module set; libs.versions.toml is the single source of dependency versions. Changes here can silently weaken the gate (./gradlew build check) or introduce new dependency/supply-chain surface (e.g. libsignal AGPL implications)."
  }
];

// Quality-gate command string — emitted as a JSON string literal so it is safe
// regardless of what characters the gate commands contain.
const GATE_CMDS = "./gradlew build check && ./gradlew :core:test && ./gradlew :app:lintDebug && ./gradlew :app:assembleDebug :app:assembleRelease";

const FINDINGS_SCHEMA = {
  type: "object",
  properties: {
    findings: {
      type: "array",
      items: {
        type: "object",
        properties: {
          title:    { type: "string" },
          file:     { type: "string" },
          severity: { type: "string" },
          detail:   { type: "string" },
        },
        required: ["title", "file", "severity"],
      },
    },
  },
  required: ["findings"],
};

const VERDICT_SCHEMA = {
  type: "object",
  properties: { real: { type: "boolean" }, reason: { type: "string" } },
  required: ["real", "reason"],
};

if (!DOMAINS.length) {
  log("No domains configured for domain-review.js — nothing to review.");
  return { confirmed: [], gate: null, clean: true };
}

log("Reviewing the current diff across " + DOMAINS.length + " domain(s).");

phase("Review");
phase("Verify");

const results = await pipeline(
  DOMAINS,
  (d) => agent(
    "Review the current git diff (run git diff and git diff --staged; if both are empty, diff against the merge-base with the default branch) for changes under these paths: " + d.paths.join(", ") + ". Domain: " + d.desc + ". Report only real correctness, contract, or invariant defects in these paths — skip style. If the diff does not touch your paths, return an empty findings array.",
    { label: "review:" + d.key, phase: "Review", model: "sonnet", schema: FINDINGS_SCHEMA }
  ),
  (review, d) => parallel((review && review.findings ? review.findings : []).map((f) => () =>
    agent(
      "Adversarially verify this review finding against the actual diff. Default to real=false unless you can confirm it from the diff. Finding: " + JSON.stringify(f),
      { label: "verify:" + d.key, phase: "Verify", model: "sonnet", schema: VERDICT_SCHEMA }
    ).then((v) => ({ ...f, domain: d.key, verdict: v }))
  ))
);

const confirmed = results.flat().filter(Boolean).filter((f) => f.verdict && f.verdict.real);

phase("Gate");
const gate = await agent(
  "Run the project quality gate and report pass/fail with any failing output. Commands: " + GATE_CMDS + ". Do not fix anything — just report precisely.",
  { label: "quality-gate", phase: "Gate", model: "haiku", schema: { type: "object", properties: { passed: { type: "boolean" }, details: { type: "string" } }, required: ["passed"] } }
);

return { confirmed, gate, clean: confirmed.length === 0 && gate.passed };
