#!/usr/bin/env python3
"""Host-driven proof across a real install-over upgrade (pure stdlib, adb only): MSGR-25.2-ANDROID AC4.

Instrumentation cannot replace the APK it runs in, so this driver upgrades the app from the host:

  base     -> an APK built from a commit WITHOUT the Appearance setting (--base-apk, or built here from --base-ref,
              default `git merge-base HEAD origin/main`); refused when its dex already names AppearanceMirror
  install  -> the app uninstalled, the base installed fresh, the current androidTest APK installed
  stage    -> AppearanceUpgradeTest#stage in the BASE app's process: onboarded account, old MainActivity to Chats,
              settings rows written through the old build's msgr.db, its pid published
  check    -> msgr.db present, no shared_prefs/msgr.appearance.xml, the base's firstInstallTime/lastUpdateTime read
  over     -> `adb install -r` of the current app-debug.apk, NO `pm clear`: firstInstallTime unchanged, lastUpdateTime
              moved, msgr.db still present
  verify   -> AppearanceUpgradeTest#verify in a new process of the upgraded app: System selected, the measured theme
              follows the device both ways, no appearance row stored, the base's In-app sounds row survived

`pm clear` only after the proof, whatever its outcome. The flow itself is re-checked from the receipt's steps
(flow_problems) before the run is green. Helpers (Device, emulator boot/shutdown, settle, instrument) are
force_stop_relaunch.py's. Receipt: build/upgrade-install.json — base sha and APK, both package dumps, every step and
both halves' raw instrument output. Pinned by test/test_ui_upgrade_install.py.
Build first: ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
Usage: upgrade_install.py [--serial S | --avd NAME] [--base-apk PATH | --base-ref REF] [--receipt PATH]
"""
import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import force_stop_relaunch as fsr  # noqa: E402  (same directory; shared helpers)

ROOT, PACKAGE = fsr.ROOT, fsr.PACKAGE
APK, TEST_APK = fsr.APK, fsr.TEST_APK
FEATURE_MARKER = b'AppearanceMirror'
PROOF = {'ticket': 'MSGR-25.2-ANDROID', 'criterion': 'AC4', 'testClass': f'{PACKAGE}.AppearanceUpgradeTest'}
BASE_BUILD_TIMEOUT_S = 1800
TIME_FIELDS = ('firstInstallTime', 'lastUpdateTime', 'versionName', 'versionCode')
WIPES = (('pm', 'clear'), ('uninstall',))


def feature_in_apk(apk):
    """Whether any classes*.dex in [apk] names the Appearance setting's mirror (the feature's own class)."""
    with zipfile.ZipFile(apk) as archive:
        return any(FEATURE_MARKER in archive.read(name) for name in archive.namelist()
                   if re.fullmatch(r'classes\d*\.dex', name))


def require_base_without_feature(apk):
    if feature_in_apk(apk):
        raise RuntimeError(f'{apk} already contains AppearanceMirror: not a build from before the Appearance setting')


def package_times(dump):
    """firstInstallTime / lastUpdateTime / versionName / versionCode from `dumpsys package`, first occurrence each."""
    found = {}
    for field in TIME_FIELDS:
        match = re.search(rf'\b{field}=(\S+(?: \d\d:\d\d:\d\d)?)', dump)
        found[field] = match.group(1) if match else None
    return found


def install_over_problems(before, after):
    """What says the install over the base was not an in-place upgrade of the same install."""
    problems = []
    if not before.get('firstInstallTime') or before.get('firstInstallTime') != after.get('firstInstallTime'):
        problems.append(f"firstInstallTime changed ({before.get('firstInstallTime')} -> "
                        f"{after.get('firstInstallTime')}): the app was reinstalled, not upgraded")
    if not after.get('lastUpdateTime') or before.get('lastUpdateTime') == after.get('lastUpdateTime'):
        problems.append(f"lastUpdateTime did not move ({before.get('lastUpdateTime')}): nothing was installed over")
    return problems


