# I/O Gamepad

Turns an Android phone (9 or newer) into an Xbox or PlayStation controller for a PC.

- `android/`: the app
- `pc/`: the desktop app (receiver) for Linux, Windows and macOS, for Wi-Fi and USB. Bluetooth doesn't need it.

## Install the receiver

Download it from the [latest release](https://github.com/MarthEly514/io-gamepad/releases/latest):

| System | File |
|---|---|
| Ubuntu 22.04+, Debian 12+, Mint | `iopad-linux-amd64.deb`, then `sudo apt install ./iopad-linux-amd64.deb` |
| Other Linux | `iopad-linux-x64.tar.gz`: unpack and run `IO-Pad/iopad` |
| Windows | `iopad-windows-setup.exe` |
| Mac with an Apple chip | `iopad-mac-apple-silicon.pkg` |
| Mac with an Intel chip | `iopad-mac-intel.pkg` |

Open I/O Pad from your apps, or use the command it installs (in a new terminal):

```
iopad            # opens the window
iopad -launch    # receives in the terminal, without a window; Ctrl+C stops it
```

Only one of them can run at a time. The app walks you through anything your system still has to allow:

| | One-time step | What games see over Wi-Fi and USB |
|---|---|---|
| Linux | none with the `.deb`; otherwise "Allow controllers" | Xbox 360 pad or DualShock 4 |
| Windows | "Install the driver" (ViGEmBus), if it asks | Xbox 360 pad or DualShock 4 |
| macOS | "Let I/O Pad press keys" | keyboard and mouse |

With `iopad -launch` on a Mac, allow your terminal under Privacy & Security > Accessibility instead.

The builds aren't signed. Windows: More info > Run anyway. macOS: System Settings > Privacy & Security > Open
Anyway.

## Install the phone app

Download `iopad-android.apk` from the [latest release](https://github.com/MarthEly514/io-gamepad/releases/latest)
and open it on the phone. Or build a test version:

```
cd android
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

The release version is `./gradlew assembleRelease`, signed with the key in `~/.android/io-pad`. For an update, raise
`versionCode` and `versionName` in `android/app/build.gradle.kts` first. Android only installs updates that are
signed with the same key, so test and release versions can't replace each other.

## Build the receiver

Each system can only build its own version:

```
cd pc
pip install -r requirements.txt pyinstaller pillow
pyinstaller gamepad.spec        # result in pc/dist
```

Then `package/linux.sh`, `package/mac.sh` or `package/windows.iss` makes the installer. On GitHub,
`.github/workflows/desktop.yml` does all of this. From source, run `python3 iopad.py`.

To release, set `VERSION` in `pc/iopad.py`, commit, and push a matching tag such as `v1.0.0`.

## Connect

- **Wi-Fi or hotspot:** put both on the same network, open the desktop app and pick the PC in the app.
  The PC's firewall must allow UDP port 45454 (`sudo ufw allow 45454/udp` on Ubuntu).
- **USB:** turn on USB debugging, install `adb` on the PC, plug in and open the desktop app.
  Without USB debugging, turn on USB tethering and use Wi-Fi mode.
- **Bluetooth:** open the app in Bluetooth mode, tap "Make this phone visible", wait for "Ready to pair" and
  pair from the PC with the app on screen. If they were already paired, the PC may remember a plain phone and
  refuse the controller: disconnect and reconnect it on the PC, or remove the pairing on both sides. The phone is a generic
  Bluetooth gamepad, whatever layout is on screen. Windows games that only support Xbox pads need
  Steam Input in between, or Wi-Fi/USB mode. Leave the app before turning the phone's Bluetooth off: Android can
  get stuck otherwise, and then needs a restart before it can be a gamepad again.

On the PlayStation layout the touchpad moves the PC's pointer. Tap to click, or hold still for a moment
and then slide to drag. After updating the app, update the desktop app too, and pair Bluetooth again: the PC keeps the old button order
otherwise.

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
