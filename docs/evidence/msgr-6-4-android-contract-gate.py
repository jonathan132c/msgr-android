#!/usr/bin/env python3
"""MSGR-6.4-ANDROID contract-gate receipts (AC8/AC9). Evidence tooling, not app code.

Usage: python3 docs/evidence/msgr-6-4-android-contract-gate.py <gantry-root> <worktree>

Every store this script touches is an isolated copy under <worktree>/build/contract-gate/<case>/MSGR, rebuilt
from scratch on each run: the instance's config.json, impl/config.json, normalized/ and contracts/ are COPIED
(read-only) from <gantry-root>/subprojects/boards/MSGR, and this round's worktree proposal is added. The real
instance store is never written.

1. Pair resolution through the lane's own readers (Lane.producers_of / consumers_of) for the three names the
   proposal depends on.
2. contract_gate.py runs: green baselines, a required-field removal, a wire-name mismatch, the optional and
   nullable boundaries, enum boundaries (breaking and coerced), an unverifiable assertion (exit 2) and the
   consumer-only no-op (exit 0, rejected as evidence). Each run records the sha256 of the exact producer and
   consumer records the checker saw, their referenced schema files, and a coverage label per consumer
   (registered-store | implemented-candidate-proposal | expectation-fixture).
3. contract_gate.py --publish of the unchanged proposal into a fresh isolated store that lacks it, then a
   read-back of the stored record and its referenced files, and the producers' gates re-run against it.

Writes docs/evidence/msgr-6-4-android-contract-receipts.json (no clock, no absolute paths) and exits 0 only when
every expectation holds, 1 otherwise.
"""
import hashlib
import json
import shutil
import subprocess
import sys
from pathlib import Path

import yaml

KEY = "MSGR-6.4-ANDROID"
SERVER, GROUPS = "MSGR-1.14-SERVER", "MSGR-6.2-ANDROID"
PATCH, RECORD = "msgr-server-patch-group-request-v1", "msgr-server-group-record-response-v1"
GROUP_KEY = "content-document-group-key"
PAIRS = {PATCH: SERVER, RECORD: SERVER, GROUP_KEY: GROUPS}
PROPOSAL = "msgr-6-4-android.yaml"
FILES = {SERVER: "msgr-1-14-server.yaml", GROUPS: "msgr-6-2-android.yaml", KEY: PROPOSAL}


