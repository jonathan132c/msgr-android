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
Privacy -> still off in Privacy, in msgr.db and at the tones' gate), MSGR-25.2-ANDROID AC2 (AppearanceForceStopTest:
Appearance set to Dark with the device light -> still dark at launch and Dark selected; AppearanceLightForceStopTest:
Light with the device dark -> still light at launch and Light selected), MSGR-31.3-ANDROID AC6 (CameraPrefsForceStopTest:
camera Flash Off and grid on -> the camera reopens with both, and a capture the killed process left is swept at start).
The app's data is cleared before and after each proof (`pm clear`) whatever the
outcome. On its own `--avd` emulator the driver first disables the image's unused background apps; on any device it
AOT-compiles both APKs after install. Before each proof it waits (bounded) for consecutive quiet samples — CPU busy,
available memory and no dex2oat — and warns by name when the device never settles. A stage killed by a startup ANR
fails the proof regardless of load: aggregate load cannot distinguish device contention from application startup work. A JSON receipt records every step and, per proof, the staged pid, the settle readings,
any startup ANR and, when red, the crash and kill log lines. Logs are never cleared: each proof reads them from a
start cursor (`logcatSince`, the device clock), and the crash and kill logs keep only this app's lines.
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
# A cold-booted, read-only AVD spends its first minutes on post-boot jobs (GMS, Play Store, dexopt) with CPU pressure
# near 100 %, and the app's process then fails to finish bindApplication in time: AMS reports "ANR ... failed to
# complete startup" and kills it ("bg anr") before the test runs, which `am instrument` shows only as "Process
# crashed.". Before each proof the driver waits (bounded) for the device's own load signal to fall below
# SETTLE_CPU_BUSY: the busy share of toybox top's second frame (a real 2 s sample; /proc/pressure/cpu, which AMS
# prints in the ANR, is not readable by the adb shell user but is used when it is). This wait only reduces contention
# before the attempt. A startup ANR always fails: the same ANR and high aggregate CPU can come from the app itself,
# so neither is evidence that retrying a failed gate is safe.
# One CPU reading is not a settled device (repair round 3): a run "settled" on a single 0 % top frame and its app was
# ANR-killed 30 s later beside webview's and gms's own ANRs, with /proc/pressure/cpu at 99.5 %, 161 MB free, 487 MB
# of swap in use and kswapd0 busy — the 2 GB AVD was swapping through post-boot work, which no CPU figure shows. A
# settled device is SETTLE_QUIET_SAMPLES consecutive samples, SETTLE_INTERVAL_S apart, each with CPU busy under
# SETTLE_CPU_BUSY, MemAvailable at or above SETTLE_MEM_AVAILABLE_MB (when /proc/meminfo is readable) and no dex2oat.
SETTLE_CPU_BUSY = 50.0
SETTLE_MEM_AVAILABLE_MB = 300
SETTLE_QUIET_SAMPLES = 3
SETTLE_INTERVAL_S = 5
SETTLE_TIMEOUT_S = 300
DEXOPT_PROCESSES = ('dex2oat64', 'dex2oat32', 'dex2oat')
# Post-boot load on the Google-Play AVD image that the proofs never use (the run2 ANR dump's busiest apps). Disabled
# only on the driver's own `--avd` emulator, which runs -read-only, so the change is discarded at shutdown; a device
# passed with --serial is never altered.
BACKGROUND_PACKAGES = ('com.android.vending', 'com.google.android.apps.wellbeing',
                       'com.google.android.googlequicksearchbox', 'com.google.android.apps.messaging',
                       'com.google.android.tts')
STARTUP_ANR = re.compile(rf'am_anr\s*:.*{re.escape(PACKAGE)},.*failed to complete startup')
CPU_SOME_AVG10 = re.compile(r'^some avg10=([\d.]+)', re.M)
TOP_HEADER = re.compile(r'(\d+)%cpu\s+.*?(\d+)%idle')
MEM_AVAILABLE = re.compile(r'^MemAvailable:\s+(\d+)\s+kB', re.M)

