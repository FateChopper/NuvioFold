#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Promote a tested build from the Android workflow. Never replace an existing tag."""
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import sys
import subprocess
import tempfile
from urllib.request import urlopen
from zipfile import ZipFile

from release_apk import (DOWNLOAD, LIMIT, REPO, SOURCE, check_assets, check_notes,
                         digest, expected_assets, require, run, verify, CERT, TAG as VALID_TAG)
from review_release import previous_code

ROOT = Path(__file__).resolve().parents[1]
VERSION = dict(line.split("=", 1) for line in (ROOT / "android/version.properties").read_text().splitlines())
TAG, CODE = VERSION["VERSION"], int(VERSION["CODE"])
require(VALID_TAG.fullmatch(TAG), "Invalid version")
TITLE = "Nuvio Fold · " + (TAG.split("-", 1)[1].replace(".", " ").title() if "-" in TAG else TAG)
APK = f'NuvioFold-{TAG}-arm64-v8a.apk'
URL = f'{DOWNLOAD}/{TAG}/{APK}'
API = f'repos/{REPO}'
NOTES = f"""**[Download Android APK · ARM64]({URL})**

Android 7+ · Open **Nuvio Fold** after installation.

- Choose **Placement → Below hinge** to read subtitles in the lower pane. Adjust text size and position without leaving playback.
- Poster grids adapt to your screen. Longer titles wrap, recent searches are easier to read and library filters have larger touch targets.
- Home pauses banner changes while scrolling. Search and Catalog send fewer scroll updates. Series pages reuse sorted seasons.
- Try **Appearance → Glass & contrast** for a refracting rim on Android 13+ or a solid bar. Smooth browsing requests up to 120 Hz on compatible screens. Video keeps its own timing.

Install over Alpha 3 to keep your data. Older previews require a separate install. Tab switching stuttered in the emulator. Physical foldable performance and account sync remain unverified.
"""


def api(endpoint, *args):
    return json.loads(run('gh', 'api', f'{API}/{endpoint}', *args))


def origin():
    build = os.environ['BUILD_RUN']
    require(re.fullmatch(r'[1-9][0-9]{0,15}', build), 'Invalid workflow run')
    info = api(f'actions/runs/{build}')
    require(info['repository']['full_name'] == info['head_repository']['full_name'] == REPO
            and info['path'] == '.github/workflows/android-alpha.yml'
            and info['event'] in ('push', 'workflow_dispatch') and info['head_branch'] in ('main', 'alpha-5')
            and info['status'] == 'completed' and info['conclusion'] == 'success',
            'A successful Android run from this repository on a release branch is required')
    jobs = api(f'actions/runs/{build}/jobs')['jobs']
    require({'build', 'verify', 'request'} <= {j['name'] for j in jobs if j['conclusion'] == 'success'},
            'Missing build or Android emulator check')
    commit = info['head_sha']
    require(re.fullmatch('[0-9a-f]{40}', commit), 'Missing commit ID')
    print(f'Verified Android build and emulator run {build} at {commit}')
    return commit


def version_key(tag):
    require(VALID_TAG.fullmatch(tag), 'Invalid previous version')
    core, _, preview = tag.partition('-')
    channel, _, seq = preview.partition('.')
    return (*map(int, core.split('.')), {'alpha': 0, 'beta': 1, '': 2}[channel], int(seq or 0))


def prior():
    pages = json.loads(run('gh', 'api', '--paginate', '--slurp', f'{API}/releases?per_page=100'))
    versions = [version_key(r['tag_name']) for page in pages for r in page
                if not r['draft'] and VALID_TAG.fullmatch(r['tag_name'])]
    require(versions and version_key(TAG) > max(versions), 'Tag must advance beyond all public releases')
    return previous_code({'published_at':'9999-12-31T23:59:59Z','id':0}, TAG)


def complete(folder, commit):
    # Only a public, build-specific signature is stored in this repository.
    review = json.loads((ROOT/'tools/signed-build.json').read_text())
    require((review['run'], review['commit'], review['version'], review['code'], review['certificate'])
            == (int(os.environ['BUILD_RUN']), commit, TAG, CODE, CERT), 'Wrong signing record')
    unsigned = folder/'arm64.unsigned'
    for path, field in [(unsigned, 'unsigned_sha256'), (folder/SOURCE, 'source_sha256')]:
        require(0 < path.stat().st_size <= LIMIT and sha256(path.read_bytes()).hexdigest() == review[field],
                f'Unexpected input {path.name}')
    subprocess.run([sys.executable, str(ROOT/'tools/check_updates.py'), str(folder/SOURCE)], check=True)
    apk = folder/APK
    with tempfile.TemporaryDirectory() as temp:
        response = Path(temp)/'signature.b64'
        response.write_text(review['signature'])
        subprocess.run(['bash', str(ROOT/'android/offline-sign.sh'), str(unsigned), str(apk), str(response)],
                       check=True, timeout=120)
    (folder/(APK+'.sha256')).write_text(f'{sha256(apk.read_bytes()).hexdigest()}  {APK}\n')


