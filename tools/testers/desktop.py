#!/usr/bin/env python3
"""Installs NUVIO MAX on this computer and uses it with the keyboard, as a person would.

    python3 desktop.py "Windows 11" FOLDER_FOR_RESULTS

Works on Windows, macOS and Linux (X11, or Wayland with sway). Needs Pillow. See README.md.
"""
import json
import os
import pathlib
import platform
import shutil
import subprocess
import sys
import tempfile
import time

import check
import pretend
from check import Problem, asked, blank, changed, until

PAGES = ["Home", "Search", "Live TV", "Music", "Library", "Downloads", "Add-ons", "Settings"]
ADDON = "http://127.0.0.1:7000/manifest.json"


def run(*command, **more):
    done = subprocess.run([str(part) for part in command], capture_output=True, text=True, **more)
    if done.returncode:
        raise RuntimeError(f"{command[0]} ended with {done.returncode}: {(done.stderr or done.stdout).strip()[-300:]}")
    return done.stdout


class Linux:
    device = "linux"
    slow = 0
    # wtype plugs a keyboard in and out again each time. Programs need a moment to notice it.
    wait = ["-s", "400"]

    def install(self, tester, file, folder):
        with tester.step("Make the AppImage runnable", needed=True):
            file.chmod(0o755)
        self.program = file
        # Containers have no FUSE. AppImages unpack themselves then.
        if not pathlib.Path("/dev/fuse").exists():
            os.environ["APPIMAGE_EXTRACT_AND_RUN"] = "1"
        self.wayland = bool(os.environ.get("WAYLAND_DISPLAY"))
        with tester.step("Every library it needs is there"):
            run(file, "--appimage-extract", cwd=folder)
            packed = pathlib.Path(folder, "squashfs-root/usr")
            find = {**os.environ, "LD_LIBRARY_PATH": f"{packed}/lib:{packed}/lib/spare"}
            files = [*packed.glob("lib/lib*.so*"), *packed.glob("bin/*")]
            found = subprocess.run(["ldd", *map(str, files)], capture_output=True, text=True, env=find).stdout
            missing = sorted({line.split()[0] for line in found.splitlines() if "not found" in line})
            if missing:
                raise Problem(f"Neither the app nor this system has {', '.join(missing)}")

    def window(self, process):
        if self.wayland:
            return '"name": "NUVIO MAX"' in run("swaymsg", "-t", "get_tree", "-r")
        return subprocess.run(["xdotool", "search", "--onlyvisible", "--name", "^NUVIO MAX$"], capture_output=True).stdout

    def size(self, process):
        """The window's width and height, in the screen's own pixels."""
        if self.wayland:
            tree = [json.loads(run("swaymsg", "-t", "get_tree", "-r"))]
            for part in tree:
                if part.get("name") == "NUVIO MAX":
                    return part["rect"]["width"], part["rect"]["height"]
                tree += part.get("nodes", []) + part.get("floating_nodes", [])
        lines = run("xdotool", "getwindowgeometry", "--shell", self.window(process).split()[-1].decode()).splitlines()
        found = dict(line.split("=", 1) for line in lines)
        return int(found["WIDTH"]), int(found["HEIGHT"])

    def front(self, process):
        if not self.wayland:
            window = self.window(process).split()[-1]
            run("xdotool", "windowactivate", "--sync", window.decode())

    def key(self, name, control=False):
        if self.wayland:
            names = {"Enter": "Return"}
            # A real keyboard tells of the Control key itself too, and the app listens for that.
            hold, drop = (["-M", "ctrl", "-P", "Control_L"], ["-p", "Control_L", "-m", "ctrl"]) if control else ([], [])
            return run("wtype", *self.wait, *hold, "-k", names.get(name, name), *drop)
        name = {"Enter": "Return"}.get(name, name)
        run("xdotool", "key", f"ctrl+{name}" if control else name)

    def write(self, text):
        run(*(["wtype", *self.wait, "-d", "40", text] if self.wayland else ["xdotool", "type", "--delay", "40", text]))

    def screen(self):
        from PIL import Image

        with tempfile.NamedTemporaryFile(suffix=".png") as file:
            run(*(["grim", file.name] if self.wayland else ["import", "-window", "root", file.name]))
            return Image.open(file.name).copy()

    def close(self, process):
        if self.wayland:
            run("swaymsg", '[title="NUVIO MAX"] kill')
        else:
            self.front(process)
            run("xdotool", "key", "alt+F4")

    def uninstall(self, tester):
        pass


