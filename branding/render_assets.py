#!/usr/bin/env python3
"""Renders the NUVIO MAX brand assets used by the Android and Compose apps.

Run from the repository root:  python3 branding/render_assets.py
Needs cairosvg, numpy and Pillow with WebP.

nuvio_max_glass.png (the glass mark), nuvio_max_icon.png (the full icon) and nuvio_max_white.svg (one colour) are the
sources. From them this makes, for every colourway, the launcher icons, system splash logo, launch symbol, in-app icon and
wordmark, and once the start-up animation (nuvio_boot.webp).
"""
import io
from pathlib import Path

import numpy as np
from cairosvg import svg2png
from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parent.parent
BRANDING = ROOT / "branding"
ANDROID_RES = ROOT / "composeApp/src/androidMain/res"
COMPOSE_RES = ROOT / "composeApp/src/commonMain/composeResources"
DRAWABLE = COMPOSE_RES / "drawable"
FONT = COMPOSE_RES / "font/jetbrains_sans_bold.ttf"

DENSITIES = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}
BOOT_BACKGROUND = (13, 13, 13)

# The mark's height in nuvio_max_glass.png, whose centre is the mark's optical centre.
GLASS_MARK = 1005
# LaunchHandoff.kt's MarkFrame repeats these shares: the launch symbol's mark, and the wordmark's centre and mark.
SYMBOL_SHARE = 0.677
WORDMARK_SIZE = (1085, 344)
WORDMARK_CENTER = (0.33, 0.5)
WORDMARK_SHARE = 0.82
WORDMARK_TEXT = ("NUVIO MAX", 290, 1078)  # text, left edge, right edge

# The alternates follow the hues of upstream Nuvio's alternate icons, top left to bottom right.
PALETTES = {
    "original": None,
    "arctic_blue": ("#50E8FF", "#3D8FF4", "#4A5CEE"),
    "emerald": ("#A6FFB2", "#2FD374", "#0E9C86"),
    "rose_gold": ("#D659FF", "#EF79A4", "#FFA27A"),
    "copper": ("#FFD09A", "#D77C47", "#A8432A"),
    "graphite": ("#FFFFFF", "#A8A8A8", "#6E6E6E"),
    "gold": ("#FFF3B8", "#FFC93A", "#D08E1C"),
}


def rgb(color):
    return np.array([int(color[i:i + 2], 16) for i in (1, 3, 5)], float) / 255


def recolour(image, palette):
    """The same glass in other colours: its light stays, its colours follow the palette from corner to corner."""
    if palette is None:
        return image
    pixels = np.asarray(image, float) / 255
    colour, alpha = pixels[..., :3], pixels[..., 3:]
    value = colour.max(-1, keepdims=True)
    saturation = (value - colour.min(-1, keepdims=True)) / np.maximum(value, 1e-6)
    height, width = value.shape[:2]
    y, x = np.mgrid[0:height, 0:width]
    along = np.clip(((x / width + y / height) / 2 - 0.2) / 0.55, 0, 1)
    stops = np.stack([rgb(c) for c in palette])
    tint = np.stack([np.interp(along, (0, 0.5, 1), stops[:, c]) for c in range(3)], -1)
    strength = np.clip(saturation * 1.35, 0, 1)
    out = value * ((1 - strength) + strength * tint)
    return Image.fromarray((np.concatenate([out, alpha], -1) * 255 + 0.5).astype("uint8"), "RGBA")


def place(mark, canvas, share, center=(0.5, 0.5)):
    """[mark] on a canvas, its height [share] of the canvas's and its optical centre at [center] (in canvas heights)."""
    width, height = canvas if isinstance(canvas, tuple) else (round(canvas), round(canvas))
    side = round(height * share / GLASS_MARK * mark.width)
    small = mark.resize((side, side), Image.LANCZOS)
    layer = Image.new("RGBA", (width, height), (0, 0, 0, 0))
    layer.paste(small, (round(center[0] * height - side / 2), round(center[1] * height - side / 2)))
    return layer


def icon_backdrop(icon):
    """The icon's soft backdrop without the mark on it."""
    small = np.asarray(icon.convert("RGB").resize((64, 64), Image.BOX), float)
    y, x = np.mgrid[0:64, 0:64] / 64
    keep = (x < 0.17) | (y < 0.09) | (y > 0.91) | (x > 0.9) | (y < 0.5 - 0.39 * (0.9 - x) / 0.7) | (y > 0.5 + 0.39 * (0.9 - x) / 0.7)
    total, weight = np.zeros_like(small), np.zeros((64, 64, 1))
    for py in range(64):
        for px in range(64):
            if keep[py, px]:
                near = 1 / (((x - px / 64) ** 2 + (y - py / 64) ** 2) + 0.004) ** 2
                total += near[..., None] * small[py, px]
                weight += near[..., None]
    filled = Image.fromarray((total / weight + 0.5).astype("uint8"))
    return filled.resize((512, 512), Image.BICUBIC).filter(ImageFilter.GaussianBlur(16))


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


