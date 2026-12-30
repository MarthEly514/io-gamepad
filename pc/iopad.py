#!/usr/bin/env python3
"""The `iopad` command: opens the window, or with -launch runs the receiver in the terminal without one."""
import argparse
import os
import subprocess
import sys

VERSION = "1.0.0"


def main():
    parser = argparse.ArgumentParser(
        prog="iopad", description="Turns this PC into a receiver for the I/O phone gamepad. Without options, opens the window.")
    parser.add_argument("-launch", "--launch", action="store_true", help="run in this terminal, without the window")
    parser.add_argument("-version", "--version", action="version", version=VERSION)
    launch = parser.parse_args().launch

    if getattr(sys, "frozen", False) and sys.platform == "linux":
        # The bundle's libraries are for this program only, not for adb and pkexec.
        original = os.environ.pop("LD_LIBRARY_PATH_ORIG", None)
        os.environ.pop("LD_LIBRARY_PATH", None)
        if original:
            os.environ["LD_LIBRARY_PATH"] = original

    if launch:
        if sys.stdout:
            sys.stdout.reconfigure(line_buffering=True)  # so that logs are written as things happen
        import gamepad_receiver
        gamepad_receiver.main()
    elif os.path.basename(sys.executable).lower() == "iopad.exe":
        # Windows has a separate program for the window, which doesn't hold on to the terminal.
        subprocess.Popen([os.path.join(os.path.dirname(sys.executable), "IO-Pad.exe")])
    else:
        import gamepad_app
        gamepad_app.main()


if __name__ == "__main__":
    main()
