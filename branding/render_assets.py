#!/usr/bin/env python3
"""Renders the Nuvio Fold brand assets used by the Android and Compose apps.

Run from the repository root:  python3 branding/render_assets.py
Tested with cairosvg 2.9.1 and Pillow 13.0.0 (other libcairo builds may differ by a few bytes).

nuvio_fold_mark.svg is the only hand-edited mark. This script regenerates from it:
  - nuvio_fold_mark_monochrome.svg, nuvio_fold_icon.svg and the mark inside
    nuvio_fold_wordmark.svg (the wordmark's lettering paths are kept as they are);
  - for every colourway in PALETTES: launcher icons, system splash logo, in-app icon,
    wordmark and launch animation (splash*.json, built by splash_lottie.py).
"""
import colorsys
import io
import re
import textwrap
from pathlib import Path

from cairosvg import svg2png
from PIL import Image, ImageDraw

import splash_lottie

ROOT = Path(__file__).resolve().parent.parent
BRANDING = ROOT / "branding"
ANDROID_RES = ROOT / "composeApp/src/androidMain/res"
COMPOSE_RES = ROOT / "composeApp/src/commonMain/composeResources"
COMPOSE_DRAWABLE = COMPOSE_RES / "drawable"

BACKGROUND = "#0B0B14"
DENSITIES = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}

# Mark geometry in its own SVG units: visual centre and full height (hinge included).
MARK_CENTER = (272, 227)
MARK_HEIGHT = 350
MARK_VIEWBOX = (86, 41, 372)  # x, y, side of the square viewBox in nuvio_fold_mark.svg

# Colourway: left-half gradient stops (top-left → bottom-right) and accent (wordmark "Fold",
# hinge glow). The right half is the left half in shadow, except for the hand-tuned original.
# The alternates follow the hues of upstream Nuvio's alternate icons.
ORIGINAL_RIGHT = ("#2A9FD6", "#4646CF", "#8331D2")
PALETTES = {
    "original": (("#46E0F5", "#5A6AF2", "#B24CF6"), "#8FE9FA"),
    "arctic_blue": (("#50E8FF", "#3D8FF4", "#4A5CEE"), "#9BEFFF"),
    "emerald": (("#85FF93", "#2FD374", "#12A88C"), "#A6FFB2"),
    "rose_gold": (("#D659FF", "#EF79A4", "#FFA27A"), "#FFB8C8"),
    "copper": (("#F6B45F", "#D77C47", "#B24A2C"), "#FFD09A"),
    "graphite": (("#FFFFFF", "#BDBDBD", "#7A7A7A"), "#E6E6E6"),
    "gold": (("#FFEFA2", "#FFD14A", "#E0A42A"), "#FFE38A"),
}


def shade(hex_color):
    """Right-half tone: darker and a little more saturated, like the original mark."""
    r, g, b = (int(hex_color[i:i + 2], 16) / 255 for i in (1, 3, 5))
    h, l, s = colorsys.rgb_to_hls(r, g, b)
    r, g, b = colorsys.hls_to_rgb(h, l * 0.78, min(1.0, s * 1.1))
    return "#{:02X}{:02X}{:02X}".format(*(round(c * 255) for c in (r, g, b)))


def colors(name):
    left, accent = PALETTES[name]
    right = ORIGINAL_RIGHT if name == "original" else tuple(shade(c) for c in left)
    return left, right, accent


def mark_content(name="original"):
    """Inner SVG of the mark, recoloured to a palette."""
    svg = (BRANDING / "nuvio_fold_mark.svg").read_text()
    content = re.search(r"<svg[^>]*>\n(.*)</svg>", svg, re.S).group(1)
    left, right, _ = colors(name)
    original_left, original_right, _ = colors("original")
    for old, new in zip(original_left + original_right, left + right):
        content = content.replace(f'stop-color="{old}"', f'stop-color="{new}"')
    return content


def monochrome_content():
    content = mark_content()
    content = re.sub(r"\s*<linearGradient.*?</linearGradient>", "", content, flags=re.S)
    content = re.sub(r'\n\s*<rect x="259"[^>]*/>', "", content)
    return re.sub(r'fill="url\(#nf-(left|right)\)"', 'fill="#FFFFFF"', content)


def place_mark(content, canvas, height, x=None, y=None):
    """Nested <svg> that draws the mark `height` units tall, centred at (x, y) (canvas centre by default)."""
    scale = height / MARK_HEIGHT
    vx, vy, side = MARK_VIEWBOX
    cx = canvas / 2 if x is None else x
    cy = canvas / 2 if y is None else y
    left = cx - (MARK_CENTER[0] - vx) * scale
    top = cy - (MARK_CENTER[1] - vy) * scale
    return (
        f'<svg x="{left:.3f}" y="{top:.3f}" width="{side * scale:.3f}" height="{side * scale:.3f}" '
        f'viewBox="{vx} {vy} {side} {side}">\n{textwrap.indent(content, "  ")}  </svg>'
    )


def svg_document(width, height, body, comment=""):
    comment = f"\n  <!-- {comment} -->" if comment else ""
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" '
        f'viewBox="0 0 {width} {height}" width="{width}" height="{height}">{comment}\n  {body}\n</svg>\n'
    )