# Each proof: its ticket and criterion, the test class holding `stage`/`verify`, and the pid marker that class's
# stage publishes under noBackupFilesDir (ForceStopSupport.kt's forceStopPidFile).
PROOFS = (
    {'ticket': 'MSGR-3.17-ANDROID', 'criterion': 'AC5', 'testClass': f'{PACKAGE}.OnboardingForceStopTest',
     'pidFile': 'msgr-3-17-force-stop.pid'},
    {'ticket': 'MSGR-3.20-ANDROID', 'criterion': 'AC1', 'testClass': f'{PACKAGE}.NoteToSelfForceStopTest',
     'pidFile': 'msgr-3-20-force-stop.pid'},
    {'ticket': 'MSGR-20.4-ANDROID', 'criterion': 'AC1', 'testClass': f'{PACKAGE}.InAppSoundsForceStopTest',
     'pidFile': 'msgr-20-4-force-stop.pid'},
    {'ticket': 'MSGR-25.2-ANDROID', 'criterion': 'AC2', 'testClass': f'{PACKAGE}.AppearanceForceStopTest',
     'pidFile': 'msgr-25-2-force-stop.pid'},
    {'ticket': 'MSGR-25.2-ANDROID', 'criterion': 'AC2', 'testClass': f'{PACKAGE}.AppearanceLightForceStopTest',
     'pidFile': 'msgr-25-2-light-force-stop.pid'},
    {'ticket': 'MSGR-31.3-ANDROID', 'criterion': 'AC6', 'testClass': f'{PACKAGE}.CameraPrefsForceStopTest',
     'pidFile': 'msgr-31-3-force-stop.pid'},
)
# The system's own lines on why an app process went away (ActivityManager kills/ANRs, lmkd, the events log).
KILL_TAGS = ('ActivityManager:I', 'ActivityTaskManager:W', 'am_kill:I', 'am_proc_died:I', 'am_anr:I', 'am_crash:I',
             'lowmemorykiller:I', 'lmkd:I', 'TestRunner:I', 'AndroidRuntime:E', 'DEBUG:F', 'MonitoringInstr:I',
             'MsgrTestRunner:I')
# `am instrument -r` per-test status codes: 0 ok; -1 error, -2 failure, -3 ignored, -4 assumption skipped.
STATUS = re.compile(r'^INSTRUMENTATION_STATUS_CODE: (-?\d+)$', re.M)
# logcat's threadtime line: date, time, pid, tid, level, tag. The pid column lets killLog keep the staged process's
# own lines (TestRunner, AndroidRuntime) that never name the package.
LOG_PID = re.compile(r'^\S+\s+\S+\s+(\d+)\s+\d+\s')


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


class StartupAnr(RuntimeError):
    """AMS killed the app's process for not finishing startup; always a proof failure, whatever the load."""


def cpu_busy(device):
    """The device's CPU busy percent and where it was read, or (None, None) when neither source answers.

    /proc/pressure/cpu's `some avg10` first (unreadable by the adb shell user on the API 35 images), then toybox top's
    second frame — the first one counts since boot — as 100 - idle share of all cores.
    """
    out = device.run('cpu pressure', 'shell', 'cat', '/proc/pressure/cpu', check=False)
    found = CPU_SOME_AVG10.search(out)
    if found:
        return float(found.group(1)), 'pressure'
    out = device.run('cpu top', 'shell', 'top', '-b', '-n', '2', '-d', '2', '-m', '1', check=False, timeout=30)
    frames = TOP_HEADER.findall(out)
    if frames and int(frames[-1][0]) > 0:
        cores, idle = (int(v) for v in frames[-1])
        # toybox can report idle above %cpu on an emulator between frames (seen: -11 % busy); clamp to 0..100.
        return round(min(100.0, max(0.0, 100.0 - 100.0 * idle / cores)), 1), 'top'
    return None, None


def mem_available_mb(device):
    """/proc/meminfo's MemAvailable in MB, or None when it cannot be read."""
    found = MEM_AVAILABLE.search(device.run('meminfo', 'shell', 'cat', '/proc/meminfo', check=False))
    return int(found.group(1)) // 1024 if found else None


