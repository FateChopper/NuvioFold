# SPDX-License-Identifier: GPL-3.0-only
"""Exercise native layouts and chapter controls on the isolated emulator APK."""
from pathlib import Path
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
    extra = ['--es','homeFixture',mode] if mode else ['--ez','tabletopDemo','true']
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
        assert any('1:16' in k for k in rows), 'Exact resume clock absent'
    assert any('left' in k.lower() or 'watched' in k.lower() or 'Moonrise' in k for k in rows)

def position():
    rows=screen()
    assert 'Play' in rows
    stamp=next(k for k in rows if re.fullmatch(r'\d+:\d\d',k))
    m,s=map(int,stamp.split(':'))
    return m*60+s

def chapters():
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
    colors=image.crop((580,885,700,1030)).getcolors(20000)
    for color in ((255,218,146),(165,239,224)):
        assert sum(n for n,c in colors if sum(abs(a-b) for a,b in zip(color,c))<14)>4, color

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
for scale in ('1','1.6'):
    adb('shell','settings','put','system','font_scale',scale)
    sleep(2)
    for mode in ('Card','Wide','Poster'):
        check(resume,mode,scale)
assert not errors,errors
