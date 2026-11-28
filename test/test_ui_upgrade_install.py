"""scripts/device/upgrade_install.py: MSGR-25.2-ANDROID AC4's real install-over upgrade (pure stdlib).

Review round 2 found AC4's upgrade half unproven: the only "upgrade" test wrote rows with the CURRENT build and
reopened msgr.db, so no older APK ever ran and nothing was installed over it. These pin the host driver that does:
a base APK without the Appearance setting is installed and run first, then the current APK is installed over it with
`adb install -r` (no `pm clear`, firstInstallTime kept), then the verify half runs in the upgraded app.
`./gradlew check` runs this file (root uiScheduleCheck, test/test_ui_*.py). Run alone: python3 test/test_ui_upgrade_install.py
"""
import importlib.util
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest import mock

SCRIPT = Path(__file__).resolve().parents[1] / 'scripts/device/upgrade_install.py'

BASE_DUMP = ('Packages:\n  Package [app.msgr.android] (1a2b):\n    versionCode=1 minSdk=26 targetSdk=35\n'
             '    versionName=0.1.0\n    firstInstallTime=2026-11-26 20:00:01\n'
             '    lastUpdateTime=2026-11-26 20:00:01\n')
OVER_DUMP = BASE_DUMP.replace('lastUpdateTime=2026-11-26 20:00:01', 'lastUpdateTime=2026-11-26 20:03:12')


def load():
    spec = importlib.util.spec_from_file_location('upgrade_install', SCRIPT)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def apk(directory, name, dex):
    path = Path(directory) / name
    with zipfile.ZipFile(path, 'w') as archive:
        archive.writestr('classes.dex', dex)
        archive.writestr('AndroidManifest.xml', b'manifest')
    return path


class FakeDevice:
    """Answers the driver's adb calls the way a device that really upgraded in place does; records every step."""

    def __init__(self, dumps=(BASE_DUMP, OVER_DUMP)):
        self.dumps = list(dumps)
        self.receipt = {'steps': []}

    def run(self, step, *args, timeout=60, check=True):
        out = ''
        if args[:3] == ('shell', 'dumpsys', 'package'):
            out = self.dumps.pop(0) if len(self.dumps) > 1 else self.dumps[0]
        elif 'run-as' in args and 'databases' in args:
            out = 'msgr.db\nmsgr.db-journal\n'
        elif 'run-as' in args and 'shared_prefs' in args:
            out = 'msgr.device.xml\n'
        elif 'instrument' in args:
            out = ('INSTRUMENTATION_STATUS_CODE: 1\nINSTRUMENTATION_STATUS_CODE: 0\nOK (1 test)\n'
                   'INSTRUMENTATION_CODE: -1\n')
        elif args[:2] == ('shell', 'pidof'):
            out = ''
        self.receipt['steps'].append({'step': step, 'argv': list(args), 'exit': 0, 'stdout': out})
        return out


class UpgradeInstallTest(unittest.TestCase):
    def setUp(self):
        self.up = load()
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.base = apk(self.tmp.name, 'base.apk', b'dex\n035\x00Lapp/msgr/android/MainActivity;')
        self.current = apk(self.tmp.name, 'app-debug.apk', b'dex\n035\x00Lapp/msgr/android/device/AppearanceMirror;')
        self.test_apk = apk(self.tmp.name, 'app-debug-androidTest.apk', b'dex\n035\x00')
        for name, value in (('APK', self.current), ('TEST_APK', self.test_apk)):
            patcher = mock.patch.object(self.up, name, value)
            patcher.start()
            self.addCleanup(patcher.stop)
        patcher = mock.patch.object(self.up.fsr, 'await_settled', lambda device, record: None)
        patcher.start()
        self.addCleanup(patcher.stop)

    def green_steps(self):
        device, receipt = FakeDevice(), {'steps': []}
        device.receipt = receipt
        self.up.drive_upgrade(device, receipt, self.base)
        return receipt

    def test_a_base_apk_that_already_has_the_appearance_setting_is_refused(self):
        with self.assertRaisesRegex(RuntimeError, 'AppearanceMirror'):
            self.up.require_base_without_feature(self.current)
        self.up.require_base_without_feature(self.base)

    def test_the_driver_installs_the_base_runs_stage_installs_over_and_verifies(self):
        receipt = self.green_steps()
        self.assertEqual([], self.up.flow_problems(receipt['steps']), receipt['steps'])
        names = [s['step'] for s in receipt['steps']]
        self.assertLess(names.index('install base'), names.index('instrument stage'), names)
        self.assertLess(names.index('instrument stage'), names.index('install over'), names)
        self.assertLess(names.index('install over'), names.index('instrument verify'), names)
        over = receipt['steps'][names.index('install over')]['argv']
        self.assertEqual(['install', '-r', '-t', str(self.current)], over)
        self.assertEqual('green', receipt['upgrade']['result'], receipt['upgrade'])
        self.assertEqual('pm clear (after upgrade)', names[-1], names)

    def test_a_flow_with_no_install_over_is_red(self):
        steps = [s for s in self.green_steps()['steps'] if s['step'] != 'install over']
        self.assertTrue(any('install over' in p for p in self.up.flow_problems(steps)))

    def test_an_install_over_without_dash_r_is_red(self):
        steps = self.green_steps()['steps']
        for step in steps:
            if step['step'] == 'install over':
                step['argv'] = ['install', '-t', str(self.current)]
        self.assertTrue(any('-r' in p for p in self.up.flow_problems(steps)))

    def test_a_pm_clear_or_uninstall_between_the_base_install_and_verify_is_red(self):
        for argv in (['shell', 'pm', 'clear', 'app.msgr.android'], ['uninstall', 'app.msgr.android']):
            steps = self.green_steps()['steps']
            at = [s['step'] for s in steps].index('install over')
            steps.insert(at, {'step': 'wipe', 'argv': argv, 'exit': 0})
            self.assertTrue(any('wipe' in p for p in self.up.flow_problems(steps)), argv)

    def test_first_install_time_changing_is_red(self):
        before = self.up.package_times(BASE_DUMP)
        reinstalled = self.up.package_times(OVER_DUMP.replace('firstInstallTime=2026-11-26 20:00:01',
                                                              'firstInstallTime=2026-11-26 20:03:12'))
        self.assertTrue(any('firstInstallTime' in p for p in self.up.install_over_problems(before, reinstalled)))
        self.assertEqual([], self.up.install_over_problems(before, self.up.package_times(OVER_DUMP)))

    def test_an_unmoved_last_update_time_is_red(self):
        before = self.up.package_times(BASE_DUMP)
        self.assertTrue(any('lastUpdateTime' in p for p in self.up.install_over_problems(before, before)))

    def test_the_driver_fails_when_the_device_reports_a_fresh_install_instead_of_an_upgrade(self):
        fresh = OVER_DUMP.replace('firstInstallTime=2026-11-26 20:00:01', 'firstInstallTime=2026-11-26 20:03:12')
        device, receipt = FakeDevice(dumps=(BASE_DUMP, fresh)), {'steps': []}
        device.receipt = receipt
        with self.assertRaisesRegex(RuntimeError, 'firstInstallTime'):
            self.up.drive_upgrade(device, receipt, self.base)
        self.assertEqual('pm clear (after upgrade)', receipt['steps'][-1]['step'])


if __name__ == '__main__':
    unittest.main()
