"""Drives the real window off-screen, with a fake phone and a fake virtual controller."""
import os
import socket
import sys
import tempfile
import unittest
from unittest import mock

os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")
try:
    from PySide6.QtCore import QSettings
    from PySide6.QtTest import QTest
    from PySide6.QtWidgets import QApplication
except ImportError:
    raise unittest.SkipTest("needs PySide6")

import gamepad_app as ga
import gamepad_receiver as gr


class WindowTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.app = QApplication.instance() or QApplication([])

    def setUp(self):
        self.phone = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.addCleanup(self.phone.close)
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
            probe.bind(("127.0.0.1", 0))
            self.port = probe.getsockname()[1]
        receiver = gr.Receiver
        self.pad = mock.Mock(side_effect=lambda layout: mock.Mock(spec=["update", "move", "close"]))
        for target, name, value in ((gr, "Receiver", lambda: receiver(self.port)), (gr, "Pad", self.pad)):
            patch = mock.patch.object(target, name, value)
            patch.start()
            self.addCleanup(patch.stop)
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.settings = ga.Settings(QSettings(folder.name + "/s.ini", QSettings.Format.IniFormat))
        self.window = ga.Window(self.settings)
        self.addCleanup(self.window.close)
        self.window.show()
        QTest.qWait(200)

    def send(self, layout=gr.XBOX, seq=1, buttons=0):
        self.phone.sendto(gr.STATE.pack(b"GPS", layout, seq, buttons, 0, 0, 0, 0, 0, 0, 0, 0), ("127.0.0.1", self.port))

    def wait(self, condition):
        for _ in range(150):
            if condition():
                return
            QTest.qWait(20)
        self.fail("timed out")

    def test_phone_comes_and_goes(self):
        self.assertEqual(self.window.status.text(), "Waiting for a phone")
        self.send(gr.PLAYSTATION, buttons=gr.A)
        self.wait(lambda: self.window.preview.controls[0] == gr.A)
        self.assertEqual(self.window.preview.layout_id, gr.PLAYSTATION)
        self.assertEqual(self.window.status.text(), "1 phone connected")
        for skin in ("flat", "cyberpunk"):
            self.window.change("skin", skin)
            self.assertFalse(self.window.grab().isNull())
        self.phone.sendto(gr.BYE, ("127.0.0.1", self.port))
        self.wait(lambda: self.window.status.text() == "Waiting for a phone")

    def test_problem_is_shown_and_can_be_retried(self):
        self.pad.side_effect = gr.PadError("No driver.", "Install it.")
        self.send()
        self.wait(lambda: self.window.status.text() == "Needs your attention")
        self.pad.side_effect = lambda layout: mock.Mock(spec=["update", "move", "close"])
        self.window.run_fix(sys.executable, ["-c", "raise SystemExit(1)"], self.window.restart)
        self.wait(lambda: self.window.message)
        self.assertEqual(self.window.status.text(), "Needs your attention")
        self.window.run_fix(sys.executable, ["-c", ""], self.window.restart)
        self.wait(lambda: self.window.status.text() == "Waiting for a phone")
        self.send(seq=2)
        self.wait(lambda: self.window.status.text() == "1 phone connected")

    def test_colors_stay_readable(self):
        self.window.open("Appearance")
        self.window.pick_color("controls", "#111111")
        self.window.pick_color("controls", "nonsense")
        self.assertEqual(self.settings["controls"], "#FFFFFF")
        self.window.pick_color("background", "ffffff")
        self.assertEqual((self.settings["background"], self.settings["controls"]), ("#FFFFFF", "#000000"))

    def test_closing_unplugs_the_controller(self):
        self.send()
        self.wait(lambda: self.window.status.text() == "1 phone connected")
        self.window.close()
        self.assertFalse(self.window.engine.is_alive())


if __name__ == "__main__":
    unittest.main()
