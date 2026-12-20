#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Check a Nuvio Fold production draft. Supply the APK beside NuvioFold-Mobile-source.zip.
The checksum asset must contain the standard sha256sum line. Publish only with --publish.
"""
import argparse
from hashlib import sha256
import json
from pathlib import Path
import re
import ssl
import subprocess
import sys
from urllib.request import urlopen
from zipfile import ZipFile, BadZipFile

REPO = "FateChopper/NuvioFold"
PACKAGE = "com.nuviofold.mobile"
LABEL = "Nuvio Fold"
CERT_FILE = Path(__file__).resolve().parents[1] / "android" / "fold-release.pem"
CERT = sha256(ssl.PEM_cert_to_DER_cert(CERT_FILE.read_text(encoding="ascii"))).hexdigest()
LAST_PREVIEW_CODE = 169
NUM = r"(?:0|[1-9][0-9]{0,7})"
TAG = re.compile(rf"{NUM}\.{NUM}\.{NUM}(?:-(alpha|beta)\.[1-9][0-9]{{0,7}})?")
LIMIT = 256 * 1024 * 1024
SOURCE = "NuvioFold-Mobile-source.zip"
DOWNLOAD = f"https://github.com/{REPO}/releases/download"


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
        require(block, "Truncated file")
        size -= len(block)
        result.update(block)
    require(not stream.read(1), "Unexpected file size")
    return "sha256:" + result.hexdigest()


def check_signer(info):
    # Android build tools have used both numbered and scheme-prefixed signer labels.
    counts = [line for line in info.splitlines() if line.startswith("Number of signers:")]
    require(not counts or counts == ["Number of signers: 1"], "Expected exactly one signer")
    certs = [line for line in info.splitlines() if "certificate SHA-256 digest:" in line]
    require(len(certs) == 1, "Expected exactly one signing certificate")
    match = re.fullmatch(
        r"(?:Signer #1|V(?:1|2|3(?:\.[12])?|4) Signer:?) certificate SHA-256 digest: ([a-fA-F0-9]{64})",
        certs[0],
    )
    require(match and match[1].lower() == CERT, "Unexpected signing certificate")


def signed_version_code(path, tag):
    """Return the Android code only after verifying the permanent release identity."""
    require(TAG.fullmatch(tag) and tag not in ("1.2.0-alpha.1", "1.2.0-alpha.2"),
            "Expected a version such as 1.2.0-alpha.3, 1.2.0-beta.1 or 1.2.0")
    require(path.name == f"NuvioFold-{tag}-arm64-v8a.apk" and path.is_file(),
            "Supply the matching signed ARM64 APK")
    require(0 < path.stat().st_size <= LIMIT, "Empty or oversized APK")
    apk = str(path.resolve())
    check_signer(run("apksigner", "verify", "--verbose", "--print-certs", apk))
    manifest = run("aapt", "dump", "badging", apk)
    packages = re.findall(
        r"^package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']+)'", manifest, re.M)
    require(len(packages) == 1, "Missing or ambiguous Android manifest")
    package, code, version = packages[0]
    require(package == PACKAGE, "Wrong package")
    require(version == tag, "Version name differs from tag")
    require(int(code) > LAST_PREVIEW_CODE, "Version code must be at least 170")
    require("application-debuggable" not in manifest, "Debug build")
    launchers = re.findall(r"^launchable-activity: (.*)$", manifest, re.M)
    require(launchers and all(re.findall(r"\blabel='([^']*)'", row) == [LABEL] for row in launchers),
            "Unexpected Nuvio Fold launcher label")
    with ZipFile(apk) as z:
        abis = {name.split("/")[1] for name in z.namelist()
                if name.startswith("lib/") and name.endswith(".so")}
        require(abis == {"arm64-v8a"}, "No ARM64 libraries or unexpected secondary Android ABI")
        require(z.testzip() is None, "Damaged Android APK")
    return int(code)


def verify(path, tag, previous):
    code = signed_version_code(path, tag)
    require(code > previous, "Version code must increase")
    size = path.stat().st_size
    with path.open("rb") as stream:
        expected = digest(stream, size)
    return size, expected


def expected_assets(path, size, expected):
    source = path.with_name(SOURCE)
    require(source.is_file(), f"Place {SOURCE} beside the APK")
    source_size = source.stat().st_size
    with ZipFile(source) as archive:
        require(any(not entry.is_dir() for entry in archive.infolist()) and archive.testzip() is None,
                "Empty or damaged Android source ZIP")
    with source.open("rb") as stream:
        source_hash = digest(stream, source_size)
    # Derive the canonical checksum from the verified bytes, never from an untrusted sidecar.
    checksum = f"{expected.split(':')[1]}  {path.name}\n".encode("ascii")
    return {
        path.name: (size, expected),
        path.name + ".sha256": (len(checksum), "sha256:" + sha256(checksum).hexdigest()),
        SOURCE: (source_size, source_hash),
    }


def check_notes(body, url):
    body = (body or "").replace("\r\n", "\n").lstrip("\n")
    first, _, rest = body.partition("\n")
    link = rf"\[[^\[\]\n]+\]\({re.escape(url)}\)"
    require(re.fullmatch(link, first.rstrip()) or re.fullmatch(rf"\*\*{link}\*\*", first.rstrip()),
            "Start release notes with a standalone Markdown download link to the exact ARM64 APK")
    require(not re.search(r"\.apk(?!\.sha256\b)\b", rest, re.I), "Only one APK link is allowed")


def check_assets(release, tag, url, expected, draft=True):
    require(release["draft"] is draft and release["tag_name"] == tag, "Wrong tag or draft state")
    require(release["prerelease"] is ("-" in tag), "Wrong prerelease setting")
    check_notes(release.get("body"), url)
    assets = release["assets"]
    require(len(assets) == len(expected) and {a["name"] for a in assets} == set(expected),
            f"Attach only the matching APK, its .apk.sha256 and {SOURCE}")
    for asset in assets:
        name = asset["name"]
        size, hash_value = expected[name]
        require(asset.get("state") == "uploaded" and asset.get("size") == size
                and asset.get("digest") == hash_value, f"GitHub asset mismatch for {name}")
        if not draft:
            require(asset.get("browser_download_url") == f"{DOWNLOAD}/{tag}/{name}",
                    f"Unexpected public URL for {name}")


def release(path, tag, previous, publish=False):
    size, apk_hash = verify(path, tag, previous)
    expected = expected_assets(path, size, apk_hash)
    url = f"{DOWNLOAD}/{tag}/{path.name}"
    rid = int(run("gh", "release", "view", tag, "--repo", REPO, "--json", "databaseId",
                  "--jq", ".databaseId"))
    api = f"repos/{REPO}/releases/{rid}"
    check_assets(json.loads(run("gh", "api", api)), tag, url, expected)
    if not publish:
        print("Verified the signed APK, checksum, source and release notes. Release remains a draft.")
        return
    result = json.loads(run("gh", "api", api, "--method", "PATCH", "-F", "draft=false"))
    print("GitHub accepted publication. Checking the public download.", flush=True)
    check_assets(result, tag, url, expected, draft=False)
    with urlopen(url, timeout=60) as stream:
        require(digest(stream, size) == apk_hash, "Public download differs from local APK")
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