def dexopt_running(device):
    """Whether a dex2oat compiler process is alive (post-boot or background dexopt)."""
    return bool(device.run('dexopt pids', 'shell', 'pidof', *DEXOPT_PROCESSES, check=False).strip())


def load_sample(device):
    """One quiescence sample: CPU busy, available memory and dexopt, and whether all three are quiet."""
    busy, source = cpu_busy(device)
    mem = mem_available_mb(device)
    dexopt = dexopt_running(device)
    quiet = (busy is not None and busy < SETTLE_CPU_BUSY and (mem is None or mem >= SETTLE_MEM_AVAILABLE_MB)
             and not dexopt)
    return {'cpuBusy': busy, 'source': source, 'memAvailableMb': mem, 'dexopt': dexopt, 'quiet': quiet}


def await_settled(device, record):
    """Waits until SETTLE_QUIET_SAMPLES consecutive samples are quiet, bounded by SETTLE_TIMEOUT_S.

    Never fails the proof by itself: an unreadable CPU or a device that never settles is recorded (`settled: false`)
    and announced as a named warning in the caller's log, and the startup-ANR check after the stage names the real
    outcome — a startup ANR fails the proof whatever this recorded.
    """
    started, deadline = time.time(), time.time() + SETTLE_TIMEOUT_S
    sample, samples = load_sample(device), 1
    streak = 1 if sample['quiet'] else 0
    while sample['cpuBusy'] is not None and streak < SETTLE_QUIET_SAMPLES and time.time() < deadline:
        time.sleep(SETTLE_INTERVAL_S)
        sample, samples = load_sample(device), samples + 1
        streak = streak + 1 if sample['quiet'] else 0
    settled = streak >= SETTLE_QUIET_SAMPLES
    record.setdefault('settle', []).append({
        'cpuBusy': sample['cpuBusy'], 'source': sample['source'], 'memAvailableMb': sample['memAvailableMb'],
        'dexopt': sample['dexopt'], 'quietSamples': streak, 'samples': samples,
        'seconds': round(time.time() - started, 1), 'settled': settled,
    })
    if not settled:
        print(f"force_stop_relaunch: warning: {record.get('ticket', 'proof')} device not settled after "
              f"{samples} sample(s) (cpuBusy {sample['cpuBusy']}, memAvailableMb {sample['memAvailableMb']}, "
              f"dexopt {sample['dexopt']}); running the proof anyway, a startup ANR still fails it", flush=True)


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
                ended = f'stage ended before publishing its pid:\n{run.stdout.read()[-3000:]}'
                events = device.run('logcat am_anr', 'logcat', '-d', *since(record), '-b', 'events', '-s',
                                    'am_anr:I', check=False)
                if STARTUP_ANR.search(events):
                    raise StartupAnr(f'{ended}\nthe app process was killed by a startup ANR: {events.strip()[-1000:]}')
                raise RuntimeError(ended)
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


def logcat_cursor(device, ticket):
    """The device's clock as logcat `-T` epoch time, or None when it cannot be read.

    Every log read of a proof starts here instead of clearing the buffers first: `logcat -c` would also wipe the logs
    of a device the caller passed with --serial (review nit, PR #100).
    """
    out = device.run(f'logcat cursor (before {ticket})', 'shell', 'date', '+%s', check=False).strip()
    return f'{out}.000' if out.isdigit() else None


def since(record):
    """`-T <cursor>` for a proof's log reads, empty when the device clock was unreadable."""
    cursor = record.get('logcatSince')
    return ('-T', cursor) if cursor else ()


def own_lines(log, pid):
    """The crash- and kill-log lines about this app: naming PACKAGE, or logged by the staged process itself."""
    def ours(line):
        logged = LOG_PID.match(line)
        return PACKAGE in line or (pid is not None and logged is not None and logged.group(1) == pid)
    return ''.join(line for line in log.splitlines(keepends=True) if ours(line))


