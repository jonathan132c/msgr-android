"""scripts/device/force_stop_relaunch.py: settle before a proof, one more stage after a startup ANR (pure stdlib).

MSGR-20.4-ANDROID review round 1: on a cold-booted read-only AVD the stage's process was killed by AMS ("ANR in
app.msgr.android ... failed to complete startup", then "Killing ...: bg anr") with CPU pressure `some avg10=99.31`,
which `am instrument` reported only as "Process crashed." before any test status. These pin the driver's answer:
wait on the device's CPU load (/proc/pressure/cpu when readable, else toybox top), re-run a stage that a startup ANR
killed at most STARTUP_ANR_RETRIES times, and never retry anything else.
Run: python3 test/test_force_stop_settle.py
"""
import importlib.util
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
    def setUp(self):
        self.fsr = load()
        mock.patch.object(self.fsr.time, 'sleep', return_value=None).start()
        mock.patch.object(self.fsr.APK.__class__, 'is_file', return_value=True).start()
        self.verify = mock.patch.object(self.fsr, 'instrument').start()
        self.addCleanup(mock.patch.stopall)
        self.proof = self.fsr.PROOFS[-1]

    def drive(self, outcomes):
        self.stages = mock.patch.object(self.fsr, 'stage_and_kill', side_effect=outcomes).start()
        receipt = {'proofs': [], 'steps': []}
        try:
            self.fsr.drive(FakeDevice([5.0]), receipt, [self.proof])
        finally:
            self.record = receipt['proofs'][0]
        return self.stages

    def test_a_stage_killed_by_a_startup_anr_runs_once_more_and_can_go_green(self):
        stages = self.drive([self.fsr.StartupAnr('startup anr'), None])
        self.assertEqual(stages.call_count, 2)
        self.assertEqual(self.record['result'], 'green', self.record)
        self.assertEqual(len(self.record['startupAnrs']), 1, self.record)
        self.assertEqual(len(self.record['settle']), 2, self.record)
        self.verify.assert_called_once()

    def test_startup_anrs_past_the_retry_budget_stay_red(self):
        anrs = [self.fsr.StartupAnr(f'anr {n}') for n in range(self.fsr.STARTUP_ANR_RETRIES + 1)]
        with self.assertRaises(self.fsr.StartupAnr):
            self.drive(anrs + [None])
        self.assertEqual(self.stages.call_count, self.fsr.STARTUP_ANR_RETRIES + 1)
        self.assertEqual(self.record['result'], 'red', self.record)
        self.assertEqual(len(self.record['startupAnrs']), self.fsr.STARTUP_ANR_RETRIES + 1, self.record)
        self.verify.assert_not_called()

    def test_any_other_stage_failure_is_never_retried(self):
        with self.assertRaises(RuntimeError):
            self.drive([RuntimeError('stage was not ended by the force-stop'), None])
        self.assertEqual(self.stages.call_count, 1)
        self.assertEqual(self.record['result'], 'red', self.record)
        self.assertNotIn('startupAnrs', self.record)
        self.verify.assert_not_called()


if __name__ == '__main__':
    sys.exit(unittest.main())
