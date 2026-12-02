"""Pin the quality gate's `update-branch` job: a behind pull request is brought up to date before the suite runs.

Strict branch protection re-runs CI after every update-branch, so a suite run on a behind head is spent twice. The
gate's first job merges the base into a behind pull request branch, approves the pull_request run GitHub parks for
that push (a workflow_dispatch run's checks never reach the PR's status rollup) and cancels itself; every refusal leaves the branch alone and the suite runs as before. This pins the parts whose loss
would be silent: it is the first job, `checks` waits for it with no condition (nothing is ever skipped), it holds
exactly the three write scopes it needs and never checks out pull request code, it acts only on a same-repository
pull_request run's first attempt, passes values through env rather than `${{ }}` in the script, and binds the
update to the head it inspected. A called workflow may not request more than its caller grants, so both nightly
callers must grant those scopes or every nightly fails at startup.

Named test_ui_*.py so the root `uiScheduleCheck` task (`-p 'test_ui_*.py'`) runs it on every gate run.
Pure stdlib, like test_ui_schedule.py, whose line-block helpers it reuses.
"""

import re
import unittest
from pathlib import Path

from test_ui_schedule import job_block, job_names

ROOT = Path(__file__).resolve().parents[1]
WORKFLOWS = ROOT / ".github" / "workflows"
SCOPES = ("      contents: write", "      pull-requests: write", "      actions: write")
GUARDS = ('[ "$EVENT" = pull_request ] || keep', '[ "$HEAD_REPO" = "$GH_REPO" ] || keep',
          '[ "$ATTEMPT" = 1 ] || keep', 'expected_head_sha="$HEAD_SHA"')
CALLERS = (("android-release.yml", "regression"), ("ui-regression-nightly.yml", "full"))


def permissions(block):
    """The job-level `permissions:` entries of a job block, as their indented lines."""
    out, inside = [], False
    for line in block:
        if re.match(r"^    [A-Za-z_][\w-]*:", line):
            inside = line.strip() == "permissions:"
            continue
        if inside:
            out.append(line)
    return out


def update_branch_problems(gate_text, callers):
    """Every reason the gate would not update a behind pull request safely; empty when it would.
    `callers` maps a caller file name to its text."""
    if "update-branch" not in job_names(gate_text):
        return ["the gate has no update-branch job"]
    problems = []
    if job_names(gate_text)[0] != "update-branch":
        problems.append("update-branch is not the first job")
    job = job_block(gate_text, "update-branch")
    if sorted(permissions(job)) != sorted(SCOPES):
        problems.append(f"update-branch permissions are {permissions(job)!r}")
    if any(re.match(r"^    if:", line) for line in job):
        problems.append("update-branch is conditional")
    text = "\n".join(job)
    if "actions/checkout" in text:
        problems.append("update-branch checks out pull request code")
    problems += [f"update-branch lacks {guard!r}" for guard in GUARDS if guard not in text]
    script = text.split("        run: |", 1)[-1]
    if "${{" in script:
        problems.append("update-branch interpolates an expression into its script")
    if "actions/runs/$id/approve" not in text:
        problems.append("update-branch does not approve the parked pull_request run")
    # A workflow_dispatch run's checks never reach the pull request's status rollup, so the lane would see no CI.
    if "gh workflow run" in text:
        problems.append("update-branch dispatches a run the pull request cannot see")
    checks = job_block(gate_text, "checks")
    if "    needs: [update-branch]" not in checks:
        problems.append("checks does not wait for update-branch")
    if any(re.match(r"^    if:", line) for line in checks):
        problems.append("checks is conditional")
    for name, job_name in CALLERS:
        if sorted(permissions(job_block(callers[name], job_name))) != sorted(SCOPES):
            problems.append(f"{name} `{job_name}` does not grant the gate's update-branch scopes")
    return problems


class UpdateBranchJobTest(unittest.TestCase):
    def setUp(self):
        self.gate = (WORKFLOWS / "claude-quality-gate.yml").read_text(encoding="utf-8")
        self.callers = {name: (WORKFLOWS / name).read_text(encoding="utf-8") for name, _ in CALLERS}

    def problems(self, gate=None, callers=None):
        return update_branch_problems(gate if gate is not None else self.gate,
                                      callers if callers is not None else self.callers)

    def mutate(self, text, old, new):
        self.assertIn(old, text)
        return text.replace(old, new, 1)

    def test_committed_workflows_update_a_behind_pull_request_safely(self):
        self.assertEqual(self.problems(), [])

    def test_missing_job_is_red(self):
        self.assertIn("the gate has no update-branch job",
                      self.problems(gate=self.mutate(self.gate, "  update-branch:\n", "  update-branch-gone:\n")))

    def test_checks_that_skips_the_wait_is_red(self):
        self.assertIn("checks does not wait for update-branch",
                      self.problems(gate=self.mutate(self.gate, "    needs: [update-branch]\n", "")))

    def test_a_checkout_in_update_branch_is_red(self):
        self.assertIn("update-branch checks out pull request code", self.problems(gate=self.mutate(
            self.gate, "    steps:\n      - name: Update a behind",
            "    steps:\n      - uses: actions/checkout@v4\n      - name: Update a behind")))

    def test_each_dropped_guard_is_red(self):
        for guard in GUARDS:
            with self.subTest(guard=guard):
                self.assertIn(f"update-branch lacks {guard!r}", self.problems(gate=self.mutate(self.gate, guard, "true")))

    def test_an_inline_expression_in_the_script_is_red(self):
        self.assertIn("update-branch interpolates an expression into its script", self.problems(gate=self.mutate(
            self.gate, 'keep() { echo', 'echo "${{ github.head_ref }}"\n          keep() { echo')))

    def test_a_caller_without_the_scopes_is_red(self):
        callers = dict(self.callers)
        callers["android-release.yml"] = self.mutate(callers["android-release.yml"],
                                                     "      actions: write\n", "")
        self.assertIn("android-release.yml `regression` does not grant the gate's update-branch scopes",
                      self.problems(callers=callers))


    def test_update_branch_not_first_is_red(self):
        self.assertIn("update-branch is not the first job", self.problems(gate=self.mutate(
            self.gate, "jobs:\n  update-branch:\n", "jobs:\n  first:\n    runs-on: ubuntu-latest\n  update-branch:\n")))

    def test_a_conditional_update_branch_or_checks_is_red(self):
        self.assertIn("update-branch is conditional", self.problems(gate=self.mutate(
            self.gate, "  update-branch:\n    # BEHIND", "  update-branch:\n    if: false\n    # BEHIND")))
        self.assertIn("checks is conditional", self.problems(gate=self.mutate(
            self.gate, "    needs: [update-branch]\n", "    needs: [update-branch]\n    if: false\n")))

    def test_wider_update_branch_permissions_are_red(self):
        problems = self.problems(gate=self.mutate(self.gate, "      actions: write\n", "      actions: write\n      packages: write\n"))
        self.assertTrue(any(p.startswith("update-branch permissions are") for p in problems), problems)

    def test_dispatching_instead_of_approving_is_red(self):
        problems = self.problems(gate=self.mutate(self.gate, 'gh api -X POST "repos/$GH_REPO/actions/runs/$id/approve"',
                                                  'gh workflow run "$WORKFLOW_FILE" --ref "$HEAD_REF"'))
        self.assertIn("update-branch does not approve the parked pull_request run", problems)
        self.assertIn("update-branch dispatches a run the pull request cannot see", problems)


if __name__ == "__main__":
    unittest.main()
