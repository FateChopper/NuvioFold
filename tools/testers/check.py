"""What all testers share: steps with a result, pictures, and the file from the website."""
import contextlib
import hashlib
import json
import os
import pathlib
import time
import traceback
import urllib.request

import pretend

SITE = "https://fatechopper.github.io/NuvioMax/"


class Tester:
    def __init__(self, name, out):
        self.name, self.out = name, pathlib.Path(out)
        self.out.mkdir(parents=True, exist_ok=True)
        self.steps, self.pictures, self.facts = [], [], {}

    @contextlib.contextmanager
    def step(self, name, needed=False):
        """Notes how `name` went. The rest goes on after a failure, unless this step is `needed` for it."""
        began, note = time.time(), {}
        try:
            yield note
            problem = None
        except Exception as error:
            problem = str(error) or type(error).__name__
            if not isinstance(error, Problem):
                traceback.print_exc()
        self.steps.append({"name": name, "ok": problem is None, "seconds": round(time.time() - began, 1), "note": problem or note.get("text", "")})
        print("PASS" if problem is None else "FAIL", name, "-", self.steps[-1]["note"], flush=True)
        self.save()
        if problem and needed:
            raise Stop

    def picture(self, name, image):
        file = f"{len(self.pictures) + 1:02}-{name}.jpg"
        image.convert("RGB").save(self.out / file, quality=80)
        self.pictures.append(file)

    def save(self):
        result = {"tester": self.name, "facts": self.facts, "steps": self.steps, "pictures": self.pictures}
        (self.out / "result.json").write_text(json.dumps(result, indent=1), encoding="utf-8")

    def finish(self):
        self.save()
        return 0 if self.steps and all(step["ok"] for step in self.steps) else 1


class Problem(Exception):
    """Something the app did wrong, in words for the report."""


class Stop(Exception):
    """The steps after this one make no sense any more."""


def until(what, seconds, problem, alive=lambda: True):
    """Waits for `what` to give something, and gives it."""
    end = time.time() + seconds
    while time.time() < end:
        if found := what():
            return found
        if not alive():
            raise Problem("The app stopped by itself")
        time.sleep(0.3)
    raise Problem(problem)


def asked(part, since=0):
    """Whether the app asked the pretend add-on for something with `part` in it, after the first `since` requests."""
    return any(part in path for path in pretend.asked[since:])


def changed(before, after):
    """The share of the picture that is different, from 0 to 1."""
    from PIL import ImageChops

    size = (160, 100)
    difference = ImageChops.difference(before.convert("L").resize(size), after.convert("L").resize(size))
    return sum(difference.histogram()[12:]) / (size[0] * size[1])


def blank(image):
    low, high = image.convert("L").getextrema()
    return high - low < 24


def published(device):
    """The website's newest file for `device`: its address, size, checksum and version."""
    listed = "update.json" if device == "phone" else "apps.json"
    with urllib.request.urlopen(f"{SITE}site/{listed}", timeout=60) as reply:
        found = json.load(reply)
    if device == "phone":
        file = max(found["builds"], key=lambda build: build["code"])
        folder = f"downloads/phone-{file['version']}/"
        return {"url": SITE + folder + file["file"], "version": file["version"], **{key: file[key] for key in ("size", "sha256")}}
    file = found["files"][device]
    return {"url": SITE + file["file"], "version": found.get("name", found["version"]), "size": file["size"], "sha256": file["sha256"]}


def fetch(tester, device, folder):
    """Downloads the app for `device` as a visitor of the website would. TEST_FILE tests a file from this computer instead."""
    own = os.environ.get("TEST_FILE")
    if own:
        tester.facts |= {"version": os.environ.get("TEST_VERSION", "not published yet"), "file": pathlib.Path(own).name}
        return pathlib.Path(own).resolve()
    with tester.step("Download from the website", needed=True) as note:
        file = published(device)
        path = pathlib.Path(folder).resolve() / file["url"].rsplit("/", 1)[1]
        path.parent.mkdir(parents=True, exist_ok=True)
        urllib.request.urlretrieve(file["url"], path)
        data = path.read_bytes()
        tester.facts |= {"version": file["version"], "file": path.name}
        if hashlib.sha256(data).hexdigest() != file["sha256"]:
            raise Problem(f"The file is not the one the website announces: {len(data)} bytes, announced {file['size']}")
        note["text"] = f"{len(data) / 1e6:.0f} MB, checksum fits"
    return path
