"""scripts/device/force_stop_relaunch.py: settle before a proof, fail on every startup ANR (pure stdlib).

MSGR-20.4-ANDROID review round 1: on a cold-booted read-only AVD the stage's process was killed by AMS ("ANR in
app.msgr.android ... failed to complete startup", then "Killing ...: bg anr") with CPU pressure `some avg10=99.31`,
which `am instrument` reported only as "Process crashed." before any test status. These pin the driver's answer:
wait on the device's CPU load (/proc/pressure/cpu when readable, else toybox top), but never retry a stage that a
startup ANR killed. Aggregate CPU cannot attribute the ANR to the environment: an app regression under load must
still fail the gate, even if a second attempt would have passed.
Run: python3 test/test_force_stop_settle.py
"""
import importlib.util
import io
import itertools
import sys
import unittest
from pathlib import Path
from unittest import mock

SCRIPT = Path(__file__).resolve().parents[1] / 'scripts/device/force_stop_relaunch.py'
# The events-buffer line the failing run recorded (build/force-stop-relaunch-20-4-repair-2.json, 2026-11-07).
OBSERVED_ANR = ('11-07 06:40:56.811   537  3402 I am_anr  : [0,2926,app.msgr.android,552091206,Process ProcessRecord'
                '{b66d8bf 2926:app.msgr.android/u0a207} failed to complete startup]')


def load():
    spec = importlib.util.spec_from_file_location('force_stop_relaunch', SCRIPT)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class FakeDevice:
    """Answers the load probes from a script of values; every other adb call succeeds empty.

    `pressures` feeds `cat /proc/pressure/cpu` (empty = unreadable, as for the adb shell user on API 35) and `idles`
    feeds toybox top's idle percent of an 800 %cpu (8-core) device, one frame pair per call. `mems` feeds
    /proc/meminfo's MemAvailable in MB (empty = unreadable) and `dexopts` whether `pidof dex2oat…` finds a compiler.
    """

    def __init__(self, pressures=(), idles=(), mems=(), dexopts=()):
        self.pressures, self.idles = list(pressures), list(idles)
        self.mems, self.dexopts = list(mems), list(dexopts)
        self.calls = []
        self.receipt = {'steps': []}

    @staticmethod
    def next_of(values):
        return values.pop(0) if len(values) > 1 else values[0]

    def run(self, step, *args, timeout=60, check=True):
        self.calls.append(step)
        if args[-1] == '/proc/pressure/cpu':
            if not self.pressures:
                return ''
            return f'some avg10={self.next_of(self.pressures):.2f} avg60=1.00 avg300=1.00 total=1\nfull avg10=0.00\n'
        if args[-1] == '/proc/meminfo':
            if not self.mems:
                return ''
            return f'MemTotal:        2022448 kB\nMemFree:          161664 kB\nMemAvailable: {self.next_of(self.mems) * 1024} kB\n'
        if 'pidof' in args and 'dex2oat64' in args:
            return '4242\n' if self.dexopts and self.next_of(self.dexopts) else ''
        if 'top' in args:
            if not self.idles:
                return 'top: not found\n'
            idle = self.next_of(self.idles)
            frame = '{cpu}%cpu  12%user   0%nice  10%sys {idle}%idle   0%iow   0%irq   0%sirq   0%host\n'
            return frame.format(cpu=800, idle=100) + 'PID USER\n' + frame.format(cpu=800, idle=idle) + 'PID USER\n'
        return ''