def render_svg(svg, width=None, height=None):
    png = svg2png(bytestring=svg.encode(), output_width=width, output_height=height)
    return Image.open(io.BytesIO(png)).convert("RGBA")


def render_mark(content, canvas, height, background=None):
    canvas = round(canvas)
    backdrop = f'<rect width="100%" height="100%" fill="{background}"/>' if background else ""
    return render_svg(svg_document(canvas, canvas, backdrop + place_mark(content, canvas, height)))


# Wordmark: mark on the left, then "Nuvio" (name) and "Fold" (accent) lettering paths.
WORDMARK_SIZE = (1085, 344)
WORDMARK_MARK = (119.91, 172, 344)  # centre x, centre y, mark height
WORDMARK_COMMENT = "Nuvio Fold wordmark. Text is outlined Inter Display (Bold / Medium), SIL OFL 1.1."


def wordmark_letters():
    svg = (BRANDING / "nuvio_fold_wordmark.svg").read_text()
    lettering = svg.rsplit("</svg>", 2)[-2]  # after the nested mark
    return re.findall(r'<path[^>]*\sd="([^"]+)"', lettering)


def wordmark_svg(letters, mark, name_fill, accent_fill):
    x, y, height = WORDMARK_MARK
    name, accent = letters
    body = (
        f"{place_mark(mark, 0, height, x, y)}\n"
        f'  <path fill="{name_fill}" d="{name}"/>\n'
        f'  <path fill="{accent_fill}" d="{accent}"/>'
    )
    return svg_document(*WORDMARK_SIZE, body, WORDMARK_COMMENT)


def circle_crop(image):
    mask = Image.new("L", (image.width * 4, image.height * 4), 0)
    ImageDraw.Draw(mask).ellipse((0, 0, mask.width - 1, mask.height - 1), fill=255)
    image.putalpha(mask.resize(image.size, Image.LANCZOS))
    return image


def save(image, path):
    if path.suffix == ".webp":
        image.save(path, lossless=True, quality=100, method=6)
    else:
        image.save(path, optimize=True)
    print("wrote", path.relative_to(ROOT), image.size)


def write_text(path, text):
    path.write_text(text)
    print("wrote", path.relative_to(ROOT))


def render_colourway(name, letters):
    suffix = "" if name == "original" else f"_{name}"
    mark = mark_content(name)
    left, right, accent = colors(name)

    for density, d in DENSITIES.items():
        folder = ANDROID_RES / f"mipmap-{density}"
        # Adaptive foreground: 108dp canvas, mark kept inside the 66dp safe zone.
        save(render_mark(mark, 108 * d, 52 * d), folder / f"ic_launcher{suffix}_foreground.webp")
        # Legacy (pre-API 26) icon: 48dp full-bleed square.
        legacy = render_mark(mark, 48 * d, 29 * d, BACKGROUND)
        save(legacy.convert("RGB"), folder / f"ic_launcher{suffix}.webp")
        if name == "original":
            save(circle_crop(legacy), folder / "ic_launcher_round.webp")
            save(render_mark(monochrome_content(), 108 * d, 52 * d), folder / "ic_launcher_monochrome.webp")

    save(render_mark(mark, 770, 428), ANDROID_RES / f"drawable-nodpi/ic_splash_logo{suffix}.webp")
    save(render_mark(mark, 256, 154, BACKGROUND).convert("RGB"), COMPOSE_DRAWABLE / f"app_icon_{name}.png")
    wordmark = render_svg(wordmark_svg(letters, mark, "#FFFFFF", accent), *WORDMARK_SIZE)
    save(wordmark, COMPOSE_DRAWABLE / f"app_logo_wordmark_{name}.png")
    write_text(COMPOSE_RES / f"files/splash{suffix}.json", splash_lottie.dumps(left, right, accent))
    return wordmark


def main():
    letters = wordmark_letters()
    mark = mark_content()

    write_text(BRANDING / "nuvio_fold_mark_monochrome.svg",
               svg_document(512, 512, place_mark(monochrome_content(), 512, 512 * MARK_HEIGHT / 372),
                            "Nuvio Fold mark, monochrome (themed icons). Generated by render_assets.py."))
    write_text(BRANDING / "nuvio_fold_icon.svg",
               svg_document(512, 512, f'<rect width="512" height="512" rx="112" fill="{BACKGROUND}"/>\n  '
                            + place_mark(mark, 512, 340),
                            "Nuvio Fold app icon (store / marketing). Generated by render_assets.py."))
    write_text(BRANDING / "nuvio_fold_wordmark.svg", wordmark_svg(letters, mark, "#FFFFFF", "#8FE9FA"))

    for name in PALETTES:
        wordmark = render_colourway(name, letters)
        if name == "original":
            save(render_mark(mark, 588, 428), COMPOSE_DRAWABLE / "launch_symbol.png")
            save(wordmark, COMPOSE_DRAWABLE / "app_logo_wordmark.png")
            save(wordmark, BRANDING / "nuvio_fold_wordmark.png")  # README (dark theme)

    light = render_svg(wordmark_svg(letters, mark, BACKGROUND, "#1689A6"), *WORDMARK_SIZE)
    save(light, BRANDING / "nuvio_fold_wordmark_light.png")  # README (light theme)


if __name__ == "__main__":
    main()
