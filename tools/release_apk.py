#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Check a Nuvio Fold GitHub draft. Publish only with explicit --publish."""
import argparse
from hashlib import sha256
import json
from pathlib import Path
import re
import subprocess
import sys
from urllib.request import urlopen
from zipfile import ZipFile, BadZipFile

REPO = "FateChopper/NuvioFold"
CERT = "8384a7d624351c329e3444300f7168c5ca78dbf649fb7e88ff8e38031fb65b99"
NUM = r"(?:0|[1-9][0-9]{0,7})"
TAG = re.compile(rf"{NUM}\.{NUM}\.{NUM}(?:-(alpha|beta)\.[1-9][0-9]{{0,7}})?")
LIMIT = 256 * 1024 * 1024


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def run(*cmd):
    return subprocess.run(cmd, check=True, stdout=subprocess.PIPE,
                          text=True, timeout=120).stdout.strip()


def digest(stream, size):
    result = sha256()
    while size:
        block = stream.read(min(size, 1024 * 1024))
        require(block, "Truncated APK")
        size -= len(block)
        result.update(block)
    require(not stream.read(1), "Unexpected APK size")
    return "sha256:" + result.hexdigest()


def verify(path, tag, previous):
    require(TAG.fullmatch(tag), "Expected a version such as 1.2.0-alpha.2, 1.2.0-beta.1 or 1.2.0")
    require(path.name == f"NuvioFold-{tag}-arm64-v8a.apk" and path.is_file(),
            "Supply the matching signed ARM64 APK")
    size = path.stat().st_size
    require(0 < size <= LIMIT, "Empty or oversized APK")
    with path.open("rb") as stream:
        expected = digest(stream, size)
    apk = str(path.resolve())
    info = run("apksigner", "verify", "--print-certs", apk)
    certs = re.findall(r"^Signer #(\d+) certificate SHA-256 digest: ([a-fA-F0-9]{64})$", info, re.M)
    require(len(certs) == 1 and certs[0][0] == "1" and certs[0][1].lower() == CERT,
            "Unexpected signing certificate")
    def field(name):
        return run("apkanalyzer", "manifest", name, apk)
    require(field("application-id") == "com.nuviofold.app", "Wrong package")
    require(field("version-name") == tag, "Version name differs from tag")
    require(int(field("version-code")) > max(previous, 167), "Version code must increase")
    require(field("debuggable").lower() == "false", "Debug build")
    with ZipFile(apk) as z:
        require(any(re.fullmatch(r"lib/arm64-v8a/[^/]+\.so", n) for n in z.namelist()),
                "No ARM64 native libraries")
    return size, expected


def check_asset(release, tag, name, size, expected, draft=True):
    require(release["draft"] is draft and release["tag_name"] == tag, "Wrong tag or draft state")
    require(release["prerelease"] is ("-" in tag), "Wrong prerelease setting")
    copies = [a for a in release["assets"] if a["name"] == name]
    require(len(copies) == 1, "Attach the matching APK directly to this draft")
    a = copies[0]
    require(a.get("state") == "uploaded" and a.get("size") == size and a.get("digest") == expected,
            "GitHub APK does not match the verified local build")
    return a


def release(path, tag, previous, publish):
    size, expected = verify(path, tag, previous)
    rid = int(run("gh", "release", "view", tag, "--repo", REPO, "--json", "databaseId",
                  "--jq", ".databaseId"))
    api = f"repos/{REPO}/releases/{rid}"
    check_asset(json.loads(run("gh", "api", api)), tag, path.name, size, expected)
    if not publish:
        print("Verified the signed APK and GitHub asset. Release remains a draft.")
        return
    result = json.loads(run("gh", "api", api, "--method", "PATCH", "-F", "draft=false"))
    print("GitHub accepted publication. Checking the public download.", flush=True)
    asset = check_asset(result, tag, path.name, size, expected, draft=False)
    url = f"https://github.com/{REPO}/releases/download/{tag}/{path.name}"
    require(asset["browser_download_url"] == url, "Unexpected asset URL")
    with urlopen(url, timeout=60) as stream:
        require(digest(stream, size) == expected, "Public download differs from local APK")
    print(url)


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("tag")
    p.add_argument("apk", type=Path)
    p.add_argument("--previous-code", type=int, required=True)
    p.add_argument("--publish", action="store_true")
    args = p.parse_args()
    try:
        release(args.apk, args.tag, args.previous_code, args.publish)
    except (ValueError, OSError, KeyError, TypeError, BadZipFile, subprocess.SubprocessError) as error:
        sys.exit(f"Release check failed. {error}")
