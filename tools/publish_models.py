#!/usr/bin/env python3
"""Checks a set of upscaling and smoothing models, signs it, and writes it for the website.

    tools/publish_models.py SET --key models-key.pem --site NuvioMax/site

SET is a folder with catalogue.json and the .glsl files it names, such as the app's own assets/upscale. Raise "number" in
catalogue.json first. The "files" part is filled in here, for the next version of the apps too. The apps look once a day, so a set reaches everyone within about a
day of the website's update, and there is no taking it back: to undo one, publish the older files under a higher number.

Needs openssl, mpv 0.37 or later, ffmpeg, xvfb-run and glslangValidator.
"""

import argparse
import base64
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

FORMAT = 1
LARGEST_FILE = 4 << 20
MOTION_STEPS = {"grey", "half", "coarse", "finer", "settle", "whole", "through", "between"}
NAME = re.compile(r"[A-Za-z0-9][A-Za-z0-9_.-]{0,80}\.glsl")
# A model may change details of a picture, but not what is in it.
LEAST_LIKENESS_DB = 24.0


class Problem(Exception):
    pass


def need(condition: bool, text: str) -> None:
    if not condition:
        raise Problem(text)


def complete(folder: Path) -> dict:
    """The set's catalogue with the facts about its files."""
    catalogue = json.loads((folder / "catalogue.json").read_text())
    need(catalogue["format"] == FORMAT, f"The apps read format {FORMAT}")
    need(isinstance(catalogue["number"], int) and catalogue["number"] > 0, "The number has to count up from 1")
    ids = [model["id"] for model in catalogue["models"]]
    need(len(set(ids)) == len(ids), "Two models have the same id")
    for kind in ("film", "anime"):
        need(bool(catalogue[kind]) and set(catalogue[kind]) <= set(ids), f"{kind} names a model that isn't there")
    chains = [chain for kind in ("film", "anime") for chain in catalogue["maximum"][kind]]
    need(bool(chains) and all(1 <= len(chain) <= 2 and set(chain) <= set(ids) for chain in chains), "maximum names a model that isn't there")
    names = [model["file"] for model in catalogue["models"]] + [catalogue["motion"]]
    catalogue["files"] = {}
    for name in names:
        need(NAME.fullmatch(name) is not None, f"{name} isn't a name the apps accept")
        data = (folder / name).read_bytes()
        need(0 < len(data) <= LARGEST_FILE, f"{name} is empty or too large")
        catalogue["files"][name] = {"size": len(data), "sha256": hashlib.sha256(data).hexdigest()}
    for model in catalogue["models"]:
        need(0 < model["memory"] <= 1024 and model["work"] > 0 and bool(model["label"]), f"{model['id']} lacks facts")
        text = (folder / model["file"]).read_text()
        need("//!HOOK" in text, f"{model['file']} isn't an mpv shader")
        need("//!COMPUTE" not in text, f"{model['file']} uses compute shaders, which macOS and phones can't run in mpv")
    return catalogue


def run(*command: str, **options) -> subprocess.CompletedProcess:
    return subprocess.run(command, capture_output=True, text=True, **options)


SCREENSHOT = """

mp.register_event("playback-restart", function()
  mp.add_timeout(1.5, function()
    mp.commandv("screenshot-to-file", os.getenv("PICTURE"), "window")
    mp.commandv("quit")
  end)
end)
"""


def try_in_mpv(shader: Path | None, picture: Path, video: Path, folder: Path, es: bool) -> None:
    script = folder / "screenshot.lua"
    script.write_text(SCREENSHOT)
    command = ["xvfb-run", "-a", "-s", "-screen 0 800x600x24", "mpv", "--no-config", "--vo=gpu", "--gpu-context=x11egl",
               f"--opengl-es={'yes' if es else 'no'}", "--geometry=640x360", "--no-border", "--osc=no", "--osd-level=0",
               "--scale=bilinear", "--start=0.5", "--pause=yes", f"--script={script}"]
    if shader:
        command.append(f"--glsl-shaders={shader}")
    result = run(*command, str(video), timeout=300, env={**os.environ, "PICTURE": str(picture), "LIBGL_ALWAYS_SOFTWARE": "1"})
    log = result.stdout + result.stderr
    errors = [line for line in log.splitlines() if "shader" in line.lower() and ("error" in line.lower() or "fail" in line.lower())]
    name = shader.name if shader else "The plain picture"
    need(not errors, f"{name} doesn't compile in mpv: {errors[:3]}")
    need(picture.is_file(), f"{name} showed nothing in mpv:\n{log[-1500:]}")


