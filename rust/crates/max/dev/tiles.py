#!/usr/bin/env python3
"""Draws the covers of the built-in collections and writes them to ui/tiles.txt, one `id<TAB>svg` a line.

    python3 dev/tiles.py BuiltInFolderArt.kt

The colours and motifs are the phone app's own (`BuiltInFolderArt.kt`), so both apps show the same covers.
"""
import math
import pathlib
import re
import sys

SOURCE = pathlib.Path(sys.argv[1]).read_text()
ARTS = re.findall(r'"([\w-]+)" to art\(0xFF(\w{6}), 0xFF(\w{6}), 0xFF(\w{6}), Motif\.(\w+)\)', SOURCE)
SHAPES = {"genre": (300, 450), "franchise": (300, 450), "decade": (400, 400)}
DEFAULT = (536, 302)


def n(value):
    return f"{value:.1f}".rstrip("0").rstrip(".")


def lerp(a, b, share):
    parts = [(int(a[i:i + 2], 16), int(b[i:i + 2], 16)) for i in (0, 2, 4)]
    return "".join(f"{round(x + (y - x) * share):02X}" for x, y in parts)


class Tile:
    def __init__(self, size, deep, mid, light):
        self.w, self.h = size
        self.m = min(size)
        self.deep, self.mid, self.light = deep, mid, light
        self.defs, self.body = [], []

    def at(self, x, y):
        return self.w * x, self.h * y

    def add(self, tag):
        self.body.append(tag)

    def paint(self, colour, alpha=1.0):
        return f'fill="#{colour}"' + (f' fill-opacity="{alpha:.2f}"' if alpha < 1 else "")

    def circle(self, colour, r, centre, alpha=1.0):
        self.add(f'<circle cx="{n(centre[0])}" cy="{n(centre[1])}" r="{n(r)}" {self.paint(colour, alpha)}/>')

    def shape(self, colour, points, alpha=1.0):
        self.add(f'<path d="M{"L".join(f"{n(x)} {n(y)}" for x, y in points)}Z" {self.paint(colour, alpha)}/>')

    def line(self, colour, a, b, width, alpha=1.0, cap="butt"):
        self.add(f'<path d="M{n(a[0])} {n(a[1])}L{n(b[0])} {n(b[1])}" stroke="#{colour}" stroke-width="{n(width)}" stroke-opacity="{alpha:.2f}" stroke-linecap="{cap}"/>')

    def rect(self, fill, x, y, w, h):
        self.add(f'<rect x="{n(x)}" y="{n(y)}" width="{n(w)}" height="{n(h)}" {fill}/>')

    def gradient(self, stops, a=None, b=None, centre=None, r=None):
        name = f"g{len(self.defs)}"
        inside = "".join(f'<stop offset="{at}" stop-color="#{c}" stop-opacity="{o}"/>' for at, c, o in stops)
        if centre:
            self.defs.append(f'<radialGradient id="{name}" gradientUnits="userSpaceOnUse" cx="{n(centre[0])}" cy="{n(centre[1])}" r="{n(r)}">{inside}</radialGradient>')
        else:
            self.defs.append(f'<linearGradient id="{name}" gradientUnits="userSpaceOnUse" x1="{n(a[0])}" y1="{n(a[1])}" x2="{n(b[0])}" y2="{n(b[1])}">{inside}</linearGradient>')
        return f'fill="url(#{name})"'

    def glow(self, r, centre, alpha=1.0):
        fill = self.gradient([(0, self.light, alpha), (1, self.light, 0)], centre=centre, r=r)
        self.add(f'<circle cx="{n(centre[0])}" cy="{n(centre[1])}" r="{n(r)}" {fill}/>')

    def stars(self, colour, count):
        for i in range(count):
            x, y = (i * 0.618034 + 0.13) % 1, (i * 0.381966 * 1.7 + 0.07) % 0.7
            self.circle(colour, self.m * (0.006 + 0.005 * (i % 3)), self.at(x, y), 0.35 + 0.5 * ((i * 7) % 5) / 5)

    # The motifs

    def burst(self):
        c, reach, r = self.at(0.62, 0.36), max(self.w, self.h) * 1.4, self.m
        turn = lambda angle, far: (c[0] + math.cos(angle) * far, c[1] + math.sin(angle) * far)
        for i in range(14):
            a = 2 * math.pi * i / 14
            self.shape(self.light, [c, turn(a, reach), turn(a + math.pi / 14, reach)], 0.26)
        self.shape(self.light, [turn(math.pi * i / 12 + 0.2, r * (0.34 if i % 2 == 0 else 0.2)) for i in range(24)])
        self.circle(self.mid, r * 0.11, c)

    def peaks(self):
        a = self.at
        self.circle(self.light, self.m * 0.17, a(0.68, 0.27))
        self.shape(self.light, [a(-0.2, 1), a(0.2, 0.42), a(0.42, 0.62), a(0.74, 0.36), a(1.2, 0.8), a(1.2, 1)], 0.35)
        self.shape(self.mid, [a(-0.2, 1.1), a(0.02, 0.7), a(0.4, 0.46), a(0.78, 0.78), a(1.2, 0.6), a(1.2, 1.1)], 0.95)
        self.shape("FFFFFF", [a(0.4, 0.46), a(0.27, 0.542), a(0.36, 0.56), a(0.42, 0.53), a(0.5, 0.544)], 0.75)
        self.shape(self.deep, [a(-0.2, 1.2), a(-0.2, 0.8), a(0.22, 0.7), a(0.6, 0.9), a(1.2, 0.74), a(1.2, 1.2)])

    def bubbles(self):
        r = self.m
        for colour, size, x, y, alpha in [(self.deep, 0.42, 0.12, 0.2, 0.5), (self.light, 0.27, 0.66, 0.3, 1), (self.mid, 0.2, 0.44, 0.46, 0.75), ("FFFFFF", 0.07, 0.3, 0.22, 0.85), (self.light, 0.11, 0.9, 0.56, 0.6), ("FFFFFF", 0.05, 0.58, 0.21, 0.35)]:
            self.circle(colour, r * size, self.at(x, y), alpha)

    def arcs(self):
        for i, (colour, alpha) in enumerate([(self.light, 1), (self.mid, 1), (self.deep, 1), (self.light, 0.85)]):
            self.circle(colour, self.m * (0.62 - i * 0.14), self.at(0.5, 0.56), alpha)
        self.circle("FFFFFF", self.m * 0.08, self.at(0.5, 0.56))

    def blinds(self):
        self.glow(self.m * 0.75, self.at(0.72, 0.28), 0.9)
        slat = self.h * 0.055
        self.add(f'<g transform="rotate(-14 {n(self.w / 2)} {n(self.h / 2)})">')
        for i in range(14):
            self.rect(self.paint(self.deep), -self.w * 0.5, slat * 2 * i - self.h * 0.15, self.w * 2, slat)
        self.add("</g>")

    def lens(self):
        r, c = self.m, self.at(0.58, 0.36)
        for colour, size in [(self.light, 0.4), (self.deep, 0.35), (self.mid, 0.27), (self.deep, 0.18)]:
            self.circle(colour, r * size, c)
        self.circle(self.light, r * 0.06, (c[0] - r * 0.07, c[1] - r * 0.07))

    def curtain(self):
        width = self.w / 7
        for i in range(7):
            left = i * width
            fill = self.gradient([(0, self.deep, 1), (0.25, self.mid, 1), (0.5, lerp(self.mid, self.light, 0.5), 1), (0.75, self.mid, 1), (1, self.deep, 1)], (left, 0), (left + width, 0))
            self.rect(fill, left, 0, width + 1, self.h)
        self.glow(self.m * 0.5, self.at(0.5, 0.42), 0.65)

    def moon(self):
        self.stars(self.light, 22)
        r, c = self.m * 0.27, self.at(0.6, 0.32)
        self.glow(r * 2.1, c, 0.35)
        self.defs.append(f'<mask id="bite"><rect width="100%" height="100%" fill="#fff"/><circle cx="{n(c[0] - r * 0.5)}" cy="{n(c[1] - r * 0.22)}" r="{n(r * 0.86)}" fill="#000"/></mask>')
        self.add(f'<circle cx="{n(c[0])}" cy="{n(c[1])}" r="{n(r)}" fill="#{self.light}" mask="url(#bite)"/>')
        for colour, x, y, w, alpha in [(self.mid, -0.3, 0.66, 1, 0.8), (self.deep, 0.2, 0.72, 1.2, 1)]:
            self.add(f'<ellipse cx="{n(self.w * (x + w / 2))}" cy="{n(self.h * (y + 0.25))}" rx="{n(self.w * w / 2)}" ry="{n(self.h * 0.25)}" {self.paint(colour, alpha)}/>')

    def forest(self):
        self.circle(self.light, self.m * 0.24, self.at(0.56, 0.34))
        for layer in range(3):
            colour, count = lerp(self.mid, self.deep, 0.35 + layer * 0.32), 5 - layer
            for i in range(count + 2):
                x, top, half = (i - 0.5 + layer * 0.3) / count, 0.38 + layer * 0.12 + 0.07 * ((i * 3 + layer) % 3), 0.11 + layer * 0.03
                self.shape(colour, [self.at(x, top), self.at(x + half, 1.1), self.at(x - half, 1.1)])

    def keyhole(self):
        r, (x, y) = self.m, self.at(0.55, 0.33)
        self.add(f'<circle cx="{n(x)}" cy="{n(y)}" r="{n(r * 0.44)}" fill="#{self.mid}" stroke="#{self.light}" stroke-width="{n(r * 0.025)}"/>')
        self.circle(self.light, r * 0.15, (x, y))
        self.shape(self.light, [(x - r * 0.06, y + r * 0.08), (x + r * 0.06, y + r * 0.08), (x + r * 0.13, y + r * 0.34), (x - r * 0.13, y + r * 0.34)])

    def hearts(self):
        r, (x, y) = self.m * 0.27, self.at(0.5, 0.36)
        self.circle(self.light, r, (x - r * 0.5, y))
        self.circle(self.mid, r, (x + r * 0.5, y))
        tall = r * math.sqrt(0.75)
        self.add(f'<path d="M{n(x)} {n(y - tall)}A{n(r)} {n(r)} 0 0 1 {n(x)} {n(y + tall)}A{n(r)} {n(r)} 0 0 1 {n(x)} {n(y - tall)}Z" fill="#fff"/>')

    def planet(self):
        self.stars(self.light, 26)
        r, (x, y) = self.m * 0.25, self.at(0.56, 0.35)
        rx, ry = r * 1.75, r * 0.475
        ring = lambda sweep, alpha: self.add(f'<path d="M{n(x - rx)} {n(y)}A{n(rx)} {n(ry)} 0 0 {sweep} {n(x + rx)} {n(y)}" fill="none" stroke="#{self.light}" stroke-opacity="{alpha}" stroke-width="{n(r * 0.13)}"/>')
        self.add(f'<g transform="rotate(-18 {n(x)} {n(y)})">')
        ring(1, 0.7)
        fill = self.gradient([(0, self.light, 1), (0.5, self.mid, 1), (1, self.deep, 1)], (x - r, y - r), (x + r, y + r))
        self.add(f'<circle cx="{n(x)}" cy="{n(y)}" r="{n(r)}" {fill}/>')
        ring(0, 1)
        self.add("</g>")

    def spiral(self):
        r, (x, y) = self.m, self.at(0.55, 0.36)
        points = [(x + math.cos(t * 9 * math.pi) * r * 0.62 * t, y + math.sin(t * 9 * math.pi) * r * 0.62 * t) for t in (i / 150 for i in range(151))]
        self.add(f'<path d="M{"L".join(f"{n(a)} {n(b)}" for a, b in points)}" fill="none" stroke="#{self.light}" stroke-opacity="0.9" stroke-width="{n(r * 0.045)}" stroke-linecap="round" stroke-linejoin="round"/>')

    def mesas(self):
        a = self.at
        self.circle(self.light, self.m * 0.25, a(0.42, 0.36))
        self.shape(self.mid, [a(0.5, 1.1), a(0.58, 0.5), a(0.62, 0.46), a(0.86, 0.46), a(0.9, 0.52), a(1.05, 1.1)])
        self.shape(self.mid, [a(-0.2, 1.1), a(-0.2, 0.6), a(0.12, 0.6), a(0.2, 1.1)], 0.85)
        self.shape(self.deep, [a(-0.2, 1.2), a(-0.2, 0.78), a(0.3, 0.7), a(0.7, 0.76), a(1.2, 0.68), a(1.2, 1.2)])

    def rain(self):
        for column in range(11):
            depth = (column * 5) % 3
            for row in range(5):
                x, y = (column + 0.5) / 11, row * 0.24 + (column * 0.37) % 0.24 - 0.06
                self.line(self.light, self.at(x, y), self.at(x, y + 0.07 + depth * 0.035), self.m * (0.01 + depth * 0.008), 0.25 + depth * 0.3, "round")

    def pages(self):
        w, h, (x, y) = self.m * 0.42, self.m * 0.56, self.at(0.6, 0.38)
        for i, (colour, angle) in enumerate([(self.deep, 16), (self.mid, 4), (self.light, -9)]):
            self.add(f'<g transform="rotate({angle} {n(x)} {n(y)})">')
            self.rect(self.paint(colour), x - w / 2, y - h / 2, w, h)
            if i == 2:
                for row in range(4):
                    self.rect(self.paint(self.mid, 0.55), x - w * 0.34, y - h * 0.3 + row * h * 0.16, w * (0.4 if row == 3 else 0.68), h * 0.05)
            self.add("</g>")

    def stripes(self):
        band = max(self.w, self.h) * 0.11
        self.add(f'<g transform="rotate(-32 {n(self.w / 2)} {n(self.h / 2)})">')
        for i, (colour, alpha) in enumerate([(self.light, 1), (self.mid, 1), ("FFFFFF", 0.85), (self.deep, 1), (self.light, 0.6)]):
            self.rect(self.paint(colour, alpha), -self.w, self.h * 0.16 + i * band, self.w * 3, band * 0.72)
        self.add("</g>")

    def grid(self):
        horizon, r = 0.56, self.m * 0.27
        x, y = self.at(0.5, horizon - 0.14)
        fill = self.gradient([(0, self.light, 1), (1, self.mid, 1)], (x, y - r), (x, y + r))
        self.add(f'<circle cx="{n(x)}" cy="{n(y)}" r="{n(r)}" {fill}/>')
        self.rect(self.paint(self.deep), 0, self.h * horizon, self.w, self.h)
        for i in range(-7, 8):
            self.line(self.light, (self.w * (0.5 + i * 0.035), self.h * horizon), self.at(0.5 + i * 0.3, 1.1), self.m * 0.008, 0.75)
        for i in range(6):
            level = self.h * (horizon + 0.5 * (i / 5) ** 2)
            self.line(self.light, (0, level), (self.w, level), self.m * 0.008, 0.75)

    def beam(self):
        lamp, end, spread = self.at(0.08, 0.16), self.at(0.98, 0.62), self.m * 0.42
        fill = self.gradient([(0, self.light, 1), (1, self.light, 0.12)], lamp, end)
        self.add(f'<path d="M{n(lamp[0])} {n(lamp[1])}L{n(end[0])} {n(end[1] - spread)}L{n(end[0] - spread * 0.5)} {n(end[1] + spread)}Z" {fill}/>')
        self.circle(self.light, self.m * 0.075, lamp)
        self.stars(self.light, 9)

    def road(self):
        top, foot = self.at(0.56, 0.34), self.at(0.5, 1.1)
        self.glow(self.m * 0.6, top)
        self.shape(self.deep, [self.at(-0.3, 1.1), (top[0] - self.w * 0.02, top[1]), (top[0] + self.w * 0.02, top[1]), self.at(1.3, 1.1)])
        along = lambda t: (top[0] + (foot[0] - top[0]) * t, top[1] + (foot[1] - top[1]) * t)
        for i in range(4):
            start = 0.12 + i * 0.22
            self.line(self.light, along(start), along(start + 0.05 + i * 0.03), self.m * (0.008 + i * 0.011))

    def tree(self):
        self.stars("FFFFFF", 26)
        u, (x, y) = self.m, self.at(0.62, 0.16)
        for layer in range(3):
            top, half = y + u * 0.17 * layer, u * (0.17 + 0.085 * layer)
            self.shape(lerp(self.mid, "FFFFFF", 0.42 - 0.1 * layer), [(x, top), (x + half, top + u * 0.3), (x - half, top + u * 0.3)])
        for i, (dx, dy) in enumerate([(-0.07, 0.22), (0.08, 0.3), (-0.13, 0.42), (0.03, 0.5), (0.17, 0.54)]):
            self.circle(self.light if i % 2 == 0 else "FFFFFF", u * 0.022, (x + u * dx, y + u * dy))
        self.circle("FFFFFF", u * 0.1, (x, y), 0.25)
        self.circle("FFE08A", u * 0.04, (x, y))

    def snow(self):
        self.stars(self.light, 30)
        for x, y, radius in [(0.68, 0.36, 0.27), (0.3, 0.3, 0.13), (0.92, 0.74, 0.12)]:
            (cx, cy), r = self.at(x, y), self.m * radius
            for arm in range(6):
                angle = math.pi / 3 * arm
                go = lambda a, far, start=(cx, cy): (start[0] + math.cos(a) * far, start[1] + math.sin(a) * far)
                self.line(self.light, (cx, cy), go(angle, r), r * 0.09, 1, "round")
                for side in (-1, 1):
                    start = go(angle, r * 0.58)
                    self.line(self.light, start, go(angle + side * math.pi / 4, r * 0.3, start), r * 0.07, 1, "round")

    def svg(self, motif):
        self.rect(self.gradient([(0, self.mid, 1), (1, self.deep, 1)], self.at(0.2, 0), self.at(0.8, 1)), 0, 0, self.w, self.h)
        getattr(self, motif.lower())()
        dark = lerp("000000", self.deep, 0.35)
        self.rect(self.gradient([(0.42, dark, 0), (1, dark, 0.88)], (0, 0), (0, self.h)), 0, 0, self.w, self.h)
        size = f'width="{self.w}" height="{self.h}"'
        return f'<svg xmlns="http://www.w3.org/2000/svg" {size} viewBox="0 0 {self.w} {self.h}"><defs>{"".join(self.defs)}</defs>{"".join(self.body)}</svg>'


lines = [f"{name}\t{Tile(SHAPES.get(name.split('-')[0], DEFAULT), deep, mid, light).svg(motif)}\n" for name, deep, mid, light, motif in ARTS]
(pathlib.Path(__file__).parent.parent / "ui/tiles.txt").write_text("".join(lines))
print(len(lines), "covers")