class SettleTest(unittest.TestCase):
    def setUp(self):
        self.fsr = load()
        mock.patch.object(self.fsr.time, 'sleep', return_value=None).start()
        self.addCleanup(mock.patch.stopall)

    def test_the_observed_startup_anr_line_matches(self):
        self.assertTrue(self.fsr.STARTUP_ANR.search(OBSERVED_ANR), OBSERVED_ANR)

    def test_another_apps_anr_or_an_input_anr_does_not_match(self):
        other = OBSERVED_ANR.replace('app.msgr.android,', 'com.android.vending,')
        later = OBSERVED_ANR.replace('failed to complete startup', 'Input dispatching timed out')
        self.assertIsNone(self.fsr.STARTUP_ANR.search(other))
        self.assertIsNone(self.fsr.STARTUP_ANR.search(later))

    def test_waits_until_pressure_falls_below_the_bound(self):
        # Three busy readings, then SETTLE_QUIET_SAMPLES consecutive quiet ones.
        device, record = FakeDevice(pressures=[99.31, 82.0, 51.0, 12.5]), {}
        self.fsr.await_settled(device, record)
        self.assertEqual(device.calls.count('cpu pressure'), 3 + self.fsr.SETTLE_QUIET_SAMPLES, device.calls)
        self.assertNotIn('cpu top', device.calls)
        self.assertEqual((record['settle'][0]['cpuBusy'], record['settle'][0]['source']), (12.5, 'pressure'), record)
        self.assertTrue(record['settle'][0]['settled'], record)

    def test_unreadable_pressure_falls_back_to_tops_second_frame(self):
        # 800 %cpu: 40 % idle -> 95 % busy, 400 % -> 50 % (still busy: the bound is strict), 720 % -> 10 %.
        device, record = FakeDevice(idles=[40, 400, 720]), {}
        self.fsr.await_settled(device, record)
        self.assertEqual(device.calls.count('cpu top'), 2 + self.fsr.SETTLE_QUIET_SAMPLES, device.calls)
        self.assertEqual((record['settle'][0]['cpuBusy'], record['settle'][0]['source']), (10.0, 'top'), record)
        self.assertTrue(record['settle'][0]['settled'], record)

    def test_an_idle_above_the_core_total_reads_as_zero_busy(self):
        # build/force-stop-relaunch-all-repair.json recorded -11.0 before the clamp.
        self.assertEqual(self.fsr.cpu_busy(FakeDevice(idles=[888])), (0.0, 'top'))

    def test_no_readable_signal_is_recorded_not_waited_on(self):
        device, record = FakeDevice(), {}
        self.fsr.await_settled(device, record)
        self.assertEqual((device.calls.count('cpu pressure'), device.calls.count('cpu top')), (1, 1), device.calls)
        settle = record['settle'][0]
        self.assertEqual((settle['cpuBusy'], settle['source'], settle['settled']), (None, None, False), settle)

    def test_never_settling_is_bounded_and_recorded(self):
        clock = iter(range(0, 10_000, 100))
        with mock.patch.object(self.fsr.time, 'time', side_effect=lambda: next(clock)):
            device, record = FakeDevice(idles=[0]), {}
            self.fsr.await_settled(device, record)
        self.assertFalse(record['settle'][0]['settled'], record)
        self.assertEqual(record['settle'][0]['cpuBusy'], 100.0, record)
        self.assertLess(device.calls.count('cpu top'), 10, device.calls)


