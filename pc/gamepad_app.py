#!/usr/bin/env python3
"""The receiver with a window, in the style of the phone app.

    python3 gamepad_app.py

Needs `pip install -r requirements.txt`, or nothing at all when built with gamepad.spec.
"""
import importlib.util
import math
import os
import re
import socket
import sys
import threading
from pathlib import Path

from PySide6.QtCore import QLineF, QPointF, QProcess, QRectF, QSettings, QSize, Qt, QTimer
from PySide6.QtGui import (QColor, QCursor, QFont, QFontDatabase, QIcon, QPainter, QPainterPath, QPen,
                           QPolygonF)
from PySide6.QtWidgets import (QAbstractButton, QApplication, QFrame, QHBoxLayout, QLabel, QLineEdit,
                               QScrollArea, QSizePolicy, QToolTip, QVBoxLayout, QWidget)

import gamepad_receiver as gr

HERE = Path(__file__).resolve().parent
BUNDLE = getattr(sys, "_MEIPASS", None)  # set when built into a program
FONTS = Path(BUNDLE) / "fonts" if BUNDLE else HERE.parent / "android/app/src/main/assets/fonts"
ICON = Path(BUNDLE or HERE) / "icon.png"

BACKGROUNDS = {"black": "#000000", "slate": "#1F2328", "wine": "#1A0616", "white": "#FFFFFF", "lavender": "#E9E6F0"}
INKS = {"white": "#FFFFFF", "black": "#000000", "cyan": "#4FE3E8", "orange": "#FF8A1F", "crimson": "#E5173F"}
DEFAULTS = {"skin": "cyberpunk", "background": "#000000", "controls": "#FFFFFF", "accent": "#FFFFFF", "firewall": "ask"}
MIN_CONTRAST = 2.5  # lowest at which the controls still stand out


class Settings:
    def __init__(self, store):
        self.store = store

    def __getitem__(self, key):
        return str(self.store.value(key, DEFAULTS[key]))

    def __setitem__(self, key, value):
        self.store.setValue(key, value)


def contrast(a, b):
    def luminance(color):
        parts = [v / 12.92 if v <= 0.04045 else ((v + 0.055) / 1.055) ** 2.4 for v in QColor(color).getRgbF()[:3]]
        return 0.2126 * parts[0] + 0.7152 * parts[1] + 0.0722 * parts[2] + 0.05
    x, y = luminance(a), luminance(b)
    return max(x, y) / min(x, y)


class Theme:
    """The chosen skin and colors, and the drawing primitives everything is built from."""
    families = {}

    def __init__(self, settings):
        self.cyber = settings["skin"] == "cyberpunk"
        self.background, self.controls, self.accent = (
            QColor(settings[k]) for k in ("background", "controls", "accent"))

    def font(self, size, strong=False):
        name = "tektur" if self.cyber else "outfit"
        if name not in self.families:
            added = QFontDatabase.addApplicationFont(str(FONTS / f"{name}.ttf"))
            self.families[name] = (QFontDatabase.applicationFontFamilies(added) or ["sans-serif"])[0]
        font = QFont(self.families[name])
        font.setPixelSize(size)
        font.setVariableAxis(QFont.Tag("wght"), (600 if self.cyber else 500) if strong else 400)
        return font

    def tone(self, amount):
        """The controls color faded into the background, as a solid color."""
        a, b = self.background, self.controls
        return QColor(*(int(x + (y - x) * amount) for x, y in zip(a.getRgb()[:3], b.getRgb()[:3])))

    def on(self, color):
        """The base color that reads best on top of [color]."""
        return max(self.background, self.controls, key=lambda c: contrast(c, color))

    def panel(self, r, corner):
        """Panel outline: cut corners for cyberpunk, round ones for flat."""
        path = QPainterPath()
        c = min(corner, r.width() / 2, r.height() / 2)
        if self.cyber:
            path.addPolygon(QPolygonF([
                QPointF(r.left() + c, r.top()), QPointF(r.right(), r.top()), QPointF(r.right(), r.bottom() - c),
                QPointF(r.right() - c, r.bottom()), QPointF(r.left(), r.bottom()), QPointF(r.left(), r.top() + c)]))
            path.closeSubpath()
        else:
            path.addRoundedRect(r, c, c)
        return path


def painter(widget):
    p = QPainter(widget)
    p.setRenderHint(QPainter.RenderHint.Antialiasing)
    return p


# Building blocks

