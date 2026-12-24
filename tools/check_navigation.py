# SPDX-License-Identifier: GPL-3.0-only
"""Drive a clean Android 15 emulator through local guest mode with no user data."""
import re
import subprocess
from time import sleep
from pathlib import Path
import xml.etree.ElementTree as ET

PACKAGE = 'com.nuviofold.mobile'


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
            if node.get('class') == 'android.widget.EditText' and not node.get('text'):
                entries.append(('Empty input', (x+right)//2, (y+bottom)//2))
            for key in ('text', 'content-desc'):
                for part in node.get(key, '').splitlines():
                    if part.strip():
                        entries.append((part.strip(), (x+right)//2, (y+bottom)//2))
        return entries
    except (ET.ParseError, subprocess.SubprocessError):
        return []


def capture(label):
    Path('output', label+'.png').write_bytes(adb('exec-out', 'screencap', '-p'))


def frame_summary(label, mode, previous=None):
    # Android 15 dumps process counters *before* resetting them. Require a
    # new collection window before attributing the second sample to the tabs.
    try:
        data = adb('shell', 'dumpsys', 'gfxinfo', PACKAGE, mode).decode(errors='replace')
        report = '\n'.join(line.strip() for line in data.splitlines())
        start = re.search(r'^Stats since: (\d+)ns', report, re.M)
        metrics = re.findall(
            r'^(?:Total frames rendered|Janky frames|(?:50|90|95|99)th percentile): [0-9.%() ms]+$',
            report, re.M)
        if not start or not metrics or not metrics[0].startswith('Total frames rendered: '):
            print(label, 'frame summary unavailable', flush=True)
            return None
        if previous is not None and start[1] == previous:
            print(label, 'frame counter reset could not be verified', flush=True)
            return None
        print(label, ' | '.join(metrics[:6]), flush=True)
        return start[1]
    except (OSError, subprocess.SubprocessError) as error:
        print(label, 'frame summary unavailable', type(error).__name__, flush=True)
        return None


def display_snapshot():
    try:
        report = adb('shell', 'dumpsys', 'display').decode(errors='replace')
        rate = re.search(r'DisplayInfo\{[^\n]*?displayId 0,[^\n]*?renderFrameRate ([\d.]+)', report)
        print('Emulator display 0 snapshot after navigation (Hz, not app FPS):',
              rate[1] if rate else 'unavailable', flush=True)
    except (OSError, subprocess.SubprocessError) as error:
        print('Display snapshot unavailable', type(error).__name__, flush=True)


def check_foreground():
    # Missing accessibility nodes can mean the emulator navigated away or
    # the app terminated. Do not relaunch a crashed app to get a passing test.
    windows = adb('shell', 'dumpsys', 'window', 'windows').decode(errors='replace')
    focus = next((s.strip() for s in windows.splitlines() if 'mCurrentFocus=' in s), 'unknown')
    print('Focus:', focus[:175], flush=True)
    crashes = adb('logcat', '-b', 'crash', '-d', '-t', '160').decode(errors='replace')
    if PACKAGE in crashes:
        for line in crashes.splitlines():
            if re.search(r'FATAL EXCEPTION|Caused by: |at com\.nuvio\.app\.|Fatal signal', line):
                print(line[:220], flush=True)
        raise RuntimeError('App crash during the guest test')
    if not adb('shell', 'pidof', PACKAGE).strip():
        raise RuntimeError('Player process exited during the guest test')


def find(pattern, click=False, scroll=False, attempts=5):
    for attempt in range(attempts):
        rows = screen()
        for label, x, y in rows:
            if re.fullmatch(pattern, label, re.I):
                # UI Automator also reports clipped text at the bottom edge.
                # A tap there can hit Android Home instead of the Compose button.
                if scroll and click and y > 1400:
                    print('Scrolling clear of system navigation:', label, y, flush=True)
                    break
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
    check_foreground()
    raise ValueError('Missing visible control '+pattern)


adb('shell', 'settings', 'put', 'global', 'animator_duration_scale', 1)
find('Continue Without Account', click=True)
# A fresh anonymous session starts without any profiles. Only create test
# data inside this disposable emulator, using Nuvio's offline profile screen.
created = False
for step in range(12):
    rows = screen()
    labels = [s for s,x,y in rows]
    print('First launch', [s[:40] for s in labels[:22]], flush=True)
    if not labels and created:
        check_foreground()
    if 'Profile' in labels and ('Home' in labels or 'Search' in labels):
        break
    if 'Manage Profiles' in labels and not created and 'FoldTest' not in labels:
        find('Manage Profiles', click=True)
        find('Add Profile', click=True)
        find('Empty input|Profile name', click=True, scroll=True)
        adb('shell','input','text','FoldTest')
        sleep(0.8)
        if b'mInputShown=true' in adb('shell','dumpsys','input_method'):
            adb('shell','input','keyevent',4)
            sleep(0.7)
        find('Create Profile', click=True, scroll=True)
        created = True
        continue
    for choice in ('Done', 'Don.t allow', 'Not now', 'Skip', 'Skip for now', 'Later', 'Got it',
                   'Get Started', 'Continue', 'FoldTest', 'Main', 'Guest', 'Default', 'User'):
        target = next(((x,y) for label,x,y in rows if re.fullmatch(choice,label,re.I)), None)
        if target:
            adb('shell','input','tap',*target)
            break
    sleep(1.6)
find('Profile', click=True)
find('Appearance', click=True, scroll=True)
find('Smooth browsing', scroll=True)
find('Animate tab changes', scroll=True)
# Associate the switch with its row on this portrait emulator, then tap
# the same label the user sees. Check both transitions and restore default.
def setting_switch(title='Subtitles below the hinge'):
    x, y = find(title, scroll=True)
    if y > 1230:
        adb('shell','input','swipe',420,1060,420,704,370)
        sleep(1)
        x, y = find(title)
    root = ET.fromstring(adb('exec-out', 'cat', '/sdcard/fold.xml'))
    options = []
    for node in root.iter('node'):
        if node.get('checkable') != 'true' or node.get('package') != PACKAGE:
            continue
        l,t,r,b = map(int, re.findall(r'-?\d+',node.get('bounds')))
        cy = (t+b)//2
        if abs(cy-y) < 145:
            options.append((abs(cy-y),node.get('checked')))
    assert options, title + ' switch is missing'
    return (x,y), min(options)[1]

for i, expected in enumerate(('false', 'true', 'false')):
    point, state = setting_switch('Lightweight navigation')
    assert state == expected, ('Lightweight navigation', state, expected)
    if i < 2:
        adb('shell','input','tap',*point)
        sleep(1)
print('Lightweight navigation default, activation and restore passed.', flush=True)
find('Dock when unfolded', scroll=True)
for title in ('Pause featured rotation', 'Roomier posters', 'Keep tab labels visible'):
    for step, expected in enumerate(('false','true','false')):
        point, state = setting_switch(title)
        assert state == expected, (title,state,expected)
        if step < 2:
            adb('shell','input','tap',*point)
            sleep(1)
    print('Verified',title,flush=True)
find('Subtitles below the hinge', scroll=True)
point, initial = setting_switch()
assert initial == 'false', 'Subtitles below the hinge must default to off'
adb('shell','input','tap',*point)
sleep(1)
point, changed = setting_switch()
assert changed == 'true', 'Subtitle switch did not enable'
capture('phone-settings')
adb('shell','input','tap',*point)
sleep(1)
assert setting_switch()[1] == 'false', 'Subtitle switch did not turn off'
print('Subtitles below the hinge toggled off, on and off.', flush=True)
find('Larger tabletop subtitles', scroll=True)
find('Lower tabletop subtitles', scroll=True)
# Alpha 8 moves Solid into Settings → Layout → Glass effect (Liquid, Frosted, Solid).
assert not any(label.startswith('Solid navigation bar') for label,x,y in screen()), 'Old Solid switch still shown'
for step, expected in enumerate(('true', 'false', 'true')):
    point, state = setting_switch('Clear rim')
    assert state == expected, ('Clear rim', state, expected)
    if step == 2:
        break
    adb('shell','input','tap',*point)
    sleep(1)
print('Clear rim default, lens selection and restore passed.', flush=True)
find('Adaptive navigation effects', scroll=True)
# The 1840x1600 window at 300 dpi exposes a wide layout in the same session.
adb('shell','wm','size','1840x1600')
sleep(3)
# The first time the app is open wide it asks for the hand; keep the suggested right one.
find('Which hand do you use.', attempts=8)
find('Done', click=True)
# The phone may keep its scroll offset or re-open the tablet master pane.
labels = [s for s,x,y in screen()]
if 'Appearance' in labels and not any(t in labels for t in ('Theme','Smooth browsing','Fold & motion')):
    find('Appearance', click=True)
adb('shell','input','swipe',1330,420,1330,1350,480)
sleep(1.2)
capture('wide-settings')
for _ in range(3):
    if any(label == 'Home' for label,x,y in screen()):
        break
    adb('shell','input','keyevent',4)
    sleep(1.5)
x, y = find('Profile')
assert x > 1600, 'The wide dock should default to the right side'
print('Emulator frame diagnostics only. Physical-device performance is unverified.', flush=True)
baseline = frame_summary('Startup, onboarding and settings:', 'reset')
find('Library', click=True)
find('Home', click=True)
find('Profile', click=True)
if baseline is not None:
    frame_summary('Wide tab switches (Library, Home, Profile):', 'framestats', baseline)
else:
    print('Wide tab metrics skipped because startup counters could not be isolated.', flush=True)
# Retain the cold, animations-off comparison with Alpha 6. Measure a
# separate warm pass with Android animation scales restored on the test AVD.
for key in ('window_animation_scale', 'transition_animation_scale', 'animator_duration_scale'):
    adb('shell', 'settings', 'put', 'global', key, '1')
sleep(1.0)
warm = frame_summary('Before animated tab pass:', 'reset')
for tab in ('Library', 'Home', 'Profile'):
    find(tab, click=True)
if warm is not None:
    frame_summary('Warm wide tab switches with animations:', 'framestats', warm)
display_snapshot()
find('Profile')
capture('wide-profile')
assert adb('shell','pidof',PACKAGE).strip()
print('Guest mode, thirteen Fold options, wide dock and tab navigation passed on Android 15.')
shader_messages=adb('logcat','-d','-s','NuvioFold:W','FoldLens:W').decode(errors='replace')
assert 'Using frosted dock on this renderer' not in shader_messages, 'Dock shader rejected'
assert 'Using the non-shader player surface' not in shader_messages, 'Player shader rejected'
