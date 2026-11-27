export const meta = {
  name: "domain-review",
  description: "Review the current diff across msgr-android's domains, adversarially verify each finding, then run the quality gate.",
  phases: [{ title: "Review" }, { title: "Verify" }, { title: "Gate" }],
};

// BEGIN PLAN-REVIEW MODEL FALLBACK
// Runtime 2.1.295 returns null on terminal API errors (including exhausted credits).
// It also uses null for a skipped/blocked spawn: the API exposes no reason to the script.
// Retry once with identical permissions/schema; guards run again and both-null stays failure.
// Only explicitly Fable-pinned planning/review calls participate. Never retry a thrown
// cancellation, policy/permission denial, schema error, or a successful negative verdict.
// Kept byte-identical across workflows and generated domain-review by the routing selftest.
const modelAgent = agent;
agent = async function modelFallback(prompt, opts = {}) {
  if (!["claude-fable-5", "claude-fable-5-1", "fable"].includes(opts.model)) return modelAgent(prompt, opts);
  try {
    const result = await modelAgent(prompt, opts);
    if (result !== null) return result;
  } catch (error) {
    const message = String(error && error.message || error);
    if (/abort|cancel|permission|policy|safety|classifier|budget|structuredoutput|schema/i.test(message) ||
        !/credit balance is too low|insufficient credits|credits? (?:exhausted|depleted)|overloaded|does not support this model|(?:model.*(?:unavailable|not available|not found|not supported|does not exist|may not exist|access)|(?:503|529)(?:$|[^0-9]))/i.test(message)) throw error;
  }
  log("Fable produced no usable result; retrying once on Opus: " + (opts.label || opts.phase || "review"));
  return modelAgent(prompt, { ...opts, model: "claude-opus-5-5" });
};
// END PLAN-REVIEW MODEL FALLBACK

// Domains generated from the project's subsystems — each reviews only its own paths.
const DOMAINS = [
  {
    "key": "core-protocol",
    "paths": [
      "core/",
      "docs/signal-blueprint.md"
    ],
    "desc": "Pure Kotlin/JVM :core module: libsignal-backed messaging, content codec, schema migrations, attachments/backup/profile/group/device/calls/stories domain rules, store seams and their JUnit 5 + testFixtures contract tests."
  },
  {
    "key": "android-app",
    "paths": [
      "app/"
    ],
    "desc": ":app Android shell: Compose UI and navigation, manifest/permissions, SQLCipher msgr.db DAOs and single-writer dispatcher, Keystore credential storage, FLAG_SECURE screens, notifications/push/calls runtimes, resources, JVM and instrumented tests."
  },
  {
    "key": "build-gate",
    "paths": [
      "settings.gradle.kts",
      "build.gradle.kts",
      "gradle.properties",
      "gradle/",
      "gradlew",
      "gradlew.bat",
      "config/",
      "Makefile",
      "coverage-baseline.json",
      ".github/workflows/",
      ".gitignore",
      "README.md"
    ],
    "desc": "Gradle build and the gate definition: root/settings build scripts, version catalog, wrapper, gradle.properties, detekt/firebase config, Makefile, coverage baseline, and the GitHub Actions workflows (quality gate, nightly release, UI-regression nightly)."
  },
  {
    "key": "gate-device-tooling",
    "paths": [
      "scripts/",
      "test/"
    ],
    "desc": "Python/bash gate and device tooling: UI-test selection runner and policy, coverage floors, R8 store-proxy check, detekt signal-fixture pin, host-driven force-stop/relaunch proofs, flake hunt, and their stdlib unittest pins (run by the root uiScheduleCheck)."
  },
  {
    "key": "wire-contracts",
    "paths": [
      "contracts/",
      "docs/"
    ],
    "desc": "Cross-platform wire and byte contracts shared with iOS/server: published contract records plus the content-schema, safety-number and provisioning vector docs that :core tests read, link-preview fixture, manual-test procedures and per-ticket evidence."
  }
];

// Quality-gate command string — emitted as a JSON string literal so it is safe
// regardless of what characters the gate commands contain.
const GATE_CMDS = "./gradlew build check --console=plain && python3 scripts/gate/r8-store-proxies.py && bash scripts/gate/detekt-fixture.sh && python3 scripts/ci/ui-tests.py --mode focused --receipt build/ui-selection.json -- ./gradlew mediumPhoneApi35DebugAndroidTest --console=plain";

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
    { label: "review:" + d.key, phase: "Review", model: "claude-opus-5-5", schema: FINDINGS_SCHEMA }
  ),
  (review, d) => parallel((review && review.findings ? review.findings : []).map((f) => () =>
    agent(
      "Adversarially verify this review finding against the actual diff. Default to real=false unless you can confirm it from the diff. Finding: " + JSON.stringify(f),
      { label: "verify:" + d.key, phase: "Verify", model: "claude-opus-5-5", schema: VERDICT_SCHEMA }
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