def flow_problems(steps):
    """Re-reads the receipt's steps: base install, stage, `install -r` over it, verify — and no wipe in between."""
    names = [s['step'] for s in steps]
    order = ('install base', 'instrument stage', 'install over', 'instrument verify')
    missing = [name for name in order if name not in names]
    if missing:
        return [f'no {name} step' for name in missing]
    at = [names.index(name) for name in order]
    problems = [] if at == sorted(at) else [f'steps out of order: {names}']
    over = steps[at[2]]['argv']
    if over[:2] != ['install', '-r'] or Path(over[-1]).name != APK.name:
        problems.append(f'install over is not `install -r` of {APK.name}: {over}')
    for step in steps[at[0] + 1:at[3]]:
        argv = [a for a in step['argv'] if a != 'shell']
        if any(argv[:len(wipe)] == list(wipe) for wipe in WIPES):
            problems.append(f"{step['step']} wipes the app between the base install and verify: {step['argv']}")
    return problems


def run_as_ls(device, step, directory):
    out = device.run(step, 'shell', 'run-as', PACKAGE, 'ls', directory, check=False)
    return out.split()


def drive_upgrade(device, receipt, base_apk):
    """The flow above on [device]; raises on any failed step, always ending with `pm clear`."""
    record = {'ticket': PROOF['ticket'], 'criterion': PROOF['criterion'], 'testClass': PROOF['testClass'],
              'baseApk': str(base_apk), 'result': 'red'}
    receipt['upgrade'] = record
    for apk in (APK, TEST_APK):
        if not Path(apk).is_file():
            raise RuntimeError(f'missing {apk}: run ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest')
    require_base_without_feature(base_apk)
    if not feature_in_apk(APK):
        raise RuntimeError(f'{APK} has no AppearanceMirror: build the current tree first')
    try:
        device.run('uninstall (before upgrade)', 'uninstall', PACKAGE, check=False)
        device.run('install base', 'install', '-t', str(base_apk), timeout=180)
        device.run(f'install {Path(TEST_APK).name}', 'install', '-r', '-t', str(TEST_APK), timeout=180)
        fsr.await_settled(device, record)
        fsr.instrument(device, PROOF, 'stage')
        record['base'] = package_times(device.run('dumpsys base', 'shell', 'dumpsys', 'package', PACKAGE))
        record['baseFiles'] = {'databases': run_as_ls(device, 'base databases', 'databases'),
                               'sharedPrefs': run_as_ls(device, 'base shared_prefs', 'shared_prefs')}
        if 'msgr.db' not in record['baseFiles']['databases']:
            raise RuntimeError(f"the base build left no msgr.db: {record['baseFiles']}")
        if 'msgr.appearance.xml' in record['baseFiles']['sharedPrefs']:
            raise RuntimeError(f"the base build already wrote msgr.appearance.xml: {record['baseFiles']}")
        device.run('install over', 'install', '-r', '-t', str(APK), timeout=180)
        record['upgraded'] = package_times(device.run('dumpsys upgraded', 'shell', 'dumpsys', 'package', PACKAGE))
        problems = install_over_problems(record['base'], record['upgraded'])
        record['upgradedDatabases'] = run_as_ls(device, 'upgraded databases', 'databases')
        if 'msgr.db' not in record['upgradedDatabases']:
            problems.append(f"msgr.db is gone after the install over: {record['upgradedDatabases']}")
        if problems:
            raise RuntimeError('; '.join(problems))
        fsr.instrument(device, PROOF, 'verify')
        problems = flow_problems(device.receipt['steps'])
        if problems:
            raise RuntimeError('; '.join(problems))
        record['result'] = 'green'
    finally:
        device.run('pm clear (after upgrade)', 'shell', 'pm', 'clear', PACKAGE, check=False)


def git(*args):
    return subprocess.run(['git', '-C', str(ROOT), *args], capture_output=True, text=True, check=True).stdout.strip()


