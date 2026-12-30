#!/bin/sh
# Makes dist/iopad-<name>.pkg from what gamepad.spec built:  package/mac.sh mac-intel
set -eu
cd "$(dirname "$0")/.."
root=build/pkg
rm -rf "$root"
mkdir -p "$root/Applications" "$root/usr/local/bin"
ditto dist/IO-Pad.app "$root/Applications/IO-Pad.app"
cat > "$root/usr/local/bin/iopad" <<'END'
#!/bin/sh
app=/Applications/IO-Pad.app
[ $# -eq 0 ] && exec open "$app"
exec "$app/Contents/MacOS/IO-Pad" "$@"
END
chmod 755 "$root/usr/local/bin/iopad"
# Without this, macOS may update a copy of the app elsewhere instead of filling /Applications.
pkgbuild --analyze --root "$root" build/components.plist
plutil -replace 0.BundleIsRelocatable -bool NO build/components.plist
pkgbuild --root "$root" --component-plist build/components.plist --identifier dev.ely.gamepad.desktop \
    --version "$(python3 iopad.py -version)" --install-location / "dist/iopad-$1.pkg"
