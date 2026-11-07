"""scripts/device/force_stop_relaunch.py: settle before a proof, one more stage after a startup ANR (pure stdlib).

MSGR-20.4-ANDROID review round 1: on a cold-booted read-only AVD the stage's process was killed by AMS ("ANR in
app.msgr.android ... failed to complete startup", then "Killing ...: bg anr") with CPU pressure `some avg10=99.31`,
which `am instrument` reported only as "Process crashed." before any test status. These pin the driver's answer:
wait on the device's CPU load (/proc/pressure/cpu when readable, else toybox top), re-run a stage that a startup ANR
killed at most STARTUP_ANR_RETRIES times and only when a load reading shows the device busy (review round 2: a quiet
or unreadable reading re-raises, since AMS prints the same ANR line for a real startup regression), say so loudly
when a retry rescued the proof, and never retry anything else.
Run: python3 test/test_force_stop_settle.py
"""
import contextlib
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
    feeds toybox top's idle percent of an 800 %cpu (8-core) device, one frame pair per call.
    """

    def __init__(self, pressures=(), idles=()):
        self.pressures, self.idles = list(pressures), list(idles)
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
        device, record = FakeDevice(pressures=[99.31, 82.0, 51.0, 12.5]), {}
        self.fsr.await_settled(device, record)
        self.assertEqual(device.calls.count('cpu pressure'), 4, device.calls)
        self.assertNotIn('cpu top', device.calls)
        self.assertEqual((record['settle'][0]['cpuBusy'], record['settle'][0]['source']), (12.5, 'pressure'), record)
        self.assertTrue(record['settle'][0]['settled'], record)

    def test_unreadable_pressure_falls_back_to_tops_second_frame(self):
        # 800 %cpu: 40 % idle -> 95 % busy, 400 % -> 50 % (still busy: the bound is strict), 720 % -> 10 %.
        device, record = FakeDevice(idles=[40, 400, 720]), {}
        self.fsr.await_settled(device, record)
        self.assertEqual(device.calls.count('cpu top'), 3, device.calls)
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


class RetryTest(unittest.TestCase):
    """A startup ANR is retried only on the device's own load evidence (review round 2).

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
        self.err = io.StringIO()
        try:
            with contextlib.redirect_stderr(self.err):
                self.fsr.drive(device, self.receipt, [self.proof])
        finally:
            self.record = self.receipt['proofs'][0]
        return self.stages

    def test_an_anr_after_a_busy_settle_reading_runs_once_more_and_can_go_green_loudly(self):
        # 0 % idle of 800 %cpu: 100 % busy until SETTLE_TIMEOUT_S -> settled False, cpuBusy 100.0.
        stages = self.drive(FakeDevice(idles=[0]), [self.fsr.StartupAnr('startup anr'), None])
        self.assertEqual(stages.call_count, 2)
        self.assertEqual(self.record['result'], 'green', self.record)
        settle = self.record['settle'][0]
        self.assertEqual((settle['settled'], settle['cpuBusy']), (False, 100.0), self.record)
        self.assertEqual(len(self.record['startupAnrs']), 1, self.record)
        self.assertTrue(self.record.get('retriedAfterStartupAnr'), self.record)
        self.assertEqual(self.receipt.get('startupAnrRetries'), 1, self.receipt)
        self.assertIn('proof went green only after 1 startup ANR retry', self.err.getvalue())
        self.verify.assert_called_once()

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

    def test_an_anr_with_the_device_busy_right_after_it_is_retried(self):
        # Settled at 5 % before the attempt, 90 % read right after the ANR, 5 % again before the retry.
        stages = self.drive(FakeDevice(pressures=[5.0, 90.0, 5.0]), [self.fsr.StartupAnr('startup anr'), None])
        self.assertEqual(stages.call_count, 2)
        self.assertEqual(self.record['anrLoad'], [{'cpuBusy': 90.0, 'source': 'pressure'}], self.record)
        self.assertEqual(self.record['result'], 'green', self.record)
        self.assertIn('startup ANR retry', self.err.getvalue())

    def test_an_anr_with_an_unreadable_load_signal_is_not_retried(self):
        with self.assertRaises(self.fsr.StartupAnr):
            self.drive(FakeDevice(), [self.fsr.StartupAnr('startup anr'), None])
        self.assertEqual(self.stages.call_count, 1)
        self.assertIsNone(self.record['settle'][0]['cpuBusy'], self.record)
        self.assertEqual(self.record['result'], 'red', self.record)
        self.verify.assert_not_called()

    def test_startup_anrs_past_the_retry_budget_stay_red(self):
        anrs = [self.fsr.StartupAnr(f'anr {n}') for n in range(self.fsr.STARTUP_ANR_RETRIES + 1)]
        with self.assertRaises(self.fsr.StartupAnr):
            self.drive(FakeDevice(idles=[0]), anrs + [None])
        self.assertEqual(self.stages.call_count, self.fsr.STARTUP_ANR_RETRIES + 1)
        self.assertEqual(self.record['result'], 'red', self.record)
        self.assertEqual(len(self.record['startupAnrs']), self.fsr.STARTUP_ANR_RETRIES + 1, self.record)
        self.verify.assert_not_called()

    def test_any_other_stage_failure_is_never_retried(self):
        with self.assertRaises(RuntimeError):
            self.drive(FakeDevice(idles=[0]), [RuntimeError('stage was not ended by the force-stop'), None])
        self.assertEqual(self.stages.call_count, 1)
        self.assertEqual(self.record['result'], 'red', self.record)
        self.assertNotIn('startupAnrs', self.record)
        self.verify.assert_not_called()


if __name__ == '__main__':
    sys.exit(unittest.main())
