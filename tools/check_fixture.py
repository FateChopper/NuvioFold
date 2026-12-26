# SPDX-License-Identifier: GPL-3.0-only
"""Exercise native layouts and chapter controls on the isolated emulator APK."""
from pathlib import Path
from math import cos, sin, tau
from chapter_movie import chapter_movie
from time import sleep
from subprocess import check_output
import re
import sys
import xml.etree.ElementTree as ET
from PIL import Image, ImageStat
from io import BytesIO

component = sys.argv[1]
package = 'com.nuviofold.mobile'
assert component.startswith(package + '/com.nuvio.app.launcher.')
errors = []
def adb(*args):
    return check_output(['adb', *map(str, args)], timeout=45)

def launch(mode):
    adb('shell','am','force-stop',package)
    extra = ['--es','homeFixture',mode] if mode else ['--ez','tabletopDemo','true','--ez','rangeFixture','true']
    adb('shell','am','start','-W','-a','android.intent.action.MAIN','-c','android.intent.category.LAUNCHER','-n',component,*extra)
    sleep(4)

def screen():
    adb('shell','uiautomator','dump','/sdcard/ui.xml')
    tree = ET.fromstring(adb('exec-out','cat','/sdcard/ui.xml'))
    out = {}
    for n in tree.iter('node'):
        if n.get('package') != package:
            continue
        bounds = list(map(int,re.findall(r'-?\d+',n.get('bounds'))))
        if len(bounds)!=4: continue
        l,t,r,b=bounds
        if r<=l or b<=t: continue
        for key in ('text','content-desc'):
            for line in n.get(key,'').splitlines():
                if line.strip(): out[line.strip()] = ((l+r)//2,(t+b)//2)
    print('UI',list(out)[:22])
    return out

def find(label, attempts=4):
    for _ in range(attempts):
        try:
            rows = screen()
            if label in rows: return rows[label]
        except (ET.ParseError,TimeoutError):
            pass
        sleep(.6)
    raise AssertionError('Missing '+label)

def press(label):
    adb('shell','input','tap',*find(label))
    sleep(1.2)

def capture(name):
    data=adb('exec-out','screencap','-p')
    Path('output',name+'.png').write_bytes(data)
    return Image.open(BytesIO(data)).convert('RGB')

def hero(width):
    adb('shell','wm','size',str(width)+'x1304')
    sleep(3)
    launch('hero')
    find('More actions for Moonrise')
    art=capture('hero-'+str(width))
    region=art.crop((width//4,110,width*3//4,325))
    assert max(ImageStat.Stat(region).stddev)>9, 'Missing featured art'
    press('Previous featured title, Long Night on the Lake')
    find('More actions for Long Night on the Lake')
    press('Next featured title, Moonrise')
    press('Next featured title, Northern Lights')
    find('More actions for Northern Lights')
    sleep(1)
    alt=capture('fallback-'+str(width))
    assert max(ImageStat.Stat(alt.crop((width//4,110,width*3//4,325))).stddev)>9
    adb('logcat','-c')
    press('More actions for Northern Lights')
    assert b'Menu local:1' in adb('logcat','-d','-s','FoldProof:I')

def shelf(mode):
    launch(mode)
    find('By the lake')
    rows=screen()
    key=next(k for k in rows if k.startswith('Lake 1 '))
    x,y=rows[key]
    assert (x<640) == (mode=='shelf')
    capture(mode)
    a,b=(1110,125) if mode=='shelf' else (125,1110)
    adb('shell','input','swipe',a,y,b,y,500)
    sleep(1.4)
    new=screen()
    assert key not in new and any(k.startswith('Lake ') for k in new)
    capture(mode+'-scrolled')

def resume(mode, scale):
    launch(mode)
    find(mode)
    rows=screen()
    capture(mode+scale)
    if scale=='1':
        assert '1:16' in rows, 'Exact resume clock absent'
    assert {'Moonrise','Northern Lights','Long Night on the Lake','Watched'} <= rows.keys(), rows

def keyboard(shown):
    for _ in range(12):
        state = adb('shell','dumpsys','input_method')
        if b'mInputShown=' + (b'true' if shown else b'false') in state:
            return
        sleep(.4)
    raise AssertionError(f'Expected keyboard shown={shown}')

def search(mode, expected, excluded):
    adb('shell','settings','put','secure','show_ime_with_hard_keyboard','1')
    launch(mode)
    x,y = find(expected)
    keyboard(True)
    # Move the recent list before editing. A short list may already fit.
    adb('shell','input','swipe',x,y+80,x,120,450)
    sleep(.8)
    moved = screen().get(expected)
    adb('shell','input','text','moon')
    sleep(1)
    find(expected)
    rows = screen()
    assert 'moon' in rows and expected in rows and excluded not in rows, rows
    assert not any(k.startswith('Trail ') for k in rows), 'Unfiltered recent history'
    if moved is None or moved[1] < y-10:
        print('History scrolled before query and matching suggestion visible', mode)
    keyboard(True)
    adb('shell','input','tap',*rows[expected])
    keyboard(False)
    rows = screen()
    assert expected in rows and 'moon' not in rows and excluded not in rows, rows

def position():
    rows=screen()
    assert 'Play' in rows
    stamp=next(k for k in rows if re.fullmatch(r'\d+:\d\d',k))
    m,s=map(int,stamp.split(':'))
    return m*60+s

def chapters():
    with chapter_movie(adb) as ranged:
        try:
            verify_chapters()
            assert ranged.is_set(), 'No successful HTTP range read'
        finally:
            adb('shell','am','force-stop',package)

def verify_chapters():
    launch(None)
    sleep(7)
    adb('shell','input','tap',8,978)
    sleep(.6)
    press('Pause')
    start=position()
    capture('chapter-start')
    press('Next chapter')
    target=position()
    assert abs(target-(start//12+1)*12)<=1, (start,target)
    press('Previous chapter')
    assert abs(position()-(target-12))<=1
    press('Open moments')
    press('Return to previous position')
    assert abs(position()-target)<=1
    press('Save moment')
    image=capture('chapter-saved')
    # The play button itself is mint. Sample only the 33 dp outer arc.
    cx,cy=find('Play')
    def near(seconds, color):
        angle = tau * seconds / 144
        x = round(cx + 33 * 208/160 * sin(angle))
        y = round(cy - 33 * 208/160 * cos(angle))
        pixels = image.crop((x-4,y-4,x+5,y+5))
        return sum(sum(abs(a-b) for a,b in zip(color,c))<14 for c in pixels.getdata()) > 4
    assert near(target, (255,218,146)), ('Missing saved pin', target)
    mint = (165,239,224)
    assert near(target/2, mint) and not near((144+target)/2, mint), ('Progress arc', target)
    press('Replay five seconds')
    assert abs(position()-(target-5))<=1
    press(next(k for k in screen() if k.startswith('Play from moment ')))
    assert abs(position()-target)<=1

def check(fn,*args):
    try:
        fn(*args)
        print('Passed',fn.__name__,args)
    except Exception as error:
        errors.append((fn.__name__,args,repr(error)))
        print('Failed',errors[-1])
        capture('failure-'+fn.__name__+'-'+str(len(errors)))

check(chapters)
for width in (510,1280):
    check(hero,width)
for mode in ('shelf','rtl'):
    check(shelf,mode)
check(search,'searchA','Moonrise','Moonlight')
check(search,'searchB','Moonlight','Moonrise')
for scale in ('1','1.6'):
    adb('shell','settings','put','system','font_scale',scale)
    sleep(2)
    for mode in ('Card','Wide','Poster'):
        check(resume,mode,scale)
assert not errors,errors
