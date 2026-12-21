#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Measure recent Nuvio Fold UI frames locally. No screenshots, files or uploads.

With the app open, run python3 tools/measure_motion.py --reset, scroll or
switch tabs for a few seconds, then run python3 tools/measure_motion.py.
Android retains a limited sample for each window. Repeat per interaction.
"""
import argparse
import re
import subprocess
import sys
from collections import Counter

PACKAGE = "com.nuviofold.mobile"
UNKNOWN = (1 << 63) - 1


def summarize(report):
    times, intervals = [], Counter()
    late = measured = over = 0
    header = None
    for line in report.splitlines():
        fields = line.strip().rstrip(",").split(",")
        if "Flags" in fields:
            header = [s.strip() for s in fields]
            continue
        if line.strip() == "---PROFILEDATA---":
            header = None
        if not header or len(fields) != len(header):
            continue
        row = dict(zip(header, fields))
        try:
            if int(row["Flags"]) != 0:
                continue
            start, end = int(row["IntendedVsync"]), int(row["FrameCompleted"])
            if not 0 < start < end < UNKNOWN:
                continue
        except (KeyError, ValueError):
            continue
        elapsed = end - start
        times.append(elapsed)
        interval = row.get("FrameInterval", "").strip()
        if interval.isdecimal() and 0 < int(interval) < UNKNOWN:
            interval = int(interval)
            intervals[round(1e9 / interval, 1)] += 1
            over += elapsed > interval
        deadline = row.get("FrameDeadline", "").strip()
        if deadline.isdecimal() and start < int(deadline) < UNKNOWN:
            measured += 1
            late += end > int(deadline)
    if not times:
        raise ValueError("No valid unflagged UI frames. Open Nuvio Fold, scroll and retry.")
    times.sort()
    n = len(times)
    p95 = times[(95 * n - 1) // 100] / 1e6
    rates = ", ".join(f"{hz:g} Hz × {count}" for hz, count in intervals.most_common())
    def ratio(count, total):
        return f"{count}/{total}" if total else "unavailable"
    return "\n".join([
        f"{n} unflagged UI frames across windows. Intended vsync to completion p95 {p95:.2f} ms.",
        f"Reported frame intervals expressed in Hz: {rates or 'unavailable'}",
        f"Longer than reported interval: {ratio(over, sum(intervals.values()))}",
        f"Completed after reported deadline: {ratio(late, measured)}",
        f"Within the 120 Hz time budget (8.33 ms): {sum(t * 120 <= 10**9 for t in times)}/{n}",
        "These are UI timings. They do not establish displayed FPS or video cadence.",
    ])


def adb(serial, *args):
    command = ["adb"] + (["-s", serial] if serial else [])
    result = subprocess.run(command + ["shell", "dumpsys", *args], capture_output=True,
                            timeout=15, text=True, errors="replace")
    if result.returncode or re.search(r"Permission Denial|Can't find service|No process found",
                                      result.stdout, re.I):
        raise ValueError("Check adb devices, authorize the phone and open Nuvio Fold. "
                         "Use --serial SERIAL if multiple devices are connected.")
    return result.stdout


def main(args=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", help="adb device serial")
    parser.add_argument("--reset", action="store_true",
                        help="request a reset of Nuvio Fold graphics counters and exit")
    opts = parser.parse_args(args)
    try:
        if opts.reset:
            adb(opts.serial, "gfxinfo", PACKAGE, "reset")
            print("Reset requested. Exercise the UI, then run again without --reset.")
            return 0
        print(summarize(adb(opts.serial, "gfxinfo", PACKAGE, "framestats")))
    except FileNotFoundError:
        print("adb not found. Install Android SDK Platform Tools and check PATH.", file=sys.stderr)
        return 1
    except (OSError, subprocess.SubprocessError, ValueError) as error:
        print(f"Could not read Android graphics counters. {error}", file=sys.stderr)
        return 1
    try:
        display = adb(opts.serial, "display")
    except (OSError, subprocess.SubprocessError, ValueError):
        display = ""
    info = next((s for s in display.splitlines() if "DisplayInfo{" in s and "displayId 0," in s), "")
    rate = re.search(r"renderFrameRate ([\d.]+)", info)
    mode = re.search(r", mode (\d+),", info)
    active = mode and re.search(r"\bid=" + mode[1] + r",[^{}]*?fps=([\d.]+)", info)
    print("Android display 0 render rate at query time:",
          f"{rate[1]} Hz" if rate else "unavailable")
    print("Active mode peak (instantaneous panel refresh can vary):",
          f"{active[1]} Hz" if active else "unavailable")
    return 0


if __name__ == "__main__":
    sys.exit(main())
