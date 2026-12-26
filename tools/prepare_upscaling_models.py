# SPDX-License-Identifier: GPL-3.0-only
"""Prepare the upscaling models that NUVIO ships, from their upstream sources.

Usage: prepare_upscaling_models.py ARTCNN_CHECKOUT ANIME4K_CHECKOUT FSRCNNX_DIR OUTPUT_DIR

Anime4K and FSRCNNX are copied as they are, apart from spaces at line ends, which git refuses.
ArtCNN is published as compute shaders, which mpv cannot run on OpenGL ES (phones, TVs) or on
macOS. This rewrites it as fragment shaders with the same weights: each compute pass packs four textures into one, and becomes one fragment pass per texture.
"""
import re
import sys
from pathlib import Path

NOTE = "// Modified for NUVIO: compute passes rewritten as fragment passes with the same weights.\n"
WHEN = "OUTPUT.w LUMA.w / 1.3 > OUTPUT.h LUMA.h / 1.3 > *"
RESULT = re.compile(r"^\s*V4 result(\d) = V4(\(.*\));$", re.M)
TERM = re.compile(r"^\s*result(\d) \+= ([VM])4(\(.*\)) \* inp_(\d)_(\d)_(\d);$", re.M)


def fragment_pass(description, binds, save, body):
    header = [f"DESC {description}", "HOOK LUMA", *(f"BIND {name}" for name in binds)]
    header += [f"SAVE {save}", "COMPONENTS 4", f"WHEN {WHEN}"]
    return "".join(f"//!{line}\n" for line in header) + "vec4 hook() {\n" + body + "}\n\n"


def convolution(text, name, source, target, relu, skip):
    """One fragment pass for every four channels that the compute pass in [text] writes."""
    passes = ""
    terms = TERM.findall(text)
    biases = dict(RESULT.findall(text))
    assert len(terms) == text.count("+= M4(") + text.count("+= V4("), "Unread weights"
    for output, bias in biases.items():
        body = f"    vec4 result = vec4{bias};\n"
        groups = set()
        for result, kind, weights, group, x, y in terms:
            if result != output:
                continue
            groups.add(group)
            texture = source if kind == "V" else f"{source}_{group}"
            at = f"{texture}_texOff(vec2({int(x) - 1}.0, {int(y) - 1}.0))"
            body += f"    result += vec4{weights} * {at}.x;\n" if kind == "V" else f"    result += mat4{weights} * {at};\n"
        binds = [source] if source == "LUMA" else [f"{source}_{group}" for group in sorted(groups)]
        save = target if len(biases) == 1 else f"{target}_{output}"
        if skip:
            binds.append(f"{skip}_{output}")
            body += f"    result += {skip}_{output}_texOff(vec2(0.0));\n"
        body += "    return max(result, vec4(0.0));\n" if relu else "    return result;\n"
        passes += fragment_pass(f"ArtCNN {name} ({save})", binds, save, body)
    return passes


def artcnn(text, name):
    license_text, *sources = re.split(r"(?=^//!DESC)", text, flags=re.M)
    first, *middle, last, shuffle = sources
    assert "Depth-To-Space" in shuffle and len(middle) == 5
    result = NOTE + license_text + convolution(first, name, "LUMA", "conv2d", relu=False, skip=None)
    source = "conv2d"
    for number, hidden in enumerate(middle, start=1):
        # Upstream adds the first layer to the last hidden one while reading them. Doing it here
        # instead saves the final pass half of its texture reads.
        relu = "max(result0" in hidden
        assert relu == (number < 5)
        result += convolution(hidden, name, source, f"conv2d_{number}", relu, skip=None if relu else "conv2d")
        source = f"conv2d_{number}"
    assert "conv2d_5_raw" in last and "conv2d_raw" in last
    result += convolution(last, name, source, "conv2d_6", relu=False, skip=None)
    return result + f"""//!DESC ArtCNN {name} (Depth-To-Space)
//!HOOK LUMA
//!BIND conv2d_6
//!WIDTH LUMA.w 2.0 *
//!HEIGHT LUMA.h 2.0 *
//!COMPONENTS 1
//!WHEN {WHEN}
vec4 hook() {{
    vec2 f0 = fract(conv2d_6_pos * conv2d_6_size);
    ivec2 i0 = ivec2(f0 * vec2(2.0));
    float luma = conv2d_6_tex((vec2(0.5) - f0) * conv2d_6_pt + conv2d_6_pos)[i0.y * 2 + i0.x];
    return vec4(clamp(luma, 0.0, 1.0), 0.0, 0.0, 1.0);
}}
"""


def clean(text):
    return "".join(line.rstrip() + "\n" for line in text.splitlines())


def main():
    artcnn_dir, anime4k_dir, fsrcnnx_dir, out = map(Path, sys.argv[1:5])
    out.mkdir(parents=True, exist_ok=True)
    for file, name in (("ArtCNN_C4F16.glsl", "C4F16"), ("ArtCNN_C4F16_DS.glsl", "C4F16 DS")):
        (out / file).write_text(clean(artcnn((artcnn_dir / "GLSL" / file).read_text(), name)))
    for name in ("Anime4K_Upscale_CNN_x2_S.glsl", "Anime4K_Upscale_CNN_x2_M.glsl"):
        (out / name).write_text(clean((anime4k_dir / "glsl" / "Upscale" / name).read_text()))
    for name in ("FSRCNNX_x2_8-0-4-1.glsl", "FSRCNNX_x2_16-0-4-1.glsl"):
        (out / name).write_text(clean((fsrcnnx_dir / name).read_text()))


if __name__ == "__main__":
    main()
