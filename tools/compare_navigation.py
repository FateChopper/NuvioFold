#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Compare wide tab timing on one disposable CI emulator with two empty guests."""
import os
import re
from statistics import median
import subprocess
from time import sleep
import xml.etree.ElementTree as ET

from measure_motion import PACKAGE, summarize


def adb(*args):
    return subprocess.check_output(
        ["adb", "-s", "emulator-5554", *map(str, args)], text=True,
        errors="replace", timeout=75 if args[0] == "install" else 30)


def shell(*args):
    return adb("shell", *args).strip()


def tap(button):
    shell("input", "tap", *button[:2])
    sleep(1.5)


def read_screen():
    try:
        result = shell("uiautomator", "dump", "/sdcard/compare.xml")
        if "ERROR:" in result:
            return {}
        ui = ET.fromstring(adb("exec-out", "cat", "/sdcard/compare.xml"))
    except (ET.ParseError, subprocess.SubprocessError):
        return {}
    targets = {}
    for node in ui.iter("node"):
        x, y, r, b = map(int, re.findall(r"-?\d+", node.get("bounds", "")))
        if r <= x or b <= y:
            continue
        point = ((x+r)//2, (y+b)//2, node.get("selected") == "true" or node.get("checked") == "true")
        if node.get("package") == "android" and node.get("text") == "Close app":
            if any("Quickstep isn" in n.get("text", "") for n in ui.iter("node")):
                print("Dismissed Android launcher dialog")
                tap(point)
                return {}
        if node.get("package") not in (PACKAGE, "com.android.permissioncontroller"):
            continue
        if node.get("class") == "android.widget.EditText" and not node.get("text"):
            targets.setdefault("Empty input", point)
        for key in ("text", "content-desc"):
            for part in node.get(key, "").splitlines():
                label = part.strip()
                if label and (label not in targets or (label in {"Home", "Library", "Profile"}
                                                       and point[1] > targets[label][1])):
                    targets[label] = point
    return targets


def locate(*labels, scroll=False, selected=False):
    for _ in range(6):
        items = read_screen()
        for label in labels:
            target = items.get(label)
            if target and (not selected or (target[2] and target[1] > 800)):
                if not scroll or target[1] < 1400:
                    return target
        if scroll and items:
            shell("input", "swipe", 420, 1120, 420, 480, 450)
        sleep(1)
    raise RuntimeError(f"Missing expected control {labels}, selected={selected}, visible={list(items)[:18]}")


def guest():
    tap(locate("Continue Without Account"))
    created = False
    for _ in range(14):
        items = read_screen()
        if {"Profile", "Home", "Library"} <= items.keys():
            return
        if not created and "Manage Profiles" in items and "FoldTest" not in items:
            tap(items["Manage Profiles"])
            tap(locate("Add Profile"))
            tap(locate("Empty input", "Profile name", scroll=True))
            shell("input", "text", "FoldTest")
            sleep(0.8)
            if "mInputShown=true" in shell("dumpsys", "input_method"):
                shell("input", "keyevent", 4)
                sleep(0.8)
            tap(locate("Create Profile", scroll=True))
            created = True
            continue
        for label in ("Done", "Don't allow", "Don’t allow", "Not now", "Skip",
                      "Skip for now", "Later", "Got it", "Get Started", "Continue",
                      "FoldTest", "Main", "Guest", "Default", "User"):
            if label in items:
                tap(items[label])
                break
        else:
            sleep(1)
    raise RuntimeError("Could not enter the disposable guest profile")


def install(code):
    print(f"Starting guest {code}")
    shell("wm", "size", "720x1500")
    shell("settings", "put", "global", "animator_duration_scale", 1)
    shell("settings", "put", "system", "screen_off_timeout", 1800000)
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    adb("install", f"apk-{code}/test/smoke.apk")
    if not re.search(rf"\bversionCode={code}\b", shell("dumpsys", "package", PACKAGE)):
        raise RuntimeError("Wrong APK or version code")
    entry = shell("cmd", "package", "resolve-activity", "--brief",
                  "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER",
                  PACKAGE).splitlines()[-1]
    if not entry.startswith(PACKAGE + "/com.nuvio.app.launcher."):
        raise RuntimeError("Wrong app launcher")
    adb("logcat", "-c")
    shell("am", "start", "-W", "-n", entry, "-a", "android.intent.action.MAIN",
          "-c", "android.intent.category.LAUNCHER")
    sleep(4)
    guest()
    shell("wm", "size", "1840x1600")
    sleep(4)
    if "1840x1600" not in shell("wm", "size") or "300" not in shell("wm", "density"):
        raise RuntimeError("Unexpected emulator display")
    tap(locate("Profile"))
    locate("Profile", selected=True)
    mode = re.search(r"DisplayInfo\{[^\n]*?displayId 0,[^\n]*?renderFrameRate ([\d.]+)",
                     shell("dumpsys", "display"))
    return mode[1] if mode else "unavailable"


def stats(data):
    def value(label):
        match = re.search(rf"^\s*{re.escape(label)}: (\d+)", data, re.M)
        if not match:
            raise ValueError(f"Missing gfxinfo field {label}")
        return int(match[1])
    return (value("Stats since"), value("Total frames rendered"),
            value("Janky frames"), value("50th percentile"), value("95th percentile"))


def sequence():
    for name in ("Library", "Home", "Profile"):
        tap(locate(name))
        locate(name, selected=True)


def trial(code):
    mode = install(code)
    print(f"Code {code} at 1840x1600, 300 dpi. Emulator render rate {mode} Hz.")
    sequence()
    batches = []
    for i in range(3):
        initial = stats(shell("dumpsys", "gfxinfo", PACKAGE, "reset"))[0]
        sequence()
        data = shell("dumpsys", "gfxinfo", PACKAGE, "framestats")
        start, total, late, p50, p95 = stats(data)
        if start <= initial or total < 3 or late > total:
            raise RuntimeError("Stale frame counters or insufficient UI frames")
        print(f"PASS {code} round {i+1} frames={total} janky={late} "
              f"p50={p50}ms p95={p95}ms")
        batches.append((total, late, p50, p95))
        try:
            print(summarize(data))
        except ValueError:
            print("Per-frame timings unavailable. Histogram only.")
    if PACKAGE in adb("logcat", "-b", "crash", "-d") or not shell("pidof", PACKAGE):
        raise RuntimeError("Process exited during measurement")
    if "Using frosted dock" in adb("logcat", "-d", "-s", "NuvioFold:W"):
        raise RuntimeError("Dock shader fell back")
    frames, janky, p50, p95 = zip(*batches)
    print(f"SUMMARY {code} janky={sum(janky)}/{sum(frames)} "
          f"median_p50={median(p50)}ms median_p95={median(p95)}ms")
    return mode


def main():
    if (os.environ.get("GITHUB_ACTIONS") != "true" or os.environ.get("FOLD_TEST_GPU") != "off"
            or "1" not in {shell("getprop", "ro.kernel.qemu"), shell("getprop", "ro.boot.qemu")}
            or "FoldSmoke" not in adb("emu", "avd", "name").splitlines()
            or shell("pm", "list", "packages", PACKAGE)):
        raise RuntimeError("Requires a fresh, empty FoldSmoke emulator in CI")
    print("Fixed order 171 then 172, empty guest profiles, software emulation. "
          "Tab timings only. No poster workload, physical refresh or playback test.")
    mode = trial(171)
    # The two builds have separate temporary x86 keys. Remove only this
    # test fixture on the disposable AVD in which we just installed it.
    if "Success" not in adb("uninstall", PACKAGE):
        raise RuntimeError("Could not remove the emulator fixture")
    if trial(172) != mode:
        raise RuntimeError("Android reported different render rates between runs")
    print("Completed both samples. Host scheduling, app warmup and order may affect results.")


if __name__ == "__main__":
    main()