class Pressable(QAbstractButton):
    """A button that paints itself. Subclasses draw [plate]; the label goes on top."""

    def __init__(self, theme, label, selected, on_click):
        super().__init__()
        self.theme, self.selected = theme, selected
        self.setText(label)
        self.setAccessibleName(label)
        self.setCursor(Qt.CursorShape.PointingHandCursor)
        self.setFocusPolicy(Qt.FocusPolicy.TabFocus)
        self.setAttribute(Qt.WidgetAttribute.WA_Hover)
        self.clicked.connect(lambda: on_click())

    def focus_ring(self, p, path):
        if self.hasFocus():
            p.strokePath(path, QPen(self.theme.controls, 2.5))


class Option(Pressable):
    def __init__(self, theme, label, selected, on_click, centered=False):
        super().__init__(theme, label, selected, on_click)
        self.centered = centered
        self.setFont(theme.font(15))
        self.setSizePolicy(QSizePolicy.Policy.Expanding, QSizePolicy.Policy.Fixed)

    def sizeHint(self):
        return QSize(self.fontMetrics().horizontalAdvance(self.text()) + 36, 48)

    def paintEvent(self, _):
        t, p = self.theme, painter(self)
        path = t.panel(QRectF(self.rect()).adjusted(1.5, 1.5, -1.5, -1.5), 8 if t.cyber else 22)
        hover = 0.1 if self.underMouse() else 0
        if self.selected:
            p.fillPath(path, t.accent)
        elif t.cyber:
            p.fillPath(path, t.tone(hover))
            p.strokePath(path, QPen(t.tone(0.45), 1))
        else:
            p.fillPath(path, t.tone(0.18 + hover))
        self.focus_ring(p, path)
        p.setPen(t.on(t.accent) if self.selected else t.controls)
        p.setFont(self.font())
        align = Qt.AlignmentFlag.AlignHCenter if self.centered else Qt.AlignmentFlag.AlignLeft
        p.drawText(self.rect().adjusted(18, 0, -18, 0), align | Qt.AlignmentFlag.AlignVCenter, self.text())


class NavItem(Pressable):
    """Main menu entry; in cyberpunk a cut plate on a ruled line, with a hatched tab."""

    def __init__(self, theme, label, selected, on_click):
        super().__init__(theme, label, selected, on_click)
        self.setFont(theme.font(16, strong=True))
        self.setFixedHeight(48)
        self.setSizePolicy(QSizePolicy.Policy.Expanding, QSizePolicy.Policy.Fixed)

    def sizeHint(self):
        return QSize(220, 48)

    def paintEvent(self, _):
        t, p, w, h = self.theme, painter(self), self.width(), self.height()
        hover = 0.1 if self.underMouse() else 0
        if t.cyber:
            tab, cut = 20, 9
            r = QRectF(1, 1, w - tab - 1, h - 7)
            path = QPainterPath()
            path.addPolygon(QPolygonF([r.topLeft(), r.topRight(), QPointF(r.right(), r.bottom() - cut),
                                       QPointF(r.right() - cut, r.bottom()), r.bottomLeft()]))
            path.closeSubpath()
            p.fillPath(path, t.accent if self.selected else t.tone(hover))
            if not self.selected:
                p.strokePath(path, QPen(t.tone(0.3), 1))
            p.setPen(QPen(t.tone(0.45), 1))
            p.drawLine(QLineF(r.left(), h - 2, r.right() - cut, h - 2))
            p.setPen(QPen(t.controls, 2))
            p.drawLine(QLineF(r.left(), h - 2, r.left() + (48 if self.selected else 20), h - 2))
            p.save()
            p.setClipRect(QRectF(r.right() + 5, r.top(), tab, r.height()))
            p.setPen(QPen(t.tone(0.9 if self.selected else 0.25), 2.5))
            for y in range(1, h + tab, 7):
                p.drawLine(QLineF(r.right(), y + 5, w, y - 10))
            p.restore()
            box = r.adjusted(14, 0, -10, 0)
        else:
            path = t.panel(QRectF(self.rect()).adjusted(1.5, 1.5, -1.5, -1.5), 22)
            p.fillPath(path, t.accent if self.selected else t.tone(hover))
            box = QRectF(self.rect()).adjusted(20, 0, -20, 0)
        self.focus_ring(p, path)
        p.setPen(t.on(t.accent) if self.selected else t.controls)
        p.setFont(self.font())
        p.drawText(box, Qt.AlignmentFlag.AlignVCenter, self.text())


