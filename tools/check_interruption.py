# SPDX-License-Identifier: GPL-3.0-only
"""Append to guest navigation checks in a disposable AVD only."""
def assert_selected(name):
    for _ in range(4):
        screen()
        for n in ET.fromstring(adb('exec-out','cat','/sdcard/fold.xml')).iter('node'):
            if n.get('package')!=PACKAGE: continue
            if name not in (n.get('text','')+'\n'+n.get('content-desc','')).splitlines(): continue
            if n.get('selected')=='true' or n.get('checked')=='true': return
        sleep(.5)
    raise AssertionError('Expected selected tab '+name)

def exercise_mode(mode):
    find("Profile")
    # Two taps in one shell avoid adb connection overhead during the transition.
    points={label:(x,y) for label,x,y in screen() if label in ("Home","Library","Profile") and y>800}
    assert len(points)==3,points
    x,y=points["Home"]
    u,v=points["Library"]
    adb('shell',f'input tap {x} {y}; sleep 0.07; input tap {u} {v}')
    sleep(2.5)
    check_foreground()
    capture('interrupted-'+mode)
    assert_selected("Library")
    adb('shell','input','tap',*points['Profile'])
    sleep(1.5)
    assert_selected("Profile")
    print('Verified navigation recovery', mode, flush=True)

exercise_mode("standard")
adb('shell','settings','put','global','animator_duration_scale','0')
sleep(1)
assert float(adb('shell','settings','get','global','animator_duration_scale'))==0
exercise_mode("reduced")
adb('shell','settings','put','global','animator_duration_scale','1')
adb('shell','dumpsys','battery','unplug')
try:
    adb('shell','cmd','power','set-mode','1')
    sleep(2)
    report=adb('shell','dumpsys','power').decode()
    assert adb('shell','settings','get','global','low_power').strip()==b'1' or re.search(r'(?:mFullEnabledRaw|mLowPowerModeEnabled|full_enabled|mFullEnabled|isPowerSaveModeEnabled|fullEnabled)=true',report), [line.strip() for line in report.splitlines() if 'enabled' in line.lower() and 'true' in line.lower()][:20]
    exercise_mode("battery-saver")
finally:
    adb('shell','cmd','power','set-mode','0')
    adb('shell','dumpsys','battery','reset')
