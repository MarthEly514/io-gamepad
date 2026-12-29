# I/O Gamepad

Turns an Android phone (9 or newer) into an Xbox or PlayStation controller for a PC.

- `android/`: the app
- `pc/gamepad_app.py`: the desktop app for Linux, Windows and macOS, for Wi-Fi and USB. Bluetooth doesn't
  need it. `pc/gamepad_receiver.py` does the work and also runs alone in a terminal.

## Install

```
cd android
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

On the PC, start I/O Pad (`IO-Pad`). It walks you through anything your system still has to allow.

| | One-time step | What games see over Wi-Fi and USB |
|---|---|---|
| Linux | "Allow controllers", if it asks | Xbox 360 pad or DualShock 4 |
| Windows | "Install the driver" (ViGEmBus), if it asks | Xbox 360 pad or DualShock 4 |
| macOS | "Let I/O Pad press keys" | keyboard and mouse |

The builds aren't signed. Windows: More info > Run anyway. macOS: System Settings > Privacy & Security > Open
Anyway.

### Building the desktop app

Each system can only build its own version:

```
cd pc
pip install -r requirements.txt pyinstaller pillow
pyinstaller gamepad.spec        # result in pc/dist
```

On GitHub, `.github/workflows/desktop.yml` builds all of them. From source, run `python3 gamepad_app.py`.

## Connect

- **Wi-Fi or hotspot:** put both on the same network, open the desktop app and pick the PC in the app.
  The PC's firewall must allow UDP port 45454 (`sudo ufw allow 45454/udp` on Ubuntu).
- **USB:** turn on USB debugging, install `adb` on the PC, plug in and open the desktop app.
  Without USB debugging, turn on USB tethering and use Wi-Fi mode.
- **Bluetooth:** if the phone and PC are already paired, remove that pairing on both sides first. The PC
  remembers it as a plain phone and refuses the controller. Then open the app in Bluetooth mode, tap
  "Make this phone visible" and pair from the PC, keeping the app open. The phone is a generic
  Bluetooth gamepad, whatever layout is on screen. Windows games that only support Xbox pads need
  Steam Input in between, or Wi-Fi/USB mode.

On the PlayStation layout the touchpad moves the PC's pointer. Tap to click, or hold still for a moment
and then slide to drag. After updating the app, update the desktop app too, and pair Bluetooth again.

While it's open, the desktop app accepts controller input from anyone on the network, so use it on networks you trust.

## macOS

macOS has no public way to create a virtual controller, so the receiver presses keys instead:
left stick WASD, right stick mouse, triggers mouse buttons, A space, B ctrl, X R, Y E, LB Q, RB F,
L3 shift, R3 C, D-pad arrows. Use Bluetooth for a real controller.

## Tests

```
cd android && ./gradlew testDebugUnitTest
cd pc && python3 -m unittest
```

Fonts: Tektur and Outfit, both under the SIL Open Font License (see `android/app/src/main/assets/fonts`).