class Mac:
    device = "macos"
    # GitHub's Macs have no graphics card and take seconds for one picture.
    # This many seconds more are given for each step.
    slow = 12
    # Where the keys are on a US keyboard.
    codes = {"Enter": 36, "Escape": 53, "Down": 125, "Up": 126} | {
        letter: code
        for code, letter in enumerate("asdfhgzxcv\0bqweryt123465=97-80]ou[ip\0lj'k;\\,/nm.")
        if letter != "\0"
    }

    def install(self, tester, file, folder):
        with tester.step("Copy the app from the disk image", needed=True) as note:
            disk = pathlib.Path(folder, "disk")
            run("hdiutil", "attach", "-quiet", "-nobrowse", "-mountpoint", disk, file)
            app = next(disk.glob("*.app"))
            self.app = pathlib.Path("/Applications", app.name)
            run("ditto", app, self.app)
            run("hdiutil", "detach", "-quiet", disk)
            self.program = next((self.app / "Contents/MacOS").iterdir())
            note["text"] = run("lipo", "-archs", self.program).strip()
        with tester.step("The app's signature is whole") as note:
            whole = subprocess.run(["codesign", "--verify", "--deep", "--strict", str(self.app)], capture_output=True, text=True)
            if whole.returncode:
                raise Problem(whole.stderr.strip())
            known = subprocess.run(["spctl", "--assess", str(self.app)], capture_output=True).returncode == 0
            note["text"] = "Apple knows the maker" if known else "Not signed by Apple, so people have to choose Open Anyway once"

    def launch(self, home, log, words):
        """Opens it as Finder does. A program started from a terminal doesn't get the keyboard."""
        kept = {"NUVIO_MAX_HOME": home, "NUVIO_MAX_PLAYER_LOG": log}
        settings = [part for name, value in kept.items() for part in ("--env", f"{name}={value}")]
        # `open` waits here until the app ends.
        return subprocess.Popen(["open", "-n", "-W", *settings, "--stdout", words, "--stderr", words, self.app])

    def pid(self):
        found = subprocess.run(["pgrep", "-f", str(self.program)], capture_output=True, text=True).stdout.split()
        return int(found[0]) if found else 0

    def bounds(self):
        """The place and size of the app's largest window, in points."""
        import Quartz

        windows = Quartz.CGWindowListCopyWindowInfo(Quartz.kCGWindowListOptionOnScreenOnly, Quartz.kCGNullWindowID)
        own = [window["kCGWindowBounds"] for window in windows if window["kCGWindowOwnerPID"] == self.pid() and window["kCGWindowLayer"] == 0]
        return max(own, key=lambda place: place["Width"] * place["Height"], default=None)

    def window(self, process):
        return self.bounds()

    def size(self, process):
        import Quartz

        # A picture of a sharp screen has two pixels for each point.
        sharp = self.screen().size[0] / Quartz.CGDisplayBounds(Quartz.CGMainDisplayID()).size.width
        return round(self.bounds()["Width"] * sharp), round(self.bounds()["Height"] * sharp)

    def shrink(self, process):
        """Fewer pixels take less time."""
        tell = f'tell application "System Events" to tell (first process whose unix id is {self.pid()})'
        subprocess.run(["osascript", "-e", f"{tell} to set size of window 1 to {{900, 580}}"], capture_output=True, timeout=60)

    def front(self, process):
        """Clicks the title, which gives the window the keyboard."""
        import Quartz

        place = self.bounds()
        point = (place["X"] + place["Width"] / 2, place["Y"] + 12)
        for kind in (Quartz.kCGEventMouseMoved, Quartz.kCGEventLeftMouseDown, Quartz.kCGEventLeftMouseUp):
            Quartz.CGEventPost(Quartz.kCGHIDEventTap, Quartz.CGEventCreateMouseEvent(None, kind, point, Quartz.kCGMouseButtonLeft))
            time.sleep(0.1)

    def key(self, name, control=False):
        import Quartz

        def press(code, down, flags):
            event = Quartz.CGEventCreateKeyboardEvent(None, code, down)
            Quartz.CGEventSetFlags(event, flags)
            Quartz.CGEventPost(Quartz.kCGHIDEventTap, event)
            time.sleep(0.04)

        # A real keyboard tells of the held key itself too, and the app listens for that.
        code, held, flags = self.codes.get(name), None, 0
        if control:
            held, flags = 55, Quartz.kCGEventFlagMaskCommand
        elif name == ":":
            code, held, flags = self.codes[";"], 56, Quartz.kCGEventFlagMaskShift
        if held:
            press(held, True, flags)
        press(code, True, flags)
        press(code, False, flags)
        if held:
            press(held, False, 0)

    def write(self, text):
        for letter in text:
            self.key(letter)

    def screen(self):
        from PIL import Image

        with tempfile.NamedTemporaryFile(suffix=".png") as file:
            run("screencapture", "-x", file.name)
            return Image.open(file.name).copy()

    def close(self, process):
        self.front(process)
        self.key("q", control=True)

    def kill(self):
        subprocess.run(["pkill", "-9", "-f", str(self.program)])

    def uninstall(self, tester):
        shutil.rmtree(self.app)