class QuiescenceTest(unittest.TestCase):
    """Repair round 3: one CPU reading under 50 % is not a settled device.

    proofs/force-stop-relaunch-20-4-ffc9a1f-run2.json settled on its FIRST reading (top, cpuBusy 0.0) and the app was
    then killed by a startup ANR within 30 s, beside webview's, gms's and wellbeing's own ANRs, with /proc/pressure/cpu
    at avg10=99.54, 161 MB free, 487 MB of swap in use and kswapd0 at 22 % — a 2 GB AVD swapping through post-boot work.
    The first receipt ran the full 300 s and "settled" at 48.0 %. The settle now needs SETTLE_QUIET_SAMPLES consecutive
    samples that are each CPU-quiet, with MemAvailable at or above SETTLE_MEM_AVAILABLE_MB and no dex2oat running.
    """

    def setUp(self):
        self.fsr = load()
        mock.patch.object(self.fsr.time, 'sleep', return_value=None).start()
        self.addCleanup(mock.patch.stopall)

    def bounded_clock(self):
        clock = itertools.count(0, 100)
        mock.patch.object(self.fsr.time, 'time', side_effect=lambda: next(clock)).start()

    def test_one_quiet_reading_between_busy_ones_does_not_settle(self):
        device, record = FakeDevice(pressures=[99.0, 0.0, 99.0, 5.0]), {}
        self.fsr.await_settled(device, record)
        self.assertEqual(device.calls.count('cpu pressure'), 3 + self.fsr.SETTLE_QUIET_SAMPLES, device.calls)
        settle = record['settle'][0]
        self.assertEqual((settle['cpuBusy'], settle['settled']), (5.0, True), settle)
        self.assertEqual(settle['quietSamples'], self.fsr.SETTLE_QUIET_SAMPLES, settle)

    def test_quiet_cpu_with_low_available_memory_keeps_waiting_and_records_unsettled(self):
        self.bounded_clock()
        device, record = FakeDevice(pressures=[5.0], mems=[120]), {}
        with mock.patch('sys.stdout', new_callable=io.StringIO):
            self.fsr.await_settled(device, record)
        settle = record['settle'][0]
        self.assertGreater(device.calls.count('meminfo'), 1, device.calls)
        self.assertEqual((settle['cpuBusy'], settle['memAvailableMb'], settle['settled']), (5.0, 120, False), settle)

    def test_memory_recovering_above_the_floor_settles(self):
        device, record = FakeDevice(pressures=[5.0], mems=[120, 200, 900]), {}
        self.fsr.await_settled(device, record)
        settle = record['settle'][0]
        self.assertEqual((settle['memAvailableMb'], settle['settled']), (900, True), settle)
        self.assertEqual(device.calls.count('meminfo'), 2 + self.fsr.SETTLE_QUIET_SAMPLES, device.calls)

    def test_a_running_dex2oat_keeps_waiting(self):
        device, record = FakeDevice(pressures=[5.0], mems=[900], dexopts=[True, True, False]), {}
        self.fsr.await_settled(device, record)
        settle = record['settle'][0]
        self.assertEqual((settle['dexopt'], settle['settled']), (False, True), settle)
        self.assertEqual(device.calls.count('dexopt pids'), 2 + self.fsr.SETTLE_QUIET_SAMPLES, device.calls)

    def test_an_unsettled_wait_prints_a_named_warning(self):
        self.bounded_clock()
        device, record = FakeDevice(idles=[0]), {'ticket': 'MSGR-20.4-ANDROID'}
        with mock.patch('sys.stdout', new_callable=io.StringIO) as out:
            self.fsr.await_settled(device, record)
        self.assertIn('force_stop_relaunch: warning: MSGR-20.4-ANDROID device not settled', out.getvalue())

    def test_a_settled_wait_prints_no_warning(self):
        device, record = FakeDevice(pressures=[5.0], mems=[900]), {'ticket': 'MSGR-20.4-ANDROID'}
        with mock.patch('sys.stdout', new_callable=io.StringIO) as out:
            self.fsr.await_settled(device, record)
        self.assertNotIn('warning', out.getvalue())