def likeness(one: Path, other: Path) -> float:
    log = run("ffmpeg", "-i", str(one), "-i", str(other), "-lavfi", "psnr", "-f", "null", "-").stderr
    value = re.search(r"average:(\S+)", log)
    need(value is not None, f"ffmpeg can't compare the pictures: {log[-300:]}")
    return float(value[1])


def try_models(folder: Path, catalogue: dict) -> None:
    with tempfile.TemporaryDirectory() as scratch_name:
        scratch = Path(scratch_name)
        video = scratch / "video.mkv"
        made = run("ffmpeg", "-v", "error", "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=24:duration=1", "-c:v", "ffv1", str(video))
        need(made.returncode == 0, made.stderr)
        for es in (False, True):
            plain = scratch / f"plain-{es}.png"
            try_in_mpv(None, plain, video, scratch, es)
            for model in catalogue["models"]:
                picture = scratch / f"{model['id']}-{es}.png"
                try_in_mpv(folder / model["file"], picture, video, scratch, es)
                like = likeness(picture, plain)
                print(f"{model['label']} on {'OpenGL ES' if es else 'OpenGL'}: {like:.1f} dB from plain scaling")
                need(like >= LEAST_LIKENESS_DB, f"{model['label']} changes the picture too much")
                need(like < 90, f"{model['label']} doesn't do anything")
        try_motion(folder / catalogue["motion"], scratch)


def try_motion(file: Path, scratch: Path) -> None:
    steps = {part.split("\n", 1)[0].strip().lower(): part.split("\n", 1)[1] for part in file.read_text().split("//!STEP ")[1:]}
    need(MOTION_STEPS <= set(steps), f"{file.name} lacks {MOTION_STEPS - set(steps)}")
    for name, source in steps.items():
        shader = scratch / f"{name}.frag"
        shader.write_text(source)
        result = run("glslangValidator", str(shader))
        need(result.returncode == 0, f"{file.name}, {name}: {result.stdout}")
    print(f"{file.name}: {len(steps)} steps compile")


def signed(catalogue: dict, key: Path) -> dict:
    text = json.dumps(catalogue, separators=(",", ":"))
    signature = subprocess.run(["openssl", "dgst", "-sha256", "-sign", str(key)], input=text.encode(), capture_output=True, check=True)
    return {"catalogue": text, "signature": base64.b64encode(signature.stdout).decode()}


def write(folder: Path, catalogue: dict, key: Path, site: Path) -> None:
    feed = site / "models.json"
    others = []
    if feed.exists():
        for old in json.loads(feed.read_text())["sets"]:
            facts = json.loads(old["catalogue"])
            need(facts["number"] < catalogue["number"], f"Set {facts['number']} is out already, so this needs a higher number")
            if facts["format"] != catalogue["format"]:
                others.append(old)
    target = site / "models" / str(catalogue["number"])
    target.mkdir(parents=True)
    for name in catalogue["files"]:
        shutil.copyfile(folder / name, target / name)
    feed.write_text(json.dumps({"sets": [signed(catalogue, key), *others]}, indent=1) + "\n")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("set", type=Path)
    parser.add_argument("--key", type=Path, required=True)
    parser.add_argument("--site", type=Path, required=True, help="the website's site folder")
    options = parser.parse_args()
    try:
        catalogue = complete(options.set)
        try_models(options.set, catalogue)
        write(options.set, catalogue, options.key, options.site)
        # The same folder is what the next version of the apps comes with.
        (options.set / "catalogue.json").write_text(json.dumps(catalogue, indent=2) + "\n")
    except (Problem, KeyError, OSError, json.JSONDecodeError) as problem:
        print(f"Not published: {problem}", file=sys.stderr)
        return 1
    print(f"Set {catalogue['number']} is in {options.site}. Commit models.json and models/{catalogue['number']} together.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
