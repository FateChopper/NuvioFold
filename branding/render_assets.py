#!/usr/bin/env python3
"""Renders the NUVIO MAX brand assets used by the Android and Compose apps.

Run from the repository root:  python3 branding/render_assets.py
Needs cairosvg, numpy, skia-python and Pillow with WebP.

The mark is drawn by the shader that also plays the start-up animation, nuvio_pane.sksl, at each asset's own size, in the
colours that BootAnimation.kt lists for each app icon. nuvio_max_white.svg is the one-colour version.
"""
import io
import re
from pathlib import Path

import numpy as np
import skia
from cairosvg import svg2png
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent.parent
BRANDING = ROOT / "branding"
ANDROID_RES = ROOT / "composeApp/src/androidMain/res"
COMPOSE_RES = ROOT / "composeApp/src/commonMain/composeResources"
DRAWABLE = COMPOSE_RES / "drawable"
FONT = COMPOSE_RES / "font/jetbrains_sans_bold.ttf"

DENSITIES = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}
SHADER = ANDROID_RES / "raw/nuvio_pane.sksl"
COLORS = ROOT / "composeApp/src/androidMain/kotlin/com/nuvio/app/foldable/BootAnimation.kt"
# The mark's height in the shader's units, how far its origin is right of its optical centre, and a time when it rests.
UNITS_TALL, OPTICAL_SHIFT, AT_REST = 1.916, 0.054, 9.0
# The same for nuvio_max_white.svg: the mark's height as a share of the picture's.
WHITE_SHARE = 0.698

# LaunchHandoff.kt's MarkFrame repeats these shares: the launch symbol's mark, and the wordmark's centre and mark.
SYMBOL_SHARE = 0.677
WORDMARK_SIZE = (1085, 344)
WORDMARK_CENTER = (0.33, 0.5)
WORDMARK_SHARE = 0.82
WORDMARK_TEXT = ("NUVIO MAX", 290, 1078)  # text, left edge, right edge


def palettes():
    lines = re.findall(r"AppIconOption\.(\w+) -> listOf\((0x[^)]+)\)", COLORS.read_text())
    return {name.lower(): [int(c, 16) for c in colors.split(",")] for name, colors in lines}


def pane(canvas, share, colors, center=(0.5, 0.5), time=AT_REST):
    """The glass on a transparent canvas, its height [share] of the canvas's, its optical centre at [center] (in canvas heights)."""
    width, height = canvas if isinstance(canvas, tuple) else (round(canvas), round(canvas))
    unit = height * share / UNITS_TALL
    effect = skia.RuntimeEffect.MakeForShader(SHADER.read_text())
    # In the order the shader declares them: uCenter, uUnit, uTime, uColor.
    uniforms = [center[0] * height + OPTICAL_SHIFT * unit, center[1] * height, unit, time]
    uniforms += [(c >> shift & 0xFF) / 255 for c in colors for shift in (16, 8, 0)]
    shader = effect.makeShader(skia.Data.MakeWithCopy(np.array(uniforms, "float32").tobytes()))
    surface = skia.Surface(width, height)
    surface.getCanvas().drawPaint(skia.Paint(Shader=shader))
    pixels = surface.makeImageSnapshot().toarray(colorType=skia.kRGBA_8888_ColorType, alphaType=skia.kUnpremul_AlphaType)
    return Image.fromarray(np.ascontiguousarray(pixels), "RGBA")


def one_colour(size, share):
    side = round(size * share / WHITE_SHARE)
    mark = Image.open(io.BytesIO(svg2png(url=str(BRANDING / "nuvio_max_white.svg"), output_width=side))).convert("RGBA")
    layer = Image.new("RGBA", (round(size), round(size)), (0, 0, 0, 0))
    layer.paste(mark, (round((size - side) / 2), round((size - side) / 2)))
    return layer


def icon_backdrop(size):
    """Near black, with blue light rising from below."""
    y, x = (np.mgrid[0:size, 0:size] + 0.5) / size
    top, bottom, glow = (np.array(c, float) for c in ((27, 31, 49), (7, 8, 13), (42, 53, 184)))
    base = top + (bottom - top) * y[..., None]
    light = np.clip(1 - np.hypot(x - 0.5, y - 1.15) / 1.05, 0, 1)[..., None]
    return Image.fromarray((base + (glow - base) * light + 0.5).astype("uint8"))


def circle_crop(image):
    mask = Image.new("L", (image.width * 4, image.height * 4), 0)
    ImageDraw.Draw(mask).ellipse((0, 0, mask.width - 1, mask.height - 1), fill=255)
    image = image.convert("RGBA")
    image.putalpha(mask.resize(image.size, Image.LANCZOS))
    return image


def save(image, path):
    if path.suffix == ".webp":
        image.save(path, lossless=True, method=6)
    else:
        image.save(path)
    print("wrote", path.relative_to(ROOT), image.size)


def wordmark(colors):
    out = pane(WORDMARK_SIZE, WORDMARK_SHARE, colors, WORDMARK_CENTER)
    text, left, right = WORDMARK_TEXT
    size = 200
    while True:
        font = ImageFont.truetype(str(FONT), size)
        advance = [font.getlength(c) - 0.03 * size for c in text]
        if sum(advance) + 0.03 * size <= right - left:
            break
        size -= 1
    draw = ImageDraw.Draw(out)
    top, bottom = font.getbbox("N")[1::2]
    x, y = left, WORDMARK_SIZE[1] / 2 - (top + bottom) / 2
    for char, step in zip(text, advance):
        draw.text((x, y), char, font=font, fill="#FFFFFF")
        x += step
    return out


def main():
    save(icon_backdrop(432), ANDROID_RES / "drawable-nodpi/ic_launcher_backdrop.webp")
    for name, colors in palettes().items():
        suffix = "" if name == "original" else f"_{name}"

        def icon(size, share):
            size = round(size)
            base = icon_backdrop(size) if name == "original" else Image.new("RGB", (size, size), "#0B0B14")
            return Image.alpha_composite(base.convert("RGBA"), pane(size, share, colors))

        for density, d in DENSITIES.items():
            folder = ANDROID_RES / f"mipmap-{density}"
            # The mark stays inside the adaptive icon's 66 dp safe zone.
            save(pane(108 * d, 46 / 108, colors), folder / f"ic_launcher{suffix}_foreground.webp")
            save(icon(48 * d, 0.62).convert("RGB"), folder / f"ic_launcher{suffix}.webp")
            if name == "original":
                save(circle_crop(icon(48 * d, 0.56)), folder / "ic_launcher_round.webp")
                save(one_colour(108 * d, 46 / 108), folder / "ic_launcher_monochrome.webp")
        # 288 dp and 220 dp at the highest density.
        save(pane(1152, 588 * SYMBOL_SHARE / 770, colors), ANDROID_RES / f"drawable-nodpi/ic_splash_logo{suffix}.webp")
        save(pane(880, SYMBOL_SHARE, colors), DRAWABLE / f"launch_symbol{suffix}.png")
        save(icon(256, 0.66).convert("RGB"), DRAWABLE / f"app_icon_{name}.png")
        save(wordmark(colors), DRAWABLE / f"app_logo_wordmark_{name}.png")
        if name == "original":
            save(wordmark(colors), DRAWABLE / "app_logo_wordmark.png")


if __name__ == "__main__":
    main()