class StartupFailureTest(unittest.TestCase):
    """A startup ANR stays red under every load condition, even if a later stage would have passed.

    AMS prints the same "failed to complete startup" line for a loaded host and for an app whose startup blocks its
    main thread, so a retry on the line alone would re-run an intermittent startup regression until one try passed.
    Every settle record here comes from the real await_settled/cpu_busy path over FakeDevice, never a hand-built dict.
    """

    def setUp(self):
        self.fsr = load()
        mock.patch.object(self.fsr.time, 'sleep', return_value=None).start()
        # Each time.time() call advances 100 s, so a still-busy device reaches SETTLE_TIMEOUT_S in a few probes.
        clock = itertools.count(0, 100)
        mock.patch.object(self.fsr.time, 'time', side_effect=lambda: next(clock)).start()
        mock.patch.object(self.fsr.APK.__class__, 'is_file', return_value=True).start()
        self.verify = mock.patch.object(self.fsr, 'instrument').start()
        self.addCleanup(mock.patch.stopall)
        self.proof = self.fsr.PROOFS[-1]

    def drive(self, device, outcomes):
        self.stages = mock.patch.object(self.fsr, 'stage_and_kill', side_effect=outcomes).start()
        self.receipt = {'proofs': [], 'steps': []}
        try:
            self.fsr.drive(device, self.receipt, [self.proof])
        finally:
            self.record = self.receipt['proofs'][0]
        return self.stages

    def test_an_anr_after_a_busy_settle_reading_cannot_be_rescued_by_a_later_pass(self):
        # 0 % idle of 800 %cpu: 100 % busy until SETTLE_TIMEOUT_S -> settled False, cpuBusy 100.0.
        device = FakeDevice(idles=[0])
        with self.assertRaisesRegex(self.fsr.StartupAnr, 'startup anr'):
            self.drive(device, [self.fsr.StartupAnr('startup anr'), None])
        self.assertEqual(self.stages.call_count, 1)
        self.assertEqual(self.record['result'], 'red', self.record)
        settle = self.record['settle'][0]
        self.assertEqual((settle['settled'], settle['cpuBusy']), (False, 100.0), self.record)
        self.assertEqual(len(self.record['startupAnrs']), 1, self.record)
        self.assertNotIn('retriedAfterStartupAnr', self.record)
        self.assertNotIn('startupAnrRetries', self.receipt)
        self.assertIn('crashLog', self.record)
        self.assertIn('killLog', self.record)
        self.assertEqual(device.calls[-1], f"pm clear (after {self.proof['ticket']})", device.calls)
        self.verify.assert_not_called()

    def test_an_anr_after_a_quiet_settle_reading_is_not_retried(self):
        with self.assertRaises(self.fsr.StartupAnr):
            self.drive(FakeDevice(pressures=[5.0]), [self.fsr.StartupAnr('startup anr'), None])
        self.assertEqual(self.stages.call_count, 1)
        settle = self.record['settle'][0]
        self.assertEqual((settle['settled'], settle['cpuBusy']), (True, 5.0), self.record)
        self.assertEqual(self.record['result'], 'red', self.record)
        self.assertEqual(len(self.record['startupAnrs']), 1, self.record)
        self.assertNotIn('retriedAfterStartupAnr', self.record)
        self.verify.assert_not_called()

    def test_load_after_an_anr_cannot_authorize_a_retry(self):
        # Settled at 5 % before the attempt; a subsequent 90 % reading cannot excuse the app's ANR.
        quiet = [5.0] * self.fsr.SETTLE_QUIET_SAMPLES
        device = FakeDevice(pressures=[*quiet, 90.0])
        with self.assertRaises(self.fsr.StartupAnr):
            self.drive(device, [self.fsr.StartupAnr('startup anr'), None])
        self.assertEqual(self.stages.call_count, 1)
        self.assertEqual(device.calls.count('cpu pressure'), len(quiet), device.calls)
        self.assertEqual(self.record['result'], 'red', self.record)
        self.verify.assert_not_called()

    def test_an_anr_with_an_unreadable_load_signal_is_not_retried(self):
        with self.assertRaises(self.fsr.StartupAnr):
            self.drive(FakeDevice(), [self.fsr.StartupAnr('startup anr'), None])
        self.assertEqual(self.stages.call_count, 1)
        self.assertIsNone(self.record['settle'][0]['cpuBusy'], self.record)
        self.assertEqual(self.record['result'], 'red', self.record)
        self.verify.assert_not_called()

    def test_a_verification_failure_after_a_successful_stage_stays_red(self):
        self.verify.side_effect = RuntimeError('verify failed')
        with self.assertRaisesRegex(RuntimeError, 'verify failed'):
            self.drive(FakeDevice(pressures=[5.0]), [None, None])
        self.assertEqual(self.stages.call_count, 1)
        self.assertEqual(self.record['result'], 'red', self.record)
        self.assertNotIn('startupAnrs', self.record)
        self.verify.assert_called_once()

    def test_only_a_successful_stage_and_verification_go_green(self):
        stages = self.drive(FakeDevice(pressures=[5.0]), [None])
        self.assertEqual(stages.call_count, 1)
        self.verify.assert_called_once()
        self.assertEqual(self.record['result'], 'green', self.record)
        self.assertNotIn('startupAnrs', self.record)

    def test_any_other_stage_failure_is_never_retried(self):
        with self.assertRaises(RuntimeError):
            self.drive(FakeDevice(idles=[0]), [RuntimeError('stage was not ended by the force-stop'), None])
        self.assertEqual(self.stages.call_count, 1)
        self.assertEqual(self.record['result'], 'red', self.record)
        self.assertNotIn('startupAnrs', self.record)
        self.verify.assert_not_called()


