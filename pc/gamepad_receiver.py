#!/usr/bin/env python3
"""PC side of the I/O Pad app: turns packets from the phone into a virtual controller.

    python3 gamepad_receiver.py

gamepad_app.py is the same thing with a window. Linux needs nothing else. Windows needs `pip install vgamepad`, macOS `pip install pynput`.
Not needed at all for Bluetooth, where the phone is a controller on its own.
"""
import os
import selectors
import shutil
import socket
import struct
import subprocess
import sys
import threading
import time

PORT = 45454

# Wire format, shared with PadState.kt. Stick Y is positive downwards.
# magic, layout, seq, buttons, lx, ly, rx, ry, lt, rt, total touchpad travel x, y
STATE = struct.Struct("<3sBHHhhhhBBhh")
STATE_MAGIC, ACK_MAGIC, BYE = b"GPS", b"GPA", b"GPX"
DISCOVER, OFFER = b"GP?", b"GP!"
XBOX, PLAYSTATION = 0, 1

(A, B, X, Y, LB, RB, BACK, START, GUIDE, L3, R3,
 UP, DOWN, LEFT, RIGHT, TOUCHPAD) = (1 << i for i in range(16))

NEUTRAL = (0, 0, 0, 0, 0, 0, 0)  # buttons, lx, ly, rx, ry, lt, rt
RELEASE_AFTER = 1.0  # seconds of silence before every control is let go
REMOVE_AFTER = 5.0   # ... and before the virtual controller is unplugged


# Gives the logged-in user access to /dev/uinput, now and after a restart.
ALLOW_UINPUT = (
    "modprobe uinput; echo uinput > /etc/modules-load.d/gamepad.conf; "
    "echo 'KERNEL==\"uinput\", MODE=\"0660\", TAG+=\"uaccess\"' > /etc/udev/rules.d/60-gamepad.rules; "
    "udevadm control --reload; udevadm trigger --settle /dev/uinput")


class PadError(Exception):
    """No virtual controller can be made here. [hint] is what to do about it in a terminal."""

    def __init__(self, message, hint):
        super().__init__(message)
        self.hint = hint


def dpad_axes(buttons):
    x = bool(buttons & RIGHT) - bool(buttons & LEFT)
    y = bool(buttons & DOWN) - bool(buttons & UP)
    return x, y


class LinuxTouchpad:
    """The PlayStation touchpad as a mouse. The kernel's driver also makes it a separate device."""

    def __init__(self):
        import fcntl
        self.fd = os.open("/dev/uinput", os.O_WRONLY | os.O_NONBLOCK)
        self.pressed = False
        for request, code in ((LinuxPad.SET_EVBIT, 1), (LinuxPad.SET_EVBIT, 2),  # EV_KEY, EV_REL
                              (LinuxPad.SET_KEYBIT, 0x110),  # BTN_LEFT
                              (0x40045566, 0), (0x40045566, 1)):  # UI_SET_RELBIT: REL_X, REL_Y
            fcntl.ioctl(self.fd, request, code)
        fcntl.ioctl(self.fd, LinuxPad.SETUP, struct.pack(
            "HHHH80sI", 3, 0x054C, 0x09CC, 0x8111, b"Wireless Controller Touchpad", 0))
        fcntl.ioctl(self.fd, LinuxPad.CREATE)

    def emit(self, *events):
        os.write(self.fd, b"".join(struct.pack("llHHi", 0, 0, *e) for e in (*events, (0, 0, 0))))

    def press(self, pressed):
        if pressed != self.pressed:
            self.pressed = pressed
            self.emit((1, 0x110, int(pressed)))

    def move(self, dx, dy):
        self.emit((2, 0, dx), (2, 1, dy))

    def close(self):
        os.close(self.fd)


