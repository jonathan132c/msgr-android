"""scripts/device/force_stop_relaunch.py's shutdown() never raises (pure stdlib, no device).

macOS answers killpg with EPERM once the emulator's group holds only members the driver may not signal; that used to
escape main()'s finally as a PermissionError, losing the receipt and failing a green proof.
Run: python3 test/test_force_stop_shutdown.py
"""
import errno
import importlib.util
import signal
import subprocess
import sys
import unittest
from pathlib import Path
from unittest import mock

SCRIPT = Path(__file__).resolve().parents[1] / 'scripts/device/force_stop_relaunch.py'


def load():
    spec = importlib.util.spec_from_file_location('force_stop_relaunch', SCRIPT)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class FakeProc:
    pid = 4242

    def wait(self, timeout=None):
        return 0


class ShutdownTest(unittest.TestCase):
    def setUp(self):
        self.fsr = load()
        self.run = mock.patch.object(subprocess, 'run', return_value=None).start()
        self.addCleanup(mock.patch.stopall)

    def shutdown_with(self, killpg):
        with mock.patch.object(self.fsr.os, 'killpg', side_effect=killpg):
            return self.fsr.shutdown('adb', FakeProc(), 'emulator-5580')

    def test_eperm_probe_after_sigterm_is_reported_not_raised(self):
        def killpg(pid, sig):
            if sig == 0:
                raise PermissionError(errno.EPERM, 'Operation not permitted')
        result = self.shutdown_with(killpg)
        self.assertEqual(result, 'group 4242 unsignalable (EPERM probing after SIGTERM)', result)

    def test_eperm_on_sigterm_is_reported_not_raised(self):
        def killpg(pid, sig):
            raise PermissionError(errno.EPERM, 'Operation not permitted')
        self.assertEqual(self.shutdown_with(killpg), 'group 4242 unsignalable (EPERM on SIGTERM)')

    def test_empty_group_after_sigterm(self):
        def killpg(pid, sig):
            if sig == 0:
                raise ProcessLookupError(errno.ESRCH, 'No such process')
        self.assertEqual(self.shutdown_with(killpg), 'group empty')

    def test_already_empty_group(self):
        def killpg(pid, sig):
            raise ProcessLookupError(errno.ESRCH, 'No such process')
        self.assertEqual(self.shutdown_with(killpg), 'group empty')

    def test_signals_sent_in_order(self):
        sent = []

        def killpg(pid, sig):
            sent.append(sig)
            if sig == 0:
                raise ProcessLookupError(errno.ESRCH, 'No such process')
        self.shutdown_with(killpg)
        self.assertEqual(sent, [signal.SIGTERM, 0], sent)


if __name__ == '__main__':
    sys.exit(unittest.main())
