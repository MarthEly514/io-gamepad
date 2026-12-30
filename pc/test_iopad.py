"""Checks what the `iopad` command starts."""
import subprocess
import sys
import types
import unittest
from unittest import mock

import iopad


class CommandTest(unittest.TestCase):
    def started(self, *args):
        window, receiver = types.SimpleNamespace(main=mock.Mock()), types.SimpleNamespace(main=mock.Mock())
        with mock.patch.dict(sys.modules, gamepad_app=window, gamepad_receiver=receiver), \
                mock.patch.object(sys, "argv", ["iopad", *args]), mock.patch.object(sys, "stdout", None):
            iopad.main()
        return window.main.called, receiver.main.called

    def test_opens_the_window(self):
        self.assertEqual(self.started(), (True, False))

    def test_launch_needs_no_window(self):
        self.assertEqual(self.started("-launch"), (False, True))
        self.assertEqual(self.started("--launch"), (False, True))

    def test_version(self):
        shown = subprocess.run([sys.executable, iopad.__file__, "-version"], capture_output=True, text=True).stdout
        self.assertEqual(shown.strip(), iopad.VERSION)


if __name__ == "__main__":
    unittest.main()