def inspect(folder, previous):
    apk = folder / APK
    size, check = verify(apk, TAG, previous)
    require(f"versionCode='{CODE}'" in run('aapt', 'dump', 'badging', str(apk)), 'Version code mismatch')
    binary = check.removeprefix('sha256:')
    require((folder / (APK+'.sha256')).read_bytes() == f'{binary}  {APK}\n'.encode(),
            'Checksum does not match the installer')
    with ZipFile(folder / SOURCE) as z:
        files = set(z.namelist())
        for suffix in ('androidApp/build.gradle.kts', 'MainActivity.kt', 'FoldPosture.kt',
                       'AdaptiveRefresh.kt', 'FoldOptions.kt', 'FoldEpisodeFinder.kt', 'TabletopSubtitles.kt'):
            require(any(n.endswith('/'+suffix) for n in files), f'Missing source {suffix}')
        require(not any(n.lower().endswith(('.p12', '.keystore', '.jks', '/local.properties'))
                        for n in files), 'Unexpected local files in source archive')
    expected = expected_assets(apk, size, check)
    check_notes(NOTES, URL)
    require(len(NOTES.split()) <= 140 and len(TITLE) <= 72, 'Notes too long')
    for name, (size, checksum) in expected.items():
        print(name, size, checksum, flush=True)
    return expected


def release_commit(build):
    # GitHub's workflow token can tag the tip of main. Verify the exact Android
    # inputs against the tested tree before including newer tests and docs.
    head = os.environ["GITHUB_SHA"]
    require(re.fullmatch("[0-9a-f]{40}", head)
            and api("git/ref/heads/main")["object"]["sha"] == head, "Run at the tip of main")
    def inputs(commit):
        tree = api(f"git/trees/{commit}?recursive=1")
        require(not tree["truncated"], "Incomplete build manifest")
        return {e["path"]: (e["mode"], e["sha"]) for e in tree["tree"]
                if e["type"] == "blob" and (e["path"] == ".github/workflows/android-alpha.yml"
                or (e["path"].startswith("android/") and e["path"] != "android/README.md"))}
    files = inputs(build)
    require("android/build-nuvio.sh" in files and files == inputs(head),
            "Android source changed since the verified run")
    print("Verified all Android inputs at release commit", head, flush=True)
    return head


def publish(commit, folder, expected):
    # No editing or deleting existing releases, even on retries.
    require(not run('git', 'ls-remote', '--tags', f'https://github.com/{REPO}.git',
                    f'refs/tags/{TAG}'), 'Tag already exists')
    run('gh', 'release', 'create', TAG, '--repo', REPO, '--target', commit,
        '--draft', *(['--prerelease'] if '-' in TAG else []), '--title', TITLE, '--notes', NOTES,
        *(str(folder / name) for name in expected))
    rid = int(run('gh', 'release', 'view', TAG, '--repo', REPO, '--json', 'databaseId',
                  '--jq', '.databaseId'))
    endpoint = f'releases/{rid}'
    draft = api(endpoint)
    require(draft['target_commitish'] == commit and draft['name'] == TITLE
            and draft['body'].strip().replace('\r\n','\n') == NOTES.strip(), 'Draft differs from input')
    check_assets(draft, TAG, URL, expected)
    result = api(endpoint, '--method', 'PATCH', '-F', 'draft=false', '-F', 'prerelease='+str('-' in TAG).lower())
    check_assets(result, TAG, URL, expected, draft=False)
    require(api(f'git/ref/tags/{TAG}')['object']['sha'] == commit, 'Unexpected release commit')
    with urlopen(URL, timeout=90) as response:
        size, checksum = expected[APK]
        require(digest(response, size) == checksum, 'Public download differs from build')
    print('Verified public download', URL)


if __name__ == '__main__':
    commit = origin()
    if sys.argv[1:] != ['--origin']:
        files = Path('output')
        release_head = release_commit(commit)
        previous = prior()
        complete(files, commit)
        expected = inspect(files, previous)
        if sys.argv[1:] == ['--publish']:
            publish(release_head, files, expected)