class Swatch(Pressable):
    """A color to pick; the chosen one has a ring around it."""

    def __init__(self, theme, name, color, selected, on_click):
        super().__init__(theme, name, selected, on_click)
        self.color = QColor(color)
        self.setToolTip(name.split(": ")[1])
        self.setFixedSize(48, 48)

    def paintEvent(self, _):
        t, p = self.theme, painter(self)
        path = t.panel(QRectF(7, 7, 34, 34), 6 if t.cyber else 17)
        p.fillPath(path, self.color)
        p.strokePath(path, QPen(t.tone(0.4), 1))
        ring = t.panel(QRectF(2, 2, 44, 44), 8 if t.cyber else 22)
        if self.selected:
            p.strokePath(ring, QPen(t.controls, 2))
        self.focus_ring(p, ring)


class Field(QLineEdit):
    def __init__(self, theme, value, name, on_done):
        super().__init__(value)
        self.theme = theme
        self.setAccessibleName(name)
        self.setFont(theme.font(15))
        self.setFixedSize(130, 48)
        self.setStyleSheet(f"background: transparent; border: none; padding: 0 16px; color: {theme.controls.name()};"
                           f"selection-background-color: {theme.accent.name()};"
                           f"selection-color: {theme.on(theme.accent).name()};")
        self.returnPressed.connect(lambda: on_done(self.text().strip()))

    def paintEvent(self, event):
        t, p = self.theme, painter(self)
        path = t.panel(QRectF(self.rect()).adjusted(1.5, 1.5, -1.5, -1.5), 8 if t.cyber else 22)
        p.strokePath(path, QPen(t.controls if self.hasFocus() else t.tone(0.45), 1))
        p.end()
        super().paintEvent(event)


