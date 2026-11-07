#!/usr/bin/env python3
"""Host-driven proofs across a real force-stop (pure stdlib, adb only).

Instrumentation runs inside the app's process, so a test cannot `am force-stop` the app it runs in. For each proof in
PROOFS this driver runs the test class's two halves as separate `am instrument` invocations and kills the app between:

  stage   -> the test drives the UI to its state, publishes its pid and holds the screen open
  force   -> that pid confirmed live by `pidof`, `am force-stop app.msgr.android` WHILE the screen is showing, then
             waits (bounded) until `pidof` finds no process; the stage run must end killed mid-test, never passed/failed
  verify  -> a new process asserts the state survived

Proofs: MSGR-3.17-ANDROID AC5 (OnboardingForceStopTest: onboarding completed -> Chats with no onboarding step and the
msgr.device flag), MSGR-3.20-ANDROID AC1 (NoteToSelfForceStopTest: a text sent to Note to Self -> still Sent, still the
chat-list preview, not re-sent), MSGR-20.4-ANDROID AC1 (InAppSoundsForceStopTest: In-app sounds turned off from
Privacy -> still off in Privacy, in msgr.db and at the tones' gate). The app's data is cleared before and after each proof (`pm clear`) whatever the
outcome. A JSON receipt records every step and, per proof, the staged pid.
Build first: ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
Usage: force_stop_relaunch.py [--serial S | --avd NAME] [--receipt PATH] [--only TICKET]
"""
import argparse
import json
import os
import re
import signal
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PACKAGE = 'app.msgr.android'
RUNNER = f'{PACKAGE}.test/{PACKAGE}.MsgrTestRunner'
APK = ROOT / 'app/build/outputs/apk/debug/app-debug.apk'
TEST_APK = ROOT / 'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk'
BOOT_TIMEOUT_S = 300
DEATH_TIMEOUT_S = 15
PHASE_TIMEOUT_S = 240

# Each proof: its ticket and criterion, the test class holding `stage`/`verify`, and the pid marker that class's
# stage publishes under noBackupFilesDir (ForceStopSupport.kt's forceStopPidFile).
PROOFS = (
    {'ticket': 'MSGR-3.17-ANDROID', 'criterion': 'AC5', 'testClass': f'{PACKAGE}.OnboardingForceStopTest',
     'pidFile': 'msgr-3-17-force-stop.pid'},
    {'ticket': 'MSGR-3.20-ANDROID', 'criterion': 'AC1', 'testClass': f'{PACKAGE}.NoteToSelfForceStopTest',
     'pidFile': 'msgr-3-20-force-stop.pid'},
    {'ticket': 'MSGR-20.4-ANDROID', 'criterion': 'AC1', 'testClass': f'{PACKAGE}.InAppSoundsForceStopTest',
     'pidFile': 'msgr-20-4-force-stop.pid'},
)
# `am instrument -r` per-test status codes: 0 ok; -1 error, -2 failure, -3 ignored, -4 assumption skipped.
STATUS = re.compile(r'^INSTRUMENTATION_STATUS_CODE: (-?\d+)$', re.M)


def sdk_dir():
    env = os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT')
    if env:
        return Path(env)
    props = ROOT / 'local.properties'
    if props.is_file():
        for line in props.read_text().splitlines():
            if line.startswith('sdk.dir='):
                return Path(line.split('=', 1)[1].strip())
    sys.exit('force_stop_relaunch: no Android SDK (set ANDROID_HOME or sdk.dir in local.properties)')


class Device:
    def __init__(self, adb, serial, receipt):
        self.adb, self.serial, self.receipt = adb, serial, receipt

    def run(self, step, *args, timeout=60, check=True):
        argv = [str(self.adb), '-s', self.serial, *args]
        started = time.time()
        proc = subprocess.run(argv, capture_output=True, text=True, timeout=timeout, check=False)
        self.receipt['steps'].append({
            'step': step, 'argv': argv[3:], 'exit': proc.returncode,
            'seconds': round(time.time() - started, 1), 'stdout': proc.stdout[-4000:], 'stderr': proc.stderr[-2000:],
        })
        if check and proc.returncode != 0:
            raise RuntimeError(f'{step}: exit {proc.returncode}: {proc.stderr.strip() or proc.stdout.strip()}')
        return proc.stdout

    def pid(self, step):
        out = self.run(step, 'shell', 'pidof', PACKAGE, check=False).strip()
        return out or None


def instrument_args(proof, phase):
    return ['shell', 'am', 'instrument', '-w', '-r', '-e', 'msgr.forceStop', phase,
            '-e', 'class', f"{proof['testClass']}#{phase}", RUNNER]


