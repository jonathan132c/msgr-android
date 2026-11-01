#!/usr/bin/env bash
# MSGR-5.14-ANDROID AC6: runs the kit's contract_gate.py (run-ticket-lane engine) over the isolated copies of the MSGR
# contract store under build/contract-isolation/<case>/MSGR and keeps, per run, the gate's own JSON output
# (<run>.json), its exit code (<run>.exit) and the sha256 of every record/schema in that case's store
# (<case>.sha256). Self-asserting: exits 1 unless every run gives its expected exit code, every breaking run names
# MSGR-5.14-ANDROID in breaking_consumers, and the control store (candidate removed) reports "no consumers" for the
# four server names the candidate consumes — the differential that shows the green runs checked this candidate.
# Run from the worktree root inside the kit checkout (the engine path is kit-relative); writes only here and reads
# build/contract-isolation. Usage: [ENGINE=/path/to/contract_gate.py] bash docs/evidence/msgr-5-14-android-receipts/run-receipts.sh
# Exits 2, before any run, when the engine is not there.
set -u
OUT=docs/evidence/msgr-5-14-android-receipts
ISO=build/contract-isolation
# The engine lives in the gantry kit, outside this repository (MSGR-11.68-ANDROID): ENGINE may name it explicitly;
# otherwise the kit-relative default is used. Either way it must exist, or the script stops before running anything.
ENGINE="${ENGINE:-../../../../.claude/skills/run-ticket-lane/engine/contract_gate.py}"
if [ ! -f "$ENGINE" ]; then
  echo "contract_gate.py not found at $ENGINE — run from the worktree root inside a gantry checkout, or set ENGINE" >&2
  exit 2
fi
CONSUMER=MSGR-5.14-ANDROID
fail=0

hashes() {
  (cd "$ISO/$1/MSGR/contracts" && shasum -a 256 msgr-1-15-server.yaml msgr-5-4-android.yaml msgr-5-5-ios.yaml \
    schemas/chunked-aead-v1.json $( [ -f msgr-5-14-android.yaml ] && echo msgr-5-14-android.yaml )) > "$OUT/$1.sha256"
}

# run <case> <producer-key> <expected-exit> <expect-consumer-named: yes|no>
run() {
  local name="$1-$2"
  python3 "$ENGINE" "$ISO/$1/MSGR" "$2" --json > "$OUT/$name.json"
  local code=$?
  echo "$code" > "$OUT/$name.exit"
  local verdict=ok
  [ "$code" = "$3" ] || verdict="unexpected-exit"
  # yes: listed in breaking_consumers (a quoted JSON array item); detail: named in a could-not-run detail line.
  if [ "$4" = yes ] && ! grep -q "^    \"$CONSUMER\"" "$OUT/$name.json"; then verdict="consumer-not-named"; fi
  if [ "$4" = detail ] && ! grep -q "$CONSUMER: field" "$OUT/$name.json"; then verdict="consumer-not-named"; fi
  [ "$verdict" = ok ] || fail=1
  echo "$name exit=$code expected=$3 consumer-named-required=$4 -> $verdict"
}

for c in green control-no-candidate red-server red-pointer red-aead unverifiable; do hashes "$c"; done

# Compatible pair: each upstream producer's exact published record against this round's candidate consumer.
run green MSGR-1.15-SERVER 0 no
run green MSGR-5.4-ANDROID 0 no
run green MSGR-5.5-IOS 0 no
# Control: the same store without the candidate. The four server names lose their only consumer.
run control-no-candidate MSGR-1.15-SERVER 0 no
for n in upload-url-request-v1 upload-url-response-v1 blob-put-v1 download-url-response-v1; do
  if grep -q "msgr-server-attachment-$n: no consumers in the store" "$OUT/control-no-candidate-MSGR-1.15-SERVER.json" \
    && ! grep -q "msgr-server-attachment-$n: no consumers in the store" "$OUT/green-MSGR-1.15-SERVER.json"; then
    echo "differential msgr-server-attachment-$n: consumed only by the candidate -> ok"
  else
    echo "differential msgr-server-attachment-$n -> FAILED"; fail=1
  fi
done
# Deliberate breaks on the producer side (required-field removal, wire rename, nullable/optional boundary).
run red-server MSGR-1.15-SERVER 1 yes
run red-pointer MSGR-5.4-ANDROID 1 yes
run red-aead MSGR-5.5-IOS 1 yes
# A consumer wire assertion the producer publishes no facts for: could-not-run, never a pass.
run unverifiable MSGR-5.5-IOS 2 detail

for c in red-server red-pointer red-aead; do
  diff -u "$ISO/green/MSGR/contracts" "$ISO/$c/MSGR/contracts" > "$OUT/$c.mutation.diff"
done
diff -u "$ISO/green/MSGR/contracts/msgr-5-14-android.yaml" "$ISO/unverifiable/MSGR/contracts/msgr-5-14-android.yaml" \
  > "$OUT/unverifiable.mutation.diff"

echo "overall: $([ $fail = 0 ] && echo PASS || echo FAIL)"
exit $fail