def wordmark(mark):
    out = place(mark, WORDMARK_SIZE, WORDMARK_SHARE, WORDMARK_CENTER)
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


def boot(mark):
    """72 frames: the still mark gives a little, springs back, and light runs through its glass; it ends as it began."""
    size, frames = 720, 72
    still = place(mark, size, SYMBOL_SHARE)
    y, x = np.mgrid[0:size, 0:size] / size
    diagonal = (x + y * 0.6) / 1.6
    glow_source = Image.new("RGBA", still.size, (0, 0, 0, 0))
    glow_source.alpha_composite(still)
    quarter = np.asarray(glow_source.resize((180, 180), Image.BOX), "float32") / 255
    quarter = Image.fromarray((quarter[..., :3] * quarter[..., 3:] * 255).astype("uint8"))
    glow = np.asarray(quarter.filter(ImageFilter.GaussianBlur(17)).resize((size, size), Image.BICUBIC), "float32")
    edge = np.minimum.reduce([x, 1 - x, y, 1 - y]) / 0.12
    glow *= np.clip(edge, 0, 1)[..., None] ** 2 * (3 - 2 * np.clip(edge, 0, 1)[..., None])

    def ease(t):
        return t * t * (3 - 2 * t)

    images = []
    for frame in range(frames):
        t = frame / (frames - 1)
        press = ease(min(t / 0.18, 1))
        after = max(0, (t - 0.18) / 0.82)
        spring = np.exp(-6.5 * after) * np.cos(13 * after) if t > 0.18 else press
        scale = 1 - 0.085 * spring * (1 - ease(max(0, (t - 0.8) / 0.2)))
        posed = place(mark, size, SYMBOL_SHARE * scale)
        pixels = np.asarray(posed, "float32")
        alpha = pixels[..., 3:] / 255
        light = np.sin(np.pi * min(max((t - 0.12) / 0.7, 0), 1)) ** 2
        sweep = -0.15 + 1.3 * ease(min(max((t - 0.16) / 0.6, 0), 1))
        band = np.exp(-((diagonal - sweep) / 0.045) ** 2) + 0.35 * np.exp(-((diagonal - sweep + 0.13) / 0.02) ** 2)
        out = np.array(BOOT_BACKGROUND, "float32") + glow * 0.95 * light
        out = out * (1 - alpha) + pixels[..., :3] * alpha
        out += (255 - out) * alpha * band[..., None] * 0.8
        images.append(Image.fromarray(np.clip(out + 0.5, 0, 255).astype("uint8")))
    path = ANDROID_RES / "raw/nuvio_boot.webp"
    durations = [17 if i % 3 else 16 for i in range(frames)]
    images[0].save(path, save_all=True, append_images=images[1:], duration=durations, loop=1, quality=82, method=4)
    print("wrote", path.relative_to(ROOT), path.stat().st_size)


def main():
    glass = Image.open(BRANDING / "nuvio_max_glass.png").convert("RGBA")
    white = Image.open(io.BytesIO(svg2png(url=str(BRANDING / "nuvio_max_white.svg"), output_width=1440))).convert("RGBA")
    backdrop = icon_backdrop(Image.open(BRANDING / "nuvio_max_icon.png"))
    save(backdrop.resize((432, 432), Image.LANCZOS), ANDROID_RES / "drawable-nodpi/ic_launcher_backdrop.webp")

    for name, palette in PALETTES.items():
        suffix = "" if name == "original" else f"_{name}"
        mark = recolour(glass, palette)

        def icon(size, share):
            base = backdrop.resize((round(size), round(size)), Image.LANCZOS).convert("RGBA")
            if palette is not None:
                base = Image.new("RGBA", base.size, "#0B0B14")
            return Image.alpha_composite(base, place(mark, size, share))

        for density, d in DENSITIES.items():
            folder = ANDROID_RES / f"mipmap-{density}"
            # The mark stays inside the adaptive icon's 66 dp safe zone.
            save(place(mark, 108 * d, 46 / 108), folder / f"ic_launcher{suffix}_foreground.webp")
            save(icon(48 * d, 0.62).convert("RGB"), folder / f"ic_launcher{suffix}.webp")
            if name == "original":
                save(circle_crop(icon(48 * d, 0.56)), folder / "ic_launcher_round.webp")
                save(place(white, 108 * d, 46 / 108), folder / "ic_launcher_monochrome.webp")
        save(place(mark, 770, 588 * SYMBOL_SHARE / 770), ANDROID_RES / f"drawable-nodpi/ic_splash_logo{suffix}.webp")
        save(place(mark, 588, SYMBOL_SHARE), DRAWABLE / f"launch_symbol{suffix}.png")
        save(icon(256, 0.66).convert("RGB"), DRAWABLE / f"app_icon_{name}.png")
        save(wordmark(mark), DRAWABLE / f"app_logo_wordmark_{name}.png")
    save(wordmark(glass), DRAWABLE / "app_logo_wordmark.png")
    boot(glass)


if __name__ == "__main__":
    main()