class PadPreview(QWidget):
    """What the phone is doing right now. Sizes are hundredths of its height, as on the phone."""
    WIDTH = 178

    def __init__(self, theme):
        super().__init__()
        self.theme, self.layout_id, self.controls, self.live = theme, gr.XBOX, gr.NEUTRAL, False
        self.setMinimumHeight(200)
        self.setSizePolicy(QSizePolicy.Policy.Expanding, QSizePolicy.Policy.Expanding)
        self.setAccessibleName("Controller preview")

    def show_state(self, layout, controls, live):
        new = layout, tuple(controls), live
        if new != (self.layout_id, tuple(self.controls), self.live):
            self.layout_id, self.controls, self.live = new
            self.update()

    def paintEvent(self, _):
        t, p, w = self.theme, painter(self), self.WIDTH
        u = min(self.width() / w, self.height() / 100)
        p.translate((self.width() - w * u) / 2, (self.height() - 100 * u) / 2)
        p.scale(u, u)
        self.ink = t.controls if self.live else t.tone(0.45)
        buttons, lx, ly, rx, ry, lt, rt = self.controls
        xbox = self.layout_id == gr.XBOX

        if t.cyber:
            self.frame(p)
        else:
            p.fillPath(t.panel(QRectF(1, 1, w - 2, 98), 8), t.tone(0.06 if self.live else 0.03))

        for x, label, value in ((3, "LT" if xbox else "L2", lt), (w - 44, "RT" if xbox else "R2", rt)):
            self.plate(p, QRectF(x, 3, 41, 13), label, value / 255)
        for x, label, bit in ((3, "LB" if xbox else "L1", gr.LB), (w - 44, "RB" if xbox else "R1", gr.RB)):
            self.plate(p, QRectF(x, 18.5, 41, 9.5), label, bool(buttons & bit))

        outer, inner = (24, 50), (57 if xbox else 60, 76)
        stick, dpad = (outer, inner) if xbox else (inner, outer)
        self.stick(p, *stick, 17 if xbox else 15.5, lx, ly)
        self.stick(p, w - inner[0], 76, 15.5, rx, ry)
        self.dpad(p, *dpad, 20.5, buttons)

        faces = ((gr.A, 0, 1, "A"), (gr.B, 1, 0, "B"), (gr.X, -1, 0, "X"), (gr.Y, 0, -1, "Y"))
        for bit, dx, dy, name in faces:
            self.button(p, w - 25 + dx * 12.5, 50 + dy * 12.5, 8, buttons & bit, name if xbox else "ps" + name)
        self.button(p, 13, 86, 6, buttons & gr.L3, "L3")
        self.button(p, w - 13, 86, 6, buttons & gr.R3, "R3")
        mid, y = w / 2, 38 if xbox else 51
        if not xbox:
            self.plate(p, QRectF(mid - 21, 18.5, 42, 23.5), "TOUCHPAD" if t.cyber else "Touchpad",
                       bool(buttons & gr.TOUCHPAD), 3.2)
        self.button(p, mid - 16, y, 5.5, buttons & gr.BACK, "view" if xbox else "share")
        self.button(p, mid, y if xbox else 53, 7 if xbox else 6.5, buttons & gr.GUIDE, "home")
        self.button(p, mid + 16, y, 5.5, buttons & gr.START, "menu")

        if t.cyber:
            for name, a, b, row in (("L", lx, ly, 91), ("R", rx, ry, 95.5)):
                self.text(p, f"{name} {a * 100 // 32767:+04d} {b * 100 // 32767:+04d}", mid, row, 3.2, t.tone(0.42))

    def frame(self, p):
        t, w = self.theme, self.WIDTH
        for side in (-1, 1):
            def at(x, y):
                return QPointF(x if side < 0 else w - x, y)
            p.setPen(QPen(t.tone(0.42), 0.35))
            p.drawPolyline([at(45.5, 23), at(49, 23), at(53, 27), at(53, 52)])
            p.drawPolyline([at(6, 98), at(3, 98), at(1, 96), at(1, 72)])
            p.setPen(QPen(self.ink, 0.9))
            p.drawLine(at(1, 80), at(1, 90))
        p.save()
        p.setClipRect(QRectF(w / 2 - 9, 84, 18, 2.5))
        p.setPen(QPen(t.tone(0.42), 0.8))
        for i in range(12):
            p.drawLine(QLineF(w / 2 - 12 + i * 2, 86.5, w / 2 - 9.5 + i * 2, 84))
        p.restore()

    def text(self, p, text, x, y, size, color):
        p.save()
        p.translate(x, y)
        p.scale(size / 50, size / 50)  # fonts only come in whole pixels
        p.setFont(self.theme.font(50, strong=True))
        p.setPen(color)
        p.drawText(QRectF(-1000, -100, 2000, 200), Qt.AlignmentFlag.AlignCenter, text)
        p.restore()

    def surface(self, p, path, on, width=0.45):
        """Fills a control's shape, and returns the color to draw on it."""
        t = self.theme
        if t.cyber:
            p.fillPath(path, t.accent if on else t.background)
            p.strokePath(path, QPen(t.accent if on else self.ink, width))
        else:
            p.fillPath(path, t.accent if on else t.tone(0.26 if self.live else 0.14))
        return t.on(t.accent) if on else self.ink

    def plate(self, p, r, label, value, size=5):
        """[value] fills it from the outer edge, for triggers."""
        path = self.theme.panel(r, 3 if self.theme.cyber else 5)
        ink = self.surface(p, path, value == 1)
        if 0 < value < 1:
            p.save()
            p.setClipPath(path)
            width = r.width() * value
            p.fillRect(QRectF(r.left() if r.left() < self.WIDTH / 2 else r.right() - width, r.top(), width, r.height()),
                       self.theme.accent)
            # The label changes color where the fill covers it.
            self.text(p, label, r.center().x(), r.center().y(), 5, self.theme.on(self.theme.accent))
            p.restore()
            p.save()
            p.setClipRect(QRectF(r.left() + (width if r.left() < self.WIDTH / 2 else 0), r.top(), r.width() - width, r.height()))
            self.text(p, label, r.center().x(), r.center().y(), 5, ink)
            p.restore()
        else:
            self.text(p, label, r.center().x(), r.center().y(), size, ink)

    def button(self, p, x, y, r, on, glyph):
        path = QPainterPath()
        if self.theme.cyber:
            path.addPolygon(QPolygonF([QPointF(x + r * math.cos(a), y + r * math.sin(a)) for a in
                                       (math.pi / 8 + i * math.pi / 4 for i in range(8))]))
            path.closeSubpath()
        else:
            path.addEllipse(QPointF(x, y), r, r)
        ink = self.surface(p, path, bool(on), 0.7 if r == 8 else 0.45)
        s = r * 0.42
        p.setPen(QPen(ink, 0.8))
        p.setBrush(Qt.BrushStyle.NoBrush)

        def lines(*points):
            p.drawPolyline([QPointF(x + a * s, y + b * s) for a, b in points])

        match glyph:
            case "psA":
                lines((-1, -1), (1, 1))
                lines((-1, 1), (1, -1))
            case "psB":
                p.drawEllipse(QPointF(x, y), s * 1.1, s * 1.1)
            case "psX":
                p.drawRect(QRectF(x - s, y - s, 2 * s, 2 * s))
            case "psY":
                lines((0, -1.25), (1.15, 0.75), (-1.15, 0.75), (0, -1.25))
            case "view":
                p.drawRect(QRectF(x - s, y - s, s * 1.35, s * 1.35))
                lines((0.35, -0.35), (1, -0.35), (1, 1), (-0.35, 1), (-0.35, 0.35))
            case "menu":
                for row in (-0.7, 0, 0.7):
                    lines((-1, row), (1, row))
            case "share":
                lines((0, 0.3), (0, -1), (-0.5, -0.5))
                lines((0, -1), (0.5, -0.5))
                lines((-1, 0), (-1, 1), (1, 1), (1, 0))
            case "home":
                lines((0, -1.1), (1.1, -0.1), (0.75, -0.1), (0.75, 1), (-0.75, 1), (-0.75, -0.1), (-1.1, -0.1), (0, -1.1))
            case _:
                self.text(p, glyph, x, y, r * (1.05 if len(glyph) == 1 else 0.75), ink)

    def stick(self, p, x, y, r, dx, dy):
        t, moved = self.theme, dx or dy
        kx, ky = x + dx / 32768 * r * 0.43, y + dy / 32768 * r * 0.43
        if t.cyber:
            p.setBrush(Qt.BrushStyle.NoBrush)
            p.setPen(QPen(t.tone(0.2), 0.4))
            p.drawEllipse(QPointF(x, y), r, r)
            p.drawEllipse(QPointF(x, y), r * 0.8, r * 0.8)
            p.setPen(QPen(self.ink, 0.8))
            for i in range(4):
                p.drawArc(QRectF(x - r, y - r, 2 * r, 2 * r), int((25 + i * 90) * 16), 40 * 16)
            p.setPen(QPen(t.accent if moved else self.ink, 0.8))
            p.setBrush(t.accent if moved else t.background)
            p.drawEllipse(QPointF(kx, ky), r * 0.5, r * 0.5)
        else:
            p.setPen(Qt.PenStyle.NoPen)
            p.setBrush(t.tone(0.18 if self.live else 0.1))
            p.drawEllipse(QPointF(x, y), r, r)
            p.setBrush(t.accent if moved else t.tone(0.8 if self.live else 0.35))
            p.drawEllipse(QPointF(kx, ky), r * 0.56, r * 0.56)

    def dpad(self, p, x, y, r, buttons):
        w, long = r * 0.27, r * 0.8
        for bit, angle in ((gr.RIGHT, 0), (gr.DOWN, 90), (gr.LEFT, 180), (gr.UP, 270)):
            p.save()
            p.translate(x, y)
            p.rotate(angle)
            arm = self.theme.panel(QRectF(w * 1.15, -w, long - w * 0.7, 2 * w), r * 0.12)
            ink = self.surface(p, arm, bool(buttons & bit))
            tip = r * 0.78
            p.setPen(Qt.PenStyle.NoPen)
            p.setBrush(ink)
            p.drawPolygon([QPointF(tip, 0), QPointF(tip - w * 0.6, -w * 0.45), QPointF(tip - w * 0.6, w * 0.45)])
            p.restore()


