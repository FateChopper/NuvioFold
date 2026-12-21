# SPDX-License-Identifier: GPL-3.0-only
"""Exercise the disposable tabletop player at two window sizes with no account."""
from pathlib import Path
from subprocess import check_output
from time import sleep
from xml.etree import ElementTree
from PIL import Image
import io
import re
import sys


def adb(*args):
    return check_output(['adb', *map(str, args)], timeout=40)


def command(*args):
    return adb('shell', *args).decode().strip()


def read_tree():
    command('uiautomator', 'dump', '/sdcard/controls.xml')
    xml = ElementTree.fromstring(adb('exec-out', 'cat', '/sdcard/controls.xml'))
    boxes = {}
    # Compose draws an icon inside a larger clickable Box. UI Automator
    # can expose both. Measure only the nearest clickable Android node.
    parent = {child: node for node in xml.iter() for child in node}
    for node in xml.iter('node'):
        label = node.get('content-desc') or node.get('text')
        if not label or node.get('package') != 'com.nuviofold.mobile':
            continue
        target = node
        while target is not None and target.get("clickable") != "true":
            target = parent.get(target)
        if target is None or target.get("enabled") != "true":
            continue
        boxes[label] = tuple(map(int, re.findall(r'-?\d+', target.get('bounds'))))
    return boxes


def grab(name):
    png = adb('exec-out', 'screencap', '-p')
    im = Image.open(io.BytesIO(png))
    Path('output', name + '.png').write_bytes(png)
    return im.size


def measure(name, width, height, scale, night):
    pkg = 'com.nuviofold.mobile'
    command('am', 'force-stop', pkg)
    command('wm', 'size', f'{width}x{height}')
    command('wm', 'density', 320)
    command('settings', 'put', 'system', 'font_scale', scale)
    command('settings', 'put', 'global', 'animator_duration_scale', 0)
    command('cmd', 'uimode', 'night', night)
    sleep(5)
    command('wm', 'dismiss-keyguard')
    command('am', 'start', '-W', '-n', sys.argv[1], '--ez', 'tabletopDemo', 'true')
    sleep(12)
    w, h = grab(name+'-idle')
    print('Window', name, w, h, 'font', command('settings','get','system','font_scale'),
          'motion', command('settings','get','global','animator_duration_scale'))
    for i in range(5):
        command('input', 'tap', w//2, 3*h//4)
        sleep(0.45)
        boxes = read_tree()
        grab(name)
        print('Controls',name, list(boxes.items())[:20])
        if 'Pause' in boxes or 'Play' in boxes:
            break
        sleep(5)
    assert command('pidof', pkg)
    assert (w,h) == (width,height), (name,w,h)
    key = 'Pause' if 'Pause' in boxes else 'Play'
    targets = [boxes[k] for k in ('Seek backward 10 seconds',key,'Seek forward 10 seconds')]
    print('Transport rectangles in dp',name, [tuple(x/2 for x in b) for b in targets])
    for l,t,r,b in targets:
        assert 0 <= l < r <= w and h//2 <= t < b <= h
        assert min(r-l,b-t) >= 95, 'undersized transport target'
    for a,b in zip(targets,targets[1:]):
        assert b[0]-a[2] >= 15, 'transport gap below 8 dp'
    return (w,h)


if __name__ == '__main__':
    narrow = measure('narrow',750,1624,2.0,'no')
    wide = measure('landscape',1680,900,1.0,'yes')
    print('Measured Android 15 windows', narrow, wide)
