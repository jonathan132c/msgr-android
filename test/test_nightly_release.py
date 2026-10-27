"""Execute the workflow's real preflight against valid and invalid release inputs."""
import json
import os
from pathlib import Path
import subprocess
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
