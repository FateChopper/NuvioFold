#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Review a public Nuvio Fold release. This command never edits GitHub."""
from hashlib import sha256
from html.parser import HTMLParser
import json
from pathlib import Path
import re
import sys
import tempfile
from urllib.request import urlopen
from zipfile import ZipFile

from release_apk import (DOWNLOAD, LIMIT, REPO, SOURCE, TAG, check_assets, check_notes,
                         expected_assets, require, run, verify)

ROOT = Path(__file__).resolve().parents[1]
SITE = "https://fatechopper.github.io/NuvioFold/"
LAB = "alpha-1"
LAB_VERSION = "1.2.0-alpha.1"
LAB_APK = "c25447a58bca476b25cbf7d5af79932991894f5113d9b7c2398f075c9129c5bd"
LAB_SOURCE = "8b3130897c1634e11468cffc19cc687a9ce873645292046d036032b6cc13e897"
LAB_SIGNER = "ab8c2895a907c09be3d7c2b6d50b1fd2abea6d32a7cbe85ecbf575ab817c01fa"
ALPHA2 = "1.2.0-alpha.2"
ALPHA2_LABEL = "Nuvio Fold Alpha 2"
ALPHA2_APK = "8d220980189253537a866e0585cc034be9c3fa9f4cbbb0c60f0b7553d1cf3580"
ALPHA2_SIGNER = "289243cad0c4884952d298f308dd4422620cf0a72036a671de094523ed8f6e99"
ALPHA2_SOURCE = "0b93964426b309b9ea782c201b5ea3f4a1a9ea74f18f78a703f06c9a9c6cf69d"


def check_alpha2_pins():
    pins = (ALPHA2_APK, ALPHA2_SIGNER, ALPHA2_SOURCE)
    require(len(set(pins)) == 3 and all(re.fullmatch("[a-f0-9]{64}", pin)
            and len(set(pin)) > 1 for pin in pins), "Set the three verified Alpha 2 SHA-256 pins")


class InstallerLinks(HTMLParser):
    def __init__(self):
        super().__init__()
        self.urls = []
        self.labels = []
        self.in_apk = False

    def handle_starttag(self, tag, attrs):
        if tag == "a":
            url = dict(attrs).get("href") or ""
            self.in_apk = url.lower().endswith(".apk")
            if self.in_apk:
                self.urls.append(url)
                self.labels.append("")

    def handle_data(self, text):
        if self.in_apk:
            self.labels[-1] += text

    def handle_endtag(self, tag):
        if tag == "a":
            self.in_apk = False


def check_site(html, url):
    links = InstallerLinks()
    links.feed(html)
    require(links.urls == [url], "The static page must have one primary APK matching the release")
    if url.startswith(f"{DOWNLOAD}/{ALPHA2}/"):
        require(re.match(r"Download APK\b", " ".join(links.labels[0].split())),
                "Label the primary Alpha 2 button Download APK")


def inventory(data, tag):
    require(tag == LAB or TAG.fullmatch(tag), "Invalid release tag")
    version = LAB_VERSION if tag == LAB else tag
    name = f"NuvioFold-{version}-arm64-v8a.apk"
    url = f"{DOWNLOAD}/{tag}/{name}"
    require(data["tag_name"] == tag and data["draft"] is False, "Expected a public release")
    require(data["prerelease"] is ("-" in tag), "Incorrect prerelease setting")
    check_notes(data["body"], url)
    assets = data["assets"]
    require(len(assets) == 3 and {a["name"] for a in assets} == {name, name+".sha256", SOURCE},
            "Expected one Android APK, its checksum and the Android source ZIP")
    for a in assets:
        require(a["state"] == "uploaded" and 0 < a["size"] <= LIMIT, "Invalid attachment size or state")
        require(a["browser_download_url"] == f"{DOWNLOAD}/{tag}/{a['name']}", "Unexpected asset URL")
        require(re.fullmatch("sha256:[a-f0-9]{64}", a["digest"]), "Missing SHA-256 digest")
    if tag == ALPHA2:
        check_alpha2_pins()
        digests = {a["name"]: a["digest"] for a in assets}
        require(digests[name] == "sha256:" + ALPHA2_APK and digests[SOURCE] == "sha256:" + ALPHA2_SOURCE,
                "Alpha 2 APK or source differs from the verified build")
    return name, url