class Sheet(QWidget):
    """The page next to the menu: open in cyberpunk, a rounded card in flat."""

    def __init__(self, theme):
        super().__init__()
        self.theme = theme

    def paintEvent(self, _):
        if not self.theme.cyber:
            painter(self).fillPath(self.theme.panel(QRectF(self.rect()), 22), self.theme.tone(0.08))


# The program

class Engine(threading.Thread):
    """Runs the receiver until stopped, or until something is wrong; then [error] says what."""

    def __init__(self):
        super().__init__(daemon=True)
        self.players, self.error, self.stopping = {}, None, False

    def run(self):
        try:
            receiver = gr.Receiver()
        except OSError as e:
            self.error = gr.PadError(f"Port {gr.PORT} is taken ({e.strerror}). Is the receiver already running?", "")
            return
        self.players = receiver.players
        try:
            while not self.stopping:
                receiver.step()
        except gr.PadError as e:
            self.error = e
        finally:
            receiver.close()

    def stop(self):
        self.stopping = True
        self.join(2)  # so that virtual controllers are unplugged


def own_address():
    """This PC's address on the network it is using. Nothing is sent."""
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
        try:
            probe.connect(("192.0.2.1", 9))
            return probe.getsockname()[0]
        except OSError:
            return None


def mac_may_type(ask=False):
    """Whether macOS lets this app press keys; [ask] shows the system's own prompt."""
    if sys.platform != "darwin":
        return True
    try:
        from ApplicationServices import AXIsProcessTrustedWithOptions, kAXTrustedCheckOptionPrompt
    except ImportError:
        return True  # can't tell
    return AXIsProcessTrustedWithOptions({kAXTrustedCheckOptionPrompt: ask})