def sha(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


# ---- mutations: each edits one record in a fresh copy of the green store -------------------------------------
def expose_wire(rec, name):
    return next(e for e in rec["exposes"] if e["name"] == name)["spec"]


def depends_wire(rec, name):
    return next(d for d in rec["dependsOn"] if d["name"] == name)["requires"]


def drop_field(name, field):
    def mutate(rec):
        spec = expose_wire(rec, name)
        spec["fields"].remove(field)
        del spec["wire"][field]
    return mutate


def set_fact(locate, name, field, fact, value):
    def mutate(rec):
        locate(rec, name)["wire"][field][fact] = value
    return mutate


def add_enum(name, field, value):
    def mutate(rec):
        expose_wire(rec, name)["wire"][field]["enum"].append(value)
    return mutate


def drop_wire(name, field):
    def mutate(rec):
        del expose_wire(rec, name)["wire"][field]
    return mutate


C = "MSGR-6.4-ANDROID: "
# (case, gate key, mutated record key, mutation, description, expected exit, must-contain lines)
CASES = [
    ("green-server", SERVER, None, None, "unchanged records", 0, []),
    ("green-groups", GROUPS, None, None, "unchanged records", 0, []),
    ("red-field-patch-revision", SERVER, SERVER, drop_field(PATCH, "revision"),
     "patch request no longer carries the required field 'revision' (fields + wire)", 1,
     ["MSGR-6.4-ANDROID requires field(s) ['revision'] absent from the proposed contract"]),
    ("red-wire-record-id", SERVER, SERVER, set_fact(expose_wire, RECORD, "id", "name", "groupId"),
     "group record serializes 'id' as 'groupId'", 1,
     [C + "field 'id': producer serializes it as 'groupId' but the consumer decodes 'id'"]),
    ("red-optional-patch-members", SERVER, KEY, set_fact(depends_wire, PATCH, "members", "optional", False),
     "consumer expectation asserts patch 'members' always present (optional: false); the producer may omit it",
     1, [C + "field 'members': producer may omit it but the consumer requires it present"]),
    ("red-nullable-groupkey-revision", GROUPS, GROUPS, set_fact(expose_wire, GROUP_KEY, "revision", "nullable", True),
     "groupKey content 'revision' becomes nullable; the consumer cannot decode null", 1,
     [C + "field 'revision': producer may emit null but the consumer cannot decode null"]),
    ("red-enum-patch-role", SERVER, SERVER, add_enum(PATCH, "members.role", "owner"),
     "patch request members.role enum gains 'owner'; the consumer's [admin, member, pending] does not coerce", 1,
     [C + "field 'members.role': producer emits ['owner']"]),
    ("red-enum-permission", SERVER, SERVER, add_enum(RECORD, "permissions.addMembers", "everyone"),
     "group record permissions.addMembers enum gains 'everyone'; the consumer's [admins, members] does not coerce",
     1, [C + "field 'permissions.addMembers': producer emits ['everyone']"]),
    ("coerce-enum-record-role", SERVER, SERVER, add_enum(RECORD, "members.role", "owner"),
     "group record members.role enum gains 'owner'; the consumer declares coercesUnknown: true", 0, []),
    ("unverifiable-record-role", SERVER, SERVER, drop_wire(RECORD, "members.role"),
     "group record publishes no wire entry for members.role while the consumer asserts its enum", 2,
     ["could not run", C + "field 'members.role': the consumer asserts wire facts the producer publishes none for"]),
    ("noop-consumer-only", KEY, None, None,
     "the consumer-only proposal gated by itself: exposes nothing, so exit 0 checks nothing (NOT evidence)", 0, []),
]


class Ctx:
    def __init__(self, kit, worktree):
        self.kit, self.worktree = kit, worktree
        self.instance = kit / "subprojects/boards/MSGR"
        self.base = worktree / "build/contract-gate"
        self.proposal = worktree / "contracts" / PROPOSAL
        self.proposal_bytes = self.proposal.read_bytes()
        self.gate = kit / ".claude/skills/run-ticket-lane/engine/contract_gate.py"
        sys.path.insert(0, str(kit / ".claude/skills/run-ticket-lane/engine"))
        from contract_gate import referenced_files  # noqa: E402 — the gate's own reader
        from lane_lib import Lane  # noqa: E402 — the lane's own reader, not a copy
        self.Lane, self.referenced_files = Lane, referenced_files

    def rel(self, path):
        return str(Path(path).relative_to(self.worktree))

    def build_store(self, case, with_proposal=True):
        """A fresh isolated store: a read-only copy of the instance plus (optionally) this round's proposal."""
        shutil.rmtree(self.base / case, ignore_errors=True)
        root = self.base / case / "MSGR"
        (root / "impl").mkdir(parents=True)
        shutil.copy2(self.instance / "config.json", root / "config.json")
        shutil.copy2(self.instance / "impl/config.json", root / "impl/config.json")
        shutil.copytree(self.instance / "normalized", root / "normalized")
        shutil.copytree(self.instance / "contracts", root / "contracts",
                        ignore=shutil.ignore_patterns("*.lock", "*.tmp", ".*"))
        if with_proposal:
            (root / "contracts" / PROPOSAL).write_bytes(self.proposal_bytes)
        return root

    def coverage(self, path, published=False):
        """Which kind of consumer record the checker saw, decided by the record's exact content. In the publish
        store, the record contract_gate.py --publish wrote (re-dumped YAML, so not byte-equal) is registered."""
        data = Path(path).read_bytes()
        real = self.instance / "contracts" / Path(path).name
        if published and yaml.safe_load(data) == yaml.safe_load(self.proposal_bytes):
            return "registered-store"
        if data == self.proposal_bytes:
            return "implemented-candidate-proposal"
        if real.is_file() and real.read_bytes() == data:
            return "registered-store"
        return "expectation-fixture"

    def record_files(self, store, key):
        for p in sorted((store / "contracts").glob("*.yaml")):
            rec = yaml.safe_load(p.read_text())
            if isinstance(rec, dict) and rec.get("key") == key:
                return p, rec
        raise KeyError(key)

    def refs(self, store, rec):
        out = []
        for rel in self.referenced_files(rec):
            p = store / "contracts" / rel
            out.append({"path": rel, "exists": p.is_file(), "sha256": sha(p) if p.is_file() else None})
        return out

    def describe(self, store, key):
        path, rec = self.record_files(store, key)
        real = self.instance / "contracts" / path.name
        return {"key": key, "file": self.rel(path), "sha256": sha(path),
                "matches_published_store_record": real.is_file() and real.read_bytes() == path.read_bytes(),
                "referenced_files": self.refs(store, rec)}


def resolve_pairs(ctx, store):
    wanted = {d["name"]: d["requires"] for d in yaml.safe_load(ctx.proposal_bytes)["dependsOn"]}
    lane = ctx.Lane(str(store))
    rows, ok = [], True
    for name, producer in PAIRS.items():
        producers = sorted(p["key"] for p in lane.producers_of(name))
        consumers = lane.consumers_of(name, exclude=producer)
        mine = [c for c in consumers if c["key"] == KEY]
        same = bool(mine) and mine[0]["requires"] == wanted[name]
        row_ok = producers == [producer] and len(mine) == 1 and same
        ok &= row_ok
        rows.append({"name": name, "producers_of": producers,
                     "consumers_of": sorted(c["key"] for c in consumers),
                     "requires_equals_proposal": same, "pass": row_ok})
    return rows, ok


def run_gate(ctx, store, key, extra=()):
    res = subprocess.run([sys.executable, str(ctx.gate), str(store), key, "--json", *extra],
                         capture_output=True, text=True, timeout=120, check=False)
    try:
        verdict = json.loads(res.stdout)
    except ValueError:
        verdict = {"error": True, "details": [f"unparseable gate output: {res.stdout[-400:]!r}"]}
    return res.returncode, verdict


def checked_consumers(ctx, store, producer, published=False):
    """The consumers the gate hands the checker for each pair name this producer exposes, with their record
    identity, content hash and coverage label (resolved through Lane.consumers_of, the gate's own call)."""
    lane = ctx.Lane(str(store))
    out = {}
    for name in (n for n, p in PAIRS.items() if p == producer):
        for c in lane.consumers_of(name, exclude=producer):
            if c["key"] not in out:
                path, rec = ctx.record_files(store, c["key"])
                out[c["key"]] = {"key": c["key"], "file": ctx.rel(path), "sha256": sha(path),
                                 "coverage": ctx.coverage(path, published), "names": [],
                                 "referenced_files": ctx.refs(store, rec)}
            out[c["key"]]["names"].append(name)
    return list(out.values())


def run_case(ctx, case):
    name, key, target, mutate, desc, want_exit, must = case
    store = ctx.build_store(name)
    if mutate:
        path = store / "contracts" / FILES[target]
        rec = yaml.safe_load(path.read_text())
        mutate(rec)
        path.write_text(yaml.safe_dump(rec, sort_keys=False, allow_unicode=True, width=100))
    extra = ("--worktree", str(ctx.worktree)) if key == KEY else ()
    code, verdict = run_gate(ctx, store, key, extra)
    details = verdict.get("details", [])
    text = "\n".join(details) + "\n" + "\n".join(verdict.get("reasons", []))
    ok = code == want_exit and all(m in text for m in must)
    receipt = {"case": name, "gate_key": key, "mutation": desc,
               "mutated_record": FILES[target] if target else None, "expected_exit": want_exit, "exit": code}
    if key == KEY:  # the consumer-only no-op: assert it checked nothing and refuse it as evidence
        ok &= verdict.get("contracts") == []
        receipt.update(consumer=ctx.describe(store, KEY), contracts_checked=verdict.get("contracts"),
                       counts_as_compatibility_evidence=False)
    else:
        seen = [c.get("name") for c in verdict.get("contracts", [])]
        pair_names = [n for n, p in PAIRS.items() if p == key]
        saw = all(n in seen and f"{n}: no consumers in the store — nothing can break" not in details
                  for n in pair_names)
        consumers = checked_consumers(ctx, store, key)
        ok &= saw and any(c["key"] == KEY for c in consumers)
        receipt.update(producer=ctx.describe(store, key), consumers=consumers,
                       checker_saw_pair_names=saw, counts_as_compatibility_evidence=want_exit == 0 and ok)
    if want_exit == 1:
        ok &= KEY in verdict.get("breaking_consumers", []) and verdict.get("breaking") is True
    if want_exit == 0:
        ok &= not verdict.get("breaking") and not verdict.get("error")
    if want_exit == 2:
        ok &= verdict.get("error") is True and not verdict.get("breaking")
    receipt.update(breaking=verdict.get("breaking"), error=verdict.get("error"), severity=verdict.get("severity"),
                   breaking_consumers=verdict.get("breaking_consumers"),
                   details=[d for d in details if "no consumers" not in d], pass_=ok)
    receipt["pass"] = receipt.pop("pass_")
    return receipt


def publish_and_read_back(ctx, proposal_sha):
    """Publish the unchanged proposal through contract_gate.py --publish into a fresh isolated store that does
    not hold it yet, then read the stored record and its referenced files back, and re-run the producers."""
    store = ctx.build_store("publish", with_proposal=False)
    target = store / "contracts" / PROPOSAL
    cdir = store / "contracts"
    before = {str(p.relative_to(cdir)): sha(p) for p in cdir.rglob("*") if p.is_file()}
    absent_before = not target.exists()
    revalidated = sha(ctx.proposal) == proposal_sha  # an input changed since the gate runs -> refuse
    code, verdict = run_gate(ctx, store, KEY, ("--worktree", str(ctx.worktree), "--publish"))
    stored = yaml.safe_load(target.read_text()) if target.is_file() else None
    after = {str(p.relative_to(cdir)): sha(p) for p in cdir.rglob("*")
             if p.is_file() and p.name != "contracts.lock"}
    changed = sorted(n for n in set(before) | set(after) if before.get(n) != after.get(n))
    refs = ctx.refs(store, stored or {})
    worktree_refs_equal = all(r["exists"] and (ctx.worktree / "contracts" / r["path"]).is_file()
                              and sha(ctx.worktree / "contracts" / r["path"]) == r["sha256"] for r in refs)
    pairs, pairs_ok = resolve_pairs(ctx, store)
    reruns = []
    for producer in (SERVER, GROUPS):
        rc, v = run_gate(ctx, store, producer)
        consumers = checked_consumers(ctx, store, producer, published=True)
        mine = [c for c in consumers if c["key"] == KEY]
        reruns.append({"gate_key": producer, "exit": rc, "breaking": v.get("breaking"), "error": v.get("error"),
                       "consumers": consumers,
                       "pass": rc == 0 and not v.get("breaking") and len(mine) == 1
                       and mine[0]["coverage"] == "registered-store"})
    ok = (absent_before and revalidated and code == 0 and verdict.get("published") is True
          and stored == yaml.safe_load(ctx.proposal_bytes) and changed == [PROPOSAL]
          and stored.get("exposes") == [] and worktree_refs_equal and pairs_ok and all(r["pass"] for r in reruns))
    return {"store": ctx.rel(store), "command": "contract_gate.py <isolated-store> MSGR-6.4-ANDROID --worktree "
            "<worktree> --publish --json", "record_absent_before": absent_before,
            "proposal_unchanged_since_gate_runs": revalidated, "exit": code, "published": verdict.get("published"),
            "copied_files": verdict.get("copied_files"), "contracts_checked": verdict.get("contracts"),
            "read_back": {"file": ctx.rel(target), "sha256": sha(target) if target.is_file() else None,
                          "parses_equal_to_proposal": stored == yaml.safe_load(ctx.proposal_bytes),
                          "exposes": stored.get("exposes") if stored else None,
                          "referenced_files": refs, "referenced_files_match_worktree": worktree_refs_equal},
            "store_files_changed": changed, "pair_resolution_after_publish": pairs,
            "producer_gates_after_publish": reruns,
            "note": "publication of a consumer-only record; exit 0 here is the publish mechanism, not compatibility "
                    "evidence (that is the producer runs above). Planned interfaces publish nothing as exposes. "
                    "'registered-store' in producer_gates_after_publish means registered in THIS isolated publish "
                    "store; the live instance store is published by the lane's Contracts phase.",
            "pass": ok}


def main():
    ctx = Ctx(Path(sys.argv[1]).resolve(), Path(sys.argv[2]).resolve())
    proposal_sha = sha(ctx.proposal)
    green = ctx.build_store("green")
    same = sha(green / "contracts" / PROPOSAL) == proposal_sha
    upstream = [ctx.describe(green, k) for k in (SERVER, GROUPS)]
    upstream_ok = all(u["matches_published_store_record"] for u in upstream)
    pairs, pairs_ok = resolve_pairs(ctx, green)
    cases = [run_case(ctx, c) for c in CASES]
    publish = publish_and_read_back(ctx, proposal_sha)
    ok = same and upstream_ok and pairs_ok and all(c["pass"] for c in cases) and publish["pass"]
    out = {"ticket": KEY, "proposal": {"file": f"contracts/{PROPOSAL}", "sha256": proposal_sha,
                                       "coverage": "implemented-candidate-proposal"},
           "store_copy_matches_proposal": same, "upstream_published_records": upstream,
           "pair_resolution": pairs, "gate_runs": cases, "publish": publish, "all_pass": ok}
    dest = ctx.worktree / "docs/evidence/msgr-6-4-android-contract-receipts.json"
    dest.write_text(json.dumps(out, indent=2) + "\n")
    print(json.dumps({"all_pass": ok, "cases": {c["case"]: [c["exit"], c["pass"]] for c in cases},
                      "pairs": {p["name"]: p["pass"] for p in pairs}, "publish": publish["pass"]}, indent=2))
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