class Windows:
    device = "windows"
    slow = int(os.environ.get("TEST_SLOW") or 0)
    codes = {"Enter": 0x0D, "Escape": 0x1B, "Down": 0x28, "Up": 0x26, "ctrl": 0x11, "alt": 0x12}
    extended = {"Down", "Up"}

    def __init__(self):
        import ctypes

        self.user = ctypes.windll.user32
        self.user.SetProcessDPIAware()

    def links(self):
        """The shortcuts the installer makes."""
        shell = "[Environment]::GetFolderPath('Programs'); [Environment]::GetFolderPath('Desktop')"
        return [pathlib.Path(line, "NUVIO MAX.lnk") for line in run("powershell", "-NoProfile", "-Command", shell).splitlines()]

    def install(self, tester, file, folder):
        self.home = pathlib.Path(os.environ["LOCALAPPDATA"], "Programs", "NUVIO MAX")
        with tester.step("Run the installer", needed=True) as note:
            run(file, "/S", timeout=180)
            self.program = self.home / "NUVIO MAX.exe"
            if not self.program.exists():
                raise Problem("The installer finished, but the app isn't there")
            missing = [str(link) for link in self.links() if not link.exists()]
            if missing:
                raise Problem(f"The installer made no shortcut at {' or '.join(missing)}")
            signed = run("powershell", "-NoProfile", "-Command", f"(Get-AuthenticodeSignature '{file}').Status").strip()
            note["text"] = "Signed" if signed == "Valid" else "Not signed, so Windows shows people a warning first"
        with tester.step("The player's library loads"):
            # In a process of its own, because a loaded library can't be uninstalled.
            # The app brings a spare vulkan-1.dll, and opens it first where Windows has none.
            load = """import ctypes, os, sys
os.add_dll_directory(sys.argv[1])
spare = os.path.join(sys.argv[1], "spare", "vulkan-1.dll")
try:
    ctypes.WinDLL("vulkan-1.dll")
except OSError:
    if os.path.exists(spare):
        ctypes.WinDLL(spare)
ctypes.WinDLL(sys.argv[2])"""
            loads = lambda name: subprocess.run([sys.executable, "-c", load, str(self.home), str(name)], capture_output=True).returncode == 0
            library = self.home / "libmpv-2.dll"
            if not loads(library):
                import pefile

                with pefile.PE(str(library), fast_load=True) as wanted:
                    wanted.parse_data_directories(directories=[pefile.DIRECTORY_ENTRY["IMAGE_DIRECTORY_ENTRY_IMPORT"]])
                    missing = [name for entry in wanted.DIRECTORY_ENTRY_IMPORT if not loads(name := entry.dll.decode())]
                raise Problem(f"libmpv-2.dll can't be opened. This system has no {', '.join(missing) or 'function it needs'}")
        # Test machines have no graphics card, and the app needs one. These files stand in for its driver.
        for driver in pathlib.Path(os.environ["TEST_DRIVER"]).glob("*.dll") if os.environ.get("TEST_DRIVER") else []:
            shutil.copy(driver, self.home)
            self.drivers = [*getattr(self, "drivers", []), self.home / driver.name]

    def window(self, process):
        import ctypes

        found = []

        def look(window, _):
            owner = ctypes.c_ulong()
            self.user.GetWindowThreadProcessId(ctypes.c_void_p(window), ctypes.byref(owner))
            if owner.value == process.pid and self.user.IsWindowVisible(ctypes.c_void_p(window)):
                found.append(window)
            return True

        kind = ctypes.WINFUNCTYPE(ctypes.c_bool, ctypes.c_void_p, ctypes.c_void_p)
        self.user.EnumWindows(kind(look), 0)
        return found[0] if found else None

    def size(self, process):
        import ctypes

        edges = (ctypes.c_long * 4)()
        self.user.GetClientRect(ctypes.c_void_p(self.window(process)), edges)
        return edges[2], edges[3]

    def shrink(self, process):
        import ctypes

        self.user.SetWindowPos(ctypes.c_void_p(self.window(process)), None, 0, 0, 900, 580, 0x0004)

    def front(self, process):
        import ctypes

        # Windows lets a program take the front only after a key was pressed.
        self.tap("alt")
        self.user.SetForegroundWindow(ctypes.c_void_p(self.window(process)))

    def covering(self, process):
        """The name of another program's window in front of the app, which would get the keys."""
        import ctypes

        for again in range(10 + self.slow // 2):
            window = ctypes.c_void_p(self.user.GetForegroundWindow())
            owner = ctypes.c_ulong()
            self.user.GetWindowThreadProcessId(window, ctypes.byref(owner))
            if owner.value == process.pid:
                return None
            if again % 10 == 5:
                # An empty place at the top of the window, because Windows always gives a clicked window the keys.
                edges = (ctypes.c_long * 4)()
                self.user.GetWindowRect(ctypes.c_void_p(self.window(process)), edges)
                self.user.SetCursorPos(edges[0] + 200, edges[1] + 60)
                self.user.mouse_event(2, 0, 0, 0, 0)
                self.user.mouse_event(4, 0, 0, 0, 0)
            elif again % 10 == 0:
                self.front(process)
            time.sleep(1)
        name = ctypes.create_unicode_buffer(200)
        self.user.GetWindowTextW(window, name, 200)
        return name.value or "without a name"

    def tap(self, name, hold=None):
        code = self.codes.get(name) or self.user.VkKeyScanW(ord(name)) & 0xFF
        shift = 0x10 if name not in self.codes and self.user.VkKeyScanW(ord(name)) & 0x100 else None
        held = [key for key in (hold and self.codes[hold], shift) if key]
        flags = 1 if name in self.extended else 0
        for key in held:
            self.user.keybd_event(key, self.user.MapVirtualKeyW(key, 0), 0, 0)
        self.user.keybd_event(code, self.user.MapVirtualKeyW(code, 0), flags, 0)
        time.sleep(0.03)
        self.user.keybd_event(code, self.user.MapVirtualKeyW(code, 0), flags | 2, 0)
        for key in reversed(held):
            self.user.keybd_event(key, self.user.MapVirtualKeyW(key, 0), 2, 0)
        time.sleep(0.03)

    def key(self, name, control=False):
        self.tap(name, "ctrl" if control else None)

    def write(self, text):
        for letter in text:
            self.tap(letter)

    def screen(self):
        from PIL import ImageGrab

        return ImageGrab.grab()

    def close(self, process):
        import ctypes

        self.user.PostMessageW(ctypes.c_void_p(self.window(process)), 0x0010, 0, 0)

    def uninstall(self, tester):
        with tester.step("Uninstall") as note:
            def free(driver):
                try:
                    driver.unlink(missing_ok=True)
                    return True
                except PermissionError:
                    # The app hasn't quite ended.
                    return False

            for driver in getattr(self, "drivers", []):
                until(lambda: free(driver), 30, f"{driver.name} is still in use")
            run(self.home / "Uninstall.exe", "/S", timeout=120)
            until(lambda: not self.program.exists(), 30, "The uninstaller left the app behind")
            time.sleep(2)
            left = [str(path) for path in [*self.links(), self.home] if path.exists()]
            if left:
                raise Problem(f"The uninstaller left {', '.join(left)}")
            note["text"] = "Nothing left behind"


class App:
    """The app while it runs."""

    def __init__(self, system, tester, home):
        self.log = tester.out.resolve() / "player.log"
        self.words = tester.out / "app.txt"
        self.system = system
        environment = {name: value for name, value in os.environ.items() if not name.lower().endswith("_proxy")}
        environment |= {"NUVIO_MAX_HOME": str(home), "NUVIO_MAX_PLAYER_LOG": str(self.log)}
        if hasattr(system, "launch"):
            self.words.touch()
            self.process = system.launch(home, self.log, self.words)
            return
        with open(self.words, "a") as words:
            self.process = subprocess.Popen([str(system.program)], env=environment, stdout=words, stderr=words)

    def alive(self):
        return self.process.poll() is None

    def last_words(self):
        """The code it ended with, if it has, and what it wrote last."""
        lines = self.words.read_text(errors="replace").strip().splitlines()
        code = self.process.poll()
        ended = f"Its code is {code & 0xFFFFFFFF:#x}. " if code is not None else ""
        return ended + " ".join(lines[-3:])[:400]

    def open(self, seconds):
        """Waits for the window and its first real picture."""
        try:
            until(lambda: self.system.window(self.process), seconds, "No window came", self.alive)
        except Problem as problem:
            raise Problem(f"{problem}. {self.last_words()}") from None
        self.system.front(self.process)
        return until(lambda: (lambda image: None if blank(image) else image)(self.system.screen()), 30, "The window stayed empty", self.alive)

    def kill(self):
        if hasattr(self.system, "kill"):
            self.system.kill()
        self.process.kill()
        self.process.wait()

    def close(self):
        self.system.close(self.process)
        try:
            return self.process.wait(40)
        except subprocess.TimeoutExpired:
            self.kill()
            raise Problem("The app didn't close within 40 seconds") from None


def use(tester, system, folder):
    home = pathlib.Path(folder, "home")
    home.mkdir()
    # A machine that takes seconds for one picture gets a small window, no costly light and more time.
    slow = system.slow
    light = {"rays": False, "bounce": False, "reduce_motion": True} if slow else {}
    # Moving wallpapers would make every picture different from the one before.
    kept = home / "nuvio-max.json"
    kept.write_text(json.dumps({"settings": {"moving": False, **light}}))
    app = None

    def look(name, wait=1.5, before=None):
        """Takes a picture after `wait` seconds. A slow machine gets more, until it shows something else than `before`."""
        time.sleep(wait)
        end = time.time() + slow
        while time.time() < end and (before is None or changed(before, system.screen()) < 0.002):
            time.sleep(0.5)
        if not app.alive():
            raise Problem(f"The app stopped by itself. {app.last_words()}")
        image = system.screen()
        tester.picture(name, image)
        return image

    try:
        with tester.step("Start", needed=True) as note:
            began = time.time()
            app = App(system, tester, home)
            app.open(90)
            note["text"] = f"Window after {time.time() - began:.0f} seconds"
            # Its opening animation.
            look("start", 6)

        with tester.step("The window fits the screen") as note:
            wide, high = system.size(app.process)
            screen = system.screen().size
            note["text"] = f"{wide} x {high} on a screen of {screen[0]} x {screen[1]}"
            if wide > screen[0] or high > screen[1]:
                raise Problem(f"The window is {wide} x {high}, but the screen {screen[0]} x {screen[1]}, so its edge can't be seen")
        if slow:
            system.shrink(app.process)

        pages = PAGES if not tester.facts.get("version", "").startswith("0.") else [page for page in PAGES if page != "Music"]
        with tester.step("Open every page") as note:
            before = look("again")
            same, asked_by_windows = [], False
            for number, page in list(enumerate(pages, 1))[1:] + [(1, "Home")]:
                other = hasattr(system, "covering") and system.covering(app.process)
                if other:
                    tester.picture("covered", system.screen())
                if other == "Windows Security":
                    # The first time a program listens on the network, Windows asks whether it may.
                    asked_by_windows = True
                    system.tap("Escape")
                    time.sleep(3)
                    other = system.covering(app.process)
                if other:
                    raise Problem(f"The window {other!r} covers the app, so this can't be tested")
                system.key(str(number), control=True)
                image = look(page.lower().replace(" ", "-"), before=before)
                if changed(before, image) < 0.002:
                    same.append(page)
                before = image
            if same:
                raise Problem(f"Nothing changed on the screen for {', '.join(same)}")
            note["text"] = ", ".join(pages)
            if asked_by_windows:
                note["text"] += ". Windows Security asked a question, see the picture"
            if slow > 30:
                note["text"] += ". This machine is too slow to type and play, so its test ends here"
        if slow > 30:
            return

        def add():
            system.write(ADDON)
            look("link", 0.5)
            system.key("Enter")
            until(lambda: asked("/manifest.json"), 15 + slow, "The app never asked for the add-on", app.alive)

        system.key(str(pages.index("Add-ons") + 1), control=True)
        time.sleep(3 + slow / 2)
        with tester.step("The Add-ons page takes a link at once, without a click"):
            add()

        with tester.step("Add an add-on by typing its link", needed=True):
            if not asked("/manifest.json"):
                # Moving the focus once wakes the field.
                system.key("Down")
                system.key("Up")
                time.sleep(0.5 + slow / 4)
                add()
            until(lambda: "7000" in kept.read_text(), 15, "The add-on wasn't kept", app.alive)
            look("add-on")

        with tester.step("Films show on Home"):
            system.key("1", control=True)
            until(lambda: asked("/catalog/"), 20 + slow, "Home never asked for films", app.alive)
            until(lambda: asked("/poster/"), 20 + slow, "Home never asked for posters", app.alive)
            look("home-films", 4)

        with tester.step("Search"):
            system.key("f", control=True)
            time.sleep(1 + slow / 4)
            system.write("halfway")
            until(lambda: asked("search=halfway"), 20 + slow, "The search never reached the add-on", app.alive)
            look("found", 3)

        with tester.step("Open a film"):
            system.key("Down")
            time.sleep(1 + slow / 4)
            system.key("Enter")
            until(lambda: asked("/stream/movie/test:halfway") or asked("/meta/movie/test:halfway"), 20 + slow, "The film's page never opened", app.alive)
            look("film", 3)

        with tester.step("Play it") as note:
            system.key("Enter")
            try:
                until(lambda: asked("/film.mp4"), 8 + slow, "", app.alive)
            except Problem:
                # The list of streams is open. The first one is chosen.
                look("streams", 0)
                system.key("Enter")
                until(lambda: asked("/film.mp4"), 20 + slow, "The player never asked for the film", app.alive)
            began = time.time()
            until(lambda: app.log.exists() and "first video frame" in app.log.read_text(errors="replace"), 90, "No picture of the film came", app.alive)
            note["text"] = f"First picture {time.time() - began:.0f} seconds after the film was asked for"
            if blank(look("playing", 7)):
                raise Problem("The player says it plays, but the screen is empty")

        with tester.step("Leave the film and close the app") as note:
            system.key("Escape")
            time.sleep(2)
            look("after-film")
            code = app.close()
            if code:
                raise Problem(f"The app ended with error {code}. {app.last_words()}")

        with tester.step("Start again: the add-on and the film's place are kept") as note:
            if app.alive():
                app.kill()
            data = json.loads(kept.read_text(encoding="utf-8"))
            if not data.get("addons"):
                raise Problem("The add-on is gone")
            since = len(pretend.asked)
            app = App(system, tester, home)
            app.open(60)
            until(lambda: asked("/catalog/", since), 30, "Home stayed without films", app.alive)
            look("second-start", 5)
            if not data.get("progress"):
                raise Problem("Where the film was left isn't kept")
            note["text"] = f"Left at {data['progress'][0]['position']:.0f} seconds"
    finally:
        if app and app.alive():
            app.kill()


def main():
    name, out = sys.argv[1:3]
    tester = check.Tester(name, out)
    tester.facts["system"] = platform.platform()
    system = {"Linux": Linux, "Darwin": Mac, "Windows": Windows}[platform.system()]()
    pretend.start()
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as folder:
        try:
            file = check.fetch(tester, system.device, folder)
            system.install(tester, file, folder)
            try:
                use(tester, system, folder)
            finally:
                system.uninstall(tester)
        except check.Stop:
            pass
    sys.exit(tester.finish())


if __name__ == "__main__":
    main()
