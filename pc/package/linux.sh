#!/bin/sh
# Makes the .deb and .tar.gz in dist/ from what gamepad.spec built.
set -eu
cd "$(dirname "$0")/.."
root=build/deb
rm -rf "$root"
mkdir -p "$root/DEBIAN" "$root/opt" "$root/usr/bin" "$root/usr/share/applications" \
    "$root/usr/share/icons/hicolor/512x512/apps" "$root/usr/lib/udev/rules.d" "$root/usr/lib/modules-load.d"
cp -a dist/IO-Pad "$root/opt/iopad"
ln -s /opt/iopad/iopad "$root/usr/bin/iopad"
cp icon.png "$root/usr/share/icons/hicolor/512x512/apps/iopad.png"
# Lets the logged-in user create virtual controllers, so the app doesn't have to ask.
echo uinput > "$root/usr/lib/modules-load.d/iopad.conf"
echo 'KERNEL=="uinput", MODE="0660", TAG+="uaccess"' > "$root/usr/lib/udev/rules.d/60-iopad.rules"
cat > "$root/usr/share/applications/iopad.desktop" <<END
[Desktop Entry]
Type=Application
Name=I/O Pad
Comment=Use your phone as a gamepad
Exec=iopad
Icon=iopad
Categories=Game;
END
cat > "$root/DEBIAN/control" <<END
Package: iopad
Version: $(python3 iopad.py -version)
Architecture: amd64
Maintainer: MarthEly514 <MarthEly514@users.noreply.github.com>
Section: games
Priority: optional
Depends: libc6 (>= 2.35), libdrm2, libegl1, libfontconfig1, libgl1, libopengl0, libwayland-client0, libwayland-cursor0, libwayland-egl1, libx11-6, libx11-xcb1, libxcb1
Recommends: adb
Homepage: https://github.com/MarthEly514/io-gamepad
Description: Use your phone as a gamepad
 Receives the I/O phone app over Wi-Fi or USB and creates a virtual
 Xbox or PlayStation controller.
END
cat > "$root/DEBIAN/postinst" <<'END'
#!/bin/sh
modprobe uinput 2>/dev/null || true
udevadm control --reload 2>/dev/null || true
udevadm trigger --settle /dev/uinput 2>/dev/null || true
END
chmod 755 "$root/DEBIAN/postinst"
chmod -R u=rwX,go=rX "$root"
dpkg-deb --root-owner-group --build "$root" dist/iopad-linux-amd64.deb
tar czf dist/iopad-linux-x64.tar.gz -C dist IO-Pad
