#!/usr/bin/env python3
"""Installs NUVIO MAX on the connected Android emulator and uses it with the remote or by touch.

    python3 android.py tv "Android TV 11" FOLDER_FOR_RESULTS
    python3 android.py phone "Android 15 phone" FOLDER_FOR_RESULTS [--folds] [--only-start]
"""
import io
import os
import re
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ElementTree

import check
import pretend
from check import Problem, asked, blank, changed, until

# How an emulator reaches the computer it runs on.
ADDON = "http://10.0.2.2:7000/manifest.json"
APPS = {"tv": "com.nuviomax.tv", "phone": "com.nuviomax.mobile"}


def adb(*command, binary=False, timeout=120):
    done = subprocess.run(["adb", *command], capture_output=True, timeout=timeout)
    if done.returncode:
        raise Problem((done.stderr or done.stdout).decode(errors="replace").strip()[-300:])
    return done.stdout if binary else done.stdout.decode(errors="replace")


def shell(command):
    return adb("shell", command)


class Device:
    def __init__(self, kind, tester):
        self.app, self.tester, self.reader = APPS[kind], tester, None

    def alive(self):
        return subprocess.run(["adb", "shell", "pidof", self.app], capture_output=True).returncode == 0

    def crash(self):
        """The reason Android wrote down when the app stopped, if it did."""
        for tries in (2, 1, 0):
            try:
                log = adb("logcat", "-d", "-b", "main,system,crash")
                break
            except Problem:
                # Reading the log breaks off now and then while Android writes a lot.
                if not tries:
                    raise
                time.sleep(3)
        (self.tester.out / "log.txt").write_text(log, encoding="utf-8")
        lines = [line for line in log.splitlines() if re.search(r"FATAL|panicked|Fatal signal|E AndroidRuntime: (java|kotlin|Caused)", line)]
        return " ".join(re.sub(r"^.*?[EF] ", "", line) for line in lines[:4])[:400]

    def screen(self):
        from PIL import Image

        return Image.open(io.BytesIO(adb("exec-out", "screencap", "-p", binary=True))).convert("RGB")

    def look(self, name, wait=2):
        time.sleep(wait)
        if not self.alive():
            raise Problem(f"The app stopped by itself. {self.crash()}")
        image = self.screen()
        self.tester.picture(name, image)
        return image

    def patient(self):
        """Answers Android's question about an app that hangs, or the next key would press "Close app" there."""
        for _ in range(10):
            if "Not Responding" not in shell("dumpsys window | grep mCurrentFocus || true"):
                return
            if self.app == APPS["tv"]:
                # The lower of its two lines is "Wait". The reader doesn't always see this window on a TV.
                wide, high = self.screen().size
                shell(f"input tap {wide // 2} {high * 62 // 100}")
            else:
                self.find("")
            time.sleep(3)

    def key(self, *names):
        for name in names:
            self.patient()
            shell(f"input keyevent KEYCODE_{name}")
            time.sleep(0.6)

    def write(self, text, letters=4):
        """Types a few letters at a time, because a slow emulator loses some otherwise."""
        for start in range(0, len(text), letters):
            self.patient()
            shell(f"input text '{text[start:start + letters]}'")
            time.sleep(0.5)

    def fill(self, text):
        """Types into the field on the screen, and once more if letters got lost."""
        for again in range(3):
            self.tap("<field>")
            time.sleep(2)
            if again:
                shell("input keyevent KEYCODE_MOVE_END; input keyevent " + "KEYCODE_DEL " * 40)
            self.write(text, 1 if again else 4)
            time.sleep(1)
            if self.find(re.escape(text)):
                return
        self.look("field", 0)
        raise Problem(f"The field doesn't take {text!r}. The screen says: {self.words()}")

    def words(self):
        return ", ".join(text for text, _ in self.parts())[:300]

    def start(self):
        shell(f"monkey -p {self.app} -c android.intent.category.{'LEANBACK_LAUNCHER' if self.app.endswith('tv') else 'LAUNCHER'} 1")

    def parts(self):
        """What is on the screen, as pairs of words and places."""
        import uiautomator2

        if not self.reader:
            self.reader = uiautomator2.connect()
            # The wallpaper always moves, so waiting for a still screen would never end.
            self.reader.jsonrpc.setConfigurator({"waitForIdleTimeout": 0})
        tree = ElementTree.fromstring(self.reader.dump_hierarchy())
        found = []
        for node in tree.iter("node"):
            left, top, right, bottom = map(int, re.findall(r"-?\d+", node.get("bounds")))
            words = node.get("text") or node.get("content-desc")
            if node.get("class") == "android.widget.EditText":
                found.append(("<field>", ((left + right) // 2, (top + bottom) // 2)))
            if words and right > left and bottom > top:
                found.append((words, ((left + right) // 2, (top + bottom) // 2)))
        return found

    def ready(self, folds):
        """Turns off what would get in the way."""
        # The keyboard on the screen isn't used and hangs too.
        shell("settings put secure show_ime_with_hard_keyboard 0")
        shell("for keyboard in $(ime list -s); do ime disable $keyboard; done")
        shell("svc power stayon true")
        if self.app == APPS["phone"]:
            # Fewer points to draw. Without a graphics card the emulator breaks down over a phone's full number.
            shell("wm size 884x1104; wm density 210" if folds else "wm size 720x1600; wm density 280")
            if int(shell("getprop ro.build.version.sdk")) > 30:
                # The app's moving glass and wallpapers only came in with later versions. They rest while the phone
                # saves power, and otherwise take seconds for one picture here.
                shell("settings put system screen_off_timeout 7200000; dumpsys battery unplug; cmd power set-mode 1")
                shell("settings put global animator_duration_scale 0")

    def find(self, words):
        parts = self.parts()
        # A slow emulator makes the launcher and sometimes the app hang, and Android asks about it.
        for text, _ in parts:
            if re.search("isn.t responding", text):
                answer = "Wait" if "NUVIO" in text.upper() else "Close app"
                x, y = next(place for text, place in parts if text == answer)
                shell(f"input tap {x} {y}")
                return None
        return next((place for text, place in parts if re.fullmatch(words, text, re.IGNORECASE)), None)

    def reach(self, words):
        """Finds `words`, further down too. What has only just come up lies under Android's own bar still."""
        wide, high = self.screen().size
        if (place := self.find(words)) and place[1] < high * 0.93:
            return place
        shell(f"input swipe {wide // 2} {high * 4 // 5} {wide // 2} {high // 4} 1200")
        time.sleep(1)
        return self.find(words)

    def tap(self, words, seconds=20, below=False):
        try:
            x, y = until(lambda: (self.reach if below else self.find)(words), seconds, "", self.alive)
        except Problem as problem:
            if str(problem):
                raise Problem(f"{problem}. {self.crash()}") from None
            self.look("lost", 0)
            raise Problem(f"Nothing on the screen says {words!r}. It says: {self.words()}") from None
        shell(f"input tap {x} {y}")
        time.sleep(1.5)


def install(device, file):
    with device.tester.step("Install", needed=True) as note:
        began = time.time()
        kinds = ["--abi", os.environ["TEST_ABI"]] if os.environ.get("TEST_ABI") else []
        adb("install", "-r", *kinds, str(file), timeout=240)
        note["text"] = f"{time.time() - began:.0f} seconds"
    adb("logcat", "-c")


def start(device, seconds):
    with device.tester.step("Start", needed=True) as note:
        # Android is busy with itself after its first start, and an app opened then doesn't get to answer.
        end = time.time() + 150
        while time.time() < end and float(shell("cat /proc/loadavg").split()[0]) > 3:
            time.sleep(5)
        began = time.time()
        device.start()
        until(device.alive, 30, "The app didn't start")
        until(lambda: not blank(device.screen()), seconds, f"The screen stayed empty. {device.crash()}", device.alive)
        note["text"] = f"First picture after {time.time() - began:.0f} seconds"
        device.look("start", 12)


def finish(device):
    with device.tester.step("No crash in Android's log") as note:
        time.sleep(1)
        if crash := device.crash():
            raise Problem(crash)
        hung = len(re.findall(rf"ActivityManager: ANR in {re.escape(device.app)}", (device.tester.out / "log.txt").read_text(encoding="utf-8")))
        if hung:
            note["text"] = f"It didn't answer for 5 seconds {hung} times. These emulators are very slow, so a real device may not do that"


def playing(device):
    """Fails unless a film is on the screen and moves."""
    until(lambda: asked("/film.mp4"), 45, "The player never asked for the film", device.alive)
    first = device.look("playing", 8)
    second = device.look("playing-on", 4)
    if blank(second):
        raise Problem("The film was asked for, but the screen is empty")
    if changed(first, second) == 0:
        raise Problem("The picture of the film stands still")


def use_tv(device):
    tester = device.tester
    pages = ["Home", "Search", "Live TV", "Music", "Library", "Downloads", "Add-ons", "Settings"]
    if tester.facts.get("version", "").startswith("0."):
        pages.remove("Music")

    def go(page):
        """Opens a page from the navigation at the left. Pressing up often enough always ends at Home."""
        # Not with Back, because Back on Home closes the app.
        device.key(*["DPAD_LEFT"] * 4, *["DPAD_UP"] * len(pages), *["DPAD_DOWN"] * pages.index(page), "DPAD_CENTER")

    with tester.step("Add an add-on by typing its link", needed=True):
        # The third card of the first screen.
        device.key("DPAD_RIGHT", "DPAD_RIGHT", "DPAD_CENTER")
        device.look("add-ons")
        device.write(ADDON)
        device.look("link")
        device.key("DPAD_DOWN", "DPAD_CENTER")
        until(lambda: asked("/manifest.json"), 20, "The app never asked for the add-on", device.alive)
        device.look("add-on", 3)

    with tester.step("Open every page with the remote") as note:
        before, same = device.look("before"), []
        for page in pages[1:]:
            go(page)
            image = device.look(page.lower().replace(" ", "-"))
            if changed(before, image) < 0.01:
                same.append(page)
            before = image
        if same:
            raise Problem(f"Nothing changed on the screen for {', '.join(same)}")
        note["text"] = ", ".join(pages[1:])

    with tester.step("Films show on Home"):
        go("Home")
        until(lambda: asked("/catalog/"), 20, "Home never asked for films", device.alive)
        until(lambda: asked("/poster/"), 20, "Home never asked for posters", device.alive)
        device.look("home-films", 4)

    with tester.step("Search"):
        go("Search")
        device.write("halfway")
        until(lambda: asked("search=halfway"), 20, "The search never reached the add-on", device.alive)
        device.look("found", 3)

    with tester.step("Open a film and play it"):
        go("Home")
        time.sleep(3)
        device.key("DPAD_CENTER")
        device.look("film", 3)
        for _ in range(3):
            if asked("/film.mp4"):
                break
            device.key("DPAD_CENTER")
            time.sleep(4)
        playing(device)

    with tester.step("Play on with subtitles for over a minute") as note:
        # The app listens to the sound to line the subtitles up. On a slow TV that once stopped the picture.
        device.key("CAPTIONS")
        device.look("subtitles")
        device.key("DPAD_DOWN", "DPAD_CENTER")
        until(lambda: asked("/subtitles.srt"), 20, "The player never asked for the subtitles", device.alive)
        device.look("subtitles-chosen")
        device.key("BACK")
        before, still, longest = device.look("subtitles-shown", 4), 0, 0
        end = time.time() + 80
        while time.time() < end:
            time.sleep(1.5)
            image = device.screen()
            still = still + 1 if changed(before, image) < 0.002 else 0
            longest, before = max(longest, still), image
        device.look("subtitles-later", 0)
        if longest > 2:
            raise Problem(f"The picture stood still for {longest} looks in a row, 2 seconds apart")
        note["text"] = "The picture kept moving"

    with tester.step("Leave the film with Back"):
        device.key("BACK", "BACK")
        device.look("after-film")


def use_phone(device, folds):
    tester = device.tester

    with tester.step("Go in without an account", needed=True):
        device.tap("Continue without account", 60)
        try:
            until(lambda: device.find("Open Addons|Add Profile"), 40, "Neither Home nor the profiles came", device.alive)
        except Problem as problem:
            device.look("lost", 0)
            raise Problem(f"{problem}. The screen says: {device.words()}") from None
        if device.find("Add Profile"):
            device.look("profiles", 0)
            device.tap("Add Profile")
            device.look("new-profile")
            device.fill("Tester")
            device.tap("Create|Save|Done|Create Profile|Save Profile", 180, below=True)
            device.look("profile", 4)
            # The app asks for a theme then, on a foldable for the hand, and sometimes who is watching.
            # A tap can get lost on a slow emulator, so the button before is tried again too.
            ways = ("Start with .*", "Done", "Create Profile", "Tester")
            for _ in range(8):
                if device.find("Open Addons") and not device.find("Done"):
                    break
                if way := next(filter(device.find, ways), None):
                    device.tap(way, below=way == "Create Profile")
                device.look("way-in", 4)
            else:
                raise Problem(f"Home never came. The screen says: {device.words()}")
        device.look("home", 6)

    with tester.step("Add an add-on by typing its link", needed=True):
        if not device.find("Install Addon"):
            device.tap("Open Addons", 40)
        device.look("add-ons")
        device.fill(ADDON)
        device.look("link")
        device.tap("Install Addon")
        until(lambda: asked("/manifest.json"), 20, "The app never asked for the add-on", device.alive)
        device.look("add-on", 3)
        device.tap("Done")

    with tester.step("Films show on Home"):
        device.key("BACK")
        if not device.find("Halfway"):
            device.tap("Home")
        until(lambda: asked("/catalog/"), 20, "Home never asked for films", device.alive)
        until(lambda: asked("/poster/"), 20, "Home never asked for posters", device.alive)
        device.look("home-films", 4)

    with tester.step("Open every page") as note:
        before, same = device.look("before", 0), []
        for page in ("Search", "Library", "Profile", "Home"):
            device.tap(page)
            image = device.look(page.lower())
            if changed(before, image) < 0.01:
                same.append(page)
            before = image
        if same:
            raise Problem(f"Nothing changed on the screen for {', '.join(same)}")

    with tester.step("Search"):
        device.tap("Search")
        device.fill("halfway")
        until(lambda: asked("search=halfway"), 20, "The search never reached the add-on", device.alive)
        device.look("found", 3)

    with tester.step("Open a film and play it"):
        shell("am start -a android.intent.action.VIEW -d 'nuvio://meta?type=movie&id=test:halfway' " + device.app)
        device.look("film", 6)
        device.tap("Play|Watch|Play Movie")
        if not asked("/film.mp4"):
            device.look("streams", 3)
        if not asked("/film.mp4"):
            device.tap(".*1080p.*")
        playing(device)

    if folds:
        with tester.step("Fold and unfold while the film plays") as note:
            for posture, angle in (("half-open", 90), ("closed", 0), ("open", 180)):
                adb("emu", "sensor", "set", "hinge-angle0", str(angle))
                device.look(posture, 5)
            note["text"] = "Half open, closed and open"

    with tester.step("Leave the film with Back"):
        device.key("BACK", "BACK")
        device.look("after-film")


def main():
    kind, name, out = sys.argv[1:4]
    tester = check.Tester(name, out)
    device = Device(kind, tester)
    tester.facts["system"] = f"Android {shell('getprop ro.build.version.release').strip()}, {shell('getprop ro.product.cpu.abilist').strip()}"
    pretend.start(everywhere=True)
    with tempfile.TemporaryDirectory() as folder:
        try:
            device.ready("--folds" in sys.argv)
            install(device, check.fetch(tester, {"tv": "android-tv"}.get(kind, kind), folder))
            start(device, 60)
            if "--only-start" in sys.argv:
                pass
            elif kind == "tv":
                use_tv(device)
            else:
                use_phone(device, "--folds" in sys.argv)
        except check.Stop:
            pass
        finish(device)
    sys.exit(tester.finish())


if __name__ == "__main__":
    main()
