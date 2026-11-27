"""Execute the workflow's real preflight against valid and invalid release inputs."""
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import textwrap
import unittest

ROOT = Path(__file__).resolve().parents[1]
WORKFLOW = ROOT / '.github/workflows/android-release.yml'
FIXTURES = ROOT / 'test/fixtures/nightly-release'


def preflight():
    lines = WORKFLOW.read_text().splitlines()
    start = lines.index('      - name: Validate Firebase and server configuration')
    start = lines.index('        run: |', start) + 1
    end = start
    while end < len(lines) and (not lines[end].strip() or lines[end].startswith('          ')):
        end += 1
    return textwrap.dedent('\n'.join(lines[start:end]))


class NightlyReleaseTests(unittest.TestCase):
    def check_config(self, overrides=None, fixture='good-google-services.json', success=False):
        config = json.loads((FIXTURES / fixture).read_text())
        env = dict(os.environ, MSGR_BASE_URL='https://relay.example.com',
                   FIREBASE_PROJECT_ID=config['project_info']['project_id'],
                   FIREBASE_APP_ID=config['client'][0]['client_info']['mobilesdk_app_id'],
                   FIREBASE_TESTER_GROUP='nightly-testers', FIREBASE_SERVICE_ACCOUNT='nightly@example.com',
                   FIREBASE_WORKLOAD_IDENTITY_PROVIDER='projects/123/locations/global/workloadIdentityPools/test/providers/github',
                   GOOGLE_SERVICES_JSON=json.dumps(config))
        env.update(overrides or {})
        with tempfile.TemporaryDirectory() as directory:
            Path(directory, 'app').mkdir()
            result = subprocess.run(['bash', '-e', '-o', 'pipefail', '-c', preflight()],
                                    cwd=directory, env=env, capture_output=True, text=True, check=False)
            self.assertEqual(result.returncode == 0, success, result.stderr)
            self.assertEqual(Path(directory, 'app/google-services.json').exists(), success)

    def test_real_configuration_is_written(self):
        self.check_config(success=True)

    def test_placeholder_is_refused_even_when_project_variable_matches(self):
        self.check_config(fixture='bad-google-services.json')

    def test_required_release_inputs_cannot_be_omitted(self):
        for key in ('MSGR_BASE_URL', 'FIREBASE_PROJECT_ID', 'FIREBASE_APP_ID', 'FIREBASE_TESTER_GROUP',
                    'FIREBASE_SERVICE_ACCOUNT', 'FIREBASE_WORKLOAD_IDENTITY_PROVIDER', 'GOOGLE_SERVICES_JSON'):
            with self.subTest(key=key):
                self.check_config({key: ''})

    def test_wrong_firebase_app_and_project_are_refused(self):
        self.check_config({'FIREBASE_APP_ID': 'wrong'})
        self.check_config({'FIREBASE_PROJECT_ID': 'wrong'})

    def test_invalid_server_roots_are_refused(self):
        for url in ('https://chat.msgr.invalid', 'http://relay.example.com', 'https://localhost',
                    'https://relay.example.com/v1', 'https://relay.example.com?override=1',
                    'https://relay.example.com/'):
            with self.subTest(url=url):
                self.check_config({'MSGR_BASE_URL': url})

    def test_scheduled_workflow_actually_distributes_to_a_group(self):
        workflow = WORKFLOW.read_text()
        self.assertIn("cron: '0 9 * * *'", workflow)
        self.assertIn('firebase appdistribution:distribute', workflow)
        self.assertIn('--groups "$FIREBASE_TESTER_GROUP"', workflow)
        self.assertNotIn('FIREBASE_PLACEHOLDER_OK=true', workflow)


GIT_ENV = dict(os.environ, GIT_AUTHOR_NAME='t', GIT_AUTHOR_EMAIL='t@example.com',
               GIT_COMMITTER_NAME='t', GIT_COMMITTER_EMAIL='t@example.com',
               GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM='1')


