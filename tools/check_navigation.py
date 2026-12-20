# SPDX-License-Identifier: GPL-3.0-only
"""Drive a clean Android 15 emulator through local guest mode with no user data."""
import re
import subprocess
from time import sleep
from pathlib import Path
import xml.etree.ElementTree as ET

PACKAGE = 'com.nuviofold.alpha2'


def adb(*args):
    return subprocess.check_output(['adb', *map(str, args)], timeout=24)


def screen():
    try:
        adb('shell', 'uiautomator', 'dump', '/sdcard/fold.xml')
        nodes = ET.fromstring(adb('exec-out', 'cat', '/sdcard/fold.xml')).iter('node')
        entries = []
        for node in nodes:
            if node.get('package') not in (PACKAGE, 'com.android.permissioncontroller'):
                continue
            x, y, right, bottom = map(int, re.findall(r'-?\d+', node.get('bounds', '')))
            if x >= right or y >= bottom:
                continue
            for key in ('text', 'content-desc'):
                for part in node.get(key, '').splitlines():
                    if part.strip():
                        entries.append((part.strip(), (x+right)//2, (y+bottom)//2))
        return entries
    except (ET.ParseError, subprocess.SubprocessError):
        return []


def capture(label):
    Path('output', label+'.png').write_bytes(adb('exec-out', 'screencap', '-p'))


def find(pattern, click=False, scroll=False, attempts=5):
    for attempt in range(attempts):
        rows = screen()
        for label, x, y in rows:
            if re.fullmatch(pattern, label, re.I):
                print('Found', label, x, y, flush=True)
                if click:
                    adb('shell', 'input', 'tap', x, y)
                    sleep(1.3)
                return x, y
        if rows:
            print('Guest screen', [s[:50] for s,x,y in rows[:24]], flush=True)
        if scroll and rows:
            adb('shell','input','swipe',420,1120,420,480,450)
        sleep(1.3)
    capture('navigation-check')
    raise ValueError('Missing visible control '+pattern)


adb('shell', 'settings', 'put', 'global', 'animator_duration_scale', 1)
find('Continue Without Account', click=True)
for step in range(8):
    rows = screen()
    if any(label.lower() == 'profile' for label,x,y in rows):
        break
    print('First launch', [s[:40] for s,x,y in rows[:20]], flush=True)
    for label, x, y in rows:
        if re.fullmatch('Main|Main Profile|Default|Default Profile|Profile 1|Guest|User|Continue|Skip|Not now|Don.t allow|Later|Got it|Get Started',label,re.I):
            adb('shell','input','tap',x,y)
            break
    sleep(1.6)
find('Profile', click=True)
find('Appearance', click=True, scroll=True)
find('Smooth browsing', scroll=True)
find('Animate tab changes', scroll=True)
find('Bottom navigation on wide screens', scroll=True)
find('Solid navigation bar', scroll=True)
capture('phone-settings')
# The 1840x1600 window at 300 dpi exposes a wide layout in the same session.
adb('shell','wm','size','1840x1600')
sleep(3)
find('Smooth browsing', scroll=True)
capture('wide-settings')
for _ in range(3):
    if any(label == 'Profile' for label,x,y in screen()):
        break
    adb('shell','input','keyevent',4)
    sleep(1.5)
x, y = find('Profile')
assert y > 800, 'The wide dock should default to the lower half'
find('Library', click=True)
find('Home', click=True)
find('Profile', click=True)
find('Appearance', scroll=True)
capture('wide-profile')
assert adb('shell','pidof',PACKAGE).strip()
print('Guest mode, four Fold options, wide dock and tab navigation passed on Android 15.')
