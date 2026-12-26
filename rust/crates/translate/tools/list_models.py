#!/usr/bin/env python3
"""Writes src/models.tsv: the newest released model for each pair of languages in Mozilla's public registry.

Every file is downloaded once to note its size and SHA-256, so that the apps only ever use what was looked at here.
Columns: from, to, kind, then path, bytes and SHA-256 of the compressed file. Needs about 3 GB of traffic.
"""

import concurrent.futures
import hashlib
import json
import pathlib
import urllib.request

BASE = "https://storage.googleapis.com/moz-fx-translations-data--303e-prod-translations-data"
KINDS = {"model": "model", "lexicalShortlist": "words", "vocab": "vocabulary", "srcVocab": "source", "trgVocab": "target"}


def choose(versions):
    released = [version for version in versions if (version["releaseStatus"] or "").startswith("Release")]
    # Azerbaijani to English has only one that Mozilla still tries out.
    released = released or [version for version in versions if version["releaseStatus"] == "Nightly"]
    # "base" is for computers alone: three times as large for a little better text.
    order = ["base-memory", "tiny"]
    released = [version for version in released if version["architecture"] in order]
    return min(released, key=lambda version: order.index(version["architecture"]), default=None)


def describe(job):
    source, target, kind, path = job
    digest, size = hashlib.sha256(), 0
    with urllib.request.urlopen(f"{BASE}/{path}") as answer:
        while part := answer.read(1 << 20):
            digest.update(part)
            size += len(part)
    return "\t".join([source, target, kind, path, str(size), digest.hexdigest()])


def main():
    with urllib.request.urlopen(f"{BASE}/db/models.json") as answer:
        models = json.load(answer)["models"]
    jobs = []
    for _, versions in sorted(models.items()):
        if version := choose(versions):
            for name, file in version["files"].items():
                if name in KINDS:
                    jobs.append((version["sourceLanguage"], version["targetLanguage"], KINDS[name], file["path"]))
                else:
                    print("Left out:", name, file["path"])
    with concurrent.futures.ThreadPoolExecutor(8) as pool:
        lines = list(pool.map(describe, jobs))
    target = pathlib.Path(__file__).parent.parent / "src" / "models.tsv"
    target.write_text("\n".join(lines) + "\n")
    print(len(lines), "files")


main()