class ReleaseNotesTests(unittest.TestCase):
    """MSGR-26.2: scripts/ci/release_notes.py run for real against throwaway git histories."""

    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.repo = Path(self.directory.name, 'repo')
        self.repo.mkdir()
        self.git('init', '-q')
        self.output = Path(self.directory.name, 'release-notes.txt')

    def tearDown(self):
        self.directory.cleanup()

    def git(self, *args):
        return subprocess.run(['git', '-c', 'commit.gpgsign=false', *args], cwd=self.repo,
                              env=GIT_ENV, capture_output=True, text=True, check=True).stdout.strip()

    def commit(self, subject):
        self.git('commit', '-q', '--allow-empty', '-m', subject)
        return self.git('rev-parse', 'HEAD')

    def notes(self, previous, head, max_bytes=None, env=None):
        args = [sys.executable, str(ROOT / 'scripts/ci/release_notes.py'), '--repo', str(self.repo),
                '--previous-sha', previous, '--head-sha', head, '--build-number', '42',
                '--output', str(self.output)]
        if max_bytes:
            args += ['--max-bytes', str(max_bytes)]
        result = subprocess.run(args, capture_output=True, text=True, check=False, env=env)
        self.assertEqual(result.returncode, 0, result.stderr)
        text = self.output.read_text(encoding='utf-8')
        self.assertTrue(text.strip(), 'release notes must never be empty')
        self.assertIn(text, result.stdout, 'the pipeline log must carry the notes it set')
        return text, result.stdout

    def assert_headers(self, text, head):
        self.assertTrue(text.startswith(f'msgr Android nightly\nBuild: 42\nCommit: {head}\n'), text)

    def test_one_bullet_per_change_since_the_previous_build(self):
        previous = self.commit('Initial distributed build')
        self.commit('Add story replies (#101)')
        head = self.commit('Fix typing dots (#102)')
        text, stdout = self.notes(previous, head)
        self.assert_headers(text, head)
        bullets = [line for line in text.splitlines() if line.startswith('- ')]
        self.assertEqual(bullets, ['- Fix typing dots (#102)', '- Add story replies (#101)'], text)
        self.assertNotIn('Initial distributed build', text)
        self.assertNotIn('::warning::', stdout)

    def test_merged_branch_commits_are_one_bullet_for_the_merge(self):
        previous = self.commit('Base')
        main = self.git('rev-parse', '--abbrev-ref', 'HEAD')
        self.git('checkout', '-q', '-b', 'feature')
        self.commit('wip 1')
        self.commit('wip 2')
        self.git('checkout', '-q', main)
        self.git('merge', '-q', '--no-ff', 'feature', '-m', 'Merge pull request #7: Feature')
        head = self.git('rev-parse', 'HEAD')
        text, _ = self.notes(previous, head)
        bullets = [line for line in text.splitlines() if line.startswith('- ')]
        self.assertEqual(bullets, ['- Merge pull request #7: Feature'], text)

    def test_empty_range_says_so_explicitly(self):
        head = self.commit('Only build')
        text, stdout = self.notes(head, head)
        self.assert_headers(text, head)
        self.assertIn(f'No changes since the previously distributed build ({head[:12]}).', text)
        self.assertNotIn('- ', text)
        self.assertIn('::warning::release notes: No changes since', stdout)

    def test_missing_or_unknown_marker_is_a_distinct_statement(self):
        head = self.commit('Only build')
        empty_range, _ = self.notes(head, head)
        for previous in ('', 'null', '0123456789abcdef0123456789abcdef01234567'):
            with self.subTest(previous=previous):
                text, stdout = self.notes(previous, head)
                self.assert_headers(text, head)
                self.assertIn('no previously distributed build was found', text)
                self.assertIn('::warning::release notes: Change list unavailable', stdout)
                self.assertNotIn('No changes since', text)
        self.assertNotIn('no previously distributed build was found', empty_range)

    def test_a_marker_off_this_history_is_the_no_marker_statement(self):
        base = self.commit('Base')
        main = self.git('rev-parse', '--abbrev-ref', 'HEAD')
        self.git('checkout', '-q', '-b', 'side')
        other = self.commit('Distributed from another branch')
        self.git('checkout', '-q', main)
        head = self.commit('Next')
        text, _ = self.notes(other, head)
        self.assertIn('is not an ancestor of this build', text)
        self.assertNotIn('- ', text)
        self.assertTrue(base)

    def test_store_limit_truncates_visibly_within_the_limit(self):
        previous = self.commit('Base')
        for index in range(60):
            head = self.commit(f'Change number {index} with a fairly long pull request title (#{index})')
        text, stdout = self.notes(previous, head, max_bytes=1000)
        self.assertLessEqual(len(text.encode('utf-8')), 1000, text)
        self.assert_headers(text, head)
        self.assertIn('more changes (truncated to fit the 1000-byte release-notes limit).', text)
        self.assertIn('- Change number 59', text)
        self.assertIn('::warning::release notes: …and', stdout)

    def seed_past_the_read_bound(self, count=120):
        previous = self.commit('Base')
        for index in range(count):
            head = self.commit(f'Change {index:03d}')
        return previous, head

    def test_the_range_read_is_bounded_and_the_rest_only_counted(self):
        """MSGR-11.194: git log reads at most max_bytes // 4 + 1 subjects; rev-list counts the rest."""
        previous, head = self.seed_past_the_read_bound()
        trace = Path(self.directory.name, 'git-trace.log')
        self.notes(previous, head, max_bytes=400, env=dict(os.environ, GIT_TRACE=str(trace)))
        calls = [line.split('git ', 1)[1] for line in trace.read_text().splitlines()
                 if 'built-in: git ' in line]
        logs = [call for call in calls if call.startswith('log ')]
        self.assertEqual(len(logs), 1, calls)
        self.assertIn('--max-count=101', logs[0].split(), logs)
        counts = [call.split() for call in calls if call.startswith('rev-list ')]
        self.assertTrue(any('--count' in call and '--first-parent' in call
                            and f'{previous}..{head}' in call for call in counts), calls)

    def test_changes_past_the_read_bound_are_counted_exactly(self):
        previous, head = self.seed_past_the_read_bound()
        text, stdout = self.notes(previous, head, max_bytes=400)
        self.assertLessEqual(len(text.encode('utf-8')), 400, text)
        self.assert_headers(text, head)
        shown = [line for line in text.splitlines() if line.startswith('- ')]
        self.assertTrue(shown, text)
        self.assertEqual(shown[0], '- Change 119', text)
        trailer = (f'…and {120 - len(shown)} more changes (truncated to fit the 400-byte'
                   ' release-notes limit).')
        self.assertTrue(text.endswith(trailer + '\n'), text)
        self.assertIn(f'::warning::release notes: {trailer}', stdout)

    def test_release_workflow_sets_the_derived_notes(self):
        workflow = WORKFLOW.read_text()
        self.assertIn('fetch-depth: 0', workflow)
        self.assertIn('actions: read', workflow)
        self.assertIn('python3 scripts/ci/release_notes.py', workflow)
        self.assertIn('--output "$RUNNER_TEMP/release-notes.txt"', workflow)
        self.assertIn('--release-notes-file "$RUNNER_TEMP/release-notes.txt"', workflow)
        self.assertNotIn("printf 'msgr Android nightly", workflow)
        self.assertLess(workflow.index('python3 scripts/ci/release_notes.py'),
                        workflow.index('firebase appdistribution:distribute'))