class LinuxPad:
    """A uinput device with the same identity and event codes as the kernel's own drivers."""

    SET_EVBIT, SET_KEYBIT = 0x40045564, 0x40045565
    CREATE, SETUP, ABS_SETUP = 0x5501, 0x405C5503, 0x401C5504
    EV_SYN, EV_KEY, EV_ABS = 0, 1, 3
    ABS_X, ABS_Y, ABS_Z, ABS_RX, ABS_RY, ABS_RZ, HAT_X, HAT_Y = 0, 1, 2, 3, 4, 5, 16, 17
    TL2, TR2 = 0x138, 0x139

    KEYS = {A: 0x130, B: 0x131, LB: 0x136, RB: 0x137, BACK: 0x13A, START: 0x13B,
            GUIDE: 0x13C, L3: 0x13D, R3: 0x13E}
    # xpad and hid-playstation disagree on which code the left and top face buttons get.
    XBOX_KEYS = {**KEYS, X: 0x133, Y: 0x134}
    PS_KEYS = {**KEYS, X: 0x134, Y: 0x133, TOUCHPAD: 0x13F}

    def __init__(self, layout):
        import fcntl
        self.ps = layout == PLAYSTATION
        self.keys = self.PS_KEYS if self.ps else self.XBOX_KEYS
        self.last = {}
        try:
            self.fd = os.open("/dev/uinput", os.O_WRONLY | os.O_NONBLOCK)
        except OSError as e:
            raise PadError(f"Linux doesn't let this app create controllers yet ({e.strerror}).",
                           f"Allow it once by running this as root (sudo -s):\n  {ALLOW_UINPUT}")

        def ioctl(request, arg=0):
            fcntl.ioctl(self.fd, request, arg)

        ioctl(self.SET_EVBIT, self.EV_KEY)
        ioctl(self.SET_EVBIT, self.EV_ABS)
        for code in [*self.keys.values(), *([self.TL2, self.TR2] if self.ps else [])]:
            ioctl(self.SET_KEYBIT, code)

        # rest position, low, high, fuzz, flat
        stick = (128, 0, 255, 0, 0) if self.ps else (0, -32768, 32767, 16, 128)
        for code, info in {
            self.ABS_X: stick, self.ABS_Y: stick, self.ABS_RX: stick, self.ABS_RY: stick,
            self.ABS_Z: (0, 0, 255, 0, 0), self.ABS_RZ: (0, 0, 255, 0, 0),
            self.HAT_X: (0, -1, 1, 0, 0), self.HAT_Y: (0, -1, 1, 0, 0),
        }.items():
            ioctl(self.ABS_SETUP, struct.pack("Hxx6i", code, *info, 0))

        name, vendor, product, version = (
            (b"Wireless Controller", 0x054C, 0x09CC, 0x8111) if self.ps
            else (b"Microsoft X-Box 360 pad", 0x045E, 0x028E, 0x0110))
        ioctl(self.SETUP, struct.pack("HHHH80sI", 3, vendor, product, version, name, 0))
        ioctl(self.CREATE)
        self.touchpad = LinuxTouchpad() if self.ps else None

    def update(self, buttons, lx, ly, rx, ry, lt, rt):
        if self.ps:
            lx, ly, rx, ry = ((v + 32768) >> 8 for v in (lx, ly, rx, ry))
        hat_x, hat_y = dpad_axes(buttons)
        state = {(self.EV_KEY, code): int(bool(buttons & bit)) for bit, code in self.keys.items()}
        state.update({
            (self.EV_ABS, self.ABS_X): lx, (self.EV_ABS, self.ABS_Y): ly,
            (self.EV_ABS, self.ABS_RX): rx, (self.EV_ABS, self.ABS_RY): ry,
            (self.EV_ABS, self.ABS_Z): lt, (self.EV_ABS, self.ABS_RZ): rt,
            (self.EV_ABS, self.HAT_X): hat_x, (self.EV_ABS, self.HAT_Y): hat_y,
        })
        if self.ps:
            state[self.EV_KEY, self.TL2] = int(lt > 0)
            state[self.EV_KEY, self.TR2] = int(rt > 0)
        events = [(*key, value) for key, value in state.items() if self.last.get(key) != value]
        if events:
            events.append((self.EV_SYN, 0, 0))
            os.write(self.fd, b"".join(struct.pack("llHHi", 0, 0, *event) for event in events))
            self.last = state
        if self.touchpad:
            self.touchpad.press(bool(buttons & TOUCHPAD))

    def move(self, dx, dy):
        if self.touchpad:
            self.touchpad.move(dx, dy)

    def close(self):
        if self.touchpad:
            self.touchpad.close()
        os.close(self.fd)  # the kernel removes the device with its last handle


