#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Promote a tested build from the Android workflow. Never replace an existing tag."""
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import sys
from urllib.request import urlopen
from zipfile import ZipFile

from release_apk import (DOWNLOAD, LIMIT, REPO, SOURCE, check_assets, check_notes,
                         digest, expected_assets, require, run)

TAG = '1.2.0-alpha.2'
TITLE = 'Nuvio Fold · Alpha 2'
APK = f'NuvioFold-{TAG}-arm64-v8a.apk'
URL = f'{DOWNLOAD}/{TAG}/{APK}'
API = f'repos/{REPO}'
NOTES = f"""**[Download Android APK · ARM64]({URL})**

Android 7 or newer · Open **Nuvio Fold Alpha 2** after installation.

- Switch tabs with a short slide and fade. Smooth browsing requests up to 120 Hz on compatible displays.
- Move the navigation bar to the bottom when unfolded or turn off blur under **Settings → Appearance → Fold & motion**.
- Find an episode across seasons by title, plot or `S2E7`. Filter unwatched episodes or reverse the list.
- See how far video has buffered on the legacy timeline.

This preview installs separately with a one-time certificate. Keep your existing app and data. We verified onboarding on an Android 15 emulator. Live sign-in, playback, hinge behavior and sustained frame rate still need hardware testing.
"""


def api(endpoint, *args):
    return json.loads(run('gh', 'api', f'{API}/{endpoint}', *args))


def origin():
    build = os.environ['BUILD_RUN']
    require(re.fullmatch(r'[1-9][0-9]{0,15}', build), 'Invalid workflow run')
    info = api(f'actions/runs/{build}')
    require(info['repository']['full_name'] == info['head_repository']['full_name'] == REPO
            and info['path'] == '.github/workflows/android-alpha.yml'
            and info['event'] in ('push', 'workflow_dispatch') and info['head_branch'] == 'main'
            and info['status'] == 'completed' and info['conclusion'] == 'success',
            'A successful Android run from this repository on main is required')
    jobs = api(f'actions/runs/{build}/jobs')['jobs']
    require({'build', 'verify'} <= {j['name'] for j in jobs if j['conclusion'] == 'success'},
            'Missing build or Android emulator check')
    commit = info['head_sha']
    require(re.fullmatch('[0-9a-f]{40}', commit), 'Missing commit ID')
    print(f'Verified Android build and emulator run {build} at {commit}')
    return commit


def inspect(folder):
    binary, signer = os.environ['APK_SHA'], os.environ['CERT_SHA']
    for pin in (binary, signer):
        require(re.fullmatch('[a-f0-9]{64}', pin), 'Supply the SHA-256 values from the build log')
    apk = folder / APK
    require(0 < apk.stat().st_size <= LIMIT and sha256(apk.read_bytes()).hexdigest() == binary,
            'Installer does not match the selected run')
    require((folder / (APK+'.sha256')).read_bytes() == f'{binary}  {APK}\n'.encode(),
            'Checksum does not match the installer')
    info = run('apksigner', 'verify', '--verbose', '--print-certs', str(apk))
    require(re.findall(r'certificate SHA-256 digest: ([0-9a-f]{64})', info) == [signer],
            'Signing identity differs from selected run')
    manifest = run('aapt', 'dump', 'badging', str(apk))
    require(f"package: name='com.nuviofold.alpha2' versionCode='169' versionName='{TAG}'" in manifest
            and "label='Nuvio Fold Alpha 2'" in manifest and 'application-debuggable' not in manifest,
            'Unexpected app, version or launcher')
    with ZipFile(apk) as z:
        require(z.testzip() is None and {n.split('/')[1] for n in z.namelist()
                if n.startswith('lib/') and n.endswith('.so')} == {'arm64-v8a'}, 'Wrong Android ABI')
    with ZipFile(folder / SOURCE) as z:
        files = set(z.namelist())
        for suffix in ('androidApp/build.gradle.kts', 'MainActivity.kt', 'FoldPosture.kt',
                       'AdaptiveRefresh.kt', 'FoldOptions.kt', 'FoldEpisodeFinder.kt'):
            require(any(n.endswith('/'+suffix) for n in files), f'Missing source {suffix}')
        require(not any(n.lower().endswith(('.p12', '.keystore', '.jks', '/local.properties'))
                        for n in files), 'Unexpected local files in source archive')
    expected = expected_assets(apk, apk.stat().st_size, 'sha256:'+binary)
    check_notes(NOTES, URL)
    require(len(NOTES.split()) <= 140 and len(TITLE) <= 72, 'Notes too long')
    for name, (size, checksum) in expected.items():
        print(name, size, checksum, flush=True)
    return expected


def publish(commit, folder, expected):
    # No editing or deleting existing releases, even on retries.
    require(not run('git', 'ls-remote', '--tags', f'https://github.com/{REPO}.git',
                    f'refs/tags/{TAG}'), 'Tag already exists')
    run('gh', 'release', 'create', TAG, '--repo', REPO, '--target', commit,
        '--draft', '--prerelease', '--title', TITLE, '--notes', NOTES,
        *(str(folder / name) for name in expected))
    rid = int(run('gh', 'release', 'view', TAG, '--repo', REPO, '--json', 'databaseId',
                  '--jq', '.databaseId'))
    endpoint = f'releases/{rid}'
    draft = api(endpoint)
    require(draft['target_commitish'] == commit and draft['name'] == TITLE
            and draft['body'].strip().replace('\r\n','\n') == NOTES.strip(), 'Draft differs from input')
    check_assets(draft, TAG, URL, expected)
    result = api(endpoint, '--method', 'PATCH', '-F', 'draft=false', '-F', 'prerelease=true')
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
        expected = inspect(files)
        if sys.argv[1:] == ['--publish']:
            publish(commit, files, expected)
