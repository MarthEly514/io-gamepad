"""Runs the receiver against a fake phone. On Linux it reads the real virtual device back."""
import glob
import os
import socket
import struct
import sys
import time
import types
import unittest
from unittest import mock

import gamepad_receiver as gr


def state(layout=gr.XBOX, seq=0, buttons=0, lx=0, ly=0, rx=0, ry=0, lt=0, rt=0, x=0, y=0):
    return gr.STATE.pack(gr.STATE_MAGIC, layout, seq, buttons, lx, ly, rx, ry, lt, rt, x, y)


class RecordingPad:
    def __init__(self, layout):
        self.layout, self.states, self.moves, self.closed = layout, [], [], False
        pads.append(self)

    def update(self, *controls):
        self.states.append(controls)

    def move(self, dx, dy):
        self.moves.append((dx, dy))

    def close(self):
        self.closed = True


pads = []


class ReceiverTest(unittest.TestCase):
    def setUp(self):
        pads.clear()
        patch = mock.patch.object(gr, "Pad", RecordingPad)
        patch.start()
        self.addCleanup(patch.stop)
        with socket.socket() as probe:
            probe.bind(("127.0.0.1", 0))
            port = probe.getsockname()[1]
        self.receiver = gr.Receiver(port)
        self.addCleanup(self.receiver.selector.close)
        self.addCleanup(self.receiver.udp.close)
        self.addCleanup(self.receiver.tcp.close)
        self.address = ("127.0.0.1", port)
        self.phone = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.phone.settimeout(1)
        self.addCleanup(self.phone.close)

    def send(self, data):
        self.phone.sendto(data, self.address)
        self.receiver.step()

    def test_discovery(self):
        self.send(gr.DISCOVER)
        self.assertEqual(self.phone.recv(300), gr.OFFER + socket.gethostname().encode())
        self.assertEqual(pads, [])

    def test_state_is_acknowledged_and_applied(self):
        self.send(state(seq=0x1234, buttons=gr.A | gr.UP, lx=-32768, ry=32767, rt=255))
        self.assertEqual(self.phone.recv(64), gr.ACK_MAGIC + b"\x34\x12")
        self.assertEqual(pads[0].states, [(gr.A | gr.UP, -32768, 0, 0, 32767, 0, 255)])

    def test_reordered_packets_are_dropped_across_wraparound(self):
        for seq in (65534, 65535, 1, 0, 2):
            self.send(state(seq=seq, lt=seq & 0xFF))
        self.assertEqual([s[5] for s in pads[0].states], [254, 255, 1, 2])

    def test_touchpad_travel_is_relative_across_wraparound(self):
        for seq, (x, y) in enumerate([(32000, 5), (32000, 5), (-32768, 2), (-32758, 2)]):
            self.send(state(seq=seq, x=x, y=y))
        self.assertEqual(pads[0].moves, [(768, -3), (10, 0)])

    def test_changing_layout_swaps_the_controller(self):
        self.send(state(seq=1))
        self.send(state(seq=2, layout=gr.PLAYSTATION))
        self.assertTrue(pads[0].closed)
        self.assertEqual(pads[1].layout, gr.PLAYSTATION)

    def test_silence_releases_then_unplugs(self):
        self.send(state(buttons=gr.A))
        player = next(iter(self.receiver.players.values()))
        player.seen -= gr.RELEASE_AFTER + 0.1
        self.receiver.step()
        self.assertEqual(pads[0].states[-1], gr.NEUTRAL)
        self.assertFalse(pads[0].closed)
        player.seen -= gr.REMOVE_AFTER
        self.receiver.step()
        self.assertTrue(pads[0].closed)

    def test_close_frees_the_port(self):
        self.send(state())
        self.receiver.close()
        self.assertTrue(pads[0].closed)
        gr.Receiver(self.address[1]).close()

    def test_bye_unplugs(self):
        self.send(state())
        self.send(gr.BYE)
        self.assertTrue(pads[0].closed)

    def test_garbage_is_ignored(self):
        for junk in (b"", b"x", b"GPS", os.urandom(gr.STATE.size), os.urandom(64)):
            self.send(junk)
        self.assertEqual(pads, [])

    def test_usb_stream_with_split_packets(self):
        with socket.create_connection(self.address) as usb:
            self.receiver.step()
            stream = state(seq=1, lt=1) + state(seq=2, lt=2)
            for part in (stream[:7], stream[7:29], stream[29:]):
                usb.sendall(part)
                time.sleep(0.01)
                self.receiver.step()
            self.assertEqual([s[5] for s in pads[0].states], [1, 2])
            usb.settimeout(1)
            self.assertEqual(usb.recv(64), b"GPA\x01\x00GPA\x02\x00")
        self.receiver.step()
        self.assertTrue(pads[0].closed)