class ArgvDevice(FakeDevice):
    """FakeDevice that also records every adb argv, answers the logcat cursor and serves a mixed-app kill log."""

    CURSOR = '1731170000'
    KILL_LOG = (
        '11-09 10:00:01.000   537   600 I ActivityManager: Killing 2926:app.msgr.android/u0a207 (adj 0): stop\n'
        '11-09 10:00:01.100   537   600 I ActivityManager: Killing 3100:com.android.vending/u0a50 (adj 900): empty\n'
        '11-09 10:00:01.200  2926  2926 I TestRunner: started: stage(app.msgr.android.InAppSoundsForceStopTest)\n'
        '11-09 10:00:01.300  3200  3200 E AndroidRuntime: FATAL EXCEPTION: main (com.google.android.gms)\n'
    )
    # MSGR-11.137-ANDROID: a crash buffer holding this app's uncaught exception between another app's.
    CRASH_LOG = (
        '--------- beginning of crash\n'
        '11-09 10:00:00.500  3200  3200 E AndroidRuntime: FATAL EXCEPTION: main\n'
        '11-09 10:00:00.501  3200  3200 E AndroidRuntime: Process: com.google.android.gms, PID: 3200\n'
        '11-09 10:00:00.502  3200  3200 E AndroidRuntime: java.lang.IllegalStateException: gms secret state\n'
        '11-09 10:00:01.000  2926  2926 E AndroidRuntime: FATAL EXCEPTION: main\n'
        '11-09 10:00:01.001  2926  2926 E AndroidRuntime: Process: app.msgr.android, PID: 2926\n'
        '11-09 10:00:01.002  2926  2926 E AndroidRuntime: java.lang.IllegalStateException: msgr stage boom\n'
        '11-09 10:00:01.003  2926  2926 E AndroidRuntime: \tat app.msgr.android.MainActivity.onCreate\n'
    )

    def __init__(self, **kwargs):
        super().__init__(**kwargs)
        self.argvs = []

    def run(self, step, *args, timeout=60, check=True):
        self.argvs.append(args)
        if args[:3] == ('shell', 'date', '+%s'):
            self.calls.append(step)
            return self.CURSOR + '\n'
        if args[:2] == ('logcat', '-d') and '-s' in args and 'events' not in args:
            self.calls.append(step)
            return self.KILL_LOG
        if args[:2] == ('logcat', '-d') and args[-1] == 'crash':
            self.calls.append(step)
            return self.CRASH_LOG
        return super().run(step, *args, timeout=timeout, check=check)


class LogcatCursorTest(unittest.TestCase):
    """Review nit (PR #100): `drive()` must not wipe a caller's device logs, and killLog names only this app.

    Before: `logcat -b all -c` ran before every proof, erasing the buffers of a device passed with --serial, and
    killLog kept every app's kill lines. Now a start cursor (device epoch) bounds every read and killLog is filtered to
    PACKAGE or the staged pid.
    """

    def setUp(self):
        self.fsr = load()
        mock.patch.object(self.fsr.time, 'sleep', return_value=None).start()
        mock.patch.object(self.fsr.APK.__class__, 'is_file', return_value=True).start()
        mock.patch.object(self.fsr, 'instrument').start()
        self.addCleanup(mock.patch.stopall)
        self.proof = self.fsr.PROOFS[-1]

    def drive(self, device, outcome):
        def stage(_device, _proof, record):
            record['stagedPid'] = '2926'
            if outcome:
                raise outcome
        mock.patch.object(self.fsr, 'stage_and_kill', side_effect=stage).start()
        receipt = {'proofs': [], 'steps': []}
        try:
            self.fsr.drive(device, receipt, [self.proof])
        finally:
            self.record = receipt['proofs'][0]

    def test_no_logcat_clear_is_ever_issued(self):
        device = ArgvDevice(pressures=[5.0])
        with self.assertRaises(RuntimeError):
            self.drive(device, RuntimeError('stage failed'))
        clears = [a for a in device.argvs if a and a[0] == 'logcat' and '-c' in a]
        self.assertEqual(clears, [], device.argvs)

    def test_every_logcat_read_starts_at_the_proofs_cursor(self):
        device = ArgvDevice(pressures=[5.0])
        with self.assertRaises(RuntimeError):
            self.drive(device, RuntimeError('stage failed'))
        reads = [a for a in device.argvs if a and a[0] == 'logcat']
        self.assertEqual(len(reads), 2, device.argvs)
        for argv in reads:
            self.assertIn('-T', argv, argv)
            self.assertEqual(argv[argv.index('-T') + 1], f'{ArgvDevice.CURSOR}.000', argv)
        self.assertEqual(self.record['logcatSince'], f'{ArgvDevice.CURSOR}.000', self.record)

    def test_kill_log_keeps_only_this_apps_lines(self):
        device = ArgvDevice(pressures=[5.0])
        with self.assertRaises(RuntimeError):
            self.drive(device, RuntimeError('stage failed'))
        kill_log = self.record['killLog']
        self.assertIn('Killing 2926:app.msgr.android', kill_log, kill_log)
        self.assertIn('TestRunner: started: stage', kill_log, kill_log)
        self.assertNotIn('com.android.vending', kill_log, kill_log)
        self.assertNotIn('com.google.android.gms', kill_log, kill_log)

    def test_crash_log_keeps_only_this_apps_lines(self):
        # MSGR-11.137-ANDROID (MSGR-20.4 review nit): the crash buffer is filtered like killLog, so another app's
        # uncaught exception never lands in this app's receipt; the staged pid's stack lines stay.
        device = ArgvDevice(pressures=[5.0])
        with self.assertRaises(RuntimeError):
            self.drive(device, RuntimeError('stage failed'))
        crash_log = self.record['crashLog']
        self.assertIn('Process: app.msgr.android, PID: 2926', crash_log, crash_log)
        self.assertIn('msgr stage boom', crash_log, crash_log)
        self.assertIn('at app.msgr.android.MainActivity.onCreate', crash_log, crash_log)
        self.assertNotIn('com.google.android.gms', crash_log, crash_log)
        self.assertNotIn('gms secret state', crash_log, crash_log)

    def test_an_unreadable_device_clock_reads_without_a_cursor_and_still_never_clears(self):
        device = ArgvDevice(pressures=[5.0])
        device.CURSOR = 'date: not found'
        with self.assertRaises(RuntimeError):
            self.drive(device, RuntimeError('stage failed'))
        reads = [a for a in device.argvs if a and a[0] == 'logcat']
        self.assertTrue(all('-T' not in a and '-c' not in a for a in reads), reads)
        self.assertIsNone(self.record['logcatSince'], self.record)