class Window(QWidget):
    def __init__(self, settings):
        super().__init__()
        self.settings, self.section, self.chosen, self.message = settings, "Controller", None, ""
        self.process, self.may_type = None, mac_may_type()
        self.setWindowTitle("I/O Pad")
        self.resize(980, 600)
        self.setMinimumSize(760, 460)
        QHBoxLayout(self).setContentsMargins(24, 18, 24, 18)
        self.layout().setSpacing(28)
        self.engine = Engine()
        self.engine.start()
        self.shown = self.situation()
        self.render_all()
        self.timer = QTimer(self, interval=16)
        self.timer.timeout.connect(self.refresh)
        self.timer.start()
        if sys.platform == "darwin":
            self.permission_timer = QTimer(self, interval=1000)
            self.permission_timer.timeout.connect(self.check_permission)
            self.permission_timer.start()

    # State

    def situation(self):
        """Everything that changes which widgets are on screen, unlike the preview."""
        players = [(key, p.name, p.layout) for key, p in list(self.engine.players.items()) if p.layout is not None]
        return players, self.engine.error, self.may_type

    def check_permission(self):
        self.may_type = mac_may_type()

    def refresh(self):
        now = self.situation()
        if now != self.shown:
            self.shown = now
            if any(name.startswith("Wi-Fi") for _, name, _ in now[0]):
                self.settings["firewall"] = "open"
            if self.section == "Controller":
                self.render_all()
            self.status.setText(self.describe())
        if self.preview:
            player = self.engine.players.get(self.current())
            if player and player.layout is not None:
                self.preview.show_state(player.layout, player.controls, True)

    def current(self):
        keys = [key for key, _, _ in self.shown[0]]
        return self.chosen if self.chosen in keys else keys[0] if keys else None

    def describe(self):
        players, error, _ = self.shown
        if error:
            return "Needs your attention"
        return {0: "Waiting for a phone", 1: "1 phone connected"}.get(len(players), f"{len(players)} phones connected")

    def restart(self):
        self.engine.stop()
        self.message = ""
        self.engine = Engine()
        self.engine.start()
        self.refresh()

    def run_fix(self, program, args, on_success):
        """Runs a command that asks for the user's password by itself."""
        if self.process:
            return

        def done(code=-1, *_):
            self.process = None
            self.message = "" if code == 0 else "That didn't work, or was cancelled."
            if code == 0:
                on_success()
            self.render_all()

        self.process = QProcess(self)
        self.process.finished.connect(done)
        self.process.errorOccurred.connect(lambda e: done() if e == QProcess.ProcessError.FailedToStart else None)
        self.process.start(program, args)

    def closeEvent(self, event):
        self.timer.stop()
        self.hide()
        self.engine.stop()
        event.accept()

    # Pages, rebuilt from scratch when something changes

    def paintEvent(self, _):
        t, p = self.theme, painter(self)
        p.fillRect(self.rect(), t.background)
        if t.cyber:
            p.setPen(QPen(t.tone(0.05), 22))
            w, h = self.width(), self.height()
            for x in range(-h, w, 90):
                p.drawLine(x, h, x + h, 0)

    def render_all(self):
        self.theme = t = Theme(self.settings)
        while item := self.layout().takeAt(0):
            item.widget().hide()
            item.widget().deleteLater()

        nav = QWidget()
        nav.setFixedWidth(220)
        self.page = QVBoxLayout(nav)
        self.page.setContentsMargins(0, 0, 0, 0)
        self.page.setSpacing(0)
        self.label("I/O Pad", 24, strong=True)
        self.status = self.label(self.describe(), 13, 0.7)
        self.page.addSpacing(14)
        for name in ("Controller", "Connect", "Appearance"):
            self.page.addWidget(NavItem(t, name, name == self.section, lambda name=name: self.open(name)))
        self.page.addWidget(NavItem(t, "Exit", False, self.close))
        self.page.addStretch()
        self.layout().addWidget(nav)

        sheet = Sheet(t)
        self.page = QVBoxLayout(sheet)
        self.page.setSpacing(0)
        self.page.setContentsMargins(*((4, 4, 4, 4) if t.cyber else (22, 20, 22, 20)))
        self.preview = None
        {"Controller": self.controller, "Connect": self.connect_help, "Appearance": self.appearance}[self.section]()
        scroll = QScrollArea()
        scroll.setWidgetResizable(True)
        scroll.setFrameShape(QFrame.Shape.NoFrame)
        scroll.setHorizontalScrollBarPolicy(Qt.ScrollBarPolicy.ScrollBarAlwaysOff)
        scroll.setStyleSheet(
            "QScrollArea { background: transparent; }"
            "QScrollBar:vertical { background: transparent; width: 6px; }"
            f"QScrollBar::handle:vertical {{ background: {t.tone(0.4).name()}; min-height: 30px; }}"
            "QScrollBar::add-line, QScrollBar::sub-line { height: 0; }")
        scroll.setWidget(sheet)
        sheet.setAutoFillBackground(False)
        scroll.viewport().setAutoFillBackground(False)
        self.layout().addWidget(scroll, 1)
        self.update()

    def open(self, section):
        self.section, self.message = section, ""
        self.render_all()

    def controller(self):
        players, error, may_type = self.shown
        if error:
            self.heading("No virtual controller")
            self.note(str(error))
            fix = None
            if error.hint and sys.platform == "linux":
                self.note("You only need to do this once. Linux will ask for your password.")
                fix = "Allow controllers", "pkexec", ["sh", "-c", gr.ALLOW_UINPUT]
            elif error.hint and sys.platform == "win32" and (driver := self.windows_driver()):
                self.note("Install the driver, then try again. It's a one-time step.")
                fix = "Install the driver", "msiexec", ["/i", str(driver)]
            elif error.hint:
                self.note(error.hint)
            self.page.addSpacing(14)
            if fix:
                label, program, args = fix
                self.page.addWidget(Option(self.theme, label, True, lambda: self.run_fix(program, args, self.restart)))
                self.page.addSpacing(8)
            self.page.addWidget(Option(self.theme, "Try again", False, self.restart))
            self.show_message()
            self.page.addStretch()
            return

        if players:
            key = self.current()
            names = [f"{name}   {'PlayStation' if layout == gr.PLAYSTATION else 'Xbox'}" for _, name, layout in players]
            keys = [k for k, _, _ in players]
            if len(players) == 1:
                self.heading(names[0])
            else:
                self.heading("Phones")
                self.choices(names, keys.index(key), lambda i: self.choose(keys[i]))
                self.page.addSpacing(12)
        else:
            self.heading("Waiting for a phone")
            address = own_address()
            self.note(f"Open I/O on the phone and pick {socket.gethostname()}"
                      + (f"   {address}" if address else ". This PC isn't on a network yet."))
            self.page.addSpacing(12)

        self.preview = PadPreview(self.theme)
        self.page.addWidget(self.preview, 1)

        if sys.platform == "linux" and not players and self.settings["firewall"] == "ask" and gr.firewall_blocks():
            self.note("This PC's firewall is on. If the phone doesn't find the PC, let it through.")
            self.page.addSpacing(8)
            self.page.addWidget(Option(self.theme, "Allow I/O Pad in the firewall", False, lambda: self.run_fix(
                "pkexec", ["ufw", "allow", f"{gr.PORT}/udp"], self.firewall_opened)))
        if sys.platform == "darwin":
            self.note("On a Mac this plays as keyboard and mouse. Use Bluetooth for a real controller.")
            if not may_type:
                self.page.addSpacing(8)
                self.page.addWidget(Option(self.theme, "Let I/O Pad press keys", True, lambda: mac_may_type(ask=True)))
        self.show_message()

    @staticmethod
    def windows_driver():
        package = importlib.util.find_spec("vgamepad")
        driver = package and Path(package.origin).parent / "win/vigem/install/x64/ViGEmBusSetup_x64.msi"
        return driver if driver and driver.exists() else None

    def firewall_opened(self):
        self.settings["firewall"] = "open"

    def choose(self, key):
        self.chosen = key
        self.render_all()

    def connect_help(self):
        self.heading("Wi-Fi or hotspot")
        self.note("Put the phone and this PC on the same Wi-Fi, or connect this PC to the phone's hotspot. "
                  "In the phone app choose Connect, Wi-Fi, then pick this PC:")
        self.note(f"{socket.gethostname()}   {own_address() or 'not on a network'}", strong=True)
        self.heading("USB")
        self.note("1.  Turn on USB debugging in the phone's developer options.")
        self.note("2.  Plug in the phone and accept the prompt on it.")
        self.note("3.  In the phone app choose Connect, USB.")
        if not gr.find_adb():
            self.note("This PC doesn't have adb, which USB needs. Install Android platform-tools, then reopen this app.",
                      strong=True)
        self.heading("Bluetooth")
        self.note("Doesn't need this app. If the phone is already paired with this PC, remove that pairing on both first. "
                  "Then choose Connect, Bluetooth in the phone app, make the phone visible, and add it in this PC's "
                  "Bluetooth settings. Games see a generic gamepad.")
        self.heading("Safety")
        self.note("While this app is open, any device on the network can send it controller input. "
                  "Close it on networks you don't trust.")
        self.page.addStretch()

    def appearance(self):
        self.heading("Style")
        self.choices(["Cyberpunk", "Flat"], int(self.settings["skin"] == "flat"),
                     lambda i: self.change("skin", ("cyberpunk", "flat")[i]))
        self.colors("Background", BACKGROUNDS, "background")
        self.colors("Controls", INKS, "controls")
        self.colors("Pressed", INKS, "accent")
        self.page.addSpacing(18)
        self.page.addWidget(Option(self.theme, "Reset to black and white", False, self.reset_colors))
        self.page.addStretch()

    def change(self, key, value):
        self.settings[key] = value
        self.render_all()

    def reset_colors(self):
        for key in ("background", "controls", "accent"):
            self.settings[key] = DEFAULTS[key]
        self.render_all()

    def pick_color(self, key, color):
        if not re.fullmatch("#?[0-9a-fA-F]{6}", color):
            return QToolTip.showText(QCursor.pos(), "Use a color like #FF8A1F")
        color = "#" + color.removeprefix("#").upper()
        if key == "background":
            # Keep the controls visible, so that going from dark to light takes one click.
            readable = max("#000000", "#FFFFFF", key=lambda c: contrast(c, color))
            for ink in ("controls", "accent"):
                if contrast(self.settings[ink], color) < MIN_CONTRAST:
                    self.settings[ink] = readable
        elif contrast(color, self.settings["background"]) < MIN_CONTRAST:
            return QToolTip.showText(QCursor.pos(), "Too close to the background color")
        self.change(key, color)

    # Adding to the page

    def label(self, body, size, tone=1.0, strong=False):
        label = QLabel(body)
        label.setTextFormat(Qt.TextFormat.PlainText)
        label.setWordWrap(True)
        label.setFont(self.theme.font(size, strong))
        label.setStyleSheet(f"color: {self.theme.tone(tone).name()};")
        self.page.addWidget(label)
        return label

    def heading(self, title):
        if self.page.count():
            self.page.addSpacing(18)
        self.label(title, 16, strong=True)
        self.page.addSpacing(6)

    def note(self, body, strong=False):
        self.page.addSpacing(6)
        self.label(body, 14, 1.0 if strong else 0.75, strong)

    def show_message(self):
        if self.message:
            self.note(self.message, strong=True)

    def row(self, spacing):
        row = QHBoxLayout()
        row.setSpacing(spacing)
        self.page.addLayout(row)
        return row

    def choices(self, labels, selected, on_pick):
        row = self.row(8)
        for i, label in enumerate(labels):
            row.addWidget(Option(self.theme, label, i == selected, lambda i=i: on_pick(i), centered=True), 1)

    def colors(self, title, presets, key):
        self.heading(title)
        row, current = self.row(0), self.settings[key]
        for name, color in presets.items():
            row.addWidget(Swatch(self.theme, f"{title}: {name}", color, color == current,
                                 lambda color=color: self.pick_color(key, color)))
        row.addSpacing(10)
        row.addWidget(Field(self.theme, current, f"{title} color code", lambda text: self.pick_color(key, text)))
        row.addStretch()


def main():
    if BUNDLE and sys.platform == "linux":
        # The bundle's libraries are for this program only, not for adb and pkexec.
        original = os.environ.pop("LD_LIBRARY_PATH_ORIG", None)
        os.environ.pop("LD_LIBRARY_PATH", None)
        if original:
            os.environ["LD_LIBRARY_PATH"] = original
    app = QApplication(sys.argv)
    app.setApplicationName("I/O Pad")
    app.setWindowIcon(QIcon(str(ICON)))
    if sys.platform == "darwin":
        gr.MacPad.open_devices()
    threading.Thread(target=gr.keep_usb_open, daemon=True).start()
    window = Window(Settings(QSettings("Gamepad", "Gamepad")))
    window.show()
    sys.exit(app.exec())


if __name__ == "__main__":
    main()
