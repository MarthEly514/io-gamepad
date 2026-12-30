# Builds the desktop app for the system this runs on:  pyinstaller gamepad.spec
import sys
from PyInstaller.utils.hooks import collect_all, collect_submodules

datas = [("../android/app/src/main/assets/fonts", "fonts"), ("icon.png", ".")]
binaries, hidden = [], []
if sys.platform == "win32":
    datas_, binaries, hidden = collect_all("vgamepad")  # with the driver and its installer
    datas += datas_
elif sys.platform == "darwin":
    hidden = collect_submodules("pynput") + ["ApplicationServices"]

a = Analysis(["iopad.py"], datas=datas, binaries=binaries, hiddenimports=hidden, excludes=["tkinter"])
pyz = PYZ(a.pure)
if sys.platform == "darwin":
    exe = EXE(pyz, a.scripts, exclude_binaries=True, name="IO-Pad", console=False)
    app = BUNDLE(COLLECT(exe, a.binaries, a.datas, name="IO-Pad"),
                 name="IO-Pad.app", icon="icon.png", bundle_identifier="dev.ely.gamepad.desktop",
                 info_plist={"NSHighResolutionCapable": True,
                             "NSLocalNetworkUsageDescription": "Receives controller input from your phone."})
else:
    programs = [EXE(pyz, a.scripts, exclude_binaries=True, name="iopad", icon="icon.png")]
    if sys.platform == "win32":  # there, a program either has a terminal or it doesn't
        programs.append(EXE(pyz, a.scripts, exclude_binaries=True, name="IO-Pad", console=False, icon="icon.png"))
    COLLECT(*programs, a.binaries, a.datas, name="IO-Pad")