def check_copy(data, url):
    require(data["name"].strip() and len(data["name"]) <= 72, "Use a short release title")
    require(len(data["body"].split()) <= 140, "Move technical detail to the developer guide")
    readme = (ROOT / "README.md").read_text(encoding="utf-8")
    require(re.findall(r"\]\(([^)\s]+\.apk)\)", readme, re.I) == [url],
            "The README must link directly to this APK once")
    check_site((ROOT / "index.html").read_text(encoding="utf-8"), url)


def download(asset, target):
    remaining = asset["size"]
    h = sha256()
    with urlopen(asset["browser_download_url"], timeout=60) as response, target.open("xb") as output:
        while remaining:
            block = response.read(min(remaining, 1024 * 1024))
            require(block, "Truncated public download")
            h.update(block)
            output.write(block)
            remaining -= len(block)
        require(not response.read(1), "Unexpected download size")
    require("sha256:" + h.hexdigest() == asset["digest"], "Public file differs from GitHub digest")


def check_preview(apk, tag):
    if tag == ALPHA2:
        check_alpha2_pins()
        package, code, version = "com.nuviofold.alpha2", 169, ALPHA2
        binary, signer, source = ALPHA2_APK, ALPHA2_SIGNER, ALPHA2_SOURCE
    else:
        require(tag == LAB, "Unexpected preview tag")
        package, code, version = "com.nuviofold.lab", 168, LAB_VERSION
        binary, signer, source = LAB_APK, LAB_SIGNER, LAB_SOURCE
    require(sha256(apk.read_bytes()).hexdigest() == binary, f"{tag} binary changed")
    require(sha256(apk.with_name(SOURCE).read_bytes()).hexdigest() == source, f"{tag} source changed")
    info = run("apksigner", "verify", "--verbose", "--print-certs", str(apk))
    require(re.findall(r"certificate SHA-256 digest: ([0-9a-f]{64})", info) == [signer],
            f"Unexpected {tag} certificate")
    manifest = run("aapt", "dump", "badging", str(apk))
    require(f"package: name='{package}' versionCode='{code}' versionName='{version}'" in manifest
            and "arm64-v8a" in manifest and "application-debuggable" not in manifest,
            f"Unexpected {tag} package")
    if tag == ALPHA2:
        labels = re.findall(r"^launchable-activity: .*?\blabel='([^']*)'", manifest, re.M)
        require(set(labels) == {ALPHA2_LABEL}, "Unexpected Alpha 2 launcher label")
    return apk.stat().st_size, "sha256:" + binary


def check_mobile(data, tag, name, url):
    with tempfile.TemporaryDirectory() as folder:
        for a in data["assets"]:
            download(a, Path(folder) / a["name"])
        apk = Path(folder) / name
        if tag in (LAB, ALPHA2):
            size, digest = check_preview(apk, tag)
        else:
            size, digest = verify(apk, tag, 167)
        expected = expected_assets(apk, size, digest)
        check_assets(data, tag, url, expected, draft=False)
        with ZipFile(apk) as z:
            require(z.testzip() is None and any(f.startswith("lib/arm64-v8a/") and f.endswith(".so")
                    for f in z.namelist()), "Invalid ARM64 installer")
        with ZipFile(Path(folder) / SOURCE) as z:
            for suffix in ("androidApp/build.gradle.kts", "com/nuvio/app/MainActivity.kt"):
                require(any(f.endswith(suffix) for f in z.namelist()), "Missing Nuvio Android source")


def review(role, tag):
    require(tag == LAB or TAG.fullmatch(tag), "Use a supported release tag")
    data = json.loads(run("gh", "api", f"repos/{REPO}/releases/tags/{tag}"))
    name, url = inventory(data, tag)
    if role == "editor":
        check_copy(data, url)
    elif role == "android":
        check_mobile(data, tag, name, url)
    elif role == "publisher":
        check_copy(data, url)
        with urlopen(SITE, timeout=30) as page:
            check_site(page.read(1048576).decode("utf-8"), url)
    else:
        raise ValueError("Unknown review role")
    print(f"{role} checks passed for {tag}")
    print(url)


if __name__ == "__main__":
    review(*sys.argv[1:])
