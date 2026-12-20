# SPDX-License-Identifier: GPL-3.0-only
"""Archive the three synthetic Android test screens as one docs-only commit."""
import json
import os
from pathlib import Path
from struct import unpack
from subprocess import check_output
from base64 import b64encode

from publish_alpha import TAG, REPO
from release_apk import require


def api(endpoint, payload=None):
    cmd = ['gh','api',f'repos/{REPO}/git/{endpoint}']
    if payload is not None:
        cmd += ['--method', 'PATCH' if endpoint.startswith('refs/') else 'POST', '--input', '-']
    return json.loads(check_output(cmd, input=json.dumps(payload).encode() if payload is not None else None))


if __name__ == '__main__':
    head = os.environ['GITHUB_SHA']
    require(api('ref/heads/main')['object']['sha'] == head, 'Main advanced during publication')
    base = api(f'commits/{head}')['tree']['sha']
    tree = api(f'trees/{base}?recursive=1')
    folder = f'docs/{TAG}/'
    require(not tree['truncated'] and not any(f['path'].startswith(folder) for f in tree['tree']),
            'Cannot add screens over an existing archive')
    entries = []
    for name, resolution in [('NuvioFold-Android.png',(720,1500)), ('phone-settings.png',(720,1500)),
                             ('wide-settings.png',(1840,1600))]:
        screen = (Path('screenshots')/name).read_bytes()
        require(0 < len(screen) <= 5000000 and screen.startswith(b'\x89PNG\r\n\x1a\n')
                and unpack('>II',screen[16:24]) == resolution, 'Unexpected emulator capture')
        blob = api('blobs', {'content': b64encode(screen).decode(), 'encoding':'base64'})
        entries.append(dict(path=folder+name, mode='100644', type='blob', sha=blob['sha']))
    files = api('trees', dict(base_tree=base,tree=entries))
    commit = api('commits', dict(message=f'Document the Android guest experience for {TAG}',
                                  tree=files['sha'],parents=[head]))
    api('refs/heads/main',dict(sha=commit['sha'],force=False))
    print(f'https://github.com/{REPO}/tree/main/{folder}')