def build_base(ref, receipt):
    """Builds :app:assembleDebug from [ref] (an exported tree, never a checkout of this one); returns the APK path."""
    sha = git('rev-parse', ref) if ref else git('merge-base', 'HEAD', 'origin/main')
    receipt['baseSha'] = sha
    out = ROOT / 'build/upgrade-base' / f'app-debug-{sha[:12]}.apk'
    if out.is_file():
        return out
    with tempfile.TemporaryDirectory(prefix='msgr-upgrade-base-') as tmp:
        tree, archive = Path(tmp) / 'tree', Path(tmp) / 'base.tar'
        git('archive', '--format=tar', '-o', str(archive), sha)
        with tarfile.open(archive) as tar:
            tar.extractall(tree, **({'filter': 'data'} if hasattr(tarfile, 'data_filter') else {}))
        if (ROOT / 'local.properties').is_file():
            shutil.copy(ROOT / 'local.properties', tree / 'local.properties')
        # --no-daemon: a throwaway tree must not leave a Gradle daemon behind the caller's build.
        argv = ['sh', 'gradlew', '--no-daemon', ':app:assembleDebug', '--console=plain', '--quiet']
        proc = subprocess.run(argv, cwd=tree, capture_output=True, text=True, timeout=BASE_BUILD_TIMEOUT_S, check=False)
        receipt['baseBuild'] = {'argv': argv, 'exit': proc.returncode, 'stdout': proc.stdout[-3000:],
                                'stderr': proc.stderr[-3000:]}
        built = tree / 'app/build/outputs/apk/debug/app-debug.apk'
        if proc.returncode != 0 or not built.is_file():
            raise RuntimeError(f'base build of {sha} failed (exit {proc.returncode}): {proc.stderr[-1500:]}')
        out.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy(built, out)
    return out


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    target = parser.add_mutually_exclusive_group()
    target.add_argument('--serial', help='an already-booted device (default: $ANDROID_SERIAL)')
    target.add_argument('--avd', help='boot this AVD headless and read-only for the run, then shut it down')
    parser.add_argument('--port', type=int, default=5582, help='console port for --avd (serial emulator-PORT)')
    base = parser.add_mutually_exclusive_group()
    base.add_argument('--base-apk', help='a debug APK built before the Appearance setting')
    base.add_argument('--base-ref', help='build the base APK from this commit (default: merge-base with origin/main)')
    parser.add_argument('--receipt', default=str(ROOT / 'build/upgrade-install.json'))
    args = parser.parse_args()
    sdk = fsr.sdk_dir()
    adb = sdk / 'platform-tools/adb'
    receipt = {'steps': [], 'result': 'red'}
    proc, serial = None, None
    try:
        base_apk = Path(args.base_apk) if args.base_apk else build_base(args.base_ref, receipt)
        receipt['baseApk'] = str(base_apk)
        if args.avd:
            serial = f'emulator-{args.port}'
            proc = fsr.launch(sdk / 'emulator/emulator', args.avd, args.port, receipt)
            fsr.await_boot(adb, proc, serial, args.avd)
        else:
            serial = args.serial or os.environ.get('ANDROID_SERIAL')
            if not serial:
                raise RuntimeError('name a device with --serial / ANDROID_SERIAL, or boot one with --avd')
        device = fsr.Device(adb, serial, receipt)
        if proc is not None:
            fsr.quiet_background(device, receipt)
        drive_upgrade(device, receipt, base_apk)
        receipt['result'] = 'green'
    except (RuntimeError, subprocess.SubprocessError, OSError, zipfile.BadZipFile) as error:
        receipt['error'] = str(error)
    finally:
        if proc is not None:
            receipt['emulatorShutdown'] = fsr.shutdown(adb, proc, serial)
        path = Path(args.receipt)
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(receipt, indent=2) + '\n')
    print(f"upgrade_install: {receipt['result']} ({args.receipt})")
    if receipt['result'] != 'green':
        print(receipt.get('error', ''), file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