class WindowsPad:
    """ViGEm virtual controller, through the vgamepad package."""

    XUSB = {UP: 0x1, DOWN: 0x2, LEFT: 0x4, RIGHT: 0x8, START: 0x10, BACK: 0x20, L3: 0x40, R3: 0x80,
            LB: 0x100, RB: 0x200, GUIDE: 0x400, A: 0x1000, B: 0x2000, X: 0x4000, Y: 0x8000}
    DS4 = {X: 0x10, A: 0x20, B: 0x40, Y: 0x80, LB: 0x100, RB: 0x200,
           BACK: 0x1000, START: 0x2000, L3: 0x4000, R3: 0x8000}
    HAT = {(0, -1): 0, (1, -1): 1, (1, 0): 2, (1, 1): 3, (0, 1): 4, (-1, 1): 5, (-1, 0): 6,
           (-1, -1): 7, (0, 0): 8}

    def __init__(self, layout):
        self.ps = layout == PLAYSTATION
        try:
            import vgamepad
            self.pad = vgamepad.VDS4Gamepad() if self.ps else vgamepad.VX360Gamepad()
        except ImportError as e:
            raise PadError("The virtual controller package is missing.",
                           "Install it with:\n  pip install vgamepad") from e
        except Exception as e:  # vgamepad has no narrower type
            raise PadError("The virtual controller driver (ViGEmBus) isn't working.",
                           f"Install it with:\n  pip install --force-reinstall vgamepad\n({e})") from e
        import ctypes
        self.mouse_event = ctypes.windll.user32.mouse_event
        self.pressed = False

    def update(self, buttons, lx, ly, rx, ry, lt, rt):
        report = self.pad.report
        table = self.DS4 if self.ps else self.XUSB
        bits = sum(value for bit, value in table.items() if buttons & bit)
        if self.ps:
            bits |= self.HAT[dpad_axes(buttons)] | (0x400 if lt else 0) | (0x800 if rt else 0)
            report.bSpecial = bool(buttons & GUIDE) | bool(buttons & TOUCHPAD) << 1
            report.bThumbLX, report.bThumbLY, report.bThumbRX, report.bThumbRY = (
                (v + 32768) >> 8 for v in (lx, ly, rx, ry))
            report.bTriggerL, report.bTriggerR = lt, rt
        else:
            # XInput's Y axis points up; ~v flips it without overflowing at -32768.
            report.sThumbLX, report.sThumbLY, report.sThumbRX, report.sThumbRY = lx, ~ly, rx, ~ry
            report.bLeftTrigger, report.bRightTrigger = lt, rt
        report.wButtons = bits
        self.pad.update()
        self.press(self.ps and bool(buttons & TOUCHPAD))

    def press(self, pressed):
        if pressed != self.pressed:
            self.pressed = pressed
            self.mouse_event(0x2 if pressed else 0x4, 0, 0, 0, 0)  # left button down, up

    def move(self, dx, dy):
        self.mouse_event(0x1, dx, dy, 0, 0)

    def close(self):
        self.press(False)
        self.pad = None  # vgamepad unplugs the device when the object goes away


class MacPad:
    """macOS has no public virtual-controller API, so this plays as keyboard and mouse."""

    MOUSE_SPEED = 14  # pixels per tick at full tilt
    DEAD = 12000
    devices = None

    @classmethod
    def open_devices(cls):
        """macOS only allows this on the main thread."""
        try:
            from pynput import keyboard, mouse
        except ImportError as e:
            raise PadError("The keyboard and mouse package is missing.",
                           "Install it with:\n  pip install pynput") from e
        cls.devices = keyboard, mouse, keyboard.Controller(), mouse.Controller()

    def __init__(self, layout):
        if not self.devices:
            self.open_devices()
        keyboard, mouse, self.keyboard, self.mouse = self.devices
        key, button = keyboard.Key, mouse.Button
        self.map = {A: key.space, B: key.ctrl, X: "r", Y: "e", LB: "q", RB: "f", BACK: key.tab,
                    START: key.esc, L3: key.shift, R3: "c",
                    UP: key.up, DOWN: key.down, LEFT: key.left, RIGHT: key.right}
        self.left, self.right = button.left, button.right
        self.down = set()
        self.look = 0, 0

    def update(self, buttons, lx, ly, rx, ry, lt, rt):
        wanted = {(self.keyboard, k) for bit, k in self.map.items() if buttons & bit}
        wanted |= {(self.keyboard, k) for k, on in (
            ("a", lx < -self.DEAD), ("d", lx > self.DEAD),
            ("w", ly < -self.DEAD), ("s", ly > self.DEAD)) if on}
        wanted |= {(self.mouse, b) for b, on in (
            (self.right, lt > 60), (self.left, rt > 60 or buttons & TOUCHPAD)) if on}
        for device, k in self.down - wanted:
            device.release(k)
        for device, k in wanted - self.down:
            device.press(k)
        self.down = wanted
        self.look = rx, ry

    def move(self, dx, dy):
        self.mouse.move(dx, dy)

    def tick(self):
        dx, dy = (round(v / 32768 * self.MOUSE_SPEED) for v in self.look)
        if dx or dy:
            self.move(dx, dy)

    def close(self):
        self.update(*NEUTRAL)


