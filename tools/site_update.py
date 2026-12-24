#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Tell installed apps about the APK hosted on the website.

python3 tools/site_update.py site/NuvioFold-round-26.apk --notes "What's new, in a few lines"

Writes site/update.json, which the app reads to update itself. Every value comes from the APK.
Commit the APK and update.json together.
"""
import argparse
from hashlib import file_digest
import json
from pathlib import Path
import re
import struct
import sys
from zipfile import BadZipFile, ZipFile

SCHEMA = 1
FEED = "update.json"
# The app refuses anything outside these limits. Keep them in step with SiteUpdateFeed.kt.
FILE = re.compile(r"NuvioFold-[A-Za-z0-9._-]{1,80}\.apk")
VERSION = re.compile(r"\d+\.\d+\.\d+(?:-[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?")
# GitHub refuses larger files.
LIMIT = 100 * 1024 * 1024
APPS = ("com.nuviofold.mobile", "com.nuviofold.mobile.test8")


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def read_strings(data, start):
    count, _, flags, strings_start = struct.unpack_from("<4I", data, start + 8)
    utf8 = flags & 0x100

    def length(at, unit):
        size = unit // 8
        value = int.from_bytes(data[at:at + size], "little")
        if value >> (unit - 1):
            low = int.from_bytes(data[at + size:at + 2 * size], "little")
            return ((value & (1 << (unit - 1)) - 1) << unit) | low, at + 2 * size
        return value, at + size

    result = []
    for index in range(count):
        at = start + strings_start + struct.unpack_from("<I", data, start + 28 + 4 * index)[0]
        if utf8:
            _, at = length(at, 8)
            size, at = length(at, 8)
            result.append(data[at:at + size].decode("utf-8", "replace"))
        else:
            size, at = length(at, 16)
            result.append(data[at:at + 2 * size].decode("utf-16-le", "replace"))
    return result


def read_manifest(data):
    """The attributes of <manifest> in Android's binary XML."""
    at, strings = struct.unpack_from("<H", data, 2)[0], None
    while at < len(data):
        kind, header, size = struct.unpack_from("<HHI", data, at)
        require(size >= 8, "Damaged Android manifest")
        if kind == 0x0001:
            strings = read_strings(data, at)
        elif kind == 0x0102:
            body = at + header
            _, name, offset, step, count = struct.unpack_from("<iiHHH", data, body)
            require(strings and strings[name] == "manifest", "Unexpected Android manifest")
            values = {}
            for index in range(count):
                _, key, raw, _, _, _, value = struct.unpack_from("<iiiHBBI", data, body + offset + index * step)
                values[strings[key]] = strings[raw] if raw >= 0 else value
            return values
        at += size
    raise ValueError("No <manifest> in the APK")


def describe(apk, notes):
    require(FILE.fullmatch(apk.name), "Name the APK like NuvioFold-round-26.apk")
    size = apk.stat().st_size
    require(0 < size < LIMIT, "The APK must be under GitHub's 100 MB limit")
    with ZipFile(apk) as archive:
        manifest = read_manifest(archive.read("AndroidManifest.xml"))
        abis = {name.split("/")[1] for name in archive.namelist() if re.fullmatch(r"lib/[^/]+/[^/]+\.so", name)}
    require(abis == {"arm64-v8a"}, f"Expected an arm64-v8a APK, found {sorted(abis)}")
    app, version, code = (manifest.get(key) for key in ("package", "versionName", "versionCode"))
    require(app in APPS, f"Unknown app {app}")
    require(isinstance(version, str) and VERSION.fullmatch(version), f"Unusable version name {version}")
    require(isinstance(code, int) and code > 0, "Unusable version code")
    with apk.open("rb") as stream:
        sha256 = file_digest(stream, "sha256").hexdigest()
    return {"app": app, "version": version, "code": code, "abi": "arm64-v8a", "file": apk.name,
            "size": size, "sha256": sha256, "notes": notes.strip()}


def update(feed, build):
    """Offer build in place of the previous one for the same app."""
    previous = next((old for old in feed["builds"] if old["app"] == build["app"]), None)
    if previous and previous["sha256"] != build["sha256"]:
        require(build["code"] > previous["code"],
                f"Version code {build['code']} must be higher than {previous['code']}, or phones ignore it")
    others = [old for old in feed["builds"] if old["app"] != build["app"]]
    return {"schema": SCHEMA, "builds": others + [build]}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--notes", required=True, help="Shown in the app as the release notes")
    args = parser.parse_args()
    path = args.apk.with_name(FEED)
    try:
        feed = json.loads(path.read_text(encoding="utf-8")) if path.exists() else {"builds": []}
        build = describe(args.apk, args.notes)
        path.write_text(json.dumps(update(feed, build), indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    except (ValueError, OSError, KeyError, BadZipFile, struct.error) as error:
        sys.exit(f"Not updated. {error}")
    print(f"{path}: {build['app']} {build['version']} ({build['code']})")


if __name__ == "__main__":
    main()