@unittest.skipUnless(sys.platform == "linux" and os.access("/dev/uinput", os.W_OK), "needs uinput")
class LinuxPadTest(unittest.TestCase):
    def events(self, layout, *controls):
        """The events a game would read, as {(type, code): value}."""
        before = set(glob.glob("/dev/input/event*"))
        pad = gr.LinuxPad(layout)
        self.addCleanup(pad.close)
        for _ in range(100):
            time.sleep(0.02)
            new = set(glob.glob("/dev/input/event*")) - before
            if new and os.access(min(new), os.R_OK):
                break
        else:
            self.skipTest("no permission to read the new input device")
        fd = os.open(min(new), os.O_RDONLY | os.O_NONBLOCK)
        self.addCleanup(os.close, fd)
        pad.update(*controls)
        data = os.read(fd, 4096)
        return {(t, c): v for _, _, t, c, v in struct.iter_unpack("llHHi", data) if t}

    def test_xbox(self):
        self.assertEqual(
            self.events(gr.XBOX, gr.X | gr.LEFT, -32768, 32767, 0, 0, 0, 255),
            {(1, 0x133): 1, (3, 16): -1, (3, 0): -32768, (3, 1): 32767, (3, 5): 255})

    def test_playstation(self):
        self.assertEqual(
            self.events(gr.PLAYSTATION, gr.X | gr.DOWN, -32768, 32767, 0, 0, 9, 0),
            {(1, 0x134): 1, (1, 0x138): 1, (3, 17): 1, (3, 0): 0, (3, 1): 255,
             (3, 2): 9})


@unittest.skipUnless(sys.platform == "linux" and os.access("/dev/uinput", os.W_OK), "needs uinput")
class LinuxTouchpadTest(unittest.TestCase):
    def test_moves_and_clicks(self):
        pad = gr.LinuxPad(gr.PLAYSTATION)
        self.addCleanup(pad.close)
        node = None
        for _ in range(100):
            time.sleep(0.02)
            for name in glob.glob("/sys/class/input/event*/device/name"):
                with open(name) as f:
                    if f.read().strip() == "Wireless Controller Touchpad":
                        node = "/dev/input/" + name.split("/")[4]
            if node and os.access(node, os.R_OK):
                break
        else:
            self.skipTest("no permission to read the new input device")
        fd = os.open(node, os.O_RDONLY | os.O_NONBLOCK)
        self.addCleanup(os.close, fd)
        pad.move(1, 0)
        pad.move(-1, 0)
        pad.update(gr.TOUCHPAD, 0, 0, 0, 0, 0, 0)
        pad.update(*gr.NEUTRAL)
        events = [(t, c, v) for _, _, t, c, v in struct.iter_unpack("llHHi", os.read(fd, 4096)) if t in (1, 2)]
        self.assertEqual(events, [(2, 0, 1), (2, 0, -1), (1, 0x110, 1), (1, 0x110, 0)])


class WindowsPadTest(unittest.TestCase):
    """The translation only: the driver exists on Windows alone."""

    def pad(self, layout):
        fake = types.SimpleNamespace(report=types.SimpleNamespace(), update=mock.Mock())
        module = types.SimpleNamespace(VX360Gamepad=lambda: fake, VDS4Gamepad=lambda: fake)
        self.windll = mock.Mock()
        with mock.patch.dict(sys.modules, vgamepad=module), \
                mock.patch("ctypes.windll", self.windll, create=True):
            return gr.WindowsPad(layout), fake

    def test_xbox(self):
        pad, fake = self.pad(gr.XBOX)
        pad.update(gr.A | gr.UP, -32768, -32768, 32767, 32767, 10, 255)
        r = fake.report
        self.assertEqual((r.wButtons, r.sThumbLX, r.sThumbLY, r.sThumbRX, r.sThumbRY, r.bLeftTrigger,
                          r.bRightTrigger), (0x1001, -32768, 32767, 32767, -32768, 10, 255))
        fake.update.assert_called_once()

    def test_playstation(self):
        pad, fake = self.pad(gr.PLAYSTATION)
        pad.update(gr.A | gr.TOUCHPAD | gr.UP | gr.RIGHT, 0, -32768, 0, 32767, 0, 255)
        r = fake.report
        self.assertEqual((r.wButtons, r.bSpecial, r.bThumbLX, r.bThumbLY, r.bThumbRY, r.bTriggerR),
                         (0x20 | 0x800 | 1, 2, 128, 0, 255, 255))
        pad.move(3, -4)
        pad.close()
        self.assertEqual([c.args[:3] for c in self.windll.user32.mouse_event.call_args_list],
                         [(2, 0, 0), (1, 3, -4), (4, 0, 0)])


class MacPadTest(unittest.TestCase):
    def test_keys_are_pressed_once_and_released(self):
        device = mock.Mock()
        names = mock.MagicMock()
        module = types.SimpleNamespace(
            keyboard=types.SimpleNamespace(Controller=lambda: device, Key=names),
            mouse=types.SimpleNamespace(Controller=lambda: device, Button=names))
        with mock.patch.dict(sys.modules, pynput=module):
            self.addCleanup(setattr, gr.MacPad, "devices", None)
            pad = gr.MacPad(gr.XBOX)
        pad.update(gr.X, 0, -32768, 32767, 0, 0, 0)
        pad.update(gr.X, 0, -32768, 32767, 0, 0, 0)
        self.assertEqual(sorted(c.args[0] for c in device.press.call_args_list), ["r", "w"])
        pad.tick()
        device.move.assert_called_once_with(14, 0)
        pad.close()
        self.assertEqual(sorted(c.args[0] for c in device.release.call_args_list), ["r", "w"])


if __name__ == "__main__":
    unittest.main()