Pad = {"win32": WindowsPad, "darwin": MacPad}.get(sys.platform, LinuxPad)


class Player:
    """One connected phone."""

    def __init__(self, name):
        self.name, self.pad, self.layout, self.seq = name, None, None, None
        self.touch = None
        self.controls = NEUTRAL  # for whoever wants to show them
        self.seen, self.idle = time.monotonic(), True

    def handle(self, packet):
        _, layout, seq, *controls, x, y = STATE.unpack(packet)
        self.seen = time.monotonic()
        # UDP can reorder; anything up to half the counter behind is stale.
        if self.seq is not None and 0 < (self.seq - seq) & 0xFFFF < 0x8000:
            return
        self.seq = seq
        if layout != self.layout:
            self.close()
            self.pad, self.layout = Pad(layout), layout
            print(f"+ {self.name}: {'PlayStation' if layout == PLAYSTATION else 'Xbox'} controller")
        self.pad.update(*controls)
        self.controls = controls
        self.idle = False
        if self.touch:
            # Totals wrap around at 16 bits.
            dx, dy = ((new - old + 0x8000 & 0xFFFF) - 0x8000 for new, old in zip((x, y), self.touch))
            if dx or dy:
                self.pad.move(dx, dy)
        self.touch = x, y

    def tick(self):
        """Returns False once the phone is gone."""
        silent = time.monotonic() - self.seen
        if silent > RELEASE_AFTER and not self.idle:
            self.pad.update(*NEUTRAL)
            self.controls = NEUTRAL
            self.idle = True
        if hasattr(self.pad, "tick"):
            self.pad.tick()
        return silent < REMOVE_AFTER

    def close(self):
        if self.pad:
            self.pad.close()
            self.pad = None