def stage_and_kill(device, proof, record):
    """Runs `stage` in the background, force-stops its live process on its own pid signal, and checks how it ended."""
    argv = [str(device.adb), '-s', device.serial, *instrument_args(proof, 'stage')]
    started = time.time()
    run = subprocess.Popen(argv, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    pid_path = f"no_backup/{proof['pidFile']}"
    try:
        staged, deadline = None, time.time() + PHASE_TIMEOUT_S
        while staged is None and time.time() < deadline:
            if run.poll() is not None:
                raise RuntimeError(f'stage ended before publishing its pid:\n{run.stdout.read()[-3000:]}')
            out = device.run('staged pid', 'shell', 'run-as', PACKAGE, 'cat', pid_path, check=False)
            staged = out.strip() if out.strip().isdigit() else None
            if staged is None:
                time.sleep(0.5)
        if staged is None:
            raise RuntimeError(f'stage published no pid within {PHASE_TIMEOUT_S}s')
        live = device.pid('pidof before force-stop')
        record['stagedPid'], record['pidBeforeForceStop'] = staged, live
        if not live or staged not in live.split():
            raise RuntimeError(f'staged process {staged} is not running before the force-stop (pidof: {live})')
        device.run('force-stop', 'shell', 'am', 'force-stop', PACKAGE)
        await_death(device)
        out, _ = run.communicate(timeout=60)
    finally:
        if run.poll() is None:
            run.kill()
            run.wait(timeout=30)
    device.receipt['steps'].append({'step': 'instrument stage', 'argv': argv[3:], 'exit': run.returncode,
                                    'seconds': round(time.time() - started, 1), 'stdout': out[-4000:]})
    report(proof, 'stage', run.returncode, out)
    codes = [int(c) for c in STATUS.findall(out)]
    # Started (1) and never finished: the force-stop ended the test. A 0/-2/-4 would mean it was not the kill.
    if codes != [1] or 'Process crashed' not in out:
        raise RuntimeError(f'stage was not ended by the force-stop (status codes {codes}):\n{out[-3000:]}')


def report(proof, phase, code, out):
    """Prints a half's raw `am instrument -r` output, so the caller's own log (the gate phase) carries the evidence."""
    name = f"{proof['ticket']} {phase}"
    print(f'force_stop_relaunch: --- instrument {name} (exit {code}) ---\n{out.rstrip()}\n'
          f'force_stop_relaunch: --- end {name} ---', flush=True)


def instrument(device, proof, phase):
    out = device.run(f'instrument {phase}', *instrument_args(proof, phase), timeout=PHASE_TIMEOUT_S)
    report(proof, phase, device.receipt['steps'][-1]['exit'], out)
    codes = [int(c) for c in STATUS.findall(out)]
    finals = [c for c in codes if c != 1]
    if finals != [0] or 'INSTRUMENTATION_CODE: -1' not in out or 'OK (1 test)' not in out:
        raise RuntimeError(f'{phase}: expected exactly one passing test, got status codes {codes}:\n{out[-3000:]}')


def await_death(device):
    """Waits on the effect's own signal — `pidof` finding no app process — bounded by DEATH_TIMEOUT_S."""
    deadline = time.time() + DEATH_TIMEOUT_S
    while time.time() < deadline:
        if device.pid('pidof after force-stop') is None:
            return
        time.sleep(0.25)
    raise RuntimeError(f'{PACKAGE} still running {DEATH_TIMEOUT_S}s after am force-stop')


def launch(emulator, avd, port, receipt):
    argv = [str(emulator), '-avd', avd, '-port', str(port), '-no-window', '-no-audio', '-no-boot-anim',
            '-no-snapshot', '-read-only']
    receipt['emulator'] = {'argv': argv[1:], 'serial': f'emulator-{port}'}
    # Its own process group, so shutdown() can also reap the helpers it spawns (netsimd, crashpad_handler).
    return subprocess.Popen(argv, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)


def await_boot(adb, proc, serial, avd):
    """Waits on the device's own boot signal (sys.boot_completed=1), bounded by BOOT_TIMEOUT_S."""
    deadline = time.time() + BOOT_TIMEOUT_S
    subprocess.run([str(adb), '-s', serial, 'wait-for-device'], timeout=BOOT_TIMEOUT_S, check=True)
    while time.time() < deadline:
        if proc.poll() is not None:
            raise RuntimeError(f'emulator exited {proc.returncode} before booting')
        done = subprocess.run([str(adb), '-s', serial, 'shell', 'getprop', 'sys.boot_completed'],
                              capture_output=True, text=True, timeout=30, check=False)
        if done.stdout.strip() == '1':
            return
        time.sleep(2)
    raise RuntimeError(f'{avd} did not finish booting within {BOOT_TIMEOUT_S}s')


def shutdown(adb, proc, serial):
    """Stops the emulator this run launched; returns how its process group ended (recorded in the receipt).

    Never raises: it runs in main()'s finally, after the proof, and an exception here would lose the receipt and turn
    a green proof red. macOS answers killpg with EPERM (not ESRCH) once the group holds only members this process may
    not signal (a sandboxed run, or helpers re-parented to launchd); there is nothing left we can end, so that is
    reported as `unsignalable`, never as an empty group.
    """
    subprocess.run([str(adb), '-s', serial, 'emu', 'kill'], capture_output=True, timeout=30, check=False)
    try:
        proc.wait(timeout=60)
    except subprocess.TimeoutExpired:
        proc.kill()
        proc.wait(timeout=30)
    # The launcher has exited; end whatever it left in its group and wait (bounded) until the group is empty.
    for sig in (signal.SIGTERM, signal.SIGKILL):
        try:
            os.killpg(proc.pid, sig)
        except ProcessLookupError:
            return 'group empty'
        except PermissionError:
            return f'group {proc.pid} unsignalable (EPERM on {sig.name})'
        deadline = time.time() + 10
        while time.time() < deadline:
            try:
                os.killpg(proc.pid, 0)
            except ProcessLookupError:
                return 'group empty'
            except PermissionError:
                return f'group {proc.pid} unsignalable (EPERM probing after {sig.name})'
            time.sleep(0.2)
    return f'group {proc.pid} still alive after SIGKILL'


def drive(device, receipt, proofs):
    for apk in (APK, TEST_APK):
        if not apk.is_file():
            raise RuntimeError(f'missing {apk}: run ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest')
        device.run(f'install {apk.name}', 'install', '-r', '-t', str(apk), timeout=180)
    receipt['device'] = {
        'model': device.run('model', 'shell', 'getprop', 'ro.product.model').strip(),
        'sdk': device.run('sdk', 'shell', 'getprop', 'ro.build.version.sdk').strip(),
    }
    for proof in proofs:
        record = {'ticket': proof['ticket'], 'criterion': proof['criterion'], 'testClass': proof['testClass'],
                  'result': 'red'}
        receipt['proofs'].append(record)
        device.run(f"pm clear (before {proof['ticket']})", 'shell', 'pm', 'clear', PACKAGE)
        try:
            # A finished instrumentation is torn down by AMS itself, so a force-stop after it would hit no process:
            # the kill must land while `stage` is still running, on the process that just reached its state.
            stage_and_kill(device, proof, record)
            record['pidAfterForceStop'] = None
            instrument(device, proof, 'verify')
            record['result'] = 'green'
        finally:
            device.run(f"pm clear (after {proof['ticket']})", 'shell', 'pm', 'clear', PACKAGE, check=False)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    target = parser.add_mutually_exclusive_group()
    target.add_argument('--serial', help='an already-booted device (default: $ANDROID_SERIAL)')
    target.add_argument('--avd', help='boot this AVD headless and read-only for the run, then shut it down')
    parser.add_argument('--port', type=int, default=5580, help='console port for --avd (serial emulator-PORT)')
    parser.add_argument('--receipt', default=str(ROOT / 'build/force-stop-relaunch.json'))
    parser.add_argument('--only', choices=[p['ticket'] for p in PROOFS], help='run just this ticket\'s proof')
    args = parser.parse_args()
    proofs = [p for p in PROOFS if args.only in (None, p['ticket'])]
    sdk = sdk_dir()
    adb = sdk / 'platform-tools/adb'
    receipt = {'proofs': [], 'steps': [], 'result': 'red'}
    proc, serial = None, None
    try:
        if args.avd:
            serial = f'emulator-{args.port}'
            proc = launch(sdk / 'emulator/emulator', args.avd, args.port, receipt)
            await_boot(adb, proc, serial, args.avd)
        else:
            serial = args.serial or os.environ.get('ANDROID_SERIAL')
            if not serial:
                raise RuntimeError('name a device with --serial / ANDROID_SERIAL, or boot one with --avd')
        drive(Device(adb, serial, receipt), receipt, proofs)
        receipt['result'] = 'green'
    except (RuntimeError, subprocess.SubprocessError, OSError) as error:
        receipt['error'] = str(error)
    finally:
        if proc is not None:
            receipt['emulatorShutdown'] = shutdown(adb, proc, serial)
            if receipt['emulatorShutdown'] != 'group empty':
                print(f"force_stop_relaunch: warning: emulator {receipt['emulatorShutdown']}", file=sys.stderr)
        path = Path(args.receipt)
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(receipt, indent=2) + '\n')
    print(f"force_stop_relaunch: {receipt['result']} ({args.receipt})")
    if receipt['result'] != 'green':
        print(receipt.get('error', ''), file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