class DeviceSetupTest(unittest.TestCase):
    """Repair round 3: shed the load source on the driver's own disposable AVD, and compile the app ahead of time.

    The run2 ANR dump named com.android.vending (two processes), wellbeing and googlequicksearchbox among the busiest
    processes on a swapping 2 GB AVD. Only the `--avd` path (read-only, discarded at shutdown) disables them; a device
    passed with --serial is never altered. Both APKs are AOT-compiled once after install on either path.
    """

    def setUp(self):
        self.fsr = load()
        mock.patch.object(self.fsr.time, 'sleep', return_value=None).start()
        mock.patch.object(self.fsr.APK.__class__, 'is_file', return_value=True).start()
        mock.patch.object(self.fsr, 'instrument').start()
        mock.patch.object(self.fsr, 'stage_and_kill', return_value=None).start()
        self.addCleanup(mock.patch.stopall)

    def drive(self, **kwargs):
        device = ArgvDevice(pressures=[5.0], mems=[900])
        receipt = {'proofs': [], 'steps': []}
        self.fsr.drive(device, receipt, [self.fsr.PROOFS[-1]], **kwargs)
        return device, receipt

    @staticmethod
    def index(argvs, predicate):
        return next(i for i, a in enumerate(argvs) if predicate(a))

    def test_the_disposable_avd_disables_the_background_packages_before_installing(self):
        device, receipt = self.drive(disposable=True)
        disabled = [a[-1] for a in device.argvs if a[:3] == ('shell', 'pm', 'disable-user')]
        self.assertEqual(disabled, list(self.fsr.BACKGROUND_PACKAGES), device.argvs)
        first_install = self.index(device.argvs, lambda a: a[:1] == ('install',))
        last_disable = max(i for i, a in enumerate(device.argvs) if a[:3] == ('shell', 'pm', 'disable-user'))
        self.assertLess(last_disable, first_install, device.argvs)
        self.assertEqual([q['package'] for q in receipt['quieted']], list(self.fsr.BACKGROUND_PACKAGES), receipt)

    def test_a_serial_device_is_never_altered(self):
        device, receipt = self.drive()
        self.assertFalse([a for a in device.argvs if 'disable-user' in a], device.argvs)
        self.assertNotIn('quieted', receipt)

    def test_both_apks_are_compiled_after_install_and_before_the_first_proof(self):
        for disposable in (False, True):
            device, _ = self.drive(disposable=disposable)
            compiled = [a[-1] for a in device.argvs if a[:4] == ('shell', 'cmd', 'package', 'compile')]
            self.assertEqual(compiled, [self.fsr.PACKAGE, f'{self.fsr.PACKAGE}.test'], device.argvs)
            last_install = max(i for i, a in enumerate(device.argvs) if a[:1] == ('install',))
            first_compile = self.index(device.argvs, lambda a: a[:4] == ('shell', 'cmd', 'package', 'compile'))
            first_clear = self.index(device.argvs, lambda a: a[:3] == ('shell', 'pm', 'clear'))
            self.assertLess(last_install, first_compile, device.argvs)
            self.assertLess(first_compile, first_clear, device.argvs)


if __name__ == '__main__':
    sys.exit(unittest.main())