class Receiver:
    def __init__(self, port=PORT):
        self.players = {}  # UDP address or TCP socket -> Player
        self.buffers = {}  # TCP socket -> bytes not yet forming a whole packet
        self.udp = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.udp.bind(("", port))
        # USB arrives through `adb reverse`, always from this machine.
        self.tcp = socket.socket()
        if sys.platform != "win32":  # there the option would let two receivers share the port
            self.tcp.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.tcp.bind(("127.0.0.1", port))
        self.tcp.listen()
        self.selector = selectors.DefaultSelector()
        for sock in (self.udp, self.tcp):
            sock.setblocking(False)
            self.selector.register(sock, selectors.EVENT_READ)

    def packet(self, key, name, data, reply):
        if len(data) == STATE.size and data.startswith(STATE_MAGIC):
            if key not in self.players:
                self.players[key] = Player(name)
            self.players[key].handle(data)
            reply(ACK_MAGIC + data[4:6])
        elif data == BYE:
            self.remove(key)

    def remove(self, key):
        player = self.players.pop(key, None)
        if player:
            player.close()
            print(f"- {player.name}: disconnected")
        if key in self.buffers:
            del self.buffers[key]
            self.selector.unregister(key)
            key.close()

    def read_udp(self):
        try:
            data, address = self.udp.recvfrom(64)
        except OSError:  # Windows reports an unreachable peer here
            return
        if data == DISCOVER:
            self.reply_udp(OFFER + socket.gethostname().encode(), address)
        else:
            self.packet(address, f"Wi-Fi {address[0]}", data, lambda d: self.reply_udp(d, address))

    def reply_udp(self, data, address):
        try:
            self.udp.sendto(data, address)
        except OSError:
            pass  # the phone just left the network; the timeout cleans up

    def read_tcp(self, conn):
        try:
            data = conn.recv(4096)
        except OSError:
            data = b""
        if not data:
            return self.remove(conn)
        buffer = self.buffers[conn] + data
        while len(buffer) >= STATE.size:
            packet, buffer = buffer[:STATE.size], buffer[STATE.size:]
            if not packet.startswith(STATE_MAGIC):
                return self.remove(conn)
            try:
                self.packet(conn, "USB", packet, conn.sendall)
            except OSError:
                return self.remove(conn)
        self.buffers[conn] = buffer

    def accept(self):
        conn, _ = self.tcp.accept()
        conn.setblocking(False)
        conn.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        self.buffers[conn] = b""
        self.selector.register(conn, selectors.EVENT_READ)

    def step(self):
        for key, _ in self.selector.select(0.01 if self.players else 1):
            if key.fileobj is self.udp:
                self.read_udp()
            elif key.fileobj is self.tcp:
                self.accept()
            else:
                self.read_tcp(key.fileobj)
        for key, player in list(self.players.items()):
            if not player.tick():
                self.remove(key)

    def close(self):
        for key in list(self.players):
            self.remove(key)
        for sock in (self.udp, self.tcp, *self.buffers):
            sock.close()
        self.selector.close()


def find_adb():
    # Apps started from an icon don't get the PATH of a terminal.
    home = os.path.expanduser("~")
    places = [os.environ.get("PATH", ""), "/opt/homebrew/bin", "/usr/local/bin",
              f"{home}/Library/Android/sdk/platform-tools", f"{home}/Android/Sdk/platform-tools",
              os.path.join(os.environ.get("LOCALAPPDATA", home), "Android", "Sdk", "platform-tools")]
    return shutil.which("adb", path=os.pathsep.join(places))


def keep_usb_open():
    """Lets a phone plugged in over USB reach this program at its own 127.0.0.1."""
    adb = find_adb()
    if not adb:
        print("USB: `adb` not found. Install Android platform-tools to use the USB mode.")
        return

    def run(*args):
        return subprocess.run([adb, *args], capture_output=True, text=True, timeout=10,
                              creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0)).stdout

    while True:
        try:
            for line in run("devices").splitlines()[1:]:
                serial, _, state = line.partition("\t")
                if state == "device":
                    run("-s", serial, "reverse", f"tcp:{PORT}", f"tcp:{PORT}")
        except (OSError, subprocess.TimeoutExpired):
            pass
        time.sleep(3)


def firewall_blocks():
    """True when Ubuntu's firewall is on. Its rules are only readable by root."""
    try:
        with open("/etc/ufw/ufw.conf") as conf:
            return "ENABLED=yes" in conf.read()
    except OSError:
        return False


def main():
    try:
        receiver = Receiver()
    except OSError as e:
        sys.exit(f"Port {PORT} is not available ({e.strerror}). Is the receiver already running?")
    print(f"{socket.gethostname()} is waiting for phones on port {PORT}. Ctrl+C to stop.")
    if sys.platform == "darwin":
        print("macOS: Wi-Fi and USB play as keyboard and mouse. Use Bluetooth for a real controller.\n"
              "If no keys arrive, allow your terminal in System Settings > Privacy & Security > Accessibility.")
    if firewall_blocks():
        print("The ufw firewall is on. If the phone can't find this PC over Wi-Fi, run once:\n"
              f"  sudo ufw allow {PORT}/udp")
    threading.Thread(target=keep_usb_open, daemon=True).start()
    try:
        while True:
            receiver.step()
    except KeyboardInterrupt:
        pass
    except PadError as e:
        packaged_windows = sys.platform == "win32" and getattr(sys, "frozen", False)
        sys.exit(f"{e} " + ("Open I/O Pad from the Start menu to install it." if packaged_windows else e.hint))
    finally:
        receiver.close()


if __name__ == "__main__":
    main()