def quiet_background(device, receipt):
    """Disables BACKGROUND_PACKAGES on the driver's own read-only AVD (discarded at shutdown); a missing one is noted."""
    receipt['quieted'] = []
    for package in BACKGROUND_PACKAGES:
        device.run(f'disable {package}', 'shell', 'pm', 'disable-user', '--user', '0', package, check=False)
        receipt['quieted'].append({'package': package, 'exit': device.receipt['steps'][-1]['exit']
                                   if device.receipt['steps'] else None})


def drive(device, receipt, proofs, disposable=False):
    if disposable:
        quiet_background(device, receipt)
    for apk in (APK, TEST_APK):
        if not apk.is_file():
            raise RuntimeError(f'missing {apk}: run ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest')
        device.run(f'install {apk.name}', 'install', '-r', '-t', str(apk), timeout=180)
    # AOT-compile both APKs once, so the stage's bindApplication does not JIT/verify cold dex on a loaded device. The
    # startup-ANR rule is unchanged: a startup that still misses AMS's deadline fails the proof.
    for package in (PACKAGE, f'{PACKAGE}.test'):
        device.run(f'compile {package}', 'shell', 'cmd', 'package', 'compile', '-f', '-m', 'speed', package,
                   timeout=600, check=False)
    receipt['device'] = {
        'model': device.run('model', 'shell', 'getprop', 'ro.product.model').strip(),
        'sdk': device.run('sdk', 'shell', 'getprop', 'ro.build.version.sdk').strip(),
    }
    for proof in proofs:
        record = {'ticket': proof['ticket'], 'criterion': proof['criterion'], 'testClass': proof['testClass'],
                  'result': 'red'}
        receipt['proofs'].append(record)
        try:
            device.run(f"pm clear (before {proof['ticket']})", 'shell', 'pm', 'clear', PACKAGE)
            record['logcatSince'] = logcat_cursor(device, proof['ticket'])
            await_settled(device, record)
            try:
                # A finished instrumentation is torn down by AMS itself, so a force-stop after it would hit
                # no process: the kill must land while `stage` still runs, on the process at its state.
                stage_and_kill(device, proof, record)
            except StartupAnr as anr:
                record['startupAnrs'] = [str(anr)[-1500:]]
                raise
            record['pidAfterForceStop'] = None
            instrument(device, proof, 'verify')
            record['result'] = 'green'
        except (RuntimeError, subprocess.SubprocessError):
            # A half that ends "Process crashed." before any status line names no cause in `am instrument`'s output:
            # the crash buffer (an uncaught exception, a native abort) or the system's own kill/ANR lines say why.
            # Both keep only this app's lines (MSGR-11.137-ANDROID): another app's crash never lands in the receipt.
            crashes = device.run(f"logcat crash ({proof['ticket']})", 'logcat', '-d', *since(record), '-b', 'crash',
                                 check=False)
            record['crashLog'] = own_lines(crashes, record.get('stagedPid'))[-6000:]
            kills = device.run(f"logcat kills ({proof['ticket']})", 'logcat', '-d', *since(record), '-b', 'all',
                               '-s', *KILL_TAGS, check=False)
            record['killLog'] = own_lines(kills, record.get('stagedPid'))[-8000:]
            raise
        finally:
            device.run(f"pm clear (after {proof['ticket']})", 'shell', 'pm', 'clear', PACKAGE, check=False)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    target = parser.add_mutually_exclusive_group()
    target.add_argument('--serial', help='an already-booted device (default: $ANDROID_SERIAL)')
    target.add_argument('--avd', help='boot this AVD headless and read-only for the run, then shut it down')
    parser.add_argument('--port', type=int, default=5580, help='console port for --avd (serial emulator-PORT)')
    parser.add_argument('--receipt', default=str(ROOT / 'build/force-stop-relaunch.json'))
    parser.add_argument('--only', choices=list(dict.fromkeys(p['ticket'] for p in PROOFS)),
                        help='run just this ticket\'s proofs')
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
        drive(Device(adb, serial, receipt), receipt, proofs, disposable=proc is not None)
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
